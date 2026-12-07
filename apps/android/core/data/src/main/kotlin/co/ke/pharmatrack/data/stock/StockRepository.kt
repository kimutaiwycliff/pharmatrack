package co.ke.pharmatrack.data.stock

import co.ke.pharmatrack.data.net.Api
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.net.map
import co.ke.pharmatrack.domain.Money
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.net.URLEncoder
import java.util.UUID

// Stock screens talk to the server with the signed-in session (they're online
// only, like the website). Money arrives as a number OR a numeric string.

internal fun JsonObject.s(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
internal fun JsonObject.i(k: String): Int? = s(k)?.toDoubleOrNull()?.toInt()
internal fun JsonObject.b(k: String): Boolean = (this[k] as? JsonPrimitive)?.booleanOrNull == true
/** KES (number or "12.50") → cents; absent/null → null (absent = hidden without cost.view). */
internal fun JsonObject.cents(k: String): Long? = s(k)?.let { runCatching { Money.toCents(it) }.getOrNull() }
internal fun JsonObject.arr(k: String): List<JsonObject> = (this[k] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
internal fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
internal fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

data class StockProduct(
    val id: String, val name: String, val brandName: String?, val genericName: String?, val strength: String?, val dosageForm: String?,
    val baseUnit: String, val packLabel: String?, val unitsPerPack: Int, val sellingPriceCents: Long, val costPriceCents: Long?,
    val reorderLevel: Int?, val isControlled: Boolean, val requiresPrescription: Boolean, val gtin: String?, val barcodeRaw: String?,
    val stockOnHand: Int, val earliestExpiry: String?, val batchCount: Int, val badges: List<String>, val expiryDays: Int?,
) {
    companion object {
        fun of(o: JsonObject) = StockProduct(o.s("product_id") ?: o.s("id") ?: "", o.s("name") ?: "", o.s("brand_name"), o.s("generic_name"), o.s("strength"),
            o.s("dosage_form"), o.s("base_unit") ?: "unit", o.s("pack_label"), o.i("units_per_pack") ?: 1, o.cents("selling_price") ?: 0, o.cents("cost_price"),
            o.i("reorder_level"), o.b("is_controlled"), o.b("requires_prescription"), o.s("gtin"), o.s("barcode_raw"), o.i("stock_on_hand") ?: 0,
            o.s("earliest_expiry"), o.i("batch_count") ?: 0, (o["status_badges"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList(), o.i("expiry_days"))
    }
}

data class InventoryPage(val products: List<StockProduct>, val total: Int, val outOfStock: Int, val lowStock: Int, val expiring: Int, val controlled: Int)

data class Batch(
    val id: String, val productId: String, val branchId: String, val branchName: String?, val batchNumber: String, val expiryDate: String?,
    val received: Int, val remaining: Int, val costPerUnitCents: Long?, val receivedAt: String?, val supplierInvoiceId: String?,
)

data class Movement(
    val id: String, val createdAt: String, val kind: String, val branchName: String?, val batchNumber: String?, val before: Int, val delta: Int, val after: Int,
    val balanceAfter: Int, val sourceType: String?, val sourceRef: String?, val note: String?, val actorName: String?, val backfilled: Boolean,
)

data class StockCard(val opening: Int, val added: Int, val removed: Int, val closing: Int, val current: Int, val sold: Int, val movements: List<Movement>, val total: Int)

/** One line of a delivery received without an order. */
data class ReceiveLine(val product: StockProduct, val batchNumber: String, val expiryDate: String, val packs: Int, val packCostCents: Long?)

sealed interface ReceiveResult {
    data class Saved(val invoiceId: String, val invoiceNumber: String?, val batches: Int) : ReceiveResult
    /** The supplier already has an invoice with this number. */
    data class Duplicate(val existingDate: String?, val receivedAt: String?) : ReceiveResult
    data class Failed(val message: String) : ReceiveResult
}

class StockRepository(private val api: Api) {
    private suspend fun json(path: String) = api.get(path, JsonObject.serializer())

    suspend fun inventory(branchId: String?, q: String, status: String, page: Int, limit: Int = 20): ApiResult<InventoryPage> {
        val qs = "branch_id=${enc(branchId ?: "all")}&q=${enc(q)}&status=$status&page=$page&limit=$limit"
        return json("/api/inventory?$qs").map { o ->
            val sum = o.obj("summary")
            InventoryPage(o.arr("products").map(StockProduct::of), o.i("total") ?: 0, sum?.i("outOfStock") ?: 0, sum?.i("lowStock") ?: 0, sum?.i("expiring") ?: 0, sum?.i("controlled") ?: 0)
        }
    }

    /** FEFO: earliest expiry first (no expiry last), then the older receipt, then batch number. */
    suspend fun batches(productId: String, branchId: String?): ApiResult<List<Batch>> =
        json("/api/batches?product_id=${enc(productId)}${branchId?.let { "&branch_id=${enc(it)}" } ?: ""}").map { o ->
            o.arr("batches").map { b -> Batch(b.s("id")!!, b.s("product_id") ?: productId, b.s("branch_id") ?: "", b.s("branch_name"), b.s("batch_number") ?: "",
                b.s("expiry_date"), b.i("quantity_received") ?: 0, b.i("quantity_remaining") ?: 0, b.cents("cost_price"), b.s("received_at"), b.s("supplier_invoice_id")) }
                .sortedWith(compareBy<Batch, String?>(nullsLast()) { it.expiryDate }.thenBy { it.receivedAt }.thenBy { it.batchNumber })
        }

    suspend fun product(id: String): ApiResult<StockProduct> = json("/api/products/${enc(id)}").map { StockProduct.of(it.obj("product") ?: it) }

    /** POST /api/inventory/adjust — mode "set" (count) or "delta" (± units). */
    suspend fun adjust(batchId: String, mode: String, value: Int, reason: String, note: String?): ApiResult<JsonObject> =
        api.send("POST", "/api/inventory/adjust", buildJsonObject {
            put("batch_id", batchId); put("mode", mode); put("value", value); put("reason", reason); note?.takeIf { it.isNotBlank() }?.let { put("note", it.trim()) }
        }, JsonObject.serializer())

    /** PATCH /api/batches — batch number, expiry, cost per base unit (cost needs cost.view). */
    suspend fun editBatch(id: String, batchNumber: String?, expiry: String?, costPerUnitCents: Long?, sendCost: Boolean): ApiResult<JsonObject> =
        api.send("PATCH", "/api/batches", buildJsonObject {
            put("id", id); batchNumber?.let { put("batch_number", it) }; expiry?.let { put("expiry_date", it) }
            if (sendCost) put("cost_price", costPerUnitCents?.let { it / 100.0 })
        }, JsonObject.serializer())

    suspend fun stockCard(productId: String, branchId: String?, kinds: List<String>, offset: Int, limit: Int = 50): ApiResult<StockCard> {
        val qs = buildString {
            append("product_id=${enc(productId)}&limit=$limit&offset=$offset")
            branchId?.let { append("&branch_id=${enc(it)}") }
            kinds.forEach { append("&kind=${enc(it)}") }
        }
        return json("/api/inventory/movements?$qs").map { o ->
            val s = o.obj("summary")
            StockCard(s?.i("opening") ?: 0, s?.i("added") ?: 0, s?.i("removed") ?: 0, s?.i("closing") ?: 0, s?.i("current") ?: 0, s?.i("sold") ?: 0,
                o.arr("movements").map { m -> Movement(m.s("id") ?: "", m.s("created_at") ?: "", m.s("kind") ?: "other", m.s("branch_name"), m.s("batch_number"),
                    m.i("quantity_before") ?: 0, m.i("quantity_delta") ?: 0, m.i("quantity_after") ?: 0, m.i("balance_after") ?: 0, m.s("source_type"),
                    m.s("source_ref"), m.s("note"), m.s("actor_name"), m.b("backfilled")) }, o.i("total") ?: 0)
        }
    }

    /** GET /api/products/search?context=receive (cost included for stock.receive). */
    suspend fun searchForReceive(q: String, branchId: String): ApiResult<List<StockProduct>> =
        json("/api/products/search?q=${enc(q)}&branch_id=${enc(branchId)}&context=receive").map { it.arr("products").map(StockProduct::of) }

    data class Lookup(val product: StockProduct?, val suggestionName: String?)

    suspend fun lookup(barcode: String, branchId: String): ApiResult<Lookup> =
        json("/api/products/lookup?barcode=${enc(barcode)}&branch_id=${enc(branchId)}&context=receive").map { o ->
            if (o.b("found")) Lookup(o.obj("product")?.let(StockProduct::of), null) else Lookup(null, o.obj("suggestion")?.s("name"))
        }

    /** POST /api/supplier-invoices: the whole delivery as one invoice (ADR-025). */
    suspend fun receive(branchId: String, supplierId: String?, invoiceNumber: String?, invoiceDate: String, invoiceTotalCents: Long?, notes: String?,
                        lines: List<ReceiveLine>, confirmDuplicate: Boolean, idempotencyKey: String): ReceiveResult {
        val body = buildJsonObject {
            put("branch_id", branchId); put("supplier_id", supplierId)
            put("invoice", buildJsonObject {
                put("invoice_number", invoiceNumber?.trim()?.ifEmpty { null }); put("invoice_date", invoiceDate)
                put("invoice_total", invoiceTotalCents?.let { it / 100.0 }); put("notes", notes?.trim()?.ifEmpty { null })
                if (confirmDuplicate) put("confirm_duplicate", true)
            })
            put("lines", buildJsonArray { lines.forEach { l -> add(buildJsonObject {
                put("product_id", l.product.id); put("batch_number", l.batchNumber.trim()); put("expiry_date", l.expiryDate); put("packs", l.packs)
                put("pack_cost", l.packCostCents?.let { it / 100.0 })
            }) } })
        }
        return when (val r = api.send("POST", "/api/supplier-invoices", body, JsonObject.serializer(), mapOf("Idempotency-Key" to idempotencyKey))) {
            is ApiResult.Ok -> ReceiveResult.Saved(r.value.obj("invoice")?.s("id") ?: "", r.value.obj("invoice")?.s("invoice_number"), r.value.i("batches") ?: lines.size)
            is ApiResult.Http -> if (r.code == "duplicate_invoice") ReceiveResult.Duplicate(r.body?.obj("existing")?.s("invoice_date"), r.body?.obj("existing")?.s("received_at"))
                else ReceiveResult.Failed(r.message)
            is ApiResult.Network -> ReceiveResult.Failed("No connection — nothing was saved. The list is still here; post it again when you're back online.")
        }
    }

    data class Supplier(val id: String, val name: String, val phone: String?, val email: String?)

    suspend fun suppliers(): ApiResult<List<Supplier>> = json("/api/suppliers").map { o ->
        o.arr("suppliers").map { Supplier(it.s("id")!!, it.s("name") ?: "", it.s("phone"), it.s("email")) }
    }

    data class OpenOrder(val id: String, val poNumber: String, val status: String, val supplierId: String?, val supplierName: String?, val itemCount: Int, val sentAt: String?)

    suspend fun openOrders(branchId: String): ApiResult<List<OpenOrder>> = json("/api/purchase-orders?status=open&branch_id=${enc(branchId)}").map { o ->
        o.arr("orders").map { OpenOrder(it.s("id")!!, it.s("po_number") ?: "", it.s("status") ?: "", it.s("supplier_id"), it.s("supplier_name"), it.i("item_count") ?: 0, it.s("sent_at")) }
    }

    companion object { fun newKey() = "rcv-" + UUID.randomUUID() }

}
