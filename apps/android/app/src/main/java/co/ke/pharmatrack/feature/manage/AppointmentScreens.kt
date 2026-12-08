package co.ke.pharmatrack.feature.manage

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import co.ke.pharmatrack.domain.Words
import co.ke.pharmatrack.designsystem.PtSwitch

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.manage.Appointment
import co.ke.pharmatrack.data.manage.Booking
import co.ke.pharmatrack.data.manage.CallItem
import co.ke.pharmatrack.data.manage.CustomerLite
import co.ke.pharmatrack.data.manage.Service
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.net.getOrNull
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
import co.ke.pharmatrack.domain.Nairobi
import co.ke.pharmatrack.domain.Phone
import co.ke.pharmatrack.feature.stock.DateField
import co.ke.pharmatrack.ui.Confirm
import co.ke.pharmatrack.ui.Loaded
import co.ke.pharmatrack.ui.rememberLoader
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

// ── Shared bits ──

private val HM = DateTimeFormatter.ofPattern("HH:mm")
private val DAY_LABEL = DateTimeFormatter.ofPattern("EEE d MMM")

fun nairobiOf(iso: String): OffsetDateTime? = runCatching { Instant.parse(iso).atOffset(Nairobi.OFFSET) }.getOrNull()
    ?: runCatching { OffsetDateTime.parse(iso).withOffsetSameInstant(Nairobi.OFFSET) }.getOrNull()
fun timeOf(iso: String) = nairobiOf(iso)?.format(HM) ?: ""
fun todayNairobi(): LocalDate = Instant.now().atOffset(Nairobi.OFFSET).toLocalDate()
fun dayLabel(d: LocalDate): String = when (d) {
    todayNairobi() -> "Today"; todayNairobi().plusDays(1) -> "Tomorrow"; todayNairobi().minusDays(1) -> "Yesterday"; else -> d.format(DAY_LABEL)
}

val STATUS_LABEL = mapOf("scheduled" to "Scheduled", "confirmed" to "Confirmed", "completed" to "Completed", "cancelled" to "Cancelled", "no_show" to "No-show")
@Composable
fun ApptStatus(s: String) = StatusBadge(STATUS_LABEL[s] ?: s, when (s) { "confirmed" -> Tone.Success; "cancelled" -> Tone.Danger; "no_show" -> Tone.Warning; else -> Tone.Neutral })

/** Open the dialer / WhatsApp for a Kenyan number. */
fun call(context: android.content.Context, phone: String) = runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Phone.normalizeKe(phone)))) }
fun whatsapp(context: android.content.Context, phone: String, text: String = "") =
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + Phone.normalizeKe(phone).removePrefix("+") + if (text.isNotEmpty()) "?text=" + Uri.encode(text) else ""))) }

/** A booking form's starting values: new, next dose, or a reschedule of [rescheduleId]. */
data class BookPrefill(val customer: CustomerLite? = null, val service: String? = null, val serviceLabel: String? = null, val atIso: String? = null,
                       val parentId: String? = null, val rescheduleId: String? = null, val durationMinutes: Int = 15, val notes: String? = null) : java.io.Serializable

// ── Appointments tab ──

private enum class ApptRange(val label: String) { Today("Today"), Upcoming("Upcoming"), Past("Past") }

@Composable
fun AppointmentsScreen(g: AppGraph, session: SessionState, onBack: (() -> Unit)?, book: (BookPrefill?) -> Unit, openCallList: () -> Unit, openCustomer: (String) -> Unit, toast: (String) -> Unit) {
    var range by remember { mutableStateOf(ApptRange.Today) }
    var status by remember { mutableStateOf("all") }
    var q by remember { mutableStateOf("") }
    var branch by remember { mutableStateOf(defaultBranch(session)) }
    val loader = rememberLoader(range, status, q, branch) {
        if (q.isNotBlank()) delay(300)
        val start = todayNairobi().atStartOfDay().toInstant(Nairobi.OFFSET)
        val tomorrow = start.plusSeconds(86_400)
        val (from, to) = when (range) {
            ApptRange.Today -> start.toString() to tomorrow.minusMillis(1).toString()
            ApptRange.Upcoming -> tomorrow.toString() to "2100-01-01T00:00:00Z"
            ApptRange.Past -> "1970-01-01T00:00:00Z" to start.toString()
        }
        g.clinical.appointments(from, to, status, if (q.trim().length >= 2) q else "", branch)
    }
    var selected by remember { mutableStateOf<Appointment?>(null) }
    var nextDose by remember { mutableStateOf<Pair<Appointment, String>?>(null) }
    val manage = session.can("appointments.manage")
    val c = Pt.colors
    val body: @Composable () -> Unit = body@{
        if (!session.hasFeature("appointments")) { EmptyState("Appointments aren't on your plan", "Ask the account owner to upgrade to unlock booking and reminders."); return@body }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            if (manage) PtButton("Book", { book(null) })
            if (manage) PtButton("Clients to call", openCallList, kind = ButtonKind.Secondary)
        }
        PtTextField(q, { q = it }, "Search customer name or phone", imeAction = androidx.compose.ui.text.input.ImeAction.Search)
        Segmented(ApptRange.entries.map { it.label }, range.ordinal, { range = ApptRange.entries[it] }, Modifier.fillMaxWidth())
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            (listOf("all" to "All") + STATUS_LABEL.toList()).forEach { (k, l) -> FilterChip(status == k, { status = k }, { Text(l) }) }
        }
        BranchChips(session, branch) { branch = it }
        Loaded(loader, "Appointments") { list ->
            if (list.isEmpty()) EmptyState(if (status != "all" || q.isNotBlank()) "Nothing matches these filters" else "No ${range.label.lowercase()} appointments",
                action = if (manage && range != ApptRange.Past && status == "all" && q.isBlank()) ({ PtButton("Book appointment", { book(null) }) }) else null)
            val ordered = list.sortedBy { it.scheduledAt }.let { if (range == ApptRange.Past) it.reversed() else it }
            ordered.groupBy { nairobiOf(it.scheduledAt)?.toLocalDate() }.forEach { (day, items) ->
                Text("${day?.let(::dayLabel) ?: ""} · ${items.size} appointment${if (items.size == 1) "" else "s"}", color = c.textSecondary, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = Space.sm))
                items.forEach { a -> PtCard(Modifier.fillMaxWidth().clickable { selected = a }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(timeOf(a.scheduledAt), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(end = Space.md))
                        Column(Modifier.weight(1f)) {
                            Text(a.customer?.name ?: "Walk-in customer", style = MaterialTheme.typography.titleSmall)
                            Text(listOfNotNull(a.serviceLabel ?: a.service, a.assignee?.let { "with $it" }).joinToString(" · "), color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                        }
                        ApptStatus(a.status)
                    }
                } }
            }
            selected?.let { a -> ApptActions(g, a, manage, onDismiss = { selected = null }, onChanged = { updated, due ->
                selected = null
                loader.set(list.map { if (it.id == updated.id) updated else it }.filter { status == "all" || it.status == status })
                toast("Marked ${STATUS_LABEL[updated.status]?.lowercase() ?: updated.status}")
                if (due != null) nextDose = updated to due
            }, reschedule = { selected = null; book(BookPrefill(customer = a.customer, service = a.service, serviceLabel = a.serviceLabel, atIso = a.scheduledAt,
                rescheduleId = a.id, durationMinutes = a.durationMinutes, notes = a.notes)) }, openCustomer = openCustomer, toast = toast) }
            nextDose?.let { (a, due) ->
                AlertDialog(onDismissRequest = { nextDose = null }, title = { Text("Book the next dose?") }, text = {
                    Text("${a.serviceLabel ?: a.service ?: "This service"} repeats. The next dose for ${a.customer?.name ?: "this customer"} is due ${nairobiOf(due)?.toLocalDate()?.let(::dayLabel) ?: due.take(10)}.")
                }, confirmButton = { TextButton({ nextDose = null; book(BookPrefill(customer = a.customer, service = a.service, serviceLabel = a.serviceLabel, atIso = due, parentId = a.id)) }) { Text("Book it") } },
                    dismissButton = { TextButton({ nextDose = null }) { Text("Not now") } })
            }
        }
    }
    if (onBack != null) Page("Appointments", onBack, refreshing = loader.refreshing, onRefresh = loader::reload) { body() }
    else co.ke.pharmatrack.ui.Refreshable(loader.refreshing, loader::reload, Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Space.lg).widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text("Appointments", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() }); body()
        }
    }
}

@Composable
private fun ApptActions(g: AppGraph, a: Appointment, manage: Boolean, onDismiss: () -> Unit, onChanged: (Appointment, String?) -> Unit, reschedule: () -> Unit,
                        openCustomer: (String) -> Unit, toast: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var confirmCancel by remember { mutableStateOf(false) }
    fun set(status: String) = scope.launch {
        busy = true
        when (val r = g.clinical.updateAppointment(a.id, status = status)) { is ApiResult.Ok -> onChanged(r.value.first, r.value.second); else -> toast(r.message) }
        busy = false
    }
    val terminal = a.status in setOf("completed", "cancelled", "no_show")
    AlertDialog(onDismissRequest = onDismiss, title = { Text(a.customer?.name ?: "Walk-in customer") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text("${nairobiOf(a.scheduledAt)?.let { dayLabel(it.toLocalDate()) + " at " + it.format(HM) } ?: ""} · ${a.durationMinutes} min")
            Text(listOfNotNull(a.serviceLabel ?: a.service, a.assignee?.let { "with $it" }).joinToString(" · "), color = Pt.colors.textSecondary)
            ApptStatus(a.status)
            a.notes?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            a.customer?.phone?.let { p -> Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                PtButton("Call", { call(context, p) }, kind = ButtonKind.Secondary); PtButton("WhatsApp", { whatsapp(context, p) }, kind = ButtonKind.Secondary)
            } }
            a.customer?.let { cu -> TextButton({ onDismiss(); openCustomer(cu.id) }) { Text("Open patient file") } }
            if (manage && !terminal) {
                if (a.status == "scheduled") PtButton("Confirm", { set("confirmed") }, Modifier.fillMaxWidth(), loading = busy)
                PtButton("Mark completed", { set("completed") }, Modifier.fillMaxWidth(), loading = busy)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    PtButton("Reschedule", reschedule, Modifier.weight(1f), kind = ButtonKind.Secondary)
                    PtButton("No-show", { set("no_show") }, Modifier.weight(1f), kind = ButtonKind.Secondary)
                }
                TextButton({ confirmCancel = true }) { Text("Cancel appointment", color = Pt.colors.red) }
            }
        }
    }, confirmButton = { TextButton(onDismiss) { Text("Close") } })
    if (confirmCancel) Confirm("Cancel this appointment?", "The customer won't get a reminder.", "Cancel appointment", danger = true, onConfirm = { set("cancelled") }, onDismiss = { confirmCancel = false })
}

// ── Booking / reschedule ──

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        PtTextField(value, {}, label, placeholder = "Choose a time")
        Box(Modifier.matchParentSize().clickable { open = true })
    }
    if (open) {
        val parts = value.split(":").mapNotNull { it.toIntOrNull() }
        val state = rememberTimePickerState(parts.getOrElse(0) { 9 }, parts.getOrElse(1) { 0 }, is24Hour = true)
        AlertDialog(onDismissRequest = { open = false }, text = { TimePicker(state) },
            confirmButton = { TextButton({ onChange("%02d:%02d".format(state.hour, state.minute)); open = false }) { Text("OK") } },
            dismissButton = { TextButton({ open = false }) { Text("Cancel") } })
    }
}

@Composable
fun BookScreen(g: AppGraph, session: SessionState, prefill: BookPrefill?, onBack: () -> Unit, onSaved: () -> Unit, toast: (String) -> Unit) {
    val p = prefill ?: BookPrefill()
    val resched = p.rescheduleId != null
    val start = p.atIso?.let(::nairobiOf)
    var customer by remember { mutableStateOf(p.customer) }
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var service by remember { mutableStateOf(p.service) }
    var date by remember { mutableStateOf((start?.toLocalDate() ?: todayNairobi()).toString()) }
    var time by remember { mutableStateOf(start?.format(HM) ?: "09:00") }
    var duration by remember { mutableStateOf(p.durationMinutes.toString()) }
    var notes by remember { mutableStateOf(p.notes ?: "") }
    var optIn by remember { mutableStateOf(p.customer?.remindersOptIn ?: true) }
    var branch by remember { mutableStateOf(defaultBranch(session) ?: session.me?.branches?.firstOrNull()?.id) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val services = rememberLoader(Unit) { g.clinical.services() }
    val scope = rememberCoroutineScope()
    val c = Pt.colors
    Page(if (resched) "Reschedule" else if (p.parentId != null) "Book next dose" else "Book appointment", onBack) {
        if (resched) Text(customer?.name ?: "Walk-in customer", style = MaterialTheme.typography.titleMedium)
        else CustomerPicker(g, customer, onPick = { customer = it; optIn = it?.remindersOptIn ?: true }, name, { name = it }, phone, { phone = it }, email, { email = it })
        if (!resched) Loaded(services, "Services") { list ->
            if (service == null && list.isNotEmpty()) LaunchedEffect(Unit) { service = list.first().slug }
            Text("Service", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                list.forEach { s -> FilterChip(service == s.slug, { service = s.slug }, { Text(s.label + (s.recurrenceWeeks?.let { " · every $it wk" } ?: "")) }) }
                if (list.none { it.slug == service } && service != null) FilterChip(true, {}, { Text(p.serviceLabel ?: service!!) })
            }
            if (list.isEmpty()) Text("No services yet — add them in Services.", color = c.textSecondary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            DateField(date, { date = it }, "Date", Modifier.weight(1f), min = if (resched) null else todayNairobi())
            TimeField(time, { time = it }, "Time", Modifier.weight(1f))
        }
        PtTextField(duration, { duration = it.filter(Char::isDigit).take(3) }, "Duration (minutes)", keyboardType = KeyboardType.Number)
        PtTextField(notes, { notes = it.take(1000) }, "Notes (optional)", singleLine = false)
        if (!resched) {
            if ((session.me?.branches?.size ?: 0) > 1 && session.me?.branchLocked != true) {
                Text("Branch", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    session.me!!.branches.forEach { b -> FilterChip(branch == b.id, { branch = b.id }, { Text(b.name) }) }
                }
            }
            PtCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Send appointment reminders", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall); PtSwitch("Send appointment reminders", optIn, { optIn = it }) }
                Text("The day before, the customer gets an email reminder (if they have an email address) and appears on your team's “Clients to call” list.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
        error?.let { Text(it, color = c.red) }
        PtButton(if (resched) "Save new time" else "Book appointment", {
            val mins = duration.toIntOrNull()
            val at = runCatching { OffsetDateTime.of(LocalDate.parse(date), java.time.LocalTime.parse(time), Nairobi.OFFSET).toString() }.getOrNull()
            error = when {
                at == null -> "Choose the date and time"
                mins == null || mins !in 1..480 -> "Duration must be 1–480 minutes"
                !resched && customer == null && name.isBlank() -> "Enter the customer's name"
                !resched && customer == null && phone.isNotBlank() && Phone.keMobileError(phone) != null -> Phone.keMobileError(phone)
                !resched && service == null -> "Choose a service"
                !resched && branch == null -> "Choose a branch"
                else -> null
            }
            if (error != null || busy) return@PtButton
            scope.launch {
                busy = true
                val r = if (resched) g.clinical.updateAppointment(p.rescheduleId!!, scheduledAtIso = at, durationMinutes = mins, notes = notes)
                else g.clinical.book(Booking(customer?.id, customer?.name ?: name, if (customer == null) Phone.normalizeKe(phone).takeIf { phone.isNotBlank() } else null,
                    email.takeIf { customer == null }, branch!!, service!!, services.value.let { (it as? co.ke.pharmatrack.ui.Load.Ready)?.value }?.firstOrNull { it.slug == service }?.label ?: p.serviceLabel,
                    at!!, mins!!, notes, optIn, p.parentId))
                busy = false
                when (r) { is ApiResult.Ok -> { toast(if (resched) "Rescheduled" else "Appointment booked"); onSaved() }; else -> error = r.message }
            }
        }, Modifier.fillMaxWidth(), loading = busy)
    }
}

/** Search existing customers or type a new one's details. */
@Composable
fun CustomerPicker(g: AppGraph, picked: CustomerLite?, onPick: (CustomerLite?) -> Unit, name: String, onName: (String) -> Unit, phone: String, onPhone: (String) -> Unit,
                   email: String? = null, onEmail: ((String) -> Unit)? = null, title: String = "Customer") {
    val c = Pt.colors
    Text(title, style = MaterialTheme.typography.labelLarge)
    if (picked != null) {
        PtCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(picked.name, style = MaterialTheme.typography.titleSmall); picked.phone?.let { Text(it, color = c.textSecondary) } }
                TextButton({ onPick(null) }) { Text("Change") }
            }
        }
        return
    }
    var q by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<CustomerLite>>(emptyList()) }
    LaunchedEffect(q) { if (q.trim().length < 2) { results = emptyList(); return@LaunchedEffect }; delay(300); results = g.clinical.searchCustomers(q).getOrNull() ?: emptyList() }
    PtTextField(q, { q = it }, "Find an existing customer (name or phone)")
    results.forEach { r -> PtCard(Modifier.fillMaxWidth().clickable { onPick(r) }) { Text(r.name, style = MaterialTheme.typography.titleSmall); r.phone?.let { Text(it, color = c.textSecondary) } } }
    Text("Or a new customer", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
    PtTextField(name, onName, "Full name")
    PtTextField(phone, onPhone, "Phone (e.g. 0712 345 678)", keyboardType = KeyboardType.Phone, error = phone.takeIf { it.length >= 9 }?.let(Phone::keMobileError))
    if (email != null && onEmail != null) PtTextField(email, onEmail, "Email (optional)", keyboardType = KeyboardType.Email)
}

// ── Clients to call ──

@Composable
fun CallListScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, toast: (String) -> Unit) {
    var branch by remember { mutableStateOf(defaultBranch(session)) }
    var day by remember { mutableIntStateOf(0) }
    val loader = rememberLoader(branch) { g.clinical.callList(branch).also { r -> (r as? ApiResult.Ok)?.let { runCatching { g.notifier.updateCalls(it.value) } } } }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = Pt.colors
    Page("Clients to call", onBack) {
        Text("Remind customers about tomorrow's appointments. Customers who turned reminders off aren't listed.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        BranchChips(session, branch) { branch = it }
        Loaded(loader, "The call list") { l ->
            Segmented(listOf("Today (${l.today.size})", "Tomorrow (${l.tomorrow.size})"), day, { day = it }, Modifier.fillMaxWidth())
            val items = if (day == 0) l.today else l.tomorrow
            if (items.isEmpty()) EmptyState("Nobody to call", if (day == 0) "No appointments today." else "No appointments tomorrow.")
            items.forEach { i -> CallCard(i, onCall = { i.phone?.let { call(context, it) } }, onWhatsapp = { i.phone?.let { p ->
                whatsapp(context, p, "Hello ${i.customer.substringBefore(' ')}, this is a reminder of your ${i.service ?: "appointment"} ${if (day == 0) "today" else "tomorrow"} at ${timeOf(i.scheduledAt)}.") } },
                onOutcome = { outcome -> scope.launch {
                    when (val r = g.clinical.markContact(i.id, outcome)) {
                        is ApiResult.Ok -> { val now = Instant.now().toString(); val upd: (CallItem) -> CallItem = { if (it.id == i.id) it.copy(outcome = outcome, contactedAt = outcome?.let { now }) else it }
                            val next = l.copy(today = l.today.map(upd), tomorrow = l.tomorrow.map(upd))
                            loader.set(next); runCatching { g.notifier.updateCalls(next) } }
                        else -> toast(r.message)
                    }
                } }) }
        }
    }
}

@Composable
private fun CallCard(i: CallItem, onCall: () -> Unit, onWhatsapp: () -> Unit, onOutcome: (String?) -> Unit) {
    val c = Pt.colors
    PtCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(i.customer, style = MaterialTheme.typography.titleSmall)
                Text(listOfNotNull(timeOf(i.scheduledAt), i.service, i.assignee?.let { "with $it" }, i.branch).joinToString(" · "), color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                Text(i.phone ?: "No phone number", color = if (i.phone == null) c.red else c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            when (i.outcome) { "called" -> StatusBadge("Called", Tone.Success); "no_answer" -> StatusBadge("No answer", Tone.Warning) }
        }
        if (i.phone != null) Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            PtButton("Call", onCall, kind = ButtonKind.Secondary); PtButton("WhatsApp", onWhatsapp, kind = ButtonKind.Secondary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            if (i.outcome == null) { TextButton({ onOutcome("called") }) { Text("Mark called") }; TextButton({ onOutcome("no_answer") }) { Text("No answer") } }
            else TextButton({ onOutcome(null) }) { Text("Undo") }
        }
    }
}

// ── Services ──

@Composable
fun ServicesScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, toast: (String) -> Unit) {
    val loader = rememberLoader(Unit) { g.clinical.services(includeInactive = true) }
    var editing by remember { mutableStateOf<Service?>(null) }
    var adding by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val manage = session.can("appointment_services.manage")
    val c = Pt.colors
    Page("Services", onBack) {
        Text("What customers can book. A repeat interval (e.g. Depo-Provera every 12 weeks) suggests the next dose when a visit is completed.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        if (manage) PtButton("Add service", { adding = true })
        Loaded(loader, "Services") { list ->
            if (list.isEmpty()) EmptyState("No services yet")
            list.forEach { s -> PtCard(Modifier.fillMaxWidth().clickable(enabled = manage) { editing = s }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(s.label, style = MaterialTheme.typography.titleSmall); Text(s.recurrenceWeeks?.let { "Repeats every ${Words.count(it, "week")}" } ?: "One-off", color = c.textSecondary, style = MaterialTheme.typography.bodySmall) }
                    if (!s.active) StatusBadge("Off", Tone.Neutral)
                }
            } }
        }
        if (adding || editing != null) ServiceDialog(editing, onDismiss = { adding = false; editing = null }, onSave = { label, weeks, active ->
            scope.launch {
                val e = editing
                val r = if (e == null) g.clinical.addService(label, weeks) else g.clinical.updateService(e.id, label, weeks, clearWeeks = weeks == null, active = active)
                when (r) { is ApiResult.Ok -> { adding = false; editing = null; toast("Saved"); loader.reload() }; else -> toast(r.message) }
            }
        }, onDelete = editing?.let { e -> { scope.launch {
            when (val r = g.clinical.deleteService(e.id)) { is ApiResult.Ok -> { editing = null; toast(if (r.value) "Switched off — appointments already use it" else "Deleted"); loader.reload() }; else -> toast(r.message) }
        } } })
    }
}

@Composable
private fun ServiceDialog(s: Service?, onDismiss: () -> Unit, onSave: (String, Int?, Boolean) -> Unit, onDelete: (() -> Unit)?) {
    var label by remember { mutableStateOf(s?.label ?: "") }
    var weeks by remember { mutableStateOf(s?.recurrenceWeeks?.toString() ?: "") }
    var active by remember { mutableStateOf(s?.active ?: true) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (s == null) "Add service" else "Edit service") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            PtTextField(label, { label = it.take(80) }, "Service name")
            PtTextField(weeks, { weeks = it.filter(Char::isDigit).take(3) }, "Repeats every … weeks (empty = one-off)", keyboardType = KeyboardType.Number)
            if (s != null) Row(verticalAlignment = Alignment.CenterVertically) { Text("Can be booked", Modifier.weight(1f)); PtSwitch("Can be booked", active, { active = it }) }
            if (onDelete != null) TextButton(onDelete) { Text("Delete", color = Pt.colors.red) }
            error?.let { Text(it, color = Pt.colors.red) }
        }
    }, confirmButton = { TextButton({
        val w = weeks.toIntOrNull()
        error = when { label.isBlank() -> "Service name is required"; weeks.isNotEmpty() && (w == null || w !in 1..260) -> "Weeks must be 1–260"; else -> null }
        if (error == null) onSave(label, w, active)
    }) { Text("Save") } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}
