package co.ke.pharmatrack.data.manage

import co.ke.pharmatrack.data.net.Api
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.net.map
import kotlinx.serialization.json.JsonObject

data class DayPoint(val date: String, val totalCents: Long, val count: Int, val cashCents: Long, val mpesaCents: Long, val cardCents: Long, val creditCents: Long)
data class Mix(val cashCents: Long, val mpesaCents: Long, val cardCents: Long, val creditCents: Long)
data class TopProduct(val name: String, val qty: Int, val revenueCents: Long, val profitCents: Long? = null, val margin: Double? = null)
data class RecentSale(val id: String, val receipt: String?, val totalCents: Long, val method: String, val at: String)
data class Dashboard(val revenueCents: Long, val transactions: Int, val avgBasketCents: Long, val mpesaRate: Double, val mix: Mix, val week: List<DayPoint>,
                     val top: List<TopProduct>, val recent: List<RecentSale>, val outOfStock: Int, val lowStock: Int, val expiring: Int)

data class CashierTotal(val name: String, val revenueCents: Long, val count: Int)
data class SalesReport(val revenueCents: Long, val discountCents: Long, val count: Int, val costCents: Long, val profitCents: Long, val mix: Mix,
                       val days: List<DayPoint>, val cashiers: List<CashierTotal>, val top: List<TopProduct>, val transactions: List<RecentSale>)
data class Month(val month: String, val revenueCents: Long, val discountCents: Long, val profitCents: Long, val count: Int)
data class FinancialReport(val revenueCents: Long, val discountCents: Long, val count: Int, val avgCents: Long, val profitCents: Long, val months: List<Month>)
data class StockValue(val costCents: Long, val retailCents: Long, val profitCents: Long, val marginPercent: Double?, val expiredCostCents: Long, val units: Int, val products: Int,
                      val missingCost: Int, val expiredProducts: Int)

data class InventoryItem(val id: String, val name: String, val brand: String?, val strength: String?, val form: String?, val stock: Int, val reorder: Int,
                         val expiryDays: Int?, val status: String, val controlled: Boolean, val priceCents: Long?, val costCents: Long?)
data class InventoryReport(val totalSkus: Int, val outOfStock: Int, val lowStock: Int, val expiring: Int, val controlled: Int, val items: List<InventoryItem>)

data class SetupStep(val key: String, val core: Boolean, val title: String, val why: String, val done: Boolean, val detail: String?, val actionLabel: String)
data class SetupGuide(val steps: List<SetupStep>, val coreDone: Int, val coreTotal: Int, val ready: Boolean, val next: String?, val minutesLeft: Int)

/** Dashboard and reports (server-side aggregates, Nairobi days). Online only. */
class InsightsRepository(private val api: Api) {
    private suspend fun json(path: String) = api.get(path, JsonObject.serializer())
    private fun br(branchId: String?) = branchId?.let { "&branch_id=${enc(it)}" } ?: ""
    private fun JsonObject.d(k: String) = t(k)?.toDoubleOrNull()

    private fun day(it: JsonObject, total: String) = DayPoint(it.t("date") ?: "", it.c(total) ?: 0, it.n("transactions") ?: it.n("count") ?: 0,
        it.c("cash") ?: 0, it.c("mpesa") ?: 0, it.c("card") ?: 0, it.c("credit") ?: 0)
    private fun recent(it: JsonObject) = RecentSale(it.t("id")!!, it.t("receipt_number"), it.c("total_amount") ?: 0, it.t("payment_method") ?: "", it.t("created_at") ?: "")

    suspend fun dashboard(branchId: String?): ApiResult<Dashboard> = json("/api/dashboard?x=1${br(branchId)}").map { o ->
        val k = o.o("kpis")!!; val m = o.o("paymentMix"); val a = o.o("alerts")
        Dashboard(k.c("todayRevenue") ?: 0, k.n("todayTransactions") ?: 0, k.c("todayAvgBasket") ?: 0, k.d("mpesaRate") ?: 0.0,
            Mix(m?.c("cash") ?: 0, m?.c("mpesa") ?: 0, m?.c("card") ?: 0, m?.c("credit") ?: 0),
            o.list("chartData").map { day(it, "total") },
            o.list("topProducts").map { TopProduct(it.t("name") ?: "", it.n("qty") ?: 0, it.c("revenue") ?: 0) },
            o.list("recentTransactions").map(::recent), a?.n("outOfStock") ?: 0, a?.n("lowStock") ?: 0, a?.n("expiring") ?: 0)
    }

    /** [from]/[to] are Nairobi dates, yyyy-MM-dd, inclusive. */
    suspend fun sales(from: String, to: String, branchId: String?): ApiResult<SalesReport> = json("/api/reports?report=sales&from=$from&to=$to${br(branchId)}").map { o ->
        val s = o.o("summary")!!
        SalesReport(s.c("totalRevenue") ?: 0, s.c("totalDiscount") ?: 0, s.n("transactionCount") ?: 0, s.c("totalCost") ?: 0, s.c("totalProfit") ?: 0,
            Mix(s.c("totalCash") ?: 0, s.c("totalMpesa") ?: 0, s.c("totalCard") ?: 0, s.c("totalCredit") ?: 0),
            o.list("dailyChart").map { day(it, "revenue") },
            o.list("byCashier").map { CashierTotal(it.t("name") ?: "", it.c("revenue") ?: 0, it.n("count") ?: 0) },
            o.list("topProducts").map { TopProduct(it.t("name") ?: "", it.n("qty") ?: 0, it.c("revenue") ?: 0, it.c("profit"), it.d("margin")) },
            o.list("transactions").map(::recent))
    }

    suspend fun financial(from: String, to: String, branchId: String?): ApiResult<FinancialReport> = json("/api/reports?report=financial&from=$from&to=$to${br(branchId)}").map { o ->
        val s = o.o("summary")!!
        FinancialReport(s.c("totalRevenue") ?: 0, s.c("totalDiscounts") ?: 0, s.n("transactions") ?: 0, s.c("avgOrderValue") ?: 0, s.c("totalProfit") ?: 0,
            o.list("monthlyChart").map { Month(it.t("month") ?: "", it.c("revenue") ?: 0, it.c("discounts") ?: 0, it.c("profit") ?: 0, it.n("count") ?: 0) })
    }

    /** Every active product's stock, with status (out of stock / low / expiring ≤90 days / ok). */
    suspend fun inventory(branchId: String?): ApiResult<InventoryReport> = json("/api/reports?report=inventory${br(branchId)}").map { o ->
        val s = o.o("summary")
        InventoryReport(s?.n("totalSKUs") ?: 0, s?.n("outOfStock") ?: 0, s?.n("lowStock") ?: 0, s?.n("expiring") ?: 0, s?.n("controlled") ?: 0,
            o.list("items").map { InventoryItem(it.t("product_id") ?: it.t("id") ?: "", it.t("name") ?: "", it.t("brand_name"), it.t("strength"), it.t("dosage_form"),
                it.n("stock_on_hand") ?: 0, it.n("reorder_level") ?: 0, it.n("expiry_days"), it.t("status") ?: "ok", it.t("is_controlled") == "true", it.c("selling_price"), it.c("cost_price")) })
    }

    /** The setup guide (ADR-019) for owners and managers until the first sale; null when not shown to this person. */
    suspend fun setupGuide(): ApiResult<SetupGuide?> = json("/api/onboarding/progress").map { o ->
        val p = o.o("progress")
        if (o.t("audience") != "true" || o.t("hidden") == "true" || p == null) null
        else SetupGuide(p.list("steps").map { SetupStep(it.t("key") ?: "", it.t("core") == "true", it.t("title") ?: "", it.t("why") ?: "", it.t("done") == "true", it.t("detail"),
            it.o("action")?.t("label") ?: "Open") }, p.n("coreDone") ?: 0, p.n("coreTotal") ?: 0, p.t("ready") == "true", p.t("next"), p.n("minutesLeft") ?: 0)
    }

    suspend fun hideSetupGuide(): ApiResult<Unit> =
        api.send("PATCH", "/api/onboarding/progress", kotlinx.serialization.json.buildJsonObject { put("hidden", kotlinx.serialization.json.JsonPrimitive(true)) }, JsonObject.serializer()).map { }

    /** Owner only. */
    suspend fun stockValue(branchId: String?): ApiResult<StockValue> = json("/api/reports/stock-value?x=1${br(branchId)}").map { o ->
        StockValue(o.c("cost_value") ?: 0, o.c("retail_value") ?: 0, o.c("potential_profit") ?: 0, o.d("margin_percent"), o.c("expired_cost") ?: 0,
            o.n("units") ?: 0, o.n("products") ?: 0, o.n("products_missing_cost") ?: 0, o.n("products_expired") ?: 0)
    }
}
