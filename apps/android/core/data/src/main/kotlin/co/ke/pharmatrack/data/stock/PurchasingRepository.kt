package co.ke.pharmatrack.data.stock

import co.ke.pharmatrack.data.net.Api
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.net.map
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** PO quantities are PACKS and unit_cost is per PACK (lib/purchasing/lines.ts). */
data class PoItem(val id: String, val productId: String?, val name: String, val strength: String?, val packLabel: String?, val unitsPerPack: Int, val ordered: Int, val received: Int,
                  val unitCostCents: Long?, val gtin: String?, val barcodeRaw: String?, val baseUnit: String?, val stockOnHand: Int?)

data class PurchaseOrder(
    val id: String, val poNumber: String, val status: String, val branchId: String, val branchName: String?, val supplierId: String?, val supplierName: String?,
    val supplierPhone: String?, val supplierEmail: String?, val expectedDate: String?, val notes: String?, val invoiceNumber: String?, val createdAt: String?,
    val sentAt: String?, val itemCount: Int, val totalCents: Long?, val items: List<PoItem> = emptyList(),
) {
    val receivable get() = status in setOf("draft", "sent", "partially_received")
    companion object {
        fun of(o: JsonObject) = PurchaseOrder(o.s("id")!!, o.s("po_number") ?: "", o.s("status") ?: "draft", o.s("branch_id") ?: "", o.s("branch_name"), o.s("supplier_id"),
            o.s("supplier_name"), o.s("supplier_phone"), o.s("supplier_email"), o.s("expected_date"), o.s("notes"), o.s("invoice_number"), o.s("created_at"), o.s("sent_at"),
            o.i("item_count") ?: 0, o.cents("total"),
            o.arr("items").map { i -> PoItem(i.s("id")!!, i.s("product_id"), i.s("product_name") ?: "", i.s("product_strength"), i.s("pack_label"), i.i("units_per_pack") ?: 1,
                i.i("quantity_ordered") ?: 0, i.i("quantity_received") ?: 0, i.cents("unit_cost"), i.s("gtin"), i.s("barcode_raw"), i.s("base_unit"), i.i("stock_on_hand")) })
    }
}

data class Delivery(val id: String, val invoiceNumber: String?, val invoiceDate: String?, val lineCount: Int, val receivedAt: String?, val receivedBy: String?)
data class Org(val name: String, val phone: String?)
data class OrderView(val order: PurchaseOrder, val deliveries: List<Delivery>, val org: Org?)

data class Suggestion(val productId: String, val name: String, val strength: String?, val baseUnit: String, val packLabel: String?, val unitsPerPack: Int, val stockOnHand: Int,
                      val avgDaily: Double, val onOrder: Int, val suggestedPacks: Int, val reason: String, val costPerPackCents: Long?, val supplierId: String?, val supplierName: String?)

/** One line to order: packs and cost per pack. */
data class OrderLine(val productId: String, val packs: Int, val unitsPerPack: Int, val packLabel: String?, val costPerPackCents: Long?)

/** Delivery batches: quantity in PACKS, cost per pack; bonus = free packs. */
data class DeliveryBatch(val batchNumber: String, val expiry: String, val packs: Int, val costPerPackCents: Long?, val bonus: Boolean)

data class InvoiceRow(val id: String, val invoiceNumber: String?, val invoiceDate: String?, val supplierName: String?, val branchName: String?, val poNumber: String?, val lineCount: Int,
                      val invoiceTotalCents: Long?, val linesTotalCents: Long?, val differenceCents: Long?, val receivedBy: String?, val receivedAt: String?)
data class InvoiceItem(val name: String, val batchNumber: String?, val expiry: String?, val packs: Int, val packLabel: String?, val units: Int, val packCostCents: Long?, val lineTotalCents: Long?,
                       val poLine: Boolean, val sold: Int, val adjusted: Int, val remaining: Int?, val productId: String?)
data class InvoiceDetail(val row: InvoiceRow, val notes: String?, val purchaseOrderId: String?, val items: List<InvoiceItem>, val trail: List<Pair<String?, String?>>)

class PurchasingRepository(private val api: Api) {
    private suspend fun json(path: String) = api.get(path, JsonObject.serializer())

    suspend fun orders(status: String, branchId: String?): ApiResult<List<PurchaseOrder>> =
        json("/api/purchase-orders?status=$status${branchId?.let { "&branch_id=${enc(it)}" } ?: ""}").map { o -> o.arr("orders").map(PurchaseOrder::of) }

    suspend fun order(id: String): ApiResult<OrderView> = json("/api/purchase-orders/${enc(id)}").map { o ->
        OrderView(PurchaseOrder.of(o.obj("order")!!), o.arr("invoices").map { Delivery(it.s("id")!!, it.s("invoice_number"), it.s("invoice_date"), it.i("line_count") ?: 0, it.s("received_at"), it.s("received_by_name")) },
            o.obj("org")?.let { Org(it.s("name") ?: "", it.s("phone")) })
    }

    suspend fun suggestions(branchId: String, window: Int, cover: Int, cost: String): ApiResult<List<Suggestion>> =
        json("/api/purchase-orders/suggestions?branch_id=${enc(branchId)}&window=$window&cover=$cover&cost=$cost").map { o ->
            o.arr("suggestions").map { s -> Suggestion(s.s("product_id")!!, s.s("name") ?: "", s.s("strength"), s.s("base_unit") ?: "unit", s.s("pack_label"), s.i("units_per_pack") ?: 1,
                s.i("stock_on_hand") ?: 0, s.s("avg_daily")?.toDoubleOrNull() ?: 0.0, s.i("on_order") ?: 0, s.i("suggested_packs") ?: 1, s.s("reason") ?: "demand",
                s.cents("cost_per_pack"), s.s("supplier_id"), s.s("supplier_name")) }
        }

    private fun items(lines: List<OrderLine>, withCost: Boolean) = buildJsonArray { lines.forEach { l -> add(buildJsonObject {
        put("product_id", l.productId); put("quantity_ordered", l.packs); put("units_per_pack", l.unitsPerPack); put("pack_label", l.packLabel)
        if (withCost) put("unit_cost", l.costPerPackCents?.let { it / 100.0 })
    }) } }

    suspend fun create(branchId: String, supplierId: String?, expected: String?, lines: List<OrderLine>, withCost: Boolean, key: String): ApiResult<Pair<String, String>> =
        api.send("POST", "/api/purchase-orders", buildJsonObject {
            put("branch_id", branchId); put("supplier_id", supplierId); put("expected_date", expected); put("items", items(lines, withCost))
        }, JsonObject.serializer(), mapOf("Idempotency-Key" to key)).map { it.s("id")!! to (it.s("po_number") ?: "") }

    suspend fun update(id: String, body: JsonObject) = api.send("PATCH", "/api/purchase-orders/${enc(id)}", body, JsonObject.serializer())
    suspend fun send(id: String) = update(id, buildJsonObject { put("action", "send") })
    suspend fun cancel(id: String) = update(id, buildJsonObject { put("action", "cancel") })
    suspend fun setInvoiceNumber(id: String, n: String?) = update(id, buildJsonObject { put("invoice_number", n?.trim()?.ifEmpty { null }) })
    suspend fun setLines(id: String, lines: List<OrderLine>, withCost: Boolean) = update(id, buildJsonObject { put("items", items(lines, withCost)) })
    suspend fun delete(id: String) = api.send("DELETE", "/api/purchase-orders/${enc(id)}", null, JsonObject.serializer())
    suspend fun email(id: String, to: String, message: String?, showPrices: Boolean) = api.send("POST", "/api/purchase-orders/${enc(id)}/email",
        buildJsonObject { put("to", to.trim()); message?.trim()?.ifEmpty { null }?.let { put("message", it) }; put("show_prices", showPrices) }, JsonObject.serializer())

    /** POST /api/purchase-orders/{id}/receive: ordered lines, extras, close-short, invoice. */
    suspend fun receive(id: String, lines: Map<String, List<DeliveryBatch>>, extras: Map<String, List<DeliveryBatch>>, close: Boolean, invoiceNumber: String, invoiceDate: String,
                        invoiceTotalCents: Long?, sendCost: Boolean, confirmDuplicate: Boolean, key: String): ReceiveResult {
        fun batches(list: List<DeliveryBatch>) = buildJsonArray { list.forEach { b -> add(buildJsonObject {
            put("batch_number", b.batchNumber.trim()); put("expiry_date", b.expiry); put("quantity", b.packs)
            if (b.bonus) put("bonus", true) else if (sendCost) put("unit_cost", b.costPerPackCents?.let { it / 100.0 })
        }) } }
        val body = buildJsonObject {
            put("lines", buildJsonArray { lines.forEach { (itemId, bs) -> add(buildJsonObject { put("item_id", itemId); put("batches", batches(bs)) }) } })
            if (extras.isNotEmpty()) put("extras", buildJsonArray { extras.forEach { (pid, bs) -> add(buildJsonObject { put("product_id", pid); put("batches", batches(bs)) }) } })
            put("close", close)
            put("invoice", buildJsonObject { put("invoice_number", invoiceNumber.trim()); put("invoice_date", invoiceDate); put("invoice_total", invoiceTotalCents?.let { it / 100.0 }); if (confirmDuplicate) put("confirm_duplicate", true) })
        }
        return when (val r = api.send("POST", "/api/purchase-orders/${enc(id)}/receive", body, JsonObject.serializer(), mapOf("Idempotency-Key" to key))) {
            is ApiResult.Ok -> ReceiveResult.Saved(r.value.obj("invoice")?.s("id") ?: "", r.value.obj("invoice")?.s("invoice_number"), r.value.i("batches") ?: 0)
                .also { lastComplete = r.value.b("complete") }
            is ApiResult.Http -> if (r.code == "duplicate_invoice") ReceiveResult.Duplicate(r.body?.obj("existing")?.s("invoice_date"), r.body?.obj("existing")?.s("received_at")) else ReceiveResult.Failed(r.message)
            is ApiResult.Network -> ReceiveResult.Failed("No connection — nothing was saved. Try again when you're back online.")
        }
    }
    /** Whether the last delivery completed the order. */
    var lastComplete: Boolean = false
        private set

    private fun invoiceRow(o: JsonObject) = InvoiceRow(o.s("id")!!, o.s("invoice_number"), o.s("invoice_date"), o.s("supplier_name"), o.s("branch_name"), o.s("po_number"), o.i("line_count") ?: 0,
        o.cents("invoice_total"), o.cents("lines_total"), o.cents("difference"), o.s("received_by_name"), o.s("received_at"))

    suspend fun invoices(q: String, flagged: Boolean, offset: Int): ApiResult<Pair<List<InvoiceRow>, Int>> =
        json("/api/supplier-invoices?q=${enc(q)}${if (flagged) "&flagged=1" else ""}&limit=30&offset=$offset").map { o -> o.arr("invoices").map(::invoiceRow) to (o.i("total") ?: 0) }

    suspend fun invoice(id: String): ApiResult<InvoiceDetail> = json("/api/supplier-invoices/${enc(id)}").map { o ->
        val i = o.obj("invoice")!!
        InvoiceDetail(invoiceRow(i), i.s("notes"), i.s("purchase_order_id"),
            i.arr("items").map { it -> InvoiceItem(it.s("product_name") ?: "", it.s("batch_number"), it.s("expiry_date"), it.i("packs") ?: 0, it.s("pack_label"), it.i("quantity") ?: 0,
                it.cents("pack_cost"), it.cents("line_total"), it.b("po_line"), it.i("sold") ?: 0, it.i("adjusted") ?: 0, it.i("remaining"), it.s("product_id")) },
            i.arr("trail").map { it.s("action") to it.s("actor_name") })
    }

    suspend fun correctInvoice(id: String, number: String?, date: String?, totalCents: Long?, sendTotal: Boolean, confirmDuplicate: Boolean) =
        api.send("PATCH", "/api/supplier-invoices/${enc(id)}", buildJsonObject {
            number?.let { put("invoice_number", it.trim()) }; date?.let { put("invoice_date", it) }; if (sendTotal) put("invoice_total", totalCents?.let { it / 100.0 })
            if (confirmDuplicate) put("confirm_duplicate", true)
        }, JsonObject.serializer())
}
