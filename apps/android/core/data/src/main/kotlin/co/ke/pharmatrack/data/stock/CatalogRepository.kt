package co.ke.pharmatrack.data.stock

import co.ke.pharmatrack.data.net.Api
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.net.map
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** A product as the back office edits it (prices per BASE unit, cents). */
data class ProductDetail(
    val id: String?, val name: String, val brandName: String?, val genericName: String?, val manufacturer: String?, val gtin: String?, val barcodeRaw: String?,
    val strength: String?, val dosageForm: String?, val categoryId: String?, val supplierId: String?, val baseUnit: String, val packLabel: String?, val unitsPerPack: Int,
    val costCents: Long?, val costVisible: Boolean, val priceCents: Long, val reorderLevel: Int, val maxDiscount: Double?, val isControlled: Boolean,
    val requiresPrescription: Boolean, val imageUrl: String?, val isActive: Boolean, val packs: List<PackSize> = emptyList(),
) {
    companion object {
        fun of(o: JsonObject, packs: List<PackSize> = emptyList()) = ProductDetail(o.s("id"), o.s("name") ?: "", o.s("brand_name"), o.s("generic_name"), o.s("manufacturer"),
            o.s("gtin"), o.s("barcode_raw"), o.s("strength"), o.s("dosage_form"), o.s("category_id"), o.s("supplier_id"), o.s("base_unit") ?: "unit", o.s("pack_label"),
            o.i("units_per_pack") ?: 1, o.cents("cost_price"), o.containsKey("cost_price"), o.cents("selling_price") ?: 0, o.i("reorder_level") ?: 10,
            o.s("max_discount_percent")?.toDoubleOrNull(), o.b("is_controlled"), o.b("requires_prescription"), o.s("image_url"), o.b("is_active") || !o.containsKey("is_active"), packs)
    }
}

data class PackSize(val id: String, val label: String, val units: Int, val priceCents: Long, val barcode: String?, val isActive: Boolean)
data class Category(val id: String, val name: String, val parentId: String?)
data class CatalogItem(val id: String, val name: String, val brandName: String?, val genericName: String?, val manufacturer: String?, val gtin: String?, val strength: String?,
                       val dosageForm: String?, val baseUnit: String?, val packLabel: String?, val unitsPerPack: Int?, val referencePriceCents: Long?, val isControlled: Boolean,
                       val requiresPrescription: Boolean, val source: String?)
data class DeleteImpact(val batches: Int, val unitsOnHand: Int, val saleLines: Int, val adjustments: Int, val prescriptionLines: Int, val clean: Boolean, val canDeletePermanently: Boolean)
data class Department(val category: String, val total: Int, val seeded: Int)
data class SeedStatus(val departments: List<Department>, val catalogTotal: Int, val seeded: Int)

class CatalogRepository(private val api: Api) {
    private suspend fun json(path: String) = api.get(path, JsonObject.serializer())
    private suspend fun send(m: String, path: String, body: JsonElement?) = api.send(m, path, body, JsonObject.serializer())

    data class ProductPage(val items: List<ProductDetail>, val total: Int)

    suspend fun products(q: String, page: Int, needsPrice: Boolean, categoryId: String?): ApiResult<ProductPage> =
        json("/api/products?q=${enc(q)}&page=$page&limit=30${if (needsPrice) "&needs_price=1" else ""}${categoryId?.let { "&category_id=${enc(it)}" } ?: ""}")
            .map { o -> ProductPage(o.arr("products").map { ProductDetail.of(it) }, o.i("total") ?: 0) }

    suspend fun product(id: String): ApiResult<ProductDetail> = json("/api/products/${enc(id)}").map { o ->
        ProductDetail.of(o.obj("product")!!, o.arr("packSizes").map(::pack))
    }

    private fun pack(o: JsonObject) = PackSize(o.s("id")!!, o.s("pack_label") ?: "", o.i("units_per_pack") ?: 1, o.cents("selling_price") ?: 0, o.s("barcode"), o.b("is_active"))

    data class Units(val baseUnits: List<String>, val dosageForms: List<String>)
    suspend fun units(): ApiResult<Units> = json("/api/products/units").map { o ->
        fun l(k: String) = (o[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
        Units(l("base_units"), l("dosage_forms"))
    }

    /** Create or update. Create omits blank optional strings; update sends nulls to clear. */
    suspend fun save(p: ProductDetail, categoryKey: String?, sendCost: Boolean): ApiResult<ProductDetail> {
        val create = p.id == null
        val body = buildJsonObject {
            fun str(k: String, v: String?) { val t = v?.trim()?.ifEmpty { null }; if (t != null) put(k, t) else if (!create) put(k, null as String?) }
            put("name", p.name.trim()); str("brand_name", p.brandName); if (create) str("generic_name", p.genericName); str("manufacturer", p.manufacturer)
            str("gtin", p.gtin); str("barcode_raw", p.barcodeRaw); str("strength", p.strength); str("dosage_form", p.dosageForm)
            if (categoryKey != null) put("category_key", categoryKey) else if (p.categoryId != null) put("category_id", p.categoryId) else if (!create) put("category_id", null as String?)
            put("supplier_id", p.supplierId); put("base_unit", p.baseUnit.trim()); str("pack_label", p.packLabel); put("units_per_pack", p.unitsPerPack)
            if (sendCost) { if (p.costCents != null) put("cost_price", p.costCents / 100.0) else if (!create) put("cost_price", null as Double?) }
            put("selling_price", p.priceCents / 100.0); put("reorder_level", p.reorderLevel); put("max_discount_percent", p.maxDiscount)
            put("is_controlled", p.isControlled); put("requires_prescription", p.requiresPrescription); if (p.imageUrl != null || !create) put("image_url", p.imageUrl)
            if (!create) put("is_active", p.isActive)
        }
        return (if (create) send("POST", "/api/products", body) else send("PATCH", "/api/products/${enc(p.id!!)}", body)).map { ProductDetail.of(it.obj("product")!!) }
    }

    suspend fun setActive(id: String, active: Boolean) = send("PATCH", "/api/products/${enc(id)}", buildJsonObject { put("is_active", active) })

    suspend fun deleteImpact(id: String): ApiResult<DeleteImpact> = json("/api/products/${enc(id)}/delete-impact").map { o ->
        val i = o.obj("impact")
        DeleteImpact(i?.i("batches") ?: 0, i?.i("unitsOnHand") ?: 0, i?.i("saleLines") ?: 0, i?.i("adjustments") ?: 0, i?.i("prescriptionLines") ?: 0, i?.b("clean") == true, o.b("canDeletePermanently"))
    }

    suspend fun delete(id: String, permanentName: String?) =
        if (permanentName == null) send("DELETE", "/api/products/${enc(id)}", null)
        else send("DELETE", "/api/products/${enc(id)}?permanent=1", buildJsonObject { put("confirm_name", permanentName) })

    suspend fun savePack(productId: String, pack: PackSize?, label: String, units: Int, priceCents: Long, barcode: String?, active: Boolean): ApiResult<JsonObject> {
        val body = buildJsonObject { put("pack_label", label.trim()); put("units_per_pack", units); put("selling_price", priceCents / 100.0); put("barcode", barcode?.trim()?.ifEmpty { null }); if (pack != null) put("is_active", active) }
        return if (pack == null) send("POST", "/api/products/${enc(productId)}/pack-sizes", body) else send("PATCH", "/api/products/${enc(productId)}/pack-sizes/${enc(pack.id)}", body)
    }
    suspend fun deletePack(productId: String, packId: String) = send("DELETE", "/api/products/${enc(productId)}/pack-sizes/${enc(packId)}", null)

    suspend fun splitUnit(productId: String, newUnit: String, factor: Int) = send("POST", "/api/products/${enc(productId)}/split-unit", buildJsonObject { put("new_base_unit", newUnit.trim()); put("factor", factor) })

    /** Upload a product photo; returns its public URL. */
    suspend fun uploadImage(bytes: ByteArray, mime: String): ApiResult<String> {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("file", "product." + mime.substringAfter('/'), bytes.toRequestBody(mime.toMediaType())).build()
        return api.call(Request.Builder().url(api.baseUrl + "/api/uploads/product-image").post(body).build(), JsonObject.serializer()).map { it.s("publicUrl") ?: "" }
    }

    suspend fun catalog(q: String): ApiResult<List<CatalogItem>> = json("/api/catalog?q=${enc(q)}&limit=8").map { o ->
        o.arr("items").map { CatalogItem(it.s("id")!!, it.s("name") ?: "", it.s("brand_name"), it.s("generic_name"), it.s("manufacturer"), it.s("gtin"), it.s("strength"),
            it.s("dosage_form"), it.s("base_unit"), it.s("pack_label"), it.i("units_per_pack"), it.cents("reference_price"), it.b("is_controlled"), it.b("requires_prescription"), it.s("source")) }
    }

    // ── Categories and suppliers ─────────────────────────────────────────────
    suspend fun categories(): ApiResult<List<Category>> = json("/api/categories").map { o -> o.arr("categories").map { Category(it.s("id")!!, it.s("name") ?: "", it.s("parent_id")) } }
    suspend fun saveCategory(id: String?, name: String, parentId: String?) =
        if (id == null) send("POST", "/api/categories", buildJsonObject { put("name", name.trim()); put("parent_id", parentId) })
        else send("PATCH", "/api/categories/${enc(id)}", buildJsonObject { put("name", name.trim()); put("parent_id", parentId) })
    suspend fun deleteCategory(id: String) = send("DELETE", "/api/categories/${enc(id)}", null)

    suspend fun saveSupplier(id: String?, name: String, phone: String?, email: String?) = buildJsonObject {
        put("name", name.trim()); put("phone", phone?.trim().orEmpty()); put("email", email?.trim().orEmpty())
    }.let { if (id == null) send("POST", "/api/suppliers", it) else send("PATCH", "/api/suppliers/${enc(id)}", it) }

    // ── Drug catalogue seed and bulk import ──────────────────────────────────
    suspend fun seedStatus(): ApiResult<SeedStatus> = json("/api/catalog/seed").map { o ->
        SeedStatus(o.arr("departments").map { Department(it.s("category") ?: "", it.i("total") ?: 0, it.i("seeded") ?: 0) }, o.i("catalogTotal") ?: 0, o.i("seeded") ?: 0)
    }
    suspend fun seed(categories: List<String>) = send("POST", "/api/catalog/seed", buildJsonObject { put("categories", buildJsonArray { categories.forEach { add(JsonPrimitive(it)) } }) })
    suspend fun unseed() = send("DELETE", "/api/catalog/seed", null)

    /** POST /api/inventory/import (rows as header → value maps); dryRun previews. */
    suspend fun importRows(branchId: String?, rows: List<Map<String, String>>, dryRun: Boolean, onDuplicate: String, rowOffset: Int): ApiResult<JsonObject> =
        send("POST", "/api/inventory/import", buildJsonObject {
            branchId?.let { put("branch_id", it) }; put("dry_run", dryRun); put("on_duplicate", onDuplicate); put("row_offset", rowOffset)
            put("rows", buildJsonArray { rows.forEach { r -> add(buildJsonObject { r.forEach { (k, v) -> if (v.isNotBlank()) put(k, v.trim()) } }) } })
        })
}
