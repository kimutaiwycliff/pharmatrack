package co.ke.pharmatrack.data.repo

import co.ke.pharmatrack.data.model.ApproveResult
import co.ke.pharmatrack.data.model.ApprovedDevice
import co.ke.pharmatrack.data.model.PairingStatus
import co.ke.pharmatrack.data.net.Api
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.store.AppPrefs
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Device approval (ADR-018): a refused sign-in carries an approval request;
 * the phone polls its status, or someone approves it here with their PIN.
 * Once approved, the request's secret becomes this phone's device key.
 */
class DeviceRepository(private val api: Api, private val prefs: AppPrefs) {
    suspend fun status(secret: String): ApiResult<PairingStatus> =
        api.send("POST", "/api/device-pairing/status", buildJsonObject { put("secret", secret); put("platform", "android") }, PairingStatus.serializer())

    suspend fun approveWithPin(
        secret: String, approverId: String, pin: String, name: String, branchId: String, use: String, duration: String,
    ): ApiResult<ApproveResult> = api.send(
        "POST", "/api/device-pairing/approve-pin",
        buildJsonObject {
            put("secret", secret); put("approver_id", approverId); put("pin", pin); put("name", name)
            put("branch_id", branchId); put("purpose", "till"); put("use", use); put("duration", duration); put("platform", "android")
        },
        ApproveResult.serializer(),
    )

    /** Make this phone the approved device: its key is the request secret. */
    suspend fun adopt(secret: String, device: ApprovedDevice) {
        api.setDeviceToken(secret)
        prefs.saveDevice(api.json.encodeToString(ApprovedDevice.serializer(), device))
    }

    suspend fun current(): ApprovedDevice? = prefs.device()?.let { runCatching { api.json.decodeFromString(ApprovedDevice.serializer(), it) }.getOrNull() }
}
