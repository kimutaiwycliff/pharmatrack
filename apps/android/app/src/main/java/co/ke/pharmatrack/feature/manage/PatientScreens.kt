package co.ke.pharmatrack.feature.manage

import co.ke.pharmatrack.designsystem.PtSwitch

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.manage.Customer
import co.ke.pharmatrack.data.manage.CustomerLite
import co.ke.pharmatrack.data.manage.Prescription
import co.ke.pharmatrack.data.manage.RxDraft
import co.ke.pharmatrack.data.manage.RxItem
import co.ke.pharmatrack.data.manage.RxSave
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.repo.SessionState
import co.ke.pharmatrack.designsystem.ButtonKind
import co.ke.pharmatrack.designsystem.EmptyState
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.PtButton
import co.ke.pharmatrack.designsystem.PtCard
import co.ke.pharmatrack.designsystem.PtTextField
import co.ke.pharmatrack.designsystem.Segmented
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.designsystem.StatusBadge
import co.ke.pharmatrack.designsystem.Tone
import co.ke.pharmatrack.domain.Dur
import co.ke.pharmatrack.domain.Phone
import co.ke.pharmatrack.feature.stock.DateField
import co.ke.pharmatrack.feature.stock.prettyDate
import co.ke.pharmatrack.ui.Loaded
import co.ke.pharmatrack.ui.rememberLoader
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ── Patients ──

/** Find a patient by name or phone. */
@Composable
fun PatientsScreen(g: AppGraph, onBack: () -> Unit, open: (String) -> Unit) {
    var q by remember { mutableStateOf("") }
    val loader = rememberLoader(q) { if (q.isNotBlank()) delay(300); g.clinical.searchCustomers(q) }
    Page("Patients", onBack) {
        PtTextField(q, { q = it }, "Search name or phone", imeAction = androidx.compose.ui.text.input.ImeAction.Search)
        Loaded(loader, "Patients") { list ->
            if (list.isEmpty()) EmptyState(if (q.isBlank()) "No patients yet" else "No patient matches", "Patients are added when you book an appointment, write a prescription or sell on credit.")
            if (q.isBlank() && list.size >= 10) Text("Showing the first 10 — search to find others.", color = Pt.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            list.forEach { c -> PtCard(Modifier.fillMaxWidth().clickable { open(c.id) }) {
                Text(c.name, style = MaterialTheme.typography.titleSmall); c.phone?.let { Text(it, color = Pt.colors.textSecondary) }
            } }
        }
    }
}

private fun age(dob: String?): String? = dob?.let { runCatching { java.time.Period.between(java.time.LocalDate.parse(it.take(10)), todayNairobi()).years }.getOrNull() }?.let { "$it yrs" }

/** One patient: details, allergies, prescriptions; edit, book, prescribe. */
@Composable
fun PatientScreen(g: AppGraph, session: SessionState, id: String, onBack: () -> Unit, book: (CustomerLite) -> Unit, prescribe: (CustomerLite) -> Unit, toast: (String) -> Unit) {
    val loader = rememberLoader(id) { g.clinical.customer(id) }
    var editing by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = Pt.colors
    Page("Patient", onBack, actions = { TextButton({ editing = true }) { Text("Edit") } }) {
        Loaded(loader, "This patient") { f ->
            val p = f.customer
            val lite = CustomerLite(p.id, p.name, p.phone, p.email, p.remindersOptIn)
            Text(p.name, style = MaterialTheme.typography.titleLarge)
            Text(listOfNotNull(p.phone, p.email, age(p.dateOfBirth), p.sex?.replaceFirstChar(Char::uppercase)).filter { it.isNotBlank() }.joinToString(" · "), color = c.textSecondary)
            p.phone?.let { ph -> Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                PtButton("Call", { call(context, ph) }, kind = ButtonKind.Secondary); PtButton("WhatsApp", { whatsapp(context, ph) }, kind = ButtonKind.Secondary)
            } }
            PtCard(Modifier.fillMaxWidth()) {
                Text("Allergies", style = MaterialTheme.typography.titleSmall)
                Text(p.allergies?.takeIf { it.isNotBlank() } ?: "None recorded", color = if (p.allergies.isNullOrBlank()) c.textSecondary else c.red)
                p.notes?.let { Text("Notes", style = MaterialTheme.typography.titleSmall); Text(it) }
                Text(if (p.remindersOptIn) "Gets appointment reminders" else "Reminders off", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                if (session.can("appointments.manage") && session.hasFeature("appointments")) PtButton("Book appointment", { book(lite) }, kind = ButtonKind.Secondary)
                if (session.can("prescriptions.manage") && session.hasFeature("prescriptions")) PtButton("New prescription", { prescribe(lite) })
            }
            Text("Prescriptions", style = MaterialTheme.typography.titleMedium)
            if (f.prescriptions.isEmpty()) Text("None yet", color = c.textSecondary)
            f.prescriptions.forEach { rx -> RxCard(rx, showPatient = false) }
            if (editing) EditPatientDialog(p, onDismiss = { editing = false }, onSave = { upd -> scope.launch {
                when (val r = g.clinical.updateCustomer(upd)) { is ApiResult.Ok -> { editing = false; toast("Saved"); loader.set(f.copy(customer = upd)) }; else -> toast(r.message) }
            } })
        }
    }
}

@Composable
private fun EditPatientDialog(p: Customer, onDismiss: () -> Unit, onSave: (Customer) -> Unit) {
    var name by remember { mutableStateOf(p.name) }
    var phone by remember { mutableStateOf(p.phone ?: "") }
    var email by remember { mutableStateOf(p.email ?: "") }
    var dob by remember { mutableStateOf(p.dateOfBirth?.take(10) ?: "") }
    var sex by remember { mutableStateOf(p.sex) }
    var allergies by remember { mutableStateOf(p.allergies ?: "") }
    var notes by remember { mutableStateOf(p.notes ?: "") }
    var optIn by remember { mutableStateOf(p.remindersOptIn) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Edit patient") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            PtTextField(name, { name = it.take(120) }, "Full name")
            PtTextField(phone, { phone = it }, "Phone", keyboardType = KeyboardType.Phone)
            PtTextField(email, { email = it.trim() }, "Email", keyboardType = KeyboardType.Email)
            DateField(dob, { dob = it }, "Date of birth", max = todayNairobi())
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                FilterChip(sex == "female", { sex = if (sex == "female") null else "female" }, { Text("Female") })
                FilterChip(sex == "male", { sex = if (sex == "male") null else "male" }, { Text("Male") })
            }
            PtTextField(allergies, { allergies = it.take(500) }, "Allergies (comma separated)", singleLine = false)
            PtTextField(notes, { notes = it.take(1000) }, "Notes", singleLine = false)
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Appointment reminders", Modifier.weight(1f)); PtSwitch("Appointment reminders", optIn, { optIn = it }) }
            error?.let { Text(it, color = Pt.colors.red) }
        }
    }, confirmButton = { TextButton({
        error = when {
            name.isBlank() -> "Enter the name"
            phone.isNotBlank() && Phone.keMobileError(phone) != null -> Phone.keMobileError(phone)
            email.isNotBlank() && !Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$").matches(email) -> "Enter a valid email"
            else -> null
        }
        if (error == null) onSave(p.copy(name = name.trim(), phone = phone.takeIf { it.isNotBlank() }?.let(Phone::normalizeKe), email = email, dateOfBirth = dob.ifEmpty { null },
            sex = sex, allergies = allergies, notes = notes, remindersOptIn = optIn))
    }) { Text("Save") } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

// ── Prescriptions ──

@Composable
fun RxCard(rx: Prescription, showPatient: Boolean = true, modifier: Modifier = Modifier, actions: @Composable () -> Unit = {}) {
    val c = Pt.colors
    PtCard(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (showPatient) Text(rx.customer?.name ?: "Patient", style = MaterialTheme.typography.titleSmall)
                Text(listOfNotNull(prettyDate(rx.createdAt), rx.prescriber?.let { "Dr/Clin. $it" }, rx.diagnosis).joinToString(" · "), color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            StatusBadge(rx.status.replaceFirstChar(Char::uppercase), when (rx.status) { "active" -> Tone.Success; "cancelled" -> Tone.Danger; else -> Tone.Neutral })
        }
        rx.items.forEach { i -> Text("• ${i.drugName}" + listOfNotNull(i.dose, i.frequency, i.duration).joinToString(" ", prefix = if (listOfNotNull(i.dose, i.frequency, i.duration).isEmpty()) "" else " — ")
            + (i.quantity?.let { " (qty $it)" } ?: "")) }
        if (showPatient && !rx.allergies.isNullOrBlank()) Text("Allergies: ${rx.allergies}", color = c.red, style = MaterialTheme.typography.bodySmall)
        actions()
    }
}

@Composable
fun PrescriptionsScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, newRx: () -> Unit, openPatient: (String) -> Unit, toast: (String) -> Unit) {
    var tab by remember { mutableStateOf(0) }
    val statuses = listOf("active", "completed", "cancelled", "all")
    val loader = rememberLoader(tab) { g.clinical.prescriptions(statuses[tab]) }
    val manage = session.can("prescriptions.manage")
    val scope = rememberCoroutineScope()
    Page("Prescriptions", onBack, actions = { if (manage) TextButton(newRx) { Text("New") } }) {
        if (!session.hasFeature("prescriptions")) { EmptyState("Not on your plan", "Prescriptions come with the Growth plan. See Billing."); return@Page }
        Segmented(listOf("Active", "Completed", "Cancelled", "All"), tab, { tab = it }, Modifier.fillMaxWidth())
        Loaded(loader, "Prescriptions") { list ->
            if (list.isEmpty()) EmptyState("No prescriptions", action = if (manage && tab == 0) ({ PtButton("New prescription", newRx) }) else null)
            list.forEach { rx -> RxCard(rx, modifier = Modifier.clickable { rx.customer?.let { openPatient(it.id) } }) {
                if (manage && rx.status == "active") Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    fun set(s: String) = scope.launch {
                        when (val r = g.clinical.setPrescriptionStatus(rx.id, s)) {
                            is ApiResult.Ok -> { toast(if (s == "completed") "Marked dispensed" else "Cancelled"); loader.set(list.map { if (it.id == rx.id) it.copy(status = s) else it }.filter { tab == 3 || it.status == statuses[tab] }) }
                            else -> toast(r.message)
                        }
                    }
                    TextButton({ set("completed") }) { Text("Mark completed") }
                    TextButton({ set("cancelled") }) { Text("Cancel", color = Pt.colors.red) }
                }
            } }
        }
    }
}

private class Line { var drug by mutableStateOf(""); var dose by mutableStateOf(""); var freq by mutableStateOf(""); var duration by mutableStateOf(""); var qty by mutableStateOf("") }

private val FREQUENCIES = listOf("OD", "BD", "TDS", "QID", "PRN", "Nocte", "Stat")

/** Write a prescription; DUR warnings show as drugs are typed and the server asks to confirm severe ones. */
@Composable
fun NewPrescriptionScreen(g: AppGraph, patient: CustomerLite?, onBack: () -> Unit, onSaved: (String) -> Unit, toast: (String) -> Unit) {
    var picked by remember { mutableStateOf(patient) }
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var prescriber by remember { mutableStateOf("") }
    var reg by remember { mutableStateOf("") }
    var diagnosis by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    val lines = remember { mutableStateListOf(Line()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var severe by remember { mutableStateOf<List<Dur.Warning>?>(null) }
    val scope = rememberCoroutineScope()
    val c = Pt.colors

    // Allergies and active medicines of a known patient, for the live check.
    val file = picked?.let { p -> rememberLoader(p.id) { g.clinical.customer(p.id) } }
    val live = run {
        val f = (file?.value as? co.ke.pharmatrack.ui.Load.Ready)?.value
        val names = lines.map { it.drug }.filter { it.isNotBlank() }
        if (f == null || names.isEmpty()) emptyList()
        else Dur.check(names, f.customer.allergies, f.prescriptions.filter { it.status == "active" }.flatMap { rx -> rx.items.map { it.drugName } }, emptyList())
    }

    fun draft() = RxDraft(picked?.id, picked?.name ?: name, if (picked == null) phone.takeIf { it.isNotBlank() }?.let(Phone::normalizeKe) else null, prescriber, reg, diagnosis, notes,
        lines.filter { it.drug.isNotBlank() }.map { RxItem(it.drug, it.dose, it.freq, it.duration, it.qty.toIntOrNull()) })

    fun save(confirm: Boolean) = scope.launch {
        busy = true
        when (val r = g.clinical.savePrescription(draft(), confirm)) {
            is ApiResult.Ok -> when (val v = r.value) {
                is RxSave.NeedsConfirm -> severe = v.warnings
                is RxSave.Saved -> { toast(if (v.warnings.isEmpty()) "Prescription saved" else "Saved with ${v.warnings.size} warning${if (v.warnings.size == 1) "" else "s"}"); onSaved(v.rx.customer?.id ?: "") }
            }
            else -> error = r.message
        }
        busy = false
    }

    Page("New prescription", onBack) {
        CustomerPicker(g, picked, { picked = it }, name, { name = it }, phone, { phone = it }, title = "Patient")
        (file?.value as? co.ke.pharmatrack.ui.Load.Ready)?.value?.customer?.allergies?.takeIf { it.isNotBlank() }?.let { Text("Allergies: $it", color = c.red) }
        Text("Drugs", style = MaterialTheme.typography.titleMedium)
        lines.forEachIndexed { idx, l -> PtCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PtTextField(l.drug, { l.drug = it.take(120) }, "Drug and strength", Modifier.weight(1f))
                if (lines.size > 1) TextButton({ lines.removeAt(idx) }) { Text("Remove", color = c.red) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                PtTextField(l.dose, { l.dose = it.take(80) }, "Dose", Modifier.weight(1f))
                PtTextField(l.duration, { l.duration = it.take(80) }, "Duration", Modifier.weight(1f))
                PtTextField(l.qty, { l.qty = it.filter(Char::isDigit).take(5) }, "Qty", Modifier.weight(0.7f), keyboardType = KeyboardType.Number)
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                FREQUENCIES.forEach { f -> FilterChip(l.freq == f, { l.freq = if (l.freq == f) "" else f }, { Text(f) }) }
            }
        } }
        PtButton("Add another drug", { lines.add(Line()) }, kind = ButtonKind.Secondary)
        if (live.isNotEmpty()) PtCard(Modifier.fillMaxWidth()) {
            Text("Safety check", style = MaterialTheme.typography.titleSmall)
            live.forEach { w -> DurLine(w) }
            Text("Drug interactions are checked when you save.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
        PtTextField(prescriber, { prescriber = it.take(120) }, "Prescriber (optional)")
        PtTextField(reg, { reg = it.take(60) }, "Prescriber registration no. (optional)")
        PtTextField(diagnosis, { diagnosis = it.take(300) }, "Diagnosis (optional)")
        PtTextField(notes, { notes = it.take(1000) }, "Notes (optional)", singleLine = false)
        error?.let { Text(it, color = c.red) }
        PtButton("Save prescription", {
            error = when {
                picked == null && name.isBlank() -> "Enter the patient's name"
                picked == null && phone.isNotBlank() && Phone.keMobileError(phone) != null -> Phone.keMobileError(phone)
                lines.none { it.drug.isNotBlank() } -> "Add at least one drug"
                else -> null
            }
            if (error == null && !busy) save(false)
        }, Modifier.fillMaxWidth(), loading = busy)
    }
    severe?.let { ws -> AlertDialog(onDismissRequest = { severe = null }, title = { Text("Review safety warnings") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) { ws.forEach { DurLine(it) }; Text("Save anyway only if the prescriber has confirmed.", color = c.textSecondary) }
    }, confirmButton = { TextButton({ severe = null; save(true) }) { Text("Save anyway", color = c.red) } }, dismissButton = { TextButton({ severe = null }) { Text("Go back") } }) }
}

@Composable
private fun DurLine(w: Dur.Warning) = Row(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.Top) {
    StatusBadge(w.severity.replaceFirstChar(Char::uppercase), when (w.severity) { "severe" -> Tone.Danger; "moderate" -> Tone.Warning; else -> Tone.Neutral })
    Text(w.message, Modifier.weight(1f))
}

