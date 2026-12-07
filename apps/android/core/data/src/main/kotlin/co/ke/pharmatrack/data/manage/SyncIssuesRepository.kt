package co.ke.pharmatrack.data.manage

import co.ke.pharmatrack.data.net.Api
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.net.map
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class SyncIssue(val id: String, val kind: String, val details: JsonObject, val at: String, val device: String?, val deviceCode: String?, val receipt: String?,
                     val product: String?, val branch: String?, val saleId: String?, val note: String?, val resolvedAt: String?)

/** Manager inbox for things offline tills did that need a look (devices.manage). */
class SyncIssuesRepository(private val api: Api) {
    suspend fun list(resolved: Boolean): ApiResult<List<SyncIssue>> =
        api.get("/api/sync-issues?status=${if (resolved) "resolved" else "open"}", JsonObject.serializer()).map { o ->
            o.list("issues").map { SyncIssue(it.t("id")!!, it.t("kind") ?: "", it.o("details") ?: JsonObject(emptyMap()), it.t("created_at") ?: "", it.t("device_name"),
                it.t("device_code"), it.t("receipt"), it.t("product_name"), it.t("branch_name"), it.t("sale_id"), it.t("resolution_note"), it.t("resolved_at")) }
        }

    suspend fun resolve(id: String, note: String?): ApiResult<Unit> =
        api.send("PATCH", "/api/sync-issues/${enc(id)}", buildJsonObject { note?.trim()?.ifEmpty { null }?.let { put("note", it) } }, JsonObject.serializer()).map { }
}
