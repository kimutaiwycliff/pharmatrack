package co.ke.pharmatrack.data.sync

import androidx.room.withTransaction
import co.ke.pharmatrack.data.db.CategoryEntity
import co.ke.pharmatrack.data.db.OutboxCounts
import co.ke.pharmatrack.data.db.PackSizeEntity
import co.ke.pharmatrack.data.db.ProductEntity
import co.ke.pharmatrack.data.db.PtDatabase
import co.ke.pharmatrack.data.db.RosterEntity
import co.ke.pharmatrack.domain.Money
import co.ke.pharmatrack.domain.sync.Clock
import co.ke.pharmatrack.domain.sync.LockState
import co.ke.pharmatrack.domain.sync.OutboxRef
import co.ke.pharmatrack.domain.sync.PushResult
import co.ke.pharmatrack.domain.sync.PushResults
import co.ke.pharmatrack.domain.sync.SellingLock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URLEncoder
import java.time.Instant

enum class SyncStatus { Idle, Syncing, Offline, Error, Revoked }

enum class SyncOutcome { Synced, Partial, Offline, Revoked, Subscription, Error, Unregistered }

data class SyncResult(val outcome: SyncOutcome, val pushed: Int = 0, val rejected: Int = 0, val productsUpdated: Int = 0, val deleted: Int = 0, val message: String? = null) {
    val ok get() = outcome == SyncOutcome.Synced
}

data class SyncProgress(val pull: Boolean, val label: String, val done: Int, val total: Int)

/** Everything the sync status bar, banners, lock screen and /sync screen show. */
data class SyncUiState(
    val ready: Boolean = false,
    val device: DeviceInfo? = null,
    val online: Boolean = true,
    val status: SyncStatus = SyncStatus.Idle,
    val lastError: String? = null,
    val subscriptionInactive: Boolean = false,
    val lastSyncAt: Long? = null,
    val deadline: Long? = null,
    val counts: OutboxCounts = OutboxCounts(0, 0, 0, 0),
    val override: StoredOverride? = null,
    val lock: LockState = LockState(locked = true, reason = co.ke.pharmatrack.domain.sync.LockReason.Unregistered),
    val progress: SyncProgress? = null,
    val lastResult: SyncResult? = null,
)

private fun JsonElement?.str(): String? = if (this == null || this is JsonNull) null else (this as? JsonPrimitive)?.contentOrNull
private fun JsonElement?.int(): Int? = if (this == null || this is JsonNull) null else (this as? JsonPrimitive)?.intOrNull
private fun JsonElement?.bool(): Boolean? = if (this == null || this is JsonNull) null else (this as? JsonPrimitive)?.booleanOrNull
private fun JsonElement?.arr(): JsonArray = (this as? JsonArray) ?: JsonArray(emptyList())
/** Decimal KES on the wire → integer cents, via the string form (no float maths). */
private fun JsonElement?.cents(): Long = str()?.let { runCatching { Money.toCents(it) }.getOrNull() } ?: 0L

/**
 * The offline sync engine (port of apps/mobile/src/lib/sync/engine.ts; spec in
 * ADR-022 Phase 2 notes). Push the outbox in order, 50 at a time, stopping at
 * the first "retry"; then pull every page. The cursor, clock anchors and
 * deadline are written only after the last page, and the deadline moves only
 * when the push fully drained, so unsynced sales never extend selling.
 */
class SyncEngine(
    private val db: PtDatabase,
    private val store: SyncStore,
    private val api: DeviceApi,
    private val appVersion: String,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(SyncUiState())
    val state: StateFlow<SyncUiState> = _state.asStateFlow()

    private val runLock = Mutex()
    private var current: CompletableDeferred<SyncResult>? = null
    private var queued: CompletableDeferred<SyncResult>? = null
    private var lastFullStockAt = 0L

    // ── Run control ──────────────────────────────────────────────────────────
    /** One run at a time; [force] waits for the current run and then runs again. */
    suspend fun syncNow(force: Boolean = false): SyncResult {
        val running = synchronized(this) { current }
        if (running != null && !force) return running.await()
        if (running != null) {
            val q = synchronized(this) { queued ?: CompletableDeferred<SyncResult>().also { queued = it } }
            if (q !== synchronized(this) { queued }) return q.await()
            running.await()
            synchronized(this) { if (queued === q) queued = null }
            return runOnce(q)
        }
        return runOnce(CompletableDeferred())
    }

    private suspend fun runOnce(d: CompletableDeferred<SyncResult>): SyncResult = runLock.withLock {
        synchronized(this) { current = d }
        val r = try { run() } catch (e: Exception) { SyncResult(SyncOutcome.Error, message = e.message) }
        synchronized(this) { current = null }
        d.complete(r)
        _state.update { it.copy(lastResult = r) }
        r
    }

    // Quiet-time gate: after a sale, sync once the till has been idle 4 s with an empty cart (never later than 60 s).
    private var soonJob: Job? = null
    @Volatile private var lastActivity = 0L
    var cartIsEmpty: () -> Boolean = { true }

    fun noteActivity() { lastActivity = now() }

    fun scheduleSoon() {
        if (soonJob?.isActive == true) return
        val first = now()
        soonJob = scope.launch {
            while (true) {
                val quietFor = now() - lastActivity
                if ((quietFor >= QUIET_MS && cartIsEmpty()) || now() - first >= MAX_DEFER_MS) break
                delay(maxOf(1000L, QUIET_MS - quietFor))
            }
            syncNow()
        }
    }

    fun setOnline(online: Boolean) = _state.update { s ->
        val status = when {
            s.status == SyncStatus.Syncing -> s.status
            !online && s.status == SyncStatus.Idle -> SyncStatus.Offline
            online && s.status == SyncStatus.Offline -> SyncStatus.Idle
            else -> s.status
        }
        s.copy(online = online, status = status)
    }

    // ── State ────────────────────────────────────────────────────────────────
    /** Recompute counts and the selling lock (after sales, batches, clock ticks). */
    suspend fun refresh() {
        val meta = store.meta()
        val device = store.device()
        val trusted = Clock.trustedNow(meta.clock.toDomain(), now())
        val lock = SellingLock.compute(trusted, device != null, meta.revoked, meta.clock.tampered, meta.deadline, meta.override?.toDomain())
        val counts = db.outbox().counts() ?: OutboxCounts(0, 0, 0, 0)
        _state.update {
            it.copy(ready = true, device = device, deadline = meta.deadline, lastSyncAt = meta.lastSyncAt, override = meta.override,
                subscriptionInactive = meta.subscriptionInactive, counts = counts, lock = lock,
                status = if (meta.revoked) SyncStatus.Revoked else if (it.status == SyncStatus.Revoked) SyncStatus.Idle else it.status)
        }
    }

    /** The phone clock check: on start, every minute and on return to the foreground. */
    suspend fun tickClock() {
        store.updateMeta { m -> m.copy(clock = StoredAnchors.of(Clock.observe(m.clock.toDomain(), now()))) }
        refresh()
    }

    fun trustedNow(meta: SyncMeta): Long = Clock.trustedNow(meta.clock.toDomain(), now())

    // ── One run ──────────────────────────────────────────────────────────────
    private suspend fun run(): SyncResult {
        if (store.device() == null) { refresh(); return SyncResult(SyncOutcome.Unregistered) }
        _state.update { it.copy(status = SyncStatus.Syncing, lastError = null) }
        var pushed = 0
        var rejected = 0
        try {
            val push = push()
            pushed = push.pushed; rejected = push.rejected
            val pull = pull(drained = push.stopped == null)
            val outcome = if (push.stopped == null) SyncOutcome.Synced else SyncOutcome.Partial
            val message = push.stopped?.let { "Some items are still waiting to upload: $it" }
            _state.update { it.copy(status = if (outcome == SyncOutcome.Synced) SyncStatus.Idle else SyncStatus.Error, lastError = message, online = true, progress = null) }
            return SyncResult(outcome, pushed, rejected, pull.first, pull.second, message)
        } catch (e: NetworkError) {
            _state.update { it.copy(status = SyncStatus.Offline, online = false, lastError = null, progress = null) }
            return SyncResult(SyncOutcome.Offline, pushed, rejected, message = OFFLINE_MESSAGE)
        } catch (e: SyncHttpError) {
            val r = when {
                e.revoked -> { store.updateMeta { it.copy(revoked = true) }
                    _state.update { it.copy(status = SyncStatus.Revoked, lastError = REVOKED_MESSAGE) }; SyncResult(SyncOutcome.Revoked, pushed, rejected, message = REVOKED_MESSAGE) }
                e.subscriptionInactive -> { store.updateMeta { it.copy(subscriptionInactive = true) }
                    _state.update { it.copy(status = SyncStatus.Error, lastError = SUBSCRIPTION_MESSAGE) }; SyncResult(SyncOutcome.Subscription, pushed, rejected, message = SUBSCRIPTION_MESSAGE) }
                e.code == "bad_cursor" -> { store.updateMeta { it.copy(cursor = null) }
                    _state.update { it.copy(status = SyncStatus.Error, lastError = RESTART_MESSAGE) }; SyncResult(SyncOutcome.Error, pushed, rejected, message = RESTART_MESSAGE) }
                else -> { _state.update { it.copy(status = SyncStatus.Error, lastError = e.message) }; SyncResult(SyncOutcome.Error, pushed, rejected, message = e.message) }
            }
            _state.update { it.copy(progress = null) }
            return r
        } finally {
            refresh()
        }
    }

    private data class PushRun(val pushed: Int, val rejected: Int, val stopped: String?)

    private suspend fun push(): PushRun {
        var pushed = 0
        var rejectedCount = 0
        var done = 0
        while (true) {
            val rows = db.outbox().pending(PUSH_BATCH)
            if (rows.isEmpty()) return PushRun(pushed, rejectedCount, null)
            val total = done + (db.outbox().counts()?.pending ?: rows.size)
            _state.update { it.copy(progress = SyncProgress(false, "Uploading ${rows.size} item(s)…", done, total)) }
            val refused = db.outbox().refusedShiftIds().toSet()
            val sent = mutableListOf<Pair<OutboxRef, JsonObject>>()
            for (row in rows) {
                val payload = runCatching { store.json.parseToJsonElement(row.payload).jsonObject }.getOrNull()
                if (payload == null) { db.outbox().markRejected(row.seq, "unreadable", "This item was damaged on the phone and can't be uploaded"); rejectedCount++; continue }
                val shiftId = payload["client_id"].str()
                if (row.type == "shift_close" && shiftId in refused) {
                    db.outbox().markRejected(row.seq, "shift_rejected", "The server refused this shift's clock-in, so its clock-out can't be recorded"); rejectedCount++; continue
                }
                val send = if (row.type == "sale" && payload["shift_client_id"].str() in refused) JsonObject(payload + ("shift_client_id" to JsonNull)) else payload
                sent += OutboxRef(row.seq, payload["client_id"].str() ?: row.clientId) to send
            }
            if (sent.isEmpty()) continue
            db.outbox().bumpAttempts(sent.map { it.first.seq })
            val body = buildJsonObject {
                put("items", JsonArray(sent.map { it.second }))
                put("app_version", appVersion)
            }
            val res = api.post("/api/sync/push", body)
            val results = res["results"].arr().map { e ->
                val o = e.jsonObject
                PushResult(o["client_id"].str() ?: "", o["status"].str() ?: "", o["server_id"].str(),
                    o["flags"]?.takeIf { it !is JsonNull }?.jsonArray?.map { it.jsonPrimitive.content }, o["code"].str(), o["message"].str())
            }
            val outcome = PushResults.reduce(sent.map { it.first }, results)
            val at = now()
            db.withTransaction {
                outcome.synced.forEach { db.outbox().markSynced(it.seq, it.serverId, it.flags.takeIf { f -> f.isNotEmpty() }?.let { f -> store.json.encodeToString(f) }, at) }
                outcome.rejected.forEach { db.outbox().markRejected(it.seq, it.code, it.message) }
                outcome.stoppedAt?.let { db.outbox().note(it.seq, it.code, it.message) }
            }
            pushed += outcome.synced.size
            rejectedCount += outcome.rejected.size
            done += sent.size
            refresh()
            outcome.stoppedAt?.let { return PushRun(pushed, rejectedCount, it.message) }
        }
    }

    /** Returns (products updated, deleted). */
    private suspend fun pull(drained: Boolean): Pair<Int, Int> {
        val meta = store.meta()
        val full = meta.cursor == null
        val fullStock = full || now() - lastFullStockAt > FULL_STOCK_MS
        val ctx = PullContext(full)
        var after: Pair<String, String>? = null
        var first: JsonObject? = null
        var firstDeviceTime = 0L
        var page = 1
        var updated = 0
        var deleted = 0
        while (true) {
            _state.update { it.copy(progress = SyncProgress(true, if (page == 1) "Downloading changes…" else "Downloading changes (part $page)…", page - 1, page)) }
            val q = buildList {
                meta.cursor?.let { add("since=" + enc(it)) }
                after?.let { add("after_ts=" + enc(it.first)); add("after_id=" + enc(it.second)) }
                add("pool=1")
                if (fullStock) add("full_stock=1")
            }.joinToString("&")
            val body = api.get("/api/sync/pull?$q")
            if (first == null) { first = body; firstDeviceTime = now() }
            val next = body["next"]?.takeIf { it !is JsonNull }?.jsonObject
            val last = body["has_more"].bool() != true || next == null
            val counts = applyPage(body, ctx, isFirst = page == 1, isLast = last)
            updated += counts.first; deleted += counts.second
            if (last) break
            after = next!!["ts"].str()!! to next["id"].str()!!
            page++
        }
        val f = first!!
        val serverTime = Instant.parse(f["server_time"].str()!!).toEpochMilli()
        store.updateMeta { m ->
            m.copy(cursor = f["cursor"].str(), clock = StoredAnchors.of(Clock.afterSync(serverTime, firstDeviceTime)), revoked = false, subscriptionInactive = false,
                deadline = if (drained) Instant.parse(f["deadline"].str()!!).toEpochMilli() else m.deadline,
                lastSyncAt = if (drained) now() else m.lastSyncAt)
        }
        if (fullStock) lastFullStockAt = now()
        return updated to deleted
    }

    private class PullContext(full: Boolean) {
        val stock = HashMap<String, Pair<Int, String?>>()
        val seenProducts: MutableSet<String>? = if (full) HashSet() else null
        val seenPacks: MutableSet<String>? = if (full) HashSet() else null
        val seenCategories: MutableSet<String>? = if (full) HashSet() else null
    }

    /** One page in one transaction, so a sale never interleaves with it. */
    private suspend fun applyPage(body: JsonObject, ctx: PullContext, isFirst: Boolean, isLast: Boolean): Pair<Int, Int> = db.withTransaction {
        val pending = pendingSaleQuantities()
        if (isFirst) body["stock"].arr().forEach { e -> val o = e.jsonObject; ctx.stock[o["product_id"].str()!!] = (o["stock_on_hand"].int() ?: 0) to o["earliest_expiry"].str() }

        // Products: catalogue columns always; stock only for new rows.
        val products = body["products"].arr().map { it.jsonObject }
        val existing = products.map { it["id"].str()!! }.chunked(500).flatMap { db.catalog().productsByIds(it) }.associateBy { it.id }
        db.catalog().upsertProducts(products.map { o ->
            val id = o["id"].str()!!
            val old = existing[id]
            val stock = ctx.stock[id]
            ProductEntity(
                id = id, name = o["name"].str() ?: "", brandName = o["brand_name"].str(), genericName = o["generic_name"].str(), strength = o["strength"].str(),
                dosageForm = o["dosage_form"].str(), baseUnit = o["base_unit"].str() ?: "unit", packLabel = o["pack_label"].str(), unitsPerPack = o["units_per_pack"].int() ?: 1,
                priceCents = o["selling_price"].cents(), maxDiscountPercent = o["max_discount_percent"].str()?.toDoubleOrNull(), gtin = o["gtin"].str(), barcodeRaw = o["barcode_raw"].str(),
                categoryId = o["category_id"].str(), imageUrl = o["image_url"].str(), isControlled = o["is_controlled"].bool() == true,
                requiresPrescription = o["requires_prescription"].bool() == true, isActive = o["is_active"].bool() != false,
                stockOnHand = old?.stockOnHand ?: maxOf(0, (stock?.first ?: 0) - (pending[id] ?: 0)),
                earliestExpiry = if (old != null) old.earliestExpiry else stock?.second,
                updatedAt = o["updated_at"].str(),
            )
        })
        ctx.seenProducts?.addAll(products.map { it["id"].str()!! })
        var deleted = 0

        if (isFirst) {
            val packs = body["pack_sizes"].arr().map { it.jsonObject }
            db.catalog().upsertPacks(packs.map { o -> PackSizeEntity(o["id"].str()!!, o["product_id"].str()!!, o["label"].str() ?: "", o["unit_count"].int() ?: 1,
                o["selling_price"].cents(), o["barcode"].str(), o["is_active"].bool() != false) })
            ctx.seenPacks?.addAll(packs.map { it["id"].str()!! })
            val cats = body["categories"].arr().map { it.jsonObject }
            db.catalog().upsertCategories(cats.map { o -> CategoryEntity(o["id"].str()!!, o["parent_id"].str(), o["name"].str() ?: "") })
            ctx.seenCategories?.addAll(cats.map { it["id"].str()!! })

            // Roster: a full replace; keep someone's lockout while their PIN is unchanged.
            val staff = body["staff"].arr().map { it.jsonObject }
            val ids = staff.map { it["id"].str()!! }
            if (ids.isEmpty()) db.roster().deleteAll() else db.roster().deleteExcept(ids)
            val old = db.roster().all().associateBy { it.id }
            val t = now()
            db.roster().upsert(staff.map { o ->
                val id = o["id"].str()!!
                val hash = o["pin_hash"].str()
                val prev = old[id]
                val keep = prev != null && prev.pinHash == hash
                RosterEntity(id, o["name"].str() ?: "", o["role"].str() ?: "cashier", o["phone"].str(), o["branch_id"].str(), o["is_active"].bool() != false, hash,
                    (o["permissions"] ?: JsonArray(emptyList())).toString(), if (keep) prev!!.failedAttempts else 0, if (keep) prev!!.lockedUntil else null, t)
            })

            // Tombstones.
            val tomb = body["tombstones"].arr().map { it.jsonObject }.groupBy({ it["entity"].str() }, { it["id"].str()!! })
            tomb["product"]?.let { ids2 -> ids2.chunked(500).forEach { db.catalog().deletePacksOf(it); db.catalog().deleteProducts(it) } }
            tomb["product_pack_size"]?.chunked(500)?.forEach { db.catalog().deletePacks(it) }
            tomb["category"]?.chunked(500)?.forEach { db.catalog().deleteCategories(it) }
            tomb["staff_profile"]?.let { db.roster().delete(it) }
            deleted += tomb.values.sumOf { it.size }

            // Stock: server branch stock minus this phone's unsynced sales.
            val changes = body["stock_mode"].str() == "changes"
            if (!changes) {
                val keep = ctx.stock.keys.toList()
                if (keep.isEmpty()) db.catalog().zeroAllStock() else if (keep.size <= 900) db.catalog().zeroStockExcept(keep)
                else db.catalog().productIds().filter { it !in ctx.stock }.forEach { db.catalog().setStock(it, 0, null) }
            }
            ctx.stock.forEach { (id, v) -> db.catalog().setStock(id, maxOf(0, v.first - (pending[id] ?: 0)), v.second) }

            // This phone and its branch.
            body["device"]?.takeIf { it !is JsonNull }?.jsonObject?.let { d ->
                val prev = store.device()
                val branch = body["branch"]?.takeIf { it !is JsonNull }?.jsonObject
                val org = body["organization"]?.takeIf { it !is JsonNull }?.jsonObject
                store.setDevice(DeviceInfo(d["id"].str()!!, d["name"].str() ?: prev?.name ?: "", d["code"].str() ?: prev?.code ?: "D00", d["branch_id"].str() ?: prev?.branchId ?: "",
                    branch?.get("name").str() ?: prev?.branchName, org?.get("name").str() ?: prev?.organizationName))
                branch?.let { store.setBranch(BranchInfo(it["id"].str() ?: "", it["name"].str(), it["address"].str(), it["phone"].str())) }
            }
        }

        // End of a full download: drop anything the server no longer has.
        if (isLast) {
            ctx.seenProducts?.let { seen -> val gone = db.catalog().productIds().filter { it !in seen }
                gone.chunked(500).forEach { db.catalog().deletePacksOf(it); db.catalog().deleteProducts(it) }; deleted += gone.size }
            ctx.seenPacks?.let { seen -> db.catalog().packIds().filter { it !in seen }.chunked(500).forEach { db.catalog().deletePacks(it) } }
            ctx.seenCategories?.let { seen -> db.catalog().categoryIds().filter { it !in seen }.chunked(500).forEach { db.catalog().deleteCategories(it) } }
        }
        products.size to deleted
    }

    /** Base units per product in sales still waiting to upload. */
    suspend fun pendingSaleQuantities(): Map<String, Int> {
        val out = HashMap<String, Int>()
        db.outbox().pendingSalePayloads().forEach { p ->
            runCatching { store.json.parseToJsonElement(p).jsonObject["items"].arr() }.getOrNull()?.forEach { e ->
                val o = e.jsonObject
                val id = o["product_id"].str() ?: return@forEach
                out[id] = (out[id] ?: 0) + (o["quantity"].int() ?: 0)
            }
        }
        return out
    }

    /**
     * Live stock check for one product (online only): refreshes the local
     * figure and returns how much more can now be sold. Throws [NetworkError].
     */
    suspend fun checkStock(productId: String): Int {
        val res = try { api.get("/api/sync/stock?ids=" + enc(productId)) } catch (e: SyncHttpError) { return 0 }
        setOnline(true)
        val item = res["items"].arr().map { it.jsonObject }.firstOrNull { it["product_id"].str() == productId } ?: return 0
        return db.withTransaction {
            val pending = pendingSaleQuantities()[productId] ?: 0
            val old = db.catalog().product(productId)?.stockOnHand ?: 0
            val new = maxOf(0, (item["stock"].int() ?: 0) - pending)
            db.catalog().setStock(productId, new, item["earliest_expiry"].str())
            maxOf(0, new - old)
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    companion object {
        const val PUSH_BATCH = 50
        const val FULL_STOCK_MS = 30 * 60_000L
        const val QUIET_MS = 4_000L
        const val MAX_DEFER_MS = 60_000L
        const val OFFLINE_MESSAGE = "No internet — your sales are saved on this phone and will sync when you're back online."
        const val REVOKED_MESSAGE = "This phone was removed from the pharmacy's devices. Ask a manager to register it again — sales on it are kept and will upload."
        const val SUBSCRIPTION_MESSAGE = "The pharmacy's subscription is inactive — ask the owner to renew it so this phone can sync. Sales stay saved here."
        const val RESTART_MESSAGE = "The download had to start over. Tap Sync now to finish it."
    }
}

