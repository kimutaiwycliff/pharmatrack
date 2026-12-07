package co.ke.pharmatrack.data.manage

import co.ke.pharmatrack.data.net.Api
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.net.map
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

data class Profile(val name: String, val phone: String?, val role: String, val branchId: String?, val hasPin: Boolean)
data class Org(val name: String, val registration: String?, val phone: String?, val email: String?, val address: String?, val paperWidth: String, val labelSize: String)
data class BranchRow(val id: String, val name: String, val address: String?, val phone: String?, val active: Boolean)
data class SettingsData(val profile: Profile, val org: Org?, val branches: List<BranchRow>)
data class PayMethods(val cash: Boolean, val mpesa: Boolean, val card: Boolean, val split: Boolean, val credit: Boolean, val canEdit: Boolean)
data class Device(val id: String, val name: String, val code: String?, val branch: String?, val platform: String?, val version: String?, val purpose: String?, val access: String?,
                  val lastSeen: String?, val lastSync: String?, val revokedAt: String?, val openIssues: Int)
data class DeviceRequest(val id: String, val code: String?, val name: String?, val who: String?, val whoRole: String?, val platform: String?, val branchId: String?, val createdAt: String, val expiresAt: String)
data class DeviceLock(val enabled: Boolean, val managersExempt: Boolean, val approvers: String, val canEdit: Boolean, val pending: Int, val unapprovedIfOn: Int, val androidOld: Int)
data class Payment(val amountCents: Long, val method: String?, val reference: String?, val status: String?, val at: String?)
data class Billing(val status: String?, val planName: String?, val priceCents: Long?, val interval: String?, val trialEndsAt: String?, val periodEnd: String?,
                   val payments: List<Payment>, val paystack: Boolean, val paymentNumber: String?)

/** Settings, devices and billing. Online only. */
class SettingsRepository(private val api: Api) {
    private suspend fun json(path: String) = api.get(path, JsonObject.serializer())
    private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()
    private fun branch(it: JsonObject) = BranchRow(it.t("id")!!, it.t("name") ?: "", it.t("address"), it.t("phone"), it.b("is_active") ?: true)
    private fun org(o: JsonObject) = Org(o.t("name") ?: "", o.t("registration_number"), o.t("phone"), o.t("email"), o.t("address"), o.t("receipt_paper_width") ?: "80mm", o.t("label_size") ?: "40x30mm")

    suspend fun load(): ApiResult<SettingsData> = json("/api/settings").map { o ->
        val p = o.o("profile")!!
        SettingsData(Profile(p.t("full_name") ?: "", p.t("phone"), p.t("role") ?: "", p.t("branch_id"), o.b("has_pin") == true), o.o("org")?.let(::org), o.list("branches").map(::branch))
    }

    suspend fun saveProfile(name: String, phone: String?): ApiResult<Unit> = api.send("PATCH", "/api/settings?target=profile", buildJsonObject {
        put("full_name", name.trim()); phone?.let { put("phone", it.trim()) }
    }, JsonObject.serializer()).map { }

    suspend fun setPin(pin: String, currentPin: String?): ApiResult<Unit> = api.send("PATCH", "/api/settings?target=pin", buildJsonObject {
        put("pin", pin); currentPin?.takeIf { it.isNotEmpty() }?.let { put("current_pin", it) }
    }, JsonObject.serializer()).map { }

    /** Better Auth's change-password; other sessions stay signed in. */
    suspend fun changePassword(current: String, next: String): ApiResult<Unit> = api.send("POST", "/api/auth/change-password", buildJsonObject {
        put("currentPassword", current); put("newPassword", next); put("revokeOtherSessions", false)
    }, JsonObject.serializer()).map { }

    suspend fun saveOrg(o: Org): ApiResult<Org> = api.send("PATCH", "/api/settings?target=org", buildJsonObject {
        put("name", o.name.trim()); put("registration_number", o.registration?.trim() ?: ""); put("phone", o.phone?.trim() ?: "")
        o.email?.trim()?.takeIf { it.isNotEmpty() }?.let { put("email", it) }; put("address", o.address?.trim() ?: "")
        put("receipt_paper_width", o.paperWidth); put("label_size", o.labelSize)
    }, JsonObject.serializer()).map { org(it.o("org")!!) }

    suspend fun addBranch(name: String, address: String?, phone: String?): ApiResult<BranchRow> = api.send("POST", "/api/settings/branches", buildJsonObject {
        put("name", name.trim()); address?.trim()?.ifEmpty { null }?.let { put("address", it) }; phone?.trim()?.ifEmpty { null }?.let { put("phone", it) }
    }, JsonObject.serializer()).map { branch(it.o("branch")!!) }

    suspend fun updateBranch(id: String, name: String, address: String?, phone: String?, active: Boolean): ApiResult<BranchRow> =
        api.send("PATCH", "/api/settings/branches/${enc(id)}", buildJsonObject {
            put("name", name.trim()); put("address", address?.trim() ?: ""); put("phone", phone?.trim() ?: ""); put("is_active", active)
        }, JsonObject.serializer()).map { branch(it.o("branch")!!) }

    suspend fun payMethods(): ApiResult<PayMethods> = json("/api/settings/payment-methods").map { o ->
        val m = o.o("methods")!!
        PayMethods(m.b("cash") ?: true, m.b("mpesa") ?: true, m.b("card") ?: true, m.b("split") ?: true, m.b("credit") == true, o.b("can_edit") == true)
    }

    suspend fun savePayMethods(m: PayMethods): ApiResult<Unit> = api.send("PUT", "/api/settings/payment-methods", buildJsonObject {
        put("cash", m.cash); put("mpesa", m.mpesa); put("card", m.card); put("split", m.split); put("credit", m.credit)
    }, JsonObject.serializer()).map { }

    suspend fun devices(): ApiResult<List<Device>> = json("/api/devices").map { o ->
        o.list("devices").map { Device(it.t("id")!!, it.t("name") ?: "", it.t("code"), it.t("branch_name"), it.t("platform"), it.t("app_version"), it.t("purpose"), it.t("access"),
            it.t("last_seen_at"), it.t("last_sync_at"), it.t("revoked_at"), it.n("open_issues") ?: 0) }
    }

    suspend fun renameDevice(id: String, name: String): ApiResult<Unit> =
        api.send("PATCH", "/api/devices/${enc(id)}", buildJsonObject { put("name", name.trim()) }, JsonObject.serializer()).map { }

    /** use: till / office / all. */
    suspend fun setDeviceUse(id: String, use: String): ApiResult<Unit> =
        api.send("PATCH", "/api/devices/${enc(id)}", buildJsonObject { put("use", use) }, JsonObject.serializer()).map { }

    suspend fun revokeDevice(id: String): ApiResult<Unit> =
        api.send("PATCH", "/api/devices/${enc(id)}", buildJsonObject { put("revoke", true) }, JsonObject.serializer()).map { }

    suspend fun deviceRequests(): ApiResult<List<DeviceRequest>> = json("/api/device-requests").map { o ->
        o.list("requests").map { DeviceRequest(it.t("id")!!, it.t("code"), it.t("suggested_name"), it.t("requester_name"), it.t("requester_role"), it.t("platform"),
            it.t("branch_id"), it.t("created_at") ?: "", it.t("expires_at") ?: "") }
    }

    suspend fun approveDevice(id: String, name: String, branchId: String, purpose: String, duration: String, pin: String): ApiResult<Unit> =
        api.send("POST", "/api/device-requests/${enc(id)}", buildJsonObject {
            put("action", "approve"); put("name", name.trim()); put("branch_id", branchId); put("purpose", purpose); put("duration", duration); put("pin", pin)
        }, JsonObject.serializer()).map { }

    suspend fun declineDevice(id: String): ApiResult<Unit> =
        api.send("POST", "/api/device-requests/${enc(id)}", buildJsonObject { put("action", "decline") }, JsonObject.serializer()).map { }

    suspend fun deviceLock(): ApiResult<DeviceLock> = json("/api/settings/device-lock").map { o ->
        val l = o.o("lock")!!; val s = o.o("summary")
        DeviceLock(l.b("enabled") == true, l.b("managers_exempt") == true, l.t("approvers") ?: "owner", o.b("can_edit") == true, s?.n("pending") ?: 0,
            s?.o("unapproved_if")?.n(if (l.b("managers_exempt") == true) "managers_exempt" else "managers_locked") ?: 0, s?.n("android_old") ?: 0)
    }

    /** Returns how many sessions were signed out. */
    suspend fun saveDeviceLock(enabled: Boolean, managersExempt: Boolean, approvers: String): ApiResult<Int> =
        api.send("PUT", "/api/settings/device-lock", buildJsonObject { put("enabled", enabled); put("managers_exempt", managersExempt); put("approvers", approvers) },
            JsonObject.serializer()).map { it.n("signed_out") ?: 0 }

    suspend fun billing(): ApiResult<Billing> = json("/api/billing").map { o ->
        val s = o.o("subscription"); val p = s?.o("plan")
        Billing(s?.t("effective_status") ?: s?.t("status"), p?.t("name"), p?.c("price_kes"), p?.t("interval"), s?.t("trial_ends_at"), s?.t("current_period_end"),
            o.list("payments").map { Payment(it.c("amount_kes") ?: 0, it.t("method"), it.t("reference"), it.t("status"), it.t("created_at")) },
            o.b("paystackEnabled") == true, o.t("paymentNumber"))
    }

    /** A Paystack checkout page to open in the browser. */
    suspend fun checkout(): ApiResult<String> = api.send("POST", "/api/billing/checkout", null, JsonObject.serializer()).map { it.t("authorization_url")!! }

    suspend fun claimPayment(reference: String): ApiResult<Unit> =
        api.send("POST", "/api/billing/claim-payment", buildJsonObject { put("reference", reference.trim().uppercase()) }, JsonObject.serializer()).map { }

    /** Settings → Receipt (owner/settings.organization). The logo is sent back exactly as stored: it's uploaded on the web. */
    suspend fun saveReceipt(s: co.ke.pharmatrack.domain.printing.ReceiptSettings, logo: kotlinx.serialization.json.JsonElement?): ApiResult<Unit> =
        api.send("PATCH", "/api/settings?target=receipt", buildJsonObject {
            put("display_name", s.displayName); put("show_branch", s.showBranch); put("show_address", s.showAddress); put("show_phone", s.showPhone)
            put("show_email", s.showEmail); put("show_licence", s.showLicence); put("kra_pin", s.kraPin)
            put("header_lines", kotlinx.serialization.json.JsonArray(s.headerLines.map(::JsonPrimitive)))
            put("footer_lines", kotlinx.serialization.json.JsonArray(s.footerLines.map(::JsonPrimitive)))
            put("show_cashier", s.showCashier); put("show_customer", s.showCustomer); put("show_unit_price", s.showUnitPrice)
            put("qr_url", s.qrUrl); put("qr_caption", s.qrCaption)
            put("logo", logo ?: kotlinx.serialization.json.JsonNull); put("print_logo", s.printLogo)
        }, JsonObject.serializer()).map { }
}
