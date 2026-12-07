package co.ke.pharmatrack.data.sync

import androidx.room.withTransaction
import at.favre.lib.crypto.bcrypt.BCrypt
import co.ke.pharmatrack.data.db.LocalShiftEntity
import co.ke.pharmatrack.data.db.OutboxEntity
import co.ke.pharmatrack.data.db.PtDatabase
import co.ke.pharmatrack.data.db.ReceiptCounterEntity
import co.ke.pharmatrack.data.db.RosterEntity
import co.ke.pharmatrack.data.model.ApprovedDevice
import co.ke.pharmatrack.data.net.Api
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.domain.Money
import co.ke.pharmatrack.domain.Nairobi
import co.ke.pharmatrack.domain.Phone
import co.ke.pharmatrack.domain.ReceiptNumber
import co.ke.pharmatrack.domain.sync.CartLineInput
import co.ke.pharmatrack.domain.sync.LockReason
import co.ke.pharmatrack.domain.sync.Lockout
import co.ke.pharmatrack.domain.sync.LockoutState
import co.ke.pharmatrack.domain.sync.PaymentInput
import co.ke.pharmatrack.domain.sync.SalePayload
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.UUID

/** A cart line can't be sold: only [available] left on this phone. */
class StockShortError(val productId: String, val productName: String, val available: Int) :
    Exception(if (available <= 0) "$productName is out of stock" else "Only $available of $productName in stock")

class TillError(message: String) : Exception(message)

data class CommittedSale(val clientId: String, val receiptNumber: String, val soldAtMs: Long, val totalCents: Long, val payload: JsonObject)

/**
 * Writes that make the till work offline. Each runs in ONE transaction with
 * its outbox row (apps/mobile/src/lib/sync/{commit-sale,shifts,override}.ts).
 */
class Till(private val db: PtDatabase, private val store: SyncStore, private val engine: SyncEngine, private val now: () -> Long = System::currentTimeMillis) {

    private suspend fun enqueue(clientId: String, type: String, payload: JsonObject, summary: String) {
        db.outbox().insert(OutboxEntity(clientId = clientId, type = type, payload = payload.toString(), summary = summary, createdAt = now()))
    }

    // ── Sales ────────────────────────────────────────────────────────────────
    /** Stock check, receipt number, payload, stock decrement, shift cash and outbox row, atomically. */
    suspend fun commitSale(
        lines: List<CartLineInput>, payment: PaymentInput, staff: CurrentStaff, shiftClientId: String?,
        customerName: String? = null, customerPhone: String? = null,
    ): CommittedSale {
        val device = store.device() ?: throw TillError("Ask a manager to register this phone")
        val result = db.withTransaction {
            val wanted = LinkedHashMap<String, Int>()
            lines.forEach { wanted[it.productId] = (wanted[it.productId] ?: 0) + it.quantity }
            val stock = wanted.keys.chunked(500).flatMap { db.catalog().productsByIds(it) }.associateBy { it.id }
            for ((id, q) in wanted) {
                val have = maxOf(0, stock[id]?.stockOnHand ?: 0)
                if (q > have) throw StockShortError(id, stock[id]?.name ?: lines.first { it.productId == id }.productName, have)
            }
            val t = now()
            val code = ReceiptNumber.sanitizeDeviceCode(device.code)
            val date = Nairobi.yymmdd(t)
            val seq = (db.receipts().last(code, date) ?: 0) + 1
            db.receipts().put(ReceiptCounterEntity(code, date, seq))
            val receipt = ReceiptNumber.format(code, t, seq)
            val meta = store.meta()
            val lock = engine.state.value.lock
            val overrideId = if (lock.underOverride) meta.override?.clientId else null
            val clientId = UUID.randomUUID().toString()
            val payload = SalePayload.build(clientId, receipt, staff.id, shiftClientId, t, lines, payment, overrideId, customerName, customerPhone)
            val total = SalePayload.totalCents(lines)
            wanted.forEach { (id, q) -> db.catalog().decrementStock(id, q) }
            shiftClientId?.let { db.shifts().addSale(it, SalePayload.cashCollectedCents(payment, total)) }
            enqueue(clientId, "sale", payload, "Sale $receipt · ${Money.formatKES(total)}")
            CommittedSale(clientId, receipt, t, total, payload)
        }
        engine.refresh()
        engine.scheduleSoon()
        return result
    }

    // ── Shifts ───────────────────────────────────────────────────────────────
    suspend fun openShift(staff: CurrentStaff, openingFloatCents: Long): LocalShiftEntity {
        val s = db.withTransaction {
            if (db.shifts().openFor(staff.id) != null) throw TillError("You already have an open shift on this phone")
            val id = "sh-" + UUID.randomUUID()
            val t = now()
            val shift = LocalShiftEntity(id, staff.id, staff.name, t, openingFloatCents)
            db.shifts().insert(shift)
            enqueue(id, "shift_open", buildJsonObject {
                put("type", "shift_open"); put("client_id", id); put("cashier_id", staff.id); put("opened_at", SalePayload.iso(t)); put("opening_float", openingFloatCents / 100.0)
            }, "Shift opened · ${staff.name} · float ${Money.formatKES(openingFloatCents)}")
            shift
        }
        engine.refresh(); engine.scheduleSoon()
        return s
    }

    /** Counted cash null = not counted (a manager's force close). Returns the variance in cents, or null. */
    suspend fun closeShift(clientId: String, closingCashCents: Long?, notes: String?, closedBy: String? = null): Long? {
        val variance = db.withTransaction {
            val s = db.shifts().get(clientId) ?: throw TillError("Shift not found")
            if (s.closedAt != null) throw TillError("This shift is already closed")
            val t = now()
            db.shifts().close(clientId, t, closingCashCents, notes, closedBy)
            enqueue("$clientId:close", "shift_close", buildJsonObject {
                put("type", "shift_close"); put("client_id", clientId); put("closed_at", SalePayload.iso(t))
                put("closing_cash", closingCashCents?.let { it / 100.0 }); put("notes", notes); closedBy?.let { put("closed_by", it) }
            }, "Shift closed · ${s.cashierName ?: "cashier"}${closingCashCents?.let { " · counted ${Money.formatKES(it)}" } ?: ""}")
            closingCashCents?.let { it - (s.openingFloatCents + s.cashSalesCents) }
        }
        engine.refresh()
        return variance
    }

    // ── Staff (offline PIN switching) ────────────────────────────────────────
    suspend fun verifyPin(memberId: String, pin: String): RosterEntity {
        val m = db.roster().get(memberId) ?: throw TillError("This person isn't on this phone's staff list. Sync, then try again.")
        if (!m.isActive) throw TillError("This staff account is deactivated")
        val hash = m.pinHash ?: throw TillError("No PIN set for this person. Set one in Settings → My profile while online.")
        val t = now()
        val state = LockoutState(m.failedAttempts, m.lockedUntil)
        Lockout.minutesLeft(state, t).takeIf { it > 0 }?.let { throw TillError("Too many failed attempts. Try again in $it min.") }
        val ok = runCatching { BCrypt.verifyer().verify(pin.toCharArray(), hash.toCharArray()).verified }.getOrDefault(false)
        val next = Lockout.afterAttempt(state, ok, t)
        db.roster().setLockout(m.id, next.failedAttempts, next.lockedUntil)
        if (!ok) throw TillError(if (next.lockedUntil != null) "Too many failed attempts (5). Try again in 15 min." else "Incorrect PIN")
        return m
    }

    fun toStaff(m: RosterEntity) = CurrentStaff(m.id, m.name, m.role, permissionsOf(m))

    fun permissionsOf(m: RosterEntity): List<String> = runCatching { store.json.parseToJsonElement(m.permissions).jsonArray.map { it.jsonPrimitive.content } }.getOrDefault(emptyList())

    suspend fun findByPhone(phone: String): RosterEntity? {
        val p = Phone.normalizeKe(phone)
        return db.roster().all().firstOrNull { it.phone != null && Phone.normalizeKe(it.phone) == p }
    }

    suspend fun switchTo(staff: CurrentStaff?) = store.setStaff(staff)

    // ── Manager unlock after a missed midnight sync ──────────────────────────
    suspend fun managerOverride(managerId: String, pin: String) {
        engine.refresh()
        val lock = engine.state.value.lock
        if (!lock.locked || lock.reason != LockReason.Deadline || !lock.overrideAvailable || lock.overrideUntil == null) {
            throw TillError("A manager unlock isn't available right now. Connect and sync instead.")
        }
        val m = db.roster().get(managerId)
        if (m == null || "sync.override" !in permissionsOf(m)) throw TillError("This person can't unlock the till after a missed sync")
        verifyPin(managerId, pin)
        db.withTransaction {
            val meta = store.meta()
            val deadline = meta.deadline ?: throw TillError("Sync once before using an override")
            val id = "ov-" + UUID.randomUUID()
            val until: Long = lock.overrideUntil!!
            enqueue(id, "override", buildJsonObject {
                put("type", "override"); put("client_id", id); put("manager_id", managerId); put("at", SalePayload.iso(now())); put("until", SalePayload.iso(until))
                put("pending_sales", engine.state.value.counts.pendingSales)
            }, "Manager unlock by ${m.name} until 12:00")
            store.updateMeta { it.copy(override = StoredOverride(id, managerId, m.name, engine.trustedNow(it), until, deadline)) }
        }
        engine.refresh()
    }

    suspend fun dismiss(seq: Long) { db.outbox().dismiss(seq); engine.refresh() }

    // ── Registration ─────────────────────────────────────────────────────────
    /** Make this phone a registered till with [token]; unsynced items are kept and upload under it. */
    suspend fun adoptDevice(api: Api, token: String, device: ApprovedDevice) {
        api.setDeviceToken(token)
        db.withTransaction {
            store.setDevice(DeviceInfo(device.id, device.name, device.code, device.branchId, device.branchName))
            store.updateMeta { it.copy(cursor = null, deadline = null, revoked = false, subscriptionInactive = false) }
        }
        engine.refresh()
    }

    @Serializable private data class RegisterResponse(val device: ApprovedDevice, val token: String)

    /** POST /api/devices/register (needs devices.manage on the signed-in session). */
    suspend fun register(api: Api, name: String, branchId: String?, appVersion: String): String? {
        val body = buildJsonObject {
            put("name", name.trim()); branchId?.let { put("branch_id", it) }; put("platform", "android"); put("app_version", appVersion)
        }
        return when (val r = api.send("POST", "/api/devices/register", body, RegisterResponse.serializer())) {
            is ApiResult.Ok -> { adoptDevice(api, r.value.token, r.value.device); null }
            is ApiResult.Http -> if (r.status == 401 || r.status == 403) "Only a manager or owner can register a phone. Sign in as a manager and try again." else r.message
            is ApiResult.Network -> r.message
        }
    }
}
