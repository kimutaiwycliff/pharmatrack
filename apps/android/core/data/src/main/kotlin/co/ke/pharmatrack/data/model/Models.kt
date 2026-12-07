package co.ke.pharmatrack.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class Branch(val id: String, val name: String, val address: String? = null, val phone: String? = null)

@Serializable
/** PharmaTrack support links; either can be missing when the server has none configured. */
data class Contact(val whatsappLink: String? = null, val mailtoLink: String? = null)

/** GET /api/mobile/me — who is signed in, their pharmacy, plan and capabilities. */
@Serializable
data class Me(
    val organizationId: String,
    val role: String,
    val permissions: List<String> = emptyList(),
    val branchLocked: Boolean = false,
    val branchId: String? = null,
    val branches: List<Branch> = emptyList(),
    val subStatus: String? = null,
    val planCode: String = "starter",
    val contact: Contact? = null,
    /** Settings → Receipt branding, kept as JSON until receipts are ported. */
    val receipt: JsonObject? = null,
)

@Serializable
data class SessionUser(val id: String, val name: String? = null, val email: String? = null, val phone: String? = null)

@Serializable
data class SessionInfo(val id: String? = null, val expiresAt: String? = null)

/** GET /api/auth/get-session (null body when signed out). */
@Serializable
data class GetSession(val user: SessionUser? = null, val session: SessionInfo? = null)

@Serializable
data class SignInResponse(val user: SessionUser? = null, val redirect: Boolean = false, val url: String? = null)

/** A sign-in refused because the pharmacy only allows approved devices (ADR-018). */
@Serializable
data class DeviceRequest(val id: String, val code: String, val secret: String, @SerialName("expires_at") val expiresAt: String)

@Serializable
data class Approver(val id: String, val name: String, val role: String)

@Serializable
data class PairingContext(
    val pharmacy: String,
    @SerialName("suggested_name") val suggestedName: String = "",
    @SerialName("default_branch_id") val defaultBranchId: String? = null,
    val branches: List<Branch> = emptyList(),
    val approvers: List<Approver> = emptyList(),
    val requester: Requester? = null,
) {
    @Serializable
    data class Requester(val name: String, val role: String? = null)
}

@Serializable
data class ApprovedDevice(
    val id: String,
    val name: String,
    val code: String,
    @SerialName("branch_id") val branchId: String,
    @SerialName("branch_name") val branchName: String? = null,
    val purpose: String? = null,
)

/** POST /api/device-pairing/status */
@Serializable
data class PairingStatus(val status: String, val context: PairingContext? = null, val device: ApprovedDevice? = null)

@Serializable
data class ApproveResult(val device: ApprovedDevice? = null, val error: String? = null)

@Serializable
class Empty
