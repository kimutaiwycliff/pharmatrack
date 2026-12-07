package co.ke.pharmatrack.data.manage

import co.ke.pharmatrack.data.net.Api
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.net.map
import co.ke.pharmatrack.domain.Money
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.net.URLEncoder

internal fun JsonObject.t(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.n(k: String): Int? = t(k)?.toDoubleOrNull()?.toInt()
// Server aggregates can arrive as JS floats (e.g. 333.3333333333 or 1e-7): fall back to rounding the double.
internal fun JsonObject.c(k: String): Long? = t(k)?.let { runCatching { Money.toCents(it) }.getOrNull() ?: it.toDoubleOrNull()?.let { d -> Math.round(d * 100) } }
internal fun JsonObject.flag(k: String): Boolean = (this[k] as? JsonPrimitive)?.booleanOrNull == true
internal fun JsonObject.list(k: String): List<JsonObject> = (this[k] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
internal fun JsonObject.o(k: String): JsonObject? = this[k] as? JsonObject
internal fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

data class Debtor(val customerId: String, val name: String, val phone: String?, val balanceCents: Long, val totalCreditCents: Long, val repaidCents: Long, val creditSales: Int, val lastCreditAt: String?, val lastPaymentAt: String?)
data class DebtorList(val debtors: List<Debtor>, val total: Int, val outstandingCents: Long)
data class StatementEntry(val id: String, val kind: String, val amountCents: Long, val balanceCents: Long, val method: String?, val reference: String?, val note: String?,
                          val saleId: String?, val receipt: String?, val branch: String?, val by: String?, val at: String)
data class Statement(val customerId: String, val name: String, val phone: String?, val balanceCents: Long, val entries: List<StatementEntry>)

/** Debtors (ADR-026): who owes what, statements, repayments and write-offs. Online only. */
class DebtorsRepository(private val api: Api) {
    private suspend fun json(path: String) = api.get(path, JsonObject.serializer())

    suspend fun list(q: String, owingOnly: Boolean, offset: Int): ApiResult<DebtorList> =
        json("/api/debtors?q=${enc(q)}&show=${if (owingOnly) "owing" else "all"}&limit=50&offset=$offset").map { o ->
            DebtorList(o.list("debtors").map { Debtor(it.t("customer_id")!!, it.t("full_name") ?: "", it.t("phone"), it.c("balance") ?: 0, it.c("total_credit") ?: 0, it.c("total_repaid") ?: 0,
                it.n("credit_sales") ?: 0, it.t("last_credit_at"), it.t("last_payment_at")) }, o.n("total") ?: 0, o.c("outstanding") ?: 0)
        }

    private fun statement(o: JsonObject) = Statement(o.o("customer")!!.t("id")!!, o.o("customer")!!.t("full_name") ?: "", o.o("customer")!!.t("phone"), o.c("balance") ?: 0,
        o.list("entries").map { StatementEntry(it.t("id")!!, it.t("kind") ?: "", it.c("amount") ?: 0, it.c("balance") ?: 0, it.t("method"), it.t("reference"), it.t("note"),
            it.t("sale_id"), it.t("receipt_number"), it.t("branch_name"), it.t("recorded_by_name"), it.t("created_at") ?: "") })

    suspend fun statement(customerId: String): ApiResult<Statement> = json("/api/debtors/${enc(customerId)}").map(::statement)

    /** Returns the new statement and whether the cash went into the server's open shift. */
    suspend fun record(customerId: String, kind: String, amountCents: Long, method: String?, reference: String?, note: String?): ApiResult<Pair<Statement, Boolean>> =
        api.send("POST", "/api/debtors/${enc(customerId)}/entries", buildJsonObject {
            put("kind", kind); put("amount", amountCents / 100.0)
            if (kind == "repayment") { put("method", method); reference?.trim()?.ifEmpty { null }?.let { put("reference", it) } }
            note?.trim()?.ifEmpty { null }?.let { put("note", it) }
        }, JsonObject.serializer()).map { statement(it.o("statement")!!) to it.flag("in_shift") }

}
