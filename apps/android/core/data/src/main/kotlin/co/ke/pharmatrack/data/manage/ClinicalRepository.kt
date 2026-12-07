package co.ke.pharmatrack.data.manage

import co.ke.pharmatrack.data.net.Api
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.net.map
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

data class CustomerLite(val id: String, val name: String, val phone: String?, val email: String?, val remindersOptIn: Boolean)
data class Customer(val id: String, val name: String, val phone: String?, val email: String?, val dateOfBirth: String?, val sex: String?, val allergies: String?,
                    val notes: String?, val remindersOptIn: Boolean, val createdAt: String?)
data class RxItem(val drugName: String, val dose: String?, val frequency: String?, val duration: String? = null, val quantity: Int? = null, val instructions: String? = null)
data class Prescription(val id: String, val customer: CustomerLite?, val allergies: String?, val prescriber: String?, val prescriberReg: String?, val diagnosis: String?,
                        val notes: String?, val status: String, val createdAt: String, val items: List<RxItem>)
data class CustomerFile(val customer: Customer, val prescriptions: List<Prescription>)

data class Service(val id: String, val slug: String, val label: String, val recurrenceWeeks: Int?, val active: Boolean)
data class Appointment(val id: String, val branchId: String?, val customer: CustomerLite?, val service: String?, val serviceLabel: String?, val scheduledAt: String,
                       val durationMinutes: Int, val status: String, val assignee: String?, val notes: String?, val nextDueDate: String?)
data class CallItem(val id: String, val scheduledAt: String, val status: String, val service: String?, val customer: String, val phone: String?, val assignee: String?,
                    val branch: String?, val outcome: String?, val contactedAt: String?)
data class CallList(val today: List<CallItem>, val tomorrow: List<CallItem>, val nextDayToCall: Int)

/** The new appointment, plus a draft for the patient's first booking. */
data class Booking(val customerId: String?, val customerName: String, val phone: String?, val email: String?, val branchId: String, val service: String, val serviceLabel: String?,
                   val scheduledAtIso: String, val durationMinutes: Int, val notes: String?, val remindersOptIn: Boolean, val parentId: String? = null)
data class RxDraft(val customerId: String?, val customerName: String?, val phone: String?, val prescriber: String?, val prescriberReg: String?, val diagnosis: String?,
                   val notes: String?, val items: List<RxItem>)
/** 409 from the server: severe DUR findings that need an explicit "dispense anyway". */
sealed interface RxSave { data class Saved(val rx: Prescription, val warnings: List<co.ke.pharmatrack.domain.Dur.Warning>) : RxSave
                          data class NeedsConfirm(val warnings: List<co.ke.pharmatrack.domain.Dur.Warning>) : RxSave }

/** Customers, appointments, services, the call list and prescriptions. Online only. */
class ClinicalRepository(private val api: Api) {
    private suspend fun json(path: String) = api.get(path, JsonObject.serializer())
    private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()

    private fun lite(o: JsonObject?) = o?.t("id")?.let { CustomerLite(it, o.t("full_name") ?: "", o.t("phone"), o.t("email"), o.b("reminders_opt_in") ?: true) }
    private fun customer(o: JsonObject) = Customer(o.t("id")!!, o.t("full_name") ?: "", o.t("phone"), o.t("email"), o.t("date_of_birth"), o.t("sex"), o.t("allergies"),
        o.t("notes"), o.b("reminders_opt_in") ?: true, o.t("created_at"))
    private fun rx(o: JsonObject) = Prescription(o.t("id")!!, lite(o.o("customer")), o.o("customer")?.t("allergies"), o.t("prescriber_name") ?: o.t("prescriber"), o.t("prescriber_reg_no"),
        o.t("diagnosis"), o.t("notes"), o.t("status") ?: "active", o.t("created_at") ?: "",
        o.list("items").map { RxItem(it.t("drug_name") ?: it.t("drug") ?: "", it.t("dose"), it.t("frequency"), it.t("duration"), it.n("quantity"), it.t("instructions")) })
    private fun appt(o: JsonObject) = Appointment(o.t("id")!!, o.t("branch_id"), lite(o.o("customer")), o.t("service"), o.t("service_label"), o.t("scheduled_at") ?: "",
        o.n("duration_minutes") ?: 15, o.t("status") ?: "scheduled", o.o("assignee")?.t("full_name"), o.t("notes"), o.t("next_due_date"))
    private fun warnings(o: JsonObject) = o.list("warnings").map { co.ke.pharmatrack.domain.Dur.Warning(it.t("type") ?: "", it.t("severity") ?: "minor", it.t("message") ?: "") }

    // ── Customers ──
    suspend fun searchCustomers(q: String): ApiResult<List<CustomerLite>> =
        json("/api/customers?q=${enc(q.trim())}").map { o -> o.list("customers").mapNotNull(::lite) }

    suspend fun customer(id: String): ApiResult<CustomerFile> = json("/api/customers/${enc(id)}").map { o ->
        CustomerFile(customer(o.o("customer")!!), o.list("prescriptions").map { r ->
            // This endpoint's prescriptions carry no customer block: attach the patient.
            rx(r).copy(customer = lite(o.o("customer")), allergies = o.o("customer")?.t("allergies")) })
    }

    suspend fun updateCustomer(c: Customer): ApiResult<Unit> = api.send("PATCH", "/api/customers/${enc(c.id)}", buildJsonObject {
        put("full_name", c.name.trim()); put("phone", c.phone?.trim()?.ifEmpty { null }); put("email", c.email?.trim() ?: "")
        put("date_of_birth", c.dateOfBirth?.ifEmpty { null }); put("sex", c.sex); put("allergies", c.allergies?.trim()?.ifEmpty { null })
        put("notes", c.notes?.trim()?.ifEmpty { null }); put("reminders_opt_in", c.remindersOptIn)
    }, JsonObject.serializer()).map { }

    // ── Services ──
    suspend fun services(includeInactive: Boolean = false): ApiResult<List<Service>> =
        json("/api/appointment-services${if (includeInactive) "?includeInactive=true" else ""}").map { o ->
            o.list("services").map { Service(it.t("id")!!, it.t("slug") ?: "", it.t("label") ?: "", it.n("recurrence_weeks"), it.b("is_active") ?: true) }
        }

    suspend fun addService(label: String, weeks: Int?): ApiResult<Unit> =
        api.send("POST", "/api/appointment-services", buildJsonObject { put("label", label.trim()); put("recurrence_weeks", weeks) }, JsonObject.serializer()).map { }

    suspend fun updateService(id: String, label: String? = null, weeks: Int? = null, clearWeeks: Boolean = false, active: Boolean? = null): ApiResult<Unit> =
        api.send("PATCH", "/api/appointment-services/${enc(id)}", buildJsonObject {
            label?.let { put("label", it.trim()) }
            if (clearWeeks) put("recurrence_weeks", JsonNull) else weeks?.let { put("recurrence_weeks", it) }
            active?.let { put("is_active", it) }
        }, JsonObject.serializer()).map { }

    /** Returns true when the service was only switched off because appointments use it. */
    suspend fun deleteService(id: String): ApiResult<Boolean> =
        api.send("DELETE", "/api/appointment-services/${enc(id)}", null, JsonObject.serializer()).map { it.b("deactivated") == true }

    // ── Appointments ──
    suspend fun appointments(fromIso: String?, toIso: String?, status: String, q: String, branchId: String?): ApiResult<List<Appointment>> =
        json("/api/appointments?status=$status" + (fromIso?.let { "&from=${enc(it)}" } ?: "") + (toIso?.let { "&to=${enc(it)}" } ?: "") +
            (if (q.isNotBlank()) "&q=${enc(q.trim())}" else "") + (branchId?.let { "&branch_id=${enc(it)}" } ?: ""))
            .map { o -> o.list("appointments").map(::appt) }

    suspend fun book(b: Booking): ApiResult<Appointment> = api.send("POST", "/api/appointments", buildJsonObject {
        if (b.customerId != null) put("customer_id", b.customerId) else {
            put("customer_name", b.customerName.trim()); b.phone?.trim()?.ifEmpty { null }?.let { put("customer_phone", it) }
            b.email?.trim()?.ifEmpty { null }?.let { put("customer_email", it) }
        }
        put("branch_id", b.branchId); put("service", b.service); b.serviceLabel?.let { put("service_label", it) }
        put("scheduled_at", b.scheduledAtIso); put("duration_minutes", b.durationMinutes)
        b.notes?.trim()?.ifEmpty { null }?.let { put("notes", it) }
        b.parentId?.let { put("parent_appointment_id", it) }
        put("reminders_opt_in", b.remindersOptIn)
    }, JsonObject.serializer()).map { appt(it.o("appointment")!!) }

    /** Status change or reschedule. Returns the appointment and, when a recurring service is completed, when the next dose is due. */
    suspend fun updateAppointment(id: String, status: String? = null, scheduledAtIso: String? = null, durationMinutes: Int? = null, notes: String? = null): ApiResult<Pair<Appointment, String?>> =
        api.send("PATCH", "/api/appointments/${enc(id)}", buildJsonObject {
            status?.let { put("status", it) }; scheduledAtIso?.let { put("scheduled_at", it) }; durationMinutes?.let { put("duration_minutes", it) }
            notes?.let { put("notes", it.trim().ifEmpty { null }) }
        }, JsonObject.serializer()).map { appt(it.o("appointment")!!) to it.t("nextDue") }

    suspend fun deleteAppointment(id: String): ApiResult<Unit> = api.send("DELETE", "/api/appointments/${enc(id)}", null, JsonObject.serializer()).map { }

    suspend fun callList(branchId: String?): ApiResult<CallList> = json("/api/appointments/call-list" + (branchId?.let { "?branch_id=${enc(it)}" } ?: "")).map { o ->
        fun item(it: JsonObject) = CallItem(it.t("id")!!, it.t("scheduled_at") ?: "", it.t("status") ?: "", it.t("service_label"), it.o("customer")?.t("full_name") ?: "Customer",
            it.o("customer")?.t("phone"), it.o("assigned")?.t("name"), it.t("branch_name"), it.t("contact_outcome"), it.t("contacted_at"))
        CallList(o.list("today").map(::item), o.list("tomorrow").map(::item), o.n("next_day_to_call") ?: 0)
    }

    /** outcome: "called", "no_answer", or null to undo. */
    suspend fun markContact(id: String, outcome: String?): ApiResult<Unit> =
        api.send("POST", "/api/appointments/${enc(id)}/contact", buildJsonObject { put("outcome", outcome) }, JsonObject.serializer()).map { }

    // ── Prescriptions ──
    suspend fun prescriptions(status: String): ApiResult<List<Prescription>> = json("/api/prescriptions?status=$status").map { o -> o.list("prescriptions").map(::rx) }

    suspend fun savePrescription(d: RxDraft, confirm: Boolean): ApiResult<RxSave> {
        val body = buildJsonObject {
            if (d.customerId != null) put("customer_id", d.customerId) else {
                d.customerName?.trim()?.let { put("customer_name", it) }; d.phone?.trim()?.ifEmpty { null }?.let { put("customer_phone", it) }
            }
            d.prescriber?.trim()?.ifEmpty { null }?.let { put("prescriber_name", it) }
            d.prescriberReg?.trim()?.ifEmpty { null }?.let { put("prescriber_reg_no", it) }
            d.diagnosis?.trim()?.ifEmpty { null }?.let { put("diagnosis", it) }
            d.notes?.trim()?.ifEmpty { null }?.let { put("notes", it) }
            put("items", buildJsonArray { d.items.forEach { i -> add(buildJsonObject {
                put("drug_name", i.drugName.trim()); i.dose?.trim()?.ifEmpty { null }?.let { put("dose", it) }
                i.frequency?.trim()?.ifEmpty { null }?.let { put("frequency", it) }; i.duration?.trim()?.ifEmpty { null }?.let { put("duration", it) }
                i.quantity?.let { put("quantity", it) }; i.instructions?.trim()?.ifEmpty { null }?.let { put("instructions", it) }
            }) } })
            put("confirm", confirm)
        }
        return when (val r = api.send("POST", "/api/prescriptions", body, JsonObject.serializer())) {
            is ApiResult.Ok -> ApiResult.Ok(RxSave.Saved(rx(r.value.o("prescription")!!), warnings(r.value)))
            is ApiResult.Http -> if (r.status == 409 && r.body?.b("requiresConfirmation") == true) ApiResult.Ok(RxSave.NeedsConfirm(warnings(r.body))) else r
            is ApiResult.Network -> r
        }
    }

    suspend fun setPrescriptionStatus(id: String, status: String): ApiResult<Unit> =
        api.send("PATCH", "/api/prescriptions/${enc(id)}", buildJsonObject { put("status", status) }, JsonObject.serializer()).map { }
}

