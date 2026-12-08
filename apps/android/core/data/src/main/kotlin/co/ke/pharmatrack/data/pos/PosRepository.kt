package co.ke.pharmatrack.data.pos

import androidx.sqlite.db.SimpleSQLiteQuery
import co.ke.pharmatrack.data.db.KvRow
import co.ke.pharmatrack.data.db.PackSizeEntity
import co.ke.pharmatrack.data.db.ProductRow
import co.ke.pharmatrack.data.db.PtDatabase
import co.ke.pharmatrack.data.net.Api
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.domain.Barcode
import co.ke.pharmatrack.domain.pos.ProductForSale
import co.ke.pharmatrack.domain.pos.SellUnit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URLEncoder

fun ProductRow.forSale() = ProductForSale(id, name, strength, baseUnit, priceCents, isControlled, requiresPrescription, maxDiscountPercent)
fun PackSizeEntity.asSellUnit() = SellUnit(id, label, unitCount, priceCents)

/** Owner's accepted payment methods (Settings → Payments) and whether M-Pesa prompts (STK) work. */
@Serializable
data class PaymentMethods(val cash: Boolean = true, val mpesa: Boolean = true, val card: Boolean = false, val split: Boolean = true, val credit: Boolean = false) {
    /** packages/core normalizePaymentMethods: split needs cash and M-Pesa; something must take money. */
    fun normalized(): PaymentMethods {
        var m = copy(split = split && cash && mpesa)
        if (!m.cash && !m.mpesa && !m.card) m = m.copy(cash = true)
        return m
    }
}

@Serializable
data class MpesaAvailability(val available: Boolean = false, val planAllowed: Boolean = false, val configured: Boolean = false, val methods: PaymentMethods? = null)

@Serializable
data class StkStarted(val checkoutRequestId: String, val message: String? = null)

@Serializable
data class StkStatus(val status: String, val message: String? = null, val receipt: String? = null, val amount: Double? = null, val used: Boolean = false)

@Serializable
data class DebtorLookup(val customer: Customer? = null, val balance: Double = 0.0) {
    @Serializable data class Customer(val id: String, val full_name: String)
}

/** A barcode resolved on this phone: the product, and the pack it names (if a pack barcode). */
data class ScanTarget(val product: ProductRow, val unit: SellUnit?)

/** POS reads (all local) and the few online calls the till makes with the signed-in session. */
class PosRepository(private val db: PtDatabase, private val api: Api) {

    /**
     * Every word must match name, brand, generic name or strength ("amox 500"),
     * or the whole query is a barcode of the product or one of its packs.
     * Active products only; 60 results by name (apps/mobile data.ts).
     */
    suspend fun search(query: String, limit: Int = 60): List<ProductRow> {
        val q = query.trim()
        val cols = "id, name, brand_name, generic_name, strength, dosage_form, base_unit, price_cents, max_discount_percent, is_controlled, requires_prescription, stock_on_hand, earliest_expiry, gtin, barcode_raw"
        if (q.isEmpty()) return db.catalog().searchRaw(SimpleSQLiteQuery("SELECT $cols FROM products WHERE is_active = 1 ORDER BY name COLLATE NOCASE LIMIT ?", arrayOf(limit)))
        val terms = q.split(Regex("\\s+")).take(5)
        val like = terms.joinToString(" AND ") { "(name LIKE ? ESCAPE '\\' OR brand_name LIKE ? ESCAPE '\\' OR generic_name LIKE ? ESCAPE '\\' OR strength LIKE ? ESCAPE '\\')" }
        val args = mutableListOf<Any>()
        terms.forEach { t -> val p = "%" + t.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"; repeat(4) { args += p } }
        args += q; args += q; args += q; args += limit
        val sql = "SELECT $cols FROM products WHERE is_active = 1 AND (($like) OR gtin = ? OR barcode_raw = ? OR id IN (SELECT product_id FROM pack_sizes WHERE is_active = 1 AND barcode = ?)) ORDER BY name COLLATE NOCASE LIMIT ?"
        return db.catalog().searchRaw(SimpleSQLiteQuery(sql, args.toTypedArray()))
    }

    suspend fun product(id: String): ProductRow? = db.catalog().searchRaw(SimpleSQLiteQuery(
        "SELECT id, name, brand_name, generic_name, strength, dosage_form, base_unit, price_cents, max_discount_percent, is_controlled, requires_prescription, stock_on_hand, earliest_expiry, gtin, barcode_raw FROM products WHERE id = ?", arrayOf(id))).firstOrNull()

    suspend fun packsFor(productId: String): List<SellUnit> = db.catalog().packsFor(productId).filter { it.unitCount > 1 }.map { it.asSellUnit() }

    /** GS1-aware: a pack barcode first (sell that pack), else the product's GTIN/barcode. Batch/expiry are ignored (FEFO is server-side). */
    suspend fun findByScan(raw: String): ScanTarget? {
        val e = Barcode.parse(raw.trim())
        val codes = listOfNotNull(e.gtin, e.raw, e.gtin?.let(Barcode::normalizeGTIN)).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (codes.isEmpty()) return null
        db.catalog().packByBarcode(codes)?.takeIf { it.unitCount >= 1 }?.let { pack ->
            val p = product(pack.productId)?.takeIf { true } ?: return@let
            return ScanTarget(p, if (pack.unitCount > 1) pack.asSellUnit() else null)
        }
        return db.catalog().byBarcode(codes)?.let { ScanTarget(it, null) }
    }

    /** Top sellers on this phone (last 300 sales), topped up with catalogue products. */
    suspend fun quickAdd(limit: Int = 8): List<ProductRow> {
        data class Score(var sales: Int = 0, var qty: Int = 0, val order: Int)
        val scores = LinkedHashMap<String, Score>()
        db.catalog().recentSalePayloads(300).forEach { p ->
            val items = runCatching { api.json.parseToJsonElement(p).jsonObject["items"]!!.jsonArray }.getOrNull() ?: return@forEach
            val seen = HashSet<String>()
            items.forEach { it ->
                val o = it.jsonObject
                val id = o["product_id"]?.jsonPrimitive?.content ?: return@forEach
                val s = scores.getOrPut(id) { Score(order = scores.size) }
                s.qty += o["quantity"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
                if (seen.add(id)) s.sales++
            }
        }
        val ranked = scores.entries.sortedWith(compareByDescending<Map.Entry<String, Score>> { it.value.sales }.thenByDescending { it.value.qty }.thenBy { it.value.order }).map { it.key }
        // Pinned first (the owner's choice), then the branch's best sellers across every
        // till (server, cached for offline), then this phone's own, then the catalogue.
        val out = mutableListOf<ProductRow>()
        fun take(rows: List<ProductRow>, inStockOnly: Boolean) = rows.filter { p -> out.size < limit && out.none { it.id == p.id } && p.priceCents > 0 && (!inStockOnly || p.stockOnHand > 0) }
            .forEach { if (out.size < limit) out += it }
        take(pins().mapNotNull { product(it) }, inStockOnly = false)
        take(idList(TOP_KEY).mapNotNull { product(it) }, inStockOnly = true)
        take(ranked.mapNotNull { product(it) }, inStockOnly = true)
        if (out.size < limit) take(search("", limit * 3), inStockOnly = false)
        return out
    }

    /** Products the owner pinned to Quick add on this phone (long-press a product). */
    suspend fun pins(): List<String> = idList(PINS_KEY)
    suspend fun isPinned(id: String) = id in pins()

    /** Pin or unpin [id]; true when it is now pinned. At most [MAX_PINS]. */
    suspend fun togglePin(id: String): Boolean {
        val now = pins()
        val next = if (id in now) now - id else (listOf(id) + now).take(MAX_PINS)
        saveIds(PINS_KEY, next)
        return id in next
    }

    /** Products sold most at this branch over the last 90 days, from every till (GET /api/products/top). */
    suspend fun refreshTopSellers(branchId: String) {
        val r = api.get("/api/products/top?branch_id=" + URLEncoder.encode(branchId, "UTF-8"), kotlinx.serialization.json.JsonObject.serializer())
        val ids = (r as? ApiResult.Ok)?.value?.get("products")?.jsonArray?.mapNotNull { it.jsonObject["product_id"]?.jsonPrimitive?.content } ?: return
        saveIds(TOP_KEY, ids)
    }

    /** The till's "Recent" chips, kept across restarts. */
    suspend fun recent(): List<ProductRow> = idList(RECENT_KEY).mapNotNull { product(it) }
    suspend fun saveRecent(ids: List<String>) = saveIds(RECENT_KEY, ids)

    private suspend fun idList(key: String): List<String> = db.kv().get(key)?.let { runCatching { api.json.parseToJsonElement(it).jsonArray.map { e -> e.jsonPrimitive.content } }.getOrNull() }.orEmpty()
    private suspend fun saveIds(key: String, ids: List<String>) = db.kv().put(KvRow(key, kotlinx.serialization.json.JsonArray(ids.map { kotlinx.serialization.json.JsonPrimitive(it) }).toString()))

    // ── Online, with the signed-in session ───────────────────────────────────
    suspend fun cachedMethods(): PaymentMethods = db.kv().get(METHODS_KEY)?.let { runCatching { api.json.decodeFromString(PaymentMethods.serializer(), it) }.getOrNull() } ?: PaymentMethods()

    /** GET /api/mpesa/available; the owner's methods are kept for offline use. */
    suspend fun mpesaAvailability(): ApiResult<MpesaAvailability> {
        val r = api.get("/api/mpesa/available", MpesaAvailability.serializer())
        (r as? ApiResult.Ok)?.value?.methods?.let { db.kv().put(KvRow(METHODS_KEY, api.json.encodeToString(PaymentMethods.serializer(), it))) }
        return r
    }

    suspend fun sendStk(phone: String, amountCents: Long): ApiResult<StkStarted> = api.send("POST", "/api/mpesa",
        buildJsonObject { put("phone", phone); put("amount", amountCents / 100.0); put("accountReference", "PHARMATRACK") }, StkStarted.serializer())

    suspend fun stkStatus(checkoutRequestId: String): ApiResult<StkStatus> =
        api.get("/api/mpesa/status?id=" + URLEncoder.encode(checkoutRequestId, "UTF-8"), StkStatus.serializer())

    suspend fun lookupDebtor(e164: String): ApiResult<DebtorLookup> =
        api.get("/api/debtors/lookup?phone=" + URLEncoder.encode(e164, "UTF-8"), DebtorLookup.serializer())


    companion object {
        const val METHODS_KEY = "payment_methods"
        const val PINS_KEY = "pos_pins_v1"
        const val TOP_KEY = "pos_top_sellers_v1"
        const val RECENT_KEY = "pos_recent_v1"
        const val MAX_PINS = 12
    }
}
