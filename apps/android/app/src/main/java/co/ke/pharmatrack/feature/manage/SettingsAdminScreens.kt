package co.ke.pharmatrack.feature.manage

import co.ke.pharmatrack.designsystem.PtSwitch

import android.content.Intent
import android.net.Uri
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.manage.BranchRow
import co.ke.pharmatrack.data.manage.Device
import co.ke.pharmatrack.data.manage.DeviceRequest
import co.ke.pharmatrack.data.manage.Org
import co.ke.pharmatrack.data.manage.PayMethods
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.repo.SessionState
import co.ke.pharmatrack.designsystem.ButtonKind
import co.ke.pharmatrack.designsystem.EmptyState
import co.ke.pharmatrack.designsystem.MoneyText
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.PtButton
import co.ke.pharmatrack.designsystem.PtCard
import co.ke.pharmatrack.designsystem.PtTextField
import co.ke.pharmatrack.designsystem.Segmented
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.designsystem.StatusBadge
import co.ke.pharmatrack.designsystem.Tone
import co.ke.pharmatrack.domain.Money
import co.ke.pharmatrack.domain.Phone
import co.ke.pharmatrack.domain.Pin
import co.ke.pharmatrack.feature.stock.prettyDate
import co.ke.pharmatrack.feature.pos.plain
import co.ke.pharmatrack.ui.Confirm
import co.ke.pharmatrack.ui.Loaded
import co.ke.pharmatrack.ui.rememberLoader
import kotlinx.coroutines.launch

private val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

// ── My profile ──

@Composable
fun ProfileScreen(g: AppGraph, onBack: () -> Unit, toast: (String) -> Unit) {
    val loader = rememberLoader(Unit) { g.settingsAdmin.load() }
    var dialog by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val c = Pt.colors
    Page("My profile", onBack) {
        Loaded(loader, "Your profile") { s ->
            var name by remember(s) { mutableStateOf(s.profile.name) }
            var phone by remember(s) { mutableStateOf(s.profile.phone ?: "") }
            var error by remember { mutableStateOf<String?>(null) }
            var busy by remember { mutableStateOf(false) }
            PtCard(Modifier.fillMaxWidth()) {
                PtTextField(name, { name = it.take(120) }, "Full name")
                PtTextField(phone, { phone = it }, "Phone (for PIN sign-in)", keyboardType = KeyboardType.Phone)
                error?.let { Text(it, color = c.red) }
                PtButton("Save", {
                    error = when { name.trim().length < 2 -> "Enter your full name"; phone.isNotBlank() && Phone.keMobileError(phone) != null -> Phone.keMobileError(phone); else -> null }
                    if (error != null) return@PtButton
                    scope.launch {
                        busy = true
                        when (val r = g.settingsAdmin.saveProfile(name, phone.takeIf { it.isNotBlank() }?.let(Phone::normalizeKe))) {
                            is ApiResult.Ok -> { toast("Profile saved"); g.session.load(); loader.reload() }
                            else -> error = r.message
                        }
                        busy = false
                    }
                }, loading = busy)
            }
            PtCard(Modifier.fillMaxWidth()) {
                Text("Till PIN", style = MaterialTheme.typography.titleSmall)
                Text(if (s.profile.hasPin) "You sign in at the till with your phone and PIN." else "No PIN yet. Set one to sign in at the till quickly.", color = c.textSecondary)
                PtButton(if (s.profile.hasPin) "Change PIN" else "Set PIN", { dialog = "pin" }, kind = ButtonKind.Secondary, enabled = s.profile.phone != null)
                if (s.profile.phone == null) Text("Add your phone number first.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            PtCard(Modifier.fillMaxWidth()) {
                Text("Password", style = MaterialTheme.typography.titleSmall)
                PtButton("Change password", { dialog = "password" }, kind = ButtonKind.Secondary)
            }
            when (dialog) {
                "pin" -> PinDialog(s.profile.hasPin, onDismiss = { dialog = null }) { pin, current -> scope.launch {
                    when (val r = g.settingsAdmin.setPin(pin, current)) { is ApiResult.Ok -> { dialog = null; toast("PIN saved"); loader.reload() }; else -> toast(r.message) }
                } }
                "password" -> PasswordDialog(onDismiss = { dialog = null }) { cur, next -> scope.launch {
                    when (val r = g.settingsAdmin.changePassword(cur, next)) { is ApiResult.Ok -> { dialog = null; toast("Password changed") }; else -> toast(r.message) }
                } }
            }
        }
    }
}

@Composable
private fun PinDialog(hasPin: Boolean, onDismiss: () -> Unit, onSave: (String, String?) -> Unit) {
    var current by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val digits = { s: String -> s.filter(Char::isDigit).take(4) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (hasPin) "Change PIN" else "Set PIN") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            if (hasPin) PtTextField(current, { current = digits(it) }, "Current PIN", keyboardType = KeyboardType.NumberPassword, password = true)
            PtTextField(pin, { pin = digits(it) }, "New 4-digit PIN", keyboardType = KeyboardType.NumberPassword, password = true)
            PtTextField(again, { again = digits(it) }, "New PIN again", keyboardType = KeyboardType.NumberPassword, password = true)
            if (hasPin) Text("Forgot it? Sign out and back in with your password, then set a new PIN without the old one.", color = Pt.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            error?.let { Text(it, color = Pt.colors.red) }
        }
    }, confirmButton = { TextButton({
        error = Pin.error(pin) ?: if (pin != again) "The two PINs don't match" else null
        if (error == null) onSave(pin, current.ifEmpty { null })
    }) { Text("Save") } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

@Composable
private fun PasswordDialog(onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var cur by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Change password") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            PtTextField(cur, { cur = it }, "Current password", password = true)
            PtTextField(next, { next = it }, "New password (8+ characters)", password = true)
            PtTextField(again, { again = it }, "New password again", password = true)
            error?.let { Text(it, color = Pt.colors.red) }
        }
    }, confirmButton = { TextButton({
        error = when { cur.isEmpty() -> "Enter your current password"; next.length < 8 -> "Use at least 8 characters"; next != again -> "The new passwords don't match"; else -> null }
        if (error == null) onSave(cur, next)
    }) { Text("Change") } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

// ── Organization ──

@Composable
fun OrganizationScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, toast: (String) -> Unit) {
    val loader = rememberLoader(Unit) { g.settingsAdmin.load() }
    val scope = rememberCoroutineScope()
    val c = Pt.colors
    Page("Pharmacy details", onBack) {
        if (!session.can("settings.organization")) { EmptyState("Not available", "Ask the owner to change the pharmacy's details."); return@Page }
        Loaded(loader, "Pharmacy details") { s ->
            val o = s.org ?: Org("", null, null, null, null, "80mm", "40x30mm")
            var name by remember(s) { mutableStateOf(o.name) }
            var reg by remember(s) { mutableStateOf(o.registration ?: "") }
            var phone by remember(s) { mutableStateOf(o.phone ?: "") }
            var email by remember(s) { mutableStateOf(o.email ?: "") }
            var address by remember(s) { mutableStateOf(o.address ?: "") }
            var paper by remember(s) { mutableStateOf(o.paperWidth) }
            var label by remember(s) { mutableStateOf(o.labelSize) }
            var error by remember { mutableStateOf<String?>(null) }
            var busy by remember { mutableStateOf(false) }
            PtTextField(name, { name = it.take(120) }, "Pharmacy name")
            PtTextField(reg, { reg = it.take(60) }, "PPB registration / licence no.")
            PtTextField(phone, { phone = it }, "Phone", keyboardType = KeyboardType.Phone)
            PtTextField(email, { email = it.trim() }, "Email", keyboardType = KeyboardType.Email)
            PtTextField(address, { address = it.take(200) }, "Address", singleLine = false)
            Text("Receipt paper (web and shared printers)", style = MaterialTheme.typography.labelLarge)
            Segmented(listOf("58 mm", "80 mm"), if (paper == "58mm") 0 else 1, { paper = if (it == 0) "58mm" else "80mm" }, Modifier.fillMaxWidth())
            Text("Shelf label size", style = MaterialTheme.typography.labelLarge)
            Segmented(listOf("40×30 mm", "50×30 mm"), if (label == "50x30mm") 1 else 0, { label = if (it == 1) "50x30mm" else "40x30mm" }, Modifier.fillMaxWidth())
            Text("This phone's printer paper is set in Printer & scanner.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            error?.let { Text(it, color = c.red) }
            PtButton("Save", {
                error = when { name.trim().length < 2 -> "Enter the pharmacy's name"; email.isNotBlank() && !EMAIL.matches(email) -> "Enter a valid email"; else -> null }
                if (error != null) return@PtButton
                scope.launch {
                    busy = true
                    when (val r = g.settingsAdmin.saveOrg(Org(name, reg, phone, email, address, paper, label))) { is ApiResult.Ok -> { toast("Saved"); g.session.load() }; else -> error = r.message }
                    busy = false
                }
            }, Modifier.fillMaxWidth(), loading = busy)
        }
    }
}

// ── Branches ──

@Composable
fun BranchesScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, toast: (String) -> Unit) {
    val loader = rememberLoader(Unit) { g.settingsAdmin.load() }
    var editing by remember { mutableStateOf<BranchRow?>(null) }
    var adding by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val canAdd = session.can("settings.organization")
    val canEdit = session.can("branches.manage")
    val c = Pt.colors
    Page("Branches", onBack) {
        if (canAdd) PtButton("Add branch", { adding = true })
        Loaded(loader, "Branches") { s ->
            s.branches.forEach { b -> PtCard(Modifier.fillMaxWidth().clickable(enabled = canEdit) { editing = b }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(b.name, style = MaterialTheme.typography.titleSmall); Text(listOfNotNull(b.address, b.phone).joinToString(" · ").ifEmpty { "No address" }, color = c.textSecondary, style = MaterialTheme.typography.bodySmall) }
                    if (!b.active) StatusBadge("Closed", Tone.Neutral)
                }
            } }
            if (adding || editing != null) BranchDialog(editing, onDismiss = { adding = false; editing = null }) { name, addr, phone, active ->
                scope.launch {
                    val e = editing
                    val r = if (e == null) g.settingsAdmin.addBranch(name, addr, phone) else g.settingsAdmin.updateBranch(e.id, name, addr, phone, active)
                    when (r) { is ApiResult.Ok -> { adding = false; editing = null; toast("Saved"); loader.reload(); g.session.load() }; else -> toast(r.message) }
                }
            }
        }
    }
}

@Composable
private fun BranchDialog(b: BranchRow?, onDismiss: () -> Unit, onSave: (String, String, String, Boolean) -> Unit) {
    var name by remember { mutableStateOf(b?.name ?: "") }
    var addr by remember { mutableStateOf(b?.address ?: "") }
    var phone by remember { mutableStateOf(b?.phone ?: "") }
    var active by remember { mutableStateOf(b?.active ?: true) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (b == null) "Add branch" else "Edit branch") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            PtTextField(name, { name = it.take(80) }, "Branch name")
            PtTextField(addr, { addr = it.take(200) }, "Address (shown on receipts)")
            PtTextField(phone, { phone = it }, "Phone (shown on receipts)", keyboardType = KeyboardType.Phone)
            if (b != null) Row(verticalAlignment = Alignment.CenterVertically) { Text("Open", Modifier.weight(1f)); PtSwitch("Open", active, { active = it }) }
            if (b == null) Text("Your plan sets how many branches you can have.", color = Pt.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            error?.let { Text(it, color = Pt.colors.red) }
        }
    }, confirmButton = { TextButton({ error = if (name.trim().length < 2) "Enter the branch name" else null; if (error == null) onSave(name, addr, phone, active) }) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

// ── Ways to pay ──

@Composable
fun PayMethodsScreen(g: AppGraph, onBack: () -> Unit, toast: (String) -> Unit) {
    val loader = rememberLoader(Unit) { g.settingsAdmin.payMethods() }
    val scope = rememberCoroutineScope()
    val c = Pt.colors
    Page("Ways to pay", onBack) {
        Loaded(loader, "Ways to pay") { m ->
            if (!m.canEdit) Text("Only the pharmacy owner can change these.", color = c.textSecondary)
            fun set(next: PayMethods) = scope.launch {
                when (val r = g.settingsAdmin.savePayMethods(next)) { is ApiResult.Ok -> { loader.set(next); g.pos.mpesaAvailability(); toast("Saved") }; else -> toast(r.message) }
            }
            PtCard(Modifier.fillMaxWidth()) {
                @Composable fun row(label: String, hint: String, on: Boolean, change: (Boolean) -> PayMethods) = Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(label); Text(hint, color = c.textSecondary, style = MaterialTheme.typography.bodySmall) }
                    PtSwitch(label, on, { set(change(it)) }, enabled = m.canEdit)
                }
                row("Cash", "Change is worked out at the till.", m.cash) { m.copy(cash = it) }
                row("M-Pesa", "Customer pays to your till or paybill; a payment prompt on their phone when set up.", m.mpesa) { m.copy(mpesa = it) }
                row("Card", "Marked as card; confirm on your card machine.", m.card) { m.copy(card = it) }
                row("Split", "Part cash, part M-Pesa.", m.split) { m.copy(split = it) }
                row("On credit", "Customer pays later. Staff need “Sell on credit”.", m.credit) { m.copy(credit = it) }
            }
            Text("Tills pick up changes when they next sync.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

// ── Devices ──

private fun deviceUse(d: Device) = when { d.purpose == "office" -> "Back office"; d.access == "all" -> "Till + back office"; else -> "Till" }

@Composable
fun DevicesScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, openIssues: () -> Unit, toast: (String) -> Unit) {
    val devices = rememberLoader(Unit) { g.settingsAdmin.devices() }
    val requests = rememberLoader(Unit) { g.settingsAdmin.deviceRequests() }
    val lock = rememberLoader(Unit) { g.settingsAdmin.deviceLock() }
    var approving by remember { mutableStateOf<DeviceRequest?>(null) }
    var editing by remember { mutableStateOf<Device?>(null) }
    val scope = rememberCoroutineScope()
    val c = Pt.colors
    Page("Devices", onBack) {
        if (!session.can("devices.manage")) { EmptyState("Not available", "Ask the owner for access to devices."); return@Page }
        Loaded(requests, "Device requests") { list ->
            if (list.isNotEmpty()) {
                Text("Waiting for approval", style = MaterialTheme.typography.titleMedium)
                list.forEach { r -> PtCard(Modifier.fillMaxWidth()) {
                    Text(r.name ?: "New device", style = MaterialTheme.typography.titleSmall)
                    Text(listOfNotNull(r.who?.let { w -> "$w${r.whoRole?.let { " ($it)" } ?: ""}" }, r.platform, r.code?.let { "code $it" }, "asked ${at(r.createdAt)}").joinToString(" · "),
                        color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        PtButton("Approve…", { approving = r })
                        PtButton("Decline", { scope.launch { when (val x = g.settingsAdmin.declineDevice(r.id)) { is ApiResult.Ok -> { toast("Declined"); requests.reload() }; else -> toast(x.message) } } }, kind = ButtonKind.Secondary)
                    }
                } }
            }
        }
        Loaded(lock, "Device lock") { l ->
            PtCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Only approved devices", style = MaterialTheme.typography.titleSmall)
                        Text("New phones and computers need approval before anyone but the owner can use them.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall) }
                    StatusBadge(if (l.enabled) "On" else "Off", if (l.enabled) Tone.Success else Tone.Neutral)
                }
                if (l.canEdit) {
                    var confirmOn by remember { mutableStateOf(false) }
                    fun save(enabled: Boolean, exempt: Boolean, approvers: String) = scope.launch {
                        when (val r = g.settingsAdmin.saveDeviceLock(enabled, exempt, approvers)) {
                            is ApiResult.Ok -> { toast(if (r.value > 0) "Saved — ${r.value} unapproved sign-in${if (r.value == 1) "" else "s"} ended" else "Saved"); lock.reload() }
                            else -> toast(r.message)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("Lock on", Modifier.weight(1f)); PtSwitch("Lock on", l.enabled, { if (it) confirmOn = true else save(false, l.managersExempt, l.approvers) }) }
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("Managers may use any device", Modifier.weight(1f)); PtSwitch("Managers may use any device", l.managersExempt, { save(l.enabled, it, l.approvers) }) }
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("Managers may approve devices", Modifier.weight(1f)); PtSwitch("Managers may approve devices", l.approvers == "owner_managers", { save(l.enabled, l.managersExempt, if (it) "owner_managers" else "owner") }) }
                    if (l.androidOld > 0) Text("${l.androidOld} phone${if (l.androidOld == 1) " has" else "s have"} an old app version that can't ask for approval — update them first.", color = c.amber, style = MaterialTheme.typography.bodySmall)
                    if (confirmOn) Confirm("Turn the lock on?", if (l.unapprovedIfOn > 0) "${l.unapprovedIfOn} person${if (l.unapprovedIfOn == 1) " is" else "s are"} signed in on unapproved devices and will be signed out until you approve them." else "Nobody will be signed out.",
                        "Turn on", onConfirm = { save(true, l.managersExempt, l.approvers) }, onDismiss = { confirmOn = false })
                } else Text("Only the owner can change this.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
        Text("Devices", style = MaterialTheme.typography.titleMedium)
        Loaded(devices, "Devices") { list ->
            val live = list.filter { it.revokedAt == null }
            if (live.isEmpty()) EmptyState("No devices yet")
            live.forEach { d -> PtCard(Modifier.fillMaxWidth().clickable { editing = d }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(d.name + (d.code?.let { " · $it" } ?: ""), style = MaterialTheme.typography.titleSmall)
                        Text(listOfNotNull(deviceUse(d), d.branch, d.platform?.let { p -> p + (d.version?.let { " $it" } ?: "") }, d.lastSync?.let { "synced ${at(it)}" }).joinToString(" · "),
                            color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                    }
                    if (d.openIssues > 0) StatusBadge("${d.openIssues} issue${if (d.openIssues == 1) "" else "s"}", Tone.Warning, Modifier.clickable(onClick = openIssues))
                }
            } }
        }
    }
    approving?.let { r -> ApproveDialog(session, r, onDismiss = { approving = null }) { name, branch, purpose, duration, pin -> scope.launch {
        when (val x = g.settingsAdmin.approveDevice(r.id, name, branch, purpose, duration, pin)) { is ApiResult.Ok -> { approving = null; toast("Approved"); requests.reload(); devices.reload() }; else -> toast(x.message) }
    } } }
    editing?.let { d -> DeviceDialog(d, onDismiss = { editing = null }, onRename = { n -> scope.launch {
        when (val x = g.settingsAdmin.renameDevice(d.id, n)) { is ApiResult.Ok -> { editing = null; toast("Renamed"); devices.reload() }; else -> toast(x.message) }
    } }, onUse = { u -> scope.launch {
        when (val x = g.settingsAdmin.setDeviceUse(d.id, u)) { is ApiResult.Ok -> { editing = null; toast("Saved"); devices.reload() }; else -> toast(x.message) }
    } }, onRevoke = { scope.launch {
        when (val x = g.settingsAdmin.revokeDevice(d.id)) { is ApiResult.Ok -> { editing = null; toast("Removed — it's signed out"); devices.reload() }; else -> toast(x.message) }
    } }) }
}

@Composable
private fun ApproveDialog(session: SessionState, r: DeviceRequest, onDismiss: () -> Unit, onApprove: (String, String, String, String, String) -> Unit) {
    var name by remember { mutableStateOf(r.name ?: "") }
    val branches = session.me?.branches ?: emptyList()
    var branch by remember { mutableStateOf(r.branchId ?: defaultBranch(session) ?: branches.firstOrNull()?.id) }
    var purpose by remember { mutableStateOf("till") }
    var duration by remember { mutableStateOf("always") }
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Approve device") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            PtTextField(name, { name = it.take(60) }, "Device name (e.g. Front till)")
            if (branches.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                branches.forEach { b -> FilterChip(branch == b.id, { branch = b.id }, { Text(b.name) }) }
            }
            if (r.platform != "android") Segmented(listOf("Till", "Back office"), if (purpose == "office") 1 else 0, { purpose = if (it == 1) "office" else "till" }, Modifier.fillMaxWidth())
            Text("For how long", style = MaterialTheme.typography.labelLarge)
            Segmented(listOf("Today", "A week", "Always"), listOf("today", "week", "always").indexOf(duration), { duration = listOf("today", "week", "always")[it] }, Modifier.fillMaxWidth())
            PtTextField(pin, { pin = it.filter(Char::isDigit).take(8) }, "Your PIN", keyboardType = KeyboardType.NumberPassword, password = true)
            error?.let { Text(it, color = Pt.colors.red) }
        }
    }, confirmButton = { TextButton({
        error = when { name.trim().length < 2 -> "Give the device a name"; branch == null -> "Pick a branch"; pin.length < 4 -> "Enter your 4-digit PIN"; else -> null }
        if (error == null) onApprove(name, branch!!, purpose, duration, pin)
    }) { Text("Approve") } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

@Composable
private fun DeviceDialog(d: Device, onDismiss: () -> Unit, onRename: (String) -> Unit, onUse: (String) -> Unit, onRevoke: () -> Unit) {
    var name by remember { mutableStateOf(d.name) }
    var confirm by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(d.name) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            PtTextField(name, { name = it.take(60) }, "Name")
            TextButton({ if (name.trim().length >= 2) onRename(name) }) { Text("Save name") }
            Text("Used for", style = MaterialTheme.typography.labelLarge)
            val uses = if (d.platform == "android") listOf("till" to "Till", "all" to "Till + office") else listOf("till" to "Till", "office" to "Office", "all" to "Both")
            val cur = when { d.purpose == "office" -> "office"; d.access == "all" -> "all"; else -> "till" }
            Segmented(uses.map { it.second }, uses.indexOfFirst { it.first == cur }.coerceAtLeast(0), { onUse(uses[it].first) }, Modifier.fillMaxWidth())
            Text("Last seen ${at(d.lastSeen)}", color = Pt.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            TextButton({ confirm = true }) { Text("Remove device", color = Pt.colors.red) }
        }
    }, confirmButton = { TextButton(onDismiss) { Text("Close") } })
    if (confirm) Confirm("Remove ${d.name}?", "It's signed out now. Sales it hasn't synced stay on it until someone signs in again and syncs.", "Remove", danger = true, onConfirm = onRevoke, onDismiss = { confirm = false })
}

// ── Billing ──

private val STATUS_TEXT = mapOf("trialing" to ("Free trial" to Tone.Info), "active" to ("Active" to Tone.Success), "past_due" to ("Payment overdue" to Tone.Warning),
    "suspended" to ("Suspended" to Tone.Danger), "cancelled" to ("Cancelled" to Tone.Danger))

@Composable
fun BillingScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, toast: (String) -> Unit) {
    val loader = rememberLoader(Unit) { g.settingsAdmin.billing() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val c = Pt.colors
    Page("Billing", onBack) {
        if (!session.can("billing.manage")) { EmptyState("Not available", "Only the pharmacy owner can manage billing."); return@Page }
        Loaded(loader, "Billing") { b ->
            PtCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(b.planName ?: "No plan", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    (STATUS_TEXT[b.status] ?: ((b.status ?: "—") to Tone.Neutral)).let { (l, t) -> StatusBadge(l, t) }
                }
                b.priceCents?.let { p -> Text("${Money.formatKES(p)} / ${if (b.interval in setOf("annual", "yearly", "year")) "year" else "month"}", color = c.textSecondary) }
                val until = if (b.status == "trialing") b.trialEndsAt else b.periodEnd
                until?.let { u ->
                    val days = runCatching { java.time.Duration.between(java.time.Instant.now(), java.time.Instant.parse(u)).toDays() }.getOrNull()
                    Text((if (b.status == "trialing") "Trial ends " else "Paid until ") + prettyDate(u) + (days?.takeIf { it >= 0 }?.let { " · $it day${if (it == 1L) "" else "s"} left" } ?: ""), color = c.textSecondary)
                }
            }
            if (b.paystack) PtButton("Pay by card or M-Pesa", { scope.launch {
                busy = true
                when (val r = g.settingsAdmin.checkout()) { is ApiResult.Ok -> runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.value))) }; else -> toast(r.message) }
                busy = false
            } }, Modifier.fillMaxWidth(), loading = busy)
            b.paymentNumber?.let { num -> PtCard(Modifier.fillMaxWidth()) {
                Text("Paid by M-Pesa?", style = MaterialTheme.typography.titleSmall)
                Text("Send ${b.priceCents?.let(Money::formatKES) ?: "your plan's price"} via M-Pesa to $num, then enter the confirmation code. We'll confirm it shortly.", color = c.textSecondary)
                PtTextField(code, { code = it.uppercase().filter(Char::isLetterOrDigit).take(12) }, "M-Pesa confirmation code", placeholder = "e.g. QFT7X2ABCD")
                PtButton("I've paid", {
                    if (code.length < 4) { toast("Enter the M-Pesa confirmation code"); return@PtButton }
                    scope.launch { when (val r = g.settingsAdmin.claimPayment(code)) { is ApiResult.Ok -> { code = ""; toast("Thanks — we'll confirm your payment shortly"); loader.reload() }; else -> toast(r.message) } }
                }, kind = ButtonKind.Secondary)
            } }
            Text("Payments", style = MaterialTheme.typography.titleMedium)
            if (b.payments.isEmpty()) Text("No payments yet", color = c.textSecondary)
            b.payments.forEach { p -> PtCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(prettyDate(p.at)); Text(listOfNotNull(p.method?.let { if (it == "mpesa") "M-Pesa" else it.replaceFirstChar(Char::uppercase) }, p.reference).joinToString(" · "), color = c.textSecondary, style = MaterialTheme.typography.bodySmall) }
                    MoneyText(p.amountCents)
                }
                p.status?.let { s -> StatusBadge(when (s) { "pending" -> "Awaiting confirmation"; "confirmed", "completed", "paid", "succeeded" -> "Paid"; else -> s.replaceFirstChar(Char::uppercase) },
                    when (s) { "pending" -> Tone.Warning; "failed", "rejected" -> Tone.Danger; else -> Tone.Success }) }
            } }
        }
    }
}

// ── Receipt branding ──

/** What prints on receipts. Text and switches here; the logo is uploaded on the web and kept as is. */
@Composable
fun ReceiptBrandingScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, toast: (String) -> Unit) {
    val raw = session.me?.receipt?.get("settings") as? kotlinx.serialization.json.JsonObject
    val start = remember(raw) { co.ke.pharmatrack.domain.printing.ReceiptProfiles.normalize(raw?.plain()) }
    var s by remember(start) { mutableStateOf(start) }
    var header by remember(start) { mutableStateOf(start.headerLines.joinToString("\n")) }
    var footer by remember(start) { mutableStateOf(start.footerLines.joinToString("\n")) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val c = Pt.colors
    Page("Receipt", onBack) {
        if (!session.can("settings.organization")) { EmptyState("Not available", "Ask the owner to change how receipts look."); return@Page }
        PtTextField(s.displayName ?: "", { s = s.copy(displayName = it.take(60).ifEmpty { null }) }, "Name on receipts (empty = pharmacy name)")
        PtCard(Modifier.fillMaxWidth()) {
            Text("Show at the top", style = MaterialTheme.typography.titleSmall)
            @Composable fun sw(label: String, on: Boolean, set: (Boolean) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) { Text(label, Modifier.weight(1f)); PtSwitch(label, on, set) }
            sw("Branch name", s.showBranch) { s = s.copy(showBranch = it) }
            sw("Address", s.showAddress) { s = s.copy(showAddress = it) }
            sw("Phone", s.showPhone) { s = s.copy(showPhone = it) }
            sw("Email", s.showEmail) { s = s.copy(showEmail = it) }
            sw("Licence number", s.showLicence) { s = s.copy(showLicence = it) }
            if (s.logo != null) sw("Logo", s.printLogo) { s = s.copy(printLogo = it) }
        }
        PtTextField(s.kraPin ?: "", { s = s.copy(kraPin = it.uppercase().filter(Char::isLetterOrDigit).take(20).ifEmpty { null }) }, "KRA PIN (optional)")
        PtTextField(header, { header = it }, "Extra lines under the name (up to 2)", singleLine = false)
        PtCard(Modifier.fillMaxWidth()) {
            Text("On each sale", style = MaterialTheme.typography.titleSmall)
            @Composable fun sw(label: String, on: Boolean, set: (Boolean) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) { Text(label, Modifier.weight(1f)); PtSwitch(label, on, set) }
            sw("Who served", s.showCashier) { s = s.copy(showCashier = it) }
            sw("Customer name & phone", s.showCustomer) { s = s.copy(showCustomer = it) }
            sw("Unit prices", s.showUnitPrice) { s = s.copy(showUnitPrice = it) }
        }
        PtTextField(footer, { footer = it }, "Footer lines (up to 3)", singleLine = false)
        PtTextField(s.qrUrl ?: "", { s = s.copy(qrUrl = it.trim().take(300).ifEmpty { null }) }, "QR code link (https://… or tel:…)")
        if (s.qrUrl != null) PtTextField(s.qrCaption ?: "", { s = s.copy(qrCaption = it.take(48).ifEmpty { null }) }, "Words under the QR code")
        Text(if (s.logo != null) "Change the logo on the web: Settings → Receipt." else "Add a logo on the web: Settings → Receipt.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        error?.let { Text(it, color = c.red) }
        PtButton("Save", {
            val h = header.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val f = footer.lines().map { it.trim() }.filter { it.isNotEmpty() }
            error = when {
                h.size > 2 -> "Up to 2 extra lines at the top"
                f.size > 3 -> "Up to 3 footer lines"
                (h + f).any { it.length > 64 } -> "Keep each line under 64 characters"
                s.qrUrl != null && co.ke.pharmatrack.domain.printing.ReceiptProfiles.validQrUrl(s.qrUrl) == null -> "The QR link must start with https://, http:// or tel:"
                else -> null
            }
            if (error != null) return@PtButton
            scope.launch {
                busy = true
                when (val r = g.settingsAdmin.saveReceipt(s.copy(headerLines = h, footerLines = f), raw?.get("logo"))) {
                    is ApiResult.Ok -> { toast("Receipt saved — tills print it after they sync"); g.session.load() }
                    else -> error = r.message
                }
                busy = false
            }
        }, Modifier.fillMaxWidth(), loading = busy)
    }
}
