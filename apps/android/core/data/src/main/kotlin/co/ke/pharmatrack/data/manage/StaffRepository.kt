package co.ke.pharmatrack.data.manage

import co.ke.pharmatrack.data.net.Api
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.net.map
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

data class StaffMember(val id: String, val name: String, val role: String, val branchId: String?, val branchName: String?, val phone: String?, val active: Boolean,
                       val joinedAt: String?, val banned: Boolean, val banReason: String?)
data class PermissionMatrix(val matrix: Map<String, Set<String>>, val addons: List<String>)

/** Staff (staff.manage) and the owner's Roles & permissions matrix. Online only. */
class StaffRepository(private val api: Api) {
    private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()

    suspend fun list(): ApiResult<List<StaffMember>> = api.get("/api/staff", JsonObject.serializer()).map { o ->
        o.list("staff").map { StaffMember(it.t("id")!!, it.t("full_name") ?: "", it.t("role") ?: "cashier", it.t("branch_id"), it.o("branches")?.t("name"), it.t("phone"),
            it.b("is_active") ?: true, it.t("created_at"), it.b("banned") == true, it.t("ban_reason")) }
    }

    suspend fun invite(email: String, name: String, role: String, branchId: String?, phone: String?): ApiResult<Unit> =
        api.send("POST", "/api/staff", buildJsonObject {
            put("email", email.trim()); put("full_name", name.trim()); put("role", role); put("branch_id", branchId)
            phone?.trim()?.ifEmpty { null }?.let { put("phone", it) }
        }, JsonObject.serializer()).map { }

    /** Only the fields given change. [branchSet] distinguishes "all branches" (null) from "leave as is". */
    suspend fun update(id: String, role: String? = null, branchSet: Boolean = false, branchId: String? = null, phone: String? = null, active: Boolean? = null,
                       pin: String? = null, password: String? = null, blocked: Boolean? = null, blockReason: String? = null): ApiResult<Unit> =
        api.send("PATCH", "/api/staff/${enc(id)}", buildJsonObject {
            role?.let { put("role", it) }; if (branchSet) put("branch_id", branchId?.let(::JsonPrimitive) ?: JsonNull)
            phone?.let { put("phone", it) }; active?.let { put("is_active", it) }; pin?.let { put("pin", it) }; password?.let { put("password", it) }
            blocked?.let { put("blocked", it) }; blockReason?.let { put("block_reason", it) }
        }, JsonObject.serializer()).map { }

    /** "full" when deleted outright; "revoked" when kept for sales history. */
    suspend fun remove(id: String): ApiResult<String> = api.send("DELETE", "/api/staff/${enc(id)}", null, JsonObject.serializer()).map { it.t("deleted") ?: "full" }

    suspend fun resendInvite(id: String): ApiResult<Unit> = api.send("POST", "/api/staff/${enc(id)}/resend", null, JsonObject.serializer()).map { }

    private fun matrix(o: JsonObject) = PermissionMatrix(
        (o.o("matrix") ?: JsonObject(emptyMap())).mapValues { (_, v) -> (v as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet() ?: emptySet() },
        (o["addons"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList())

    suspend fun permissions(): ApiResult<PermissionMatrix> = api.get("/api/settings/permissions", JsonObject.serializer()).map(::matrix)

    suspend fun setPermission(role: String, capability: String, allowed: Boolean): ApiResult<PermissionMatrix> =
        api.send("PATCH", "/api/settings/permissions", buildJsonObject { put("role", role); put("capability", capability); put("allowed", allowed) }, JsonObject.serializer()).map(::matrix)

    /** role, or "all". */
    suspend fun resetPermissions(role: String): ApiResult<PermissionMatrix> =
        api.send("PATCH", "/api/settings/permissions", buildJsonObject { put("reset", role) }, JsonObject.serializer()).map(::matrix)
}
