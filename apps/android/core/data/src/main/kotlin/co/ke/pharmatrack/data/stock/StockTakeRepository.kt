package co.ke.pharmatrack.data.stock

import co.ke.pharmatrack.data.db.KvRow
import co.ke.pharmatrack.data.db.PtDatabase
import co.ke.pharmatrack.data.net.Api
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.net.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

data class Shelf(val id: String, val name: String, val categoryId: String?, val taxonomyKey: String?, val products: Int, val catalog: Int, val lastCounted: String?, val children: List<Shelf>)
data class TakeSession(val id: String, val kind: String, val title: String, val status: String, val updatedAt: String?, val createdBy: String?, val lines: Int)
data class TakeIndex(val shelves: List<Shelf>, val sessions: List<TakeSession>, val canAdjust: Boolean, val canSetup: Boolean)

data class TakeBatch(val id: String, val batchNumber: String, val expiry: String?, val qty: Int?)
data class TakeItem(val key: String, val productId: String?, val catalogId: String?, val name: String, val detail: String?, val group: String?, val baseUnit: String,
                    val packLabel: String?, val unitsPerPack: Int, val controlled: Boolean, val needsPrice: Boolean, val sellingPriceCents: Long?, val suggestedSellCents: Long?,
                    val barcodes: List<String>, val batches: List<TakeBatch>)

/** One counted line, as PUT /api/stock-take/{id} takes it (counts in BASE units). */
@Serializable
data class TakeLine(val id: String, val productId: String? = null, val catalogId: String? = null, val batchId: String? = null, val batchNumber: String? = null,
                    val expiryDate: String? = null, val barcode: String? = null, val counted: Int = 0, val sellingPriceCents: Long? = null, val costPerUnitCents: Long? = null,
                    val priceConfirmed: Boolean = false, val delete: Boolean = false)

data class TakeDetail(val id: String, val kind: String, val title: String, val status: String, val hidden: Boolean, val items: List<TakeItem>, val lines: List<TakeLine>, val canAdjust: Boolean, val canEditPrice: Boolean)

/**
 * Stock take (ADR-020). Counts are queued on the phone and saved in the
 * background (newest edit per line wins), so counting keeps working offline.
 */
class StockTakeRepository(private val api: Api, private val db: PtDatabase) {
    private suspend fun json(path: String) = api.get(path, JsonObject.serializer())
    private val ser = ListSerializer(TakeLine.serializer())
    private val lock = Mutex()

    private fun shelf(o: JsonObject): Shelf = Shelf(o.s("id") ?: "", o.s("name") ?: "", o.s("categoryId"), o.s("taxonomyKey"), o.i("products") ?: 0, o.i("catalog") ?: 0, o.s("lastCounted"), o.arr("children").map(::shelf))

    suspend fun index(branchId: String): ApiResult<TakeIndex> = json("/api/stock-take?branch_id=${enc(branchId)}").map { o ->
        TakeIndex(o.arr("shelves").map(::shelf), o.arr("sessions").map { TakeSession(it.s("id")!!, it.s("kind") ?: "count", it.s("title") ?: "", it.s("status") ?: "draft", it.s("updated_at"), it.s("created_by"), it.i("lines") ?: 0) },
            o.obj("can")?.b("adjust") == true, o.obj("can")?.b("setup") == true)
    }

    suspend fun start(branchId: String, kind: String, shelf: Shelf, hideExpected: Boolean): ApiResult<Pair<String, Boolean>> =
        api.send("POST", "/api/stock-take", buildJsonObject {
            put("branch_id", branchId); put("kind", kind); put("category_id", shelf.categoryId); put("taxonomy_key", shelf.taxonomyKey); put("hide_expected", hideExpected)
        }, JsonObject.serializer()).map { it.s("id")!! to it.b("resumed") }

    suspend fun detail(id: String, q: String? = null): ApiResult<TakeDetail> = json("/api/stock-take/${enc(id)}${q?.let { "?q=${enc(it)}" } ?: ""}").map { o ->
        val s = o.obj("session")!!
        TakeDetail(s.s("id")!!, s.s("kind") ?: "count", s.s("title") ?: "", s.s("status") ?: "draft", s.b("hide_expected") && s.s("status") == "draft",
            o.arr("items").map { i -> TakeItem(i.s("key")!!, i.s("productId"), i.s("catalogId"), i.s("name") ?: "", i.s("detail"), i.s("group"), i.s("baseUnit") ?: "unit", i.s("packLabel"),
                i.i("unitsPerPack") ?: 1, i.b("controlled"), i.b("needsPrice"), i.cents("sellingPrice"), i.cents("suggestedSell"),
                (i["barcodes"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList(),
                i.arr("batches").map { b -> TakeBatch(b.s("id")!!, b.s("batchNumber") ?: "", b.s("expiry"), b.i("qty")) }) },
            o.arr("lines").map { l -> TakeLine(l.s("id")!!, l.s("product_id"), l.s("catalog_id"), l.s("batch_id"), l.s("batch_number"), l.s("expiry_date"), l.s("barcode"), l.i("counted_qty") ?: 0,
                l.cents("selling_price"), l.cents("cost_price"), l.b("price_confirmed")) },
            o.obj("can")?.b("adjust") == true, o.obj("can")?.b("editPrice") == true)
    }

    private fun key(id: String) = "stocktake:queue:$id"
    suspend fun queued(sessionId: String): List<TakeLine> = db.kv().get(key(sessionId))?.let { runCatching { api.json.decodeFromString(ser, it) }.getOrNull() }.orEmpty()

    /** Queue edits on the phone; newest edit per line id wins. */
    suspend fun queue(sessionId: String, lines: List<TakeLine>) = lock.withLock {
        val merged = LinkedHashMap<String, TakeLine>(); queued(sessionId).forEach { merged[it.id] = it }; lines.forEach { merged[it.id] = it }
        db.kv().put(KvRow(key(sessionId), api.json.encodeToString(ser, merged.values.toList())))
    }

    /** Upload the queue. True when nothing is left. A finished/unknown session drops it. */
    suspend fun flush(sessionId: String): Boolean = lock.withLock {
        val pending = queued(sessionId)
        if (pending.isEmpty()) return true
        val body = buildJsonObject {
            put("lines", buildJsonArray { pending.filterNot { it.delete }.forEach { l -> add(buildJsonObject {
                put("id", l.id); put("product_id", l.productId); put("catalog_id", l.catalogId); put("batch_id", l.batchId); put("batch_number", l.batchNumber)
                put("expiry_date", l.expiryDate); put("barcode", l.barcode); put("counted_qty", l.counted)
                put("selling_price", l.sellingPriceCents?.let { it / 100.0 }); put("cost_price", l.costPerUnitCents?.let { it / 100.0 }); put("price_confirmed", l.priceConfirmed)
            }) } })
            put("delete_ids", buildJsonArray { pending.filter { it.delete }.forEach { add(JsonPrimitive(it.id)) } })
        }
        return when (val r = api.send("PUT", "/api/stock-take/${enc(sessionId)}", body, JsonObject.serializer())) {
            is ApiResult.Ok -> { db.kv().delete(key(sessionId)); true }
            is ApiResult.Http -> if (r.status == 404 || r.status == 409) { db.kv().delete(key(sessionId)); true } else false
            is ApiResult.Network -> false
        }
    }

    suspend fun preview(id: String) = api.send("POST", "/api/stock-take/${enc(id)}/post", buildJsonObject { put("action", "preview") }, JsonObject.serializer())
    suspend fun post(id: String) = api.send("POST", "/api/stock-take/${enc(id)}/post", buildJsonObject { put("action", "post") }, JsonObject.serializer())
    suspend fun setStatus(id: String, action: String) = api.send("PATCH", "/api/stock-take/${enc(id)}", buildJsonObject { put("action", action) }, JsonObject.serializer())
}
