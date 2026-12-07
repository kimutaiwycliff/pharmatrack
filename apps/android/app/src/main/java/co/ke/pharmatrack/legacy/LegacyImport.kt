package co.ke.pharmatrack.legacy

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.room.withTransaction
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.db.KvRow
import co.ke.pharmatrack.data.db.PtDatabase
import co.ke.pharmatrack.data.db.LocalShiftEntity
import co.ke.pharmatrack.data.db.OutboxEntity
import co.ke.pharmatrack.data.db.PackSizeEntity
import co.ke.pharmatrack.data.db.ProductEntity
import co.ke.pharmatrack.data.db.ReceiptCounterEntity
import co.ke.pharmatrack.data.db.RosterEntity
import co.ke.pharmatrack.data.sync.CurrentStaff
import co.ke.pharmatrack.data.sync.DeviceInfo
import co.ke.pharmatrack.data.sync.StoredAnchors
import co.ke.pharmatrack.data.sync.StoredOverride
import co.ke.pharmatrack.data.sync.SyncStore
import co.ke.pharmatrack.domain.Money
import co.ke.pharmatrack.hardware.PrinterKind
import co.ke.pharmatrack.hardware.PrinterTarget
import co.ke.pharmatrack.print.PrinterSettings
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * First launch after updating from the Expo app (1.x): copy what isn't on the
 * server yet — and what lets the till work offline straight away — from the
 * old SQLite database into the new one (ADR-022 "Cut-over"). Reads a copy,
 * never the original; runs once. Secrets (sign-in, device key) need no import:
 * they are already stored in the same format.
 *
 * Carried over: device + sync state (cursor, deadline, clock anchors,
 * override), who is selling, the outbox (pending and rejected rows, in order),
 * local shifts, receipt counters (a reused receipt number would be lost as a
 * "duplicate"), the roster with lockouts, the catalogue with local stock,
 * payment methods and printer settings.
 */
object LegacyImport {
    private fun JsonElement?.s(): String? = if (this == null || this is JsonNull) null else (this as? JsonPrimitive)?.contentOrNull
    private fun JsonElement?.l(): Long? = if (this == null || this is JsonNull) null else (this as? JsonPrimitive)?.longOrNull
    private fun JsonElement?.b(): Boolean? = if (this == null || this is JsonNull) null else (this as? JsonPrimitive)?.booleanOrNull
    private fun Cursor.str(c: String) = getColumnIndex(c).takeIf { it >= 0 && !isNull(it) }?.let { getString(it) }
    private fun Cursor.lng(c: String) = getColumnIndex(c).takeIf { it >= 0 && !isNull(it) }?.let { getLong(it) }
    private fun Cursor.dbl(c: String) = getColumnIndex(c).takeIf { it >= 0 && !isNull(it) }?.let { getDouble(it) }

    /** How the import went. Anything but [Failed] lets the app carry on. */
    sealed interface Outcome {
        /** No 1.x data on this phone, or it was imported on an earlier launch. */
        data object Nothing : Outcome
        data class Imported(val outbox: Int, val olderSales: Int, val shifts: Int, val products: Int) : Outcome
        /** The old database is there but couldn't be read: keep it and block, never start fresh over it. */
        data class Failed(val reason: String) : Outcome
    }

    private const val KEEP_OLD_DB_MS = 30L * 86_400_000

    suspend fun runOnce(context: Context, graph: AppGraph): Outcome =
        runOnce(context, graph.db, graph.store, graph.printer::save).also { if (it is Outcome.Imported) graph.engine.refresh() }

    /**
     * Runs before anything else may use the till (RootViewModel waits for it):
     * a phone must never register again, or sell, on top of 1.x sales that
     * haven't reached the server. One Room transaction, so a failure leaves
     * nothing half-imported and the next launch tries again.
     */
    suspend fun runOnce(context: Context, db: PtDatabase, store: SyncStore, savePrinter: suspend (PrinterSettings) -> Unit): Outcome {
        val meta = store.meta()
        if (meta.legacyImported) {
            // The old database is kept a while in case support needs it, then removed.
            val at = meta.legacyImportedAt
            if (at != null && System.currentTimeMillis() - at > KEEP_OLD_DB_MS) LegacyDatabase.delete(context)
            return Outcome.Nothing
        }
        if (!LegacyDatabase.exists(context)) {
            store.updateMeta { it.copy(legacyImported = true) }
            return Outcome.Nothing
        }
        val old = try { LegacyDatabase.snapshot(context) } catch (e: Exception) { return Outcome.Failed(e.message ?: e.javaClass.simpleName) }
            ?: return Outcome.Failed("The old database couldn't be opened")
        var outboxRows = 0; var olderSales = 0; var shiftRows = 0; var productRows = 0
        try { old.use { o ->
            val kv = HashMap<String, JsonObject>()
            val kvRaw = HashMap<String, String>()
            safe { o.rawQuery("SELECT key, value FROM kv_store", null).use { c -> while (c.moveToNext()) {
                kvRaw[c.getString(0)] = c.getString(1)
                runCatching { kv[c.getString(0)] = store.json.parseToJsonElement(c.getString(1)).jsonObject }
            } } }
            db.withTransaction {
                kv["sync_device"]?.let { d ->
                    store.setDevice(DeviceInfo(d["id"].s() ?: return@let, d["name"].s() ?: "", d["code"].s() ?: "D00", d["branchId"].s() ?: "", d["branchName"].s(), d["organizationName"].s()))
                }
                kv["sync_meta"]?.let { m ->
                    val clock = m["clock"] as? JsonObject
                    val ov = m["override"] as? JsonObject
                    store.updateMeta { cur -> cur.copy(
                        cursor = m["cursor"].s(), deadline = m["deadline"].l(), lastSyncAt = m["lastSyncAt"].l(),
                        clock = StoredAnchors(clock?.get("lastServerTime").l(), clock?.get("lastDeviceTimeAtSync").l(), clock?.get("lastSeenDeviceTime").l(), clock?.get("tampered").b() == true),
                        override = ov?.let { StoredOverride(it["client_id"].s() ?: "", it["manager_id"].s() ?: "", it["manager_name"].s() ?: "", it["at"].l() ?: 0, it["until"].l() ?: 0, it["deadline"].l() ?: 0) },
                        revoked = m["revoked"].b() == true, subscriptionInactive = m["subscriptionInactive"].b() == true,
                    ) }
                }
                kv["current_staff"]?.let { s ->
                    store.setStaff(CurrentStaff(s["id"].s() ?: return@let, s["name"].s() ?: "", s["role"].s() ?: "cashier", (s["permissions"] as? kotlinx.serialization.json.JsonArray)?.map { it.jsonPrimitive.content } ?: emptyList()))
                }
                kv["payment_methods"]?.let { db.kv().put(KvRow("payment_methods", it.toString())) }
                kv["printer_settings"]?.let { p ->
                    val t = p["target"] as? JsonObject
                    val target = t?.let { PrinterTarget(when (it["kind"].s()) { "network" -> PrinterKind.Network; "usb" -> PrinterKind.Usb; else -> PrinterKind.Bluetooth },
                        it["address"].s() ?: "", (it["port"] as? JsonPrimitive)?.intOrNull ?: 0, it["label"].s() ?: "Printer") }
                    savePrinter(PrinterSettings(target, p["paper"].s(), p["autoPrint"].b() == true, p["openDrawer"].b() == true, (p["copies"] as? JsonPrimitive)?.intOrNull ?: 1))
                }

                // The outbox, in order: anything not on the server yet, plus refusals still to look at.
                safe { o.rawQuery("SELECT * FROM outbox WHERE status IN ('pending','rejected') ORDER BY seq", null).use { c ->
                    while (c.moveToNext()) { outboxRows++; db.outbox().insert(OutboxEntity(
                        clientId = c.str("client_id") ?: continue, type = c.str("type") ?: continue, payload = c.str("payload") ?: "{}",
                        summary = c.str("summary") ?: "", status = c.str("status") ?: "pending", errorCode = c.str("error_code"), errorMessage = c.str("error_message"),
                        attempts = (c.lng("attempts") ?: 0).toInt(), createdAt = c.lng("created_at") ?: System.currentTimeMillis())) }
                } }
                // Sales from before offline sync (pre-R1 `queued_sales`) that 1.x never moved on: they
                // can't be pushed through the sync API, so they go to "Needs attention" exactly as 1.x does it.
                if (kvRaw["legacy_queue_migrated"] != "true") safe { o.rawQuery("SELECT offline_reference, payload, error_message, created_at FROM queued_sales WHERE status = 'pending' ORDER BY created_at", null).use { c ->
                    while (c.moveToNext()) {
                        val clientId = "legacy-" + (c.str("offline_reference") ?: continue)
                        if (db.outbox().byClientId(clientId) != null) continue
                        val payload = c.str("payload") ?: "{}"
                        val err = c.str("error_message")
                        db.outbox().insert(OutboxEntity(clientId = clientId, type = "legacy_sale", payload = payload, summary = legacySummary(payload, store), status = "rejected",
                            errorCode = "legacy_unsynced", errorMessage = if (err != null) "The server refused this sale: $err. Record it manually on the web."
                            else "Recorded by an older version of the app and couldn't be uploaded automatically. Record it manually on the web.",
                            createdAt = c.lng("created_at") ?: System.currentTimeMillis()))
                        olderSales++
                    }
                } }
                safe { o.rawQuery("SELECT * FROM local_shifts", null).use { c ->
                    while (c.moveToNext()) { shiftRows++; db.shifts().insert(LocalShiftEntity(c.str("client_id") ?: continue, c.str("cashier_id") ?: continue, c.str("cashier_name"),
                        c.lng("opened_at") ?: 0, c.lng("opening_float_cents") ?: 0, c.lng("cash_sales_cents") ?: 0, (c.lng("sales_count") ?: 0).toInt(),
                        c.lng("closed_at"), c.lng("closing_cash_cents"), c.str("notes"), c.str("closed_by"))) }
                } }
                safe { o.rawQuery("SELECT branch_id, date_key, last_seq FROM receipt_counters", null).use { c ->
                    while (c.moveToNext()) {
                        val code = c.getString(0)?.removePrefix("device:") ?: continue
                        db.receipts().put(ReceiptCounterEntity(code.uppercase(), c.getString(1), c.getInt(2)))
                    }
                } }
                safe { o.rawQuery("SELECT * FROM roster", null).use { c ->
                    val rows = buildList { while (c.moveToNext()) add(RosterEntity(c.str("id") ?: continue, c.str("name") ?: "", c.str("role") ?: "cashier", c.str("phone"),
                        c.str("branch_id"), (c.lng("is_active") ?: 1) == 1L, c.str("pin_hash"), c.str("permissions") ?: "[]",
                        (c.lng("failed_attempts") ?: 0).toInt(), c.lng("locked_until"), c.lng("updated_at") ?: 0)) }
                    db.roster().upsert(rows)
                } }
                // The catalogue with this phone's stock, so selling works before the first sync.
                safe { o.rawQuery("SELECT * FROM products", null).use { c ->
                    val rows = buildList { while (c.moveToNext()) add(ProductEntity(
                        id = c.str("product_id") ?: continue, name = c.str("name") ?: "", brandName = c.str("brand_name"), genericName = c.str("generic_name"),
                        strength = c.str("strength"), dosageForm = c.str("dosage_form"), baseUnit = c.str("base_unit") ?: "unit", packLabel = c.str("pack_label"),
                        unitsPerPack = (c.lng("units_per_pack") ?: 1).toInt(), priceCents = c.dbl("selling_price")?.let { Money.toCents(it.toBigDecimal().toPlainString()) } ?: 0,
                        maxDiscountPercent = c.dbl("max_discount_percent"), gtin = c.str("gtin"), barcodeRaw = c.str("barcode_raw"), categoryId = c.str("category_id"),
                        imageUrl = c.str("image_url"), isControlled = (c.lng("is_controlled") ?: 0) == 1L, requiresPrescription = (c.lng("requires_prescription") ?: 0) == 1L,
                        isActive = (c.lng("is_active") ?: 1) == 1L, stockOnHand = (c.lng("stock_on_hand") ?: 0).toInt(), earliestExpiry = c.str("earliest_expiry"))) }
                    productRows = rows.size
                    rows.chunked(500).forEach { db.catalog().upsertProducts(it) }
                } }
                safe { o.rawQuery("SELECT * FROM product_pack_sizes", null).use { c ->
                    val rows = buildList { while (c.moveToNext()) add(PackSizeEntity(c.str("id") ?: continue, c.str("product_id") ?: continue, c.str("label") ?: "",
                        (c.lng("unit_count") ?: 1).toInt(), c.lng("selling_price_cents") ?: 0, c.str("barcode"), (c.lng("is_active") ?: 1) == 1L)) }
                    db.catalog().upsertPacks(rows)
                } }
                store.updateMeta { it.copy(legacyImported = true, legacyImportedAt = System.currentTimeMillis()) }
            }
        } } catch (e: Exception) {
            return Outcome.Failed(e.message ?: e.javaClass.simpleName)
        }
        return Outcome.Imported(outboxRows, olderSales, shiftRows, productRows)
    }

    /** "Older sale · 2× Panadol, 1× Amoxil", as 1.x labels these. */
    private fun legacySummary(payload: String, store: SyncStore): String = runCatching {
        val items = store.json.parseToJsonElement(payload).jsonObject["items"]?.jsonArray.orEmpty().joinToString(", ") { e ->
            val o = e.jsonObject; "${o["quantity"].s() ?: "?"}× ${o["product_name"].s() ?: "item"}" }
        if (items.isEmpty()) null else "Older sale · $items".take(160)
    }.getOrNull() ?: "Sale from the previous app version"

    /** A table missing on an older 1.x schema is skipped, not fatal. */
    private inline fun safe(block: () -> Unit) { try { block() } catch (_: android.database.sqlite.SQLiteException) { } }

}
