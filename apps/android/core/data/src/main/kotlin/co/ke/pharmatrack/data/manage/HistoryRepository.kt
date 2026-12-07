package co.ke.pharmatrack.data.manage

import co.ke.pharmatrack.data.net.Api
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.net.map
import co.ke.pharmatrack.data.sync.BranchInfo
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class SaleRow(val id: String, val receipt: String?, val totalCents: Long, val method: String, val cashier: String, val items: Int, val at: String, val customer: String?)
data class SalePage(val sales: List<SaleRow>, val total: Int)
/** [payload] has the shape receiptFromPayload reads (sale fields + items + sold_at). */
data class SaleDetail(val id: String, val payload: JsonObject, val branch: BranchInfo, val cashier: String, val paperWidth: String)

data class ShiftRow(val id: String, val cashier: String, val branch: String?, val openedAt: String, val closedAt: String?, val floatCents: Long, val closingCents: Long?,
                    val varianceCents: Long?, val saleCount: Int, val totalCents: Long, val cashCents: Long, val mpesaCents: Long, val cardCents: Long,
                    val creditCents: Long = 0, val splitCents: Long = 0, val repaymentsCents: Long = 0, val notes: String?, val cashierId: String?)
data class ShiftPage(val shifts: List<ShiftRow>, val total: Int)

/** Pharmacy-wide sales and shift history (server copy). Online only. */
class HistoryRepository(private val api: Api) {
    private suspend fun json(path: String) = api.get(path, JsonObject.serializer())

    /** [fromIso]/[toIso] are instants; page is 1-based. */
    suspend fun sales(q: String, fromIso: String?, toIso: String?, page: Int): ApiResult<SalePage> =
        json("/api/sales?limit=50&page=$page" + (if (q.isNotBlank()) "&q=${enc(q.trim())}" else "") + (fromIso?.let { "&from=${enc(it)}" } ?: "") + (toIso?.let { "&to=${enc(it)}" } ?: ""))
            .map { o -> SalePage(o.list("sales").map { SaleRow(it.t("id")!!, it.t("receipt_number"), it.c("total_amount") ?: 0, it.t("payment_method") ?: "", it.t("cashier_name") ?: "—",
                it.n("item_count") ?: 0, it.t("created_at") ?: "", it.t("customer_name")) }, o.n("total") ?: 0) }

    suspend fun sale(id: String): ApiResult<SaleDetail> = json("/api/sales/${enc(id)}").map { o ->
        val s = o.o("sale")!!
        val payload = buildJsonObject {
            s.forEach { (k, v) -> put(k, v) }
            put("sold_at", s.t("created_at") ?: "")
            put("items", kotlinx.serialization.json.JsonArray(o.list("items")))
        }
        SaleDetail(s.t("id")!!, payload, BranchInfo(s.t("branch_id") ?: "", s.t("branch_name") ?: s.t("org_name"), s.t("branch_address"), s.t("branch_phone")),
            s.t("cashier_name") ?: "—", o.t("paperWidth") ?: "80mm")
    }

    private fun shift(it: JsonObject) = ShiftRow(it.t("id")!!, it.o("profiles")?.t("full_name") ?: "—", it.t("branch_name"), it.t("clocked_in_at") ?: "", it.t("clocked_out_at"),
        it.c("opening_float") ?: 0, it.c("closing_cash"), it.c("variance"), it.n("sale_count") ?: 0, it.c("total_sales") ?: 0, it.c("cash_sales") ?: 0, it.c("mpesa_sales") ?: 0,
        it.c("card_sales") ?: 0, it.c("credit_sales") ?: 0, it.c("split_sales") ?: 0, it.c("cash_repayments") ?: 0, it.t("notes"), it.t("staff_id"))

    suspend fun shifts(fromIso: String?, toIso: String?, page: Int): ApiResult<ShiftPage> =
        json("/api/shifts?limit=50&page=$page" + (fromIso?.let { "&from=${enc(it)}" } ?: "") + (toIso?.let { "&to=${enc(it)}" } ?: ""))
            .map { o -> ShiftPage(o.list("shifts").map(::shift), o.n("total") ?: 0) }

    suspend fun shiftDetail(id: String): ApiResult<ShiftRow> = json("/api/shifts/${enc(id)}").map { shift(it.o("shift")!!) }

    /** Close someone else's open shift (shifts.close_others). Closing cash is optional: without it no variance is recorded. */
    suspend fun forceClose(id: String, closingCents: Long?, note: String?): ApiResult<Unit> =
        api.send("PATCH", "/api/shifts", buildJsonObject {
            put("shift_id", id); closingCents?.let { put("closing_cash", it / 100.0) }
            note?.trim()?.ifEmpty { null }?.let { put("notes", it) }
        }, JsonObject.serializer()).map { }
}

