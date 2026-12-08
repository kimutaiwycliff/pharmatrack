package co.ke.pharmatrack.feature.manage

import co.ke.pharmatrack.designsystem.PtSwitch

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.manage.StaffMember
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
import co.ke.pharmatrack.domain.CapabilityCatalog
import co.ke.pharmatrack.domain.Phone
import co.ke.pharmatrack.domain.Pin
import co.ke.pharmatrack.feature.stock.prettyDate
import co.ke.pharmatrack.ui.Confirm
import co.ke.pharmatrack.ui.Loaded
import co.ke.pharmatrack.ui.rememberLoader
import kotlinx.coroutines.launch

private val ROLE_LABEL = mapOf("owner" to "Owner", "manager" to "Manager", "pharmacist" to "Pharmacist", "cashier" to "Cashier")
private val INVITE_ROLES = listOf("manager", "pharmacist", "cashier")

private fun statusOf(m: StaffMember): Pair<String, Tone> = when {
    m.banned && m.banReason == "banned" -> "Banned" to Tone.Danger
    m.banned -> "Suspended" to Tone.Warning
    !m.active -> "Inactive" to Tone.Neutral
    else -> "Active" to Tone.Success
}

@Composable
fun StaffScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, open: (StaffMember) -> Unit, openPermissions: () -> Unit, toast: (String) -> Unit) {
    val loader = rememberLoader(Unit) { g.staffAdmin.list() }
    var inviting by remember { mutableStateOf(false) }
    val c = Pt.colors
    Page("Staff", onBack, actions = { if (session.me?.role == "owner") TextButton(openPermissions) { Text("Roles") } }) {
        if (!session.can("staff.manage")) { EmptyState("Not available", "Ask the owner for access to staff."); return@Page }
        PtButton("Invite staff", { inviting = true })
        Loaded(loader, "Staff") { list ->
            if (list.isEmpty()) EmptyState("No staff yet")
            list.forEach { m -> PtCard(Modifier.fillMaxWidth().clickable { open(m) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(m.name, style = MaterialTheme.typography.titleSmall)
                        Text(listOfNotNull(ROLE_LABEL[m.role] ?: m.role, m.branchName ?: "All branches", m.phone).joinToString(" · "), color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                    }
                    statusOf(m).let { (l, t) -> StatusBadge(l, t) }
                }
            } }
        }
        if (inviting) InviteDialog(g, session, onDismiss = { inviting = false }, onDone = { inviting = false; toast("Invitation sent"); loader.reload() })
    }
}

@Composable
private fun BranchPicker(session: SessionState, branchId: String?, onPick: (String?) -> Unit) {
    val branches = session.me?.branches ?: emptyList()
    if (branches.size < 2) return
    Text("Branch", style = MaterialTheme.typography.labelLarge)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        FilterChip(branchId == null, { onPick(null) }, { Text("All branches") })
        branches.forEach { b -> FilterChip(branchId == b.id, { onPick(b.id) }, { Text(b.name) }) }
    }
}

@Composable
private fun RolePicker(role: String, owner: Boolean, onPick: (String) -> Unit) {
    // Managers may only add pharmacists and cashiers (the server refuses the rest).
    val roles = if (owner) INVITE_ROLES else INVITE_ROLES - "manager"
    Segmented(roles.map { ROLE_LABEL.getValue(it) }, roles.indexOf(role).coerceAtLeast(0), { onPick(roles[it]) }, Modifier.fillMaxWidth())
}

@Composable
private fun InviteDialog(g: AppGraph, session: SessionState, onDismiss: () -> Unit, onDone: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("cashier") }
    var branch by remember { mutableStateOf(session.me?.branches?.singleOrNull()?.id ?: defaultBranch(session)) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Invite staff") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            PtTextField(name, { name = it.take(120) }, "Full name")
            PtTextField(email, { email = it.trim() }, "Email", keyboardType = KeyboardType.Email)
            PtTextField(phone, { phone = it }, "Phone (for PIN sign-in)", keyboardType = KeyboardType.Phone)
            RolePicker(role, session.me?.role == "owner") { role = it }
            BranchPicker(session, branch) { branch = it }
            Text("They get an email with a link to set their password.", color = Pt.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            error?.let { Text(it, color = Pt.colors.red) }
        }
    }, confirmButton = { TextButton({
        error = when {
            name.trim().length < 2 -> "Enter their full name"
            !Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$").matches(email) -> "Enter a valid email"
            phone.isNotBlank() && Phone.keMobileError(phone) != null -> Phone.keMobileError(phone)
            else -> null
        }
        if (error != null || busy) return@TextButton
        scope.launch { busy = true; when (val r = g.staffAdmin.invite(email, name, role, branch, phone.takeIf { it.isNotBlank() })) { is ApiResult.Ok -> onDone(); else -> error = r.message }; busy = false }
    }) { Text("Send invite") } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

/** One staff member: role, branch, phone, PIN, password, suspend, remove. */
@Composable
fun StaffMemberScreen(g: AppGraph, session: SessionState, start: StaffMember, onBack: () -> Unit, toast: (String) -> Unit) {
    var m by remember { mutableStateOf(start) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val owner = session.me?.role == "owner"
    val editable = m.role != "owner" && (owner || m.role !in setOf("manager"))
    val c = Pt.colors
    fun save(msg: String, local: StaffMember, call: suspend () -> ApiResult<Unit>) = scope.launch {
        busy = true
        when (val r = call()) { is ApiResult.Ok -> { m = local; dialog = null; toast(msg) }; else -> toast(r.message) }
        busy = false
    }
    Page(m.name, onBack) {
        Text(listOfNotNull(ROLE_LABEL[m.role], m.branchName ?: "All branches", m.joinedAt?.let { "joined ${prettyDate(it)}" }).joinToString(" · "), color = c.textSecondary)
        statusOf(m).let { (l, t) -> StatusBadge(l, t) }
        if (!editable) { Text(if (m.role == "owner") "The owner's account is managed from their own profile." else "Only the owner can change a manager.", color = c.textSecondary); return@Page }
        PtCard(Modifier.fillMaxWidth()) {
            Text("Role", style = MaterialTheme.typography.titleSmall)
            RolePicker(m.role, owner) { r -> if (r != m.role) save("Role changed to ${ROLE_LABEL[r]}", m.copy(role = r)) { g.staffAdmin.update(m.id, role = r) } }
            BranchPicker(session, m.branchId) { b -> if (b != m.branchId) save("Branch changed", m.copy(branchId = b, branchName = session.me?.branches?.firstOrNull { it.id == b }?.name)) {
                g.staffAdmin.update(m.id, branchSet = true, branchId = b) } }
        }
        PtCard(Modifier.fillMaxWidth()) {
            Text("Sign-in", style = MaterialTheme.typography.titleSmall)
            Text("Phone: ${m.phone ?: "not set"}", color = c.textSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                PtButton("Phone", { dialog = "phone" }, kind = ButtonKind.Secondary)
                PtButton("Set PIN", { dialog = "pin" }, kind = ButtonKind.Secondary)
                PtButton("Password", { dialog = "password" }, kind = ButtonKind.Secondary)
            }
            TextButton({ scope.launch { when (val r = g.staffAdmin.resendInvite(m.id)) { is ApiResult.Ok -> toast("Invite email sent again"); else -> toast(r.message) } } }) { Text("Resend invite email") }
        }
        PtCard(Modifier.fillMaxWidth()) {
            Text("Access", style = MaterialTheme.typography.titleSmall)
            if (!m.banned) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Active", Modifier.weight(1f)); PtSwitch("Active", m.active, { on -> if (!on) dialog = "deactivate" else save("Activated", m.copy(active = true)) { g.staffAdmin.update(m.id, active = true) } }, enabled = !busy)
            }
            if (m.banned) PtButton("Restore access", { save("Access restored", m.copy(banned = false, banReason = null, active = true)) { g.staffAdmin.update(m.id, blocked = false) } }, kind = ButtonKind.Secondary)
            else PtButton("Suspend", { dialog = "suspend" }, kind = ButtonKind.Secondary)
            TextButton({ dialog = "remove" }) { Text("Remove from pharmacy", color = c.red) }
        }
    }
    when (dialog) {
        "phone" -> OneField("Phone number", m.phone ?: "", KeyboardType.Phone, { Phone.keMobileError(it) }, onDismiss = { dialog = null }) { v ->
            save("Phone saved", m.copy(phone = Phone.normalizeKe(v))) { g.staffAdmin.update(m.id, phone = v) } }
        "pin" -> OneField("New 4-digit PIN", "", KeyboardType.NumberPassword, { if (m.phone == null) "Set a phone number first — PIN sign-in matches by phone" else Pin.error(it) }, password = true, onDismiss = { dialog = null }) { v ->
            save("PIN set — ${m.name} signs in with ${m.phone} and this PIN", m) { g.staffAdmin.update(m.id, pin = v) } }
        "password" -> OneField("New password", "", KeyboardType.Password, { if (it.length < 8) "Password must be at least 8 characters" else null }, password = true, onDismiss = { dialog = null }) { v ->
            save("Password set", m) { g.staffAdmin.update(m.id, password = v) } }
        "deactivate" -> Confirm("Deactivate ${m.name}?", "They can't sign in or sell until you switch them back on. Their past sales stay.", "Deactivate", danger = true,
            onConfirm = { save("Deactivated", m.copy(active = false)) { g.staffAdmin.update(m.id, active = false) } }, onDismiss = { dialog = null })
        "suspend" -> Confirm("Suspend ${m.name}?", "They're signed out everywhere and can't sign in with email or PIN until you restore access.", "Suspend", danger = true,
            onConfirm = { save("Suspended", m.copy(banned = true, banReason = "suspended", active = false)) { g.staffAdmin.update(m.id, blocked = true, blockReason = "suspended") } }, onDismiss = { dialog = null })
        "remove" -> Confirm("Remove ${m.name}?", "If they've made sales, their records are kept and only their access is removed.", "Remove", danger = true, onConfirm = {
            scope.launch { when (val r = g.staffAdmin.remove(m.id)) { is ApiResult.Ok -> { toast(if (r.value == "revoked") "Access removed — sales history kept" else "Removed"); onBack() }; else -> toast(r.message) } }
        }, onDismiss = { dialog = null })
    }
}

@Composable
private fun OneField(label: String, initial: String, keyboard: KeyboardType, validate: (String) -> String?, password: Boolean = false, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var v by remember { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(label) }, text = {
        PtTextField(v, { v = if (keyboard == KeyboardType.NumberPassword) it.filter(Char::isDigit).take(4) else it }, label, keyboardType = keyboard, password = password, error = error)
    }, confirmButton = { TextButton({ error = validate(v); if (error == null) onSave(v) }) { Text("Save") } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

/** Owner only: which role may do what. Only differences from the defaults are stored. */
@Composable
fun PermissionsScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, toast: (String) -> Unit) {
    val loader = rememberLoader(Unit) { g.staffAdmin.permissions() }
    var role by remember { mutableIntStateOf(0) }
    var resetting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val roles = CapabilityCatalog.CONFIGURABLE_ROLES
    val c = Pt.colors
    Page("Roles & permissions", onBack) {
        if (session.me?.role != "owner") { EmptyState("Owner only", "Only the pharmacy owner can change what each role may do."); return@Page }
        Segmented(roles.map { ROLE_LABEL.getValue(it) }, role, { role = it }, Modifier.fillMaxWidth())
        Loaded(loader, "Permissions") { pm ->
            val r = roles[role]
            val allowed = pm.matrix[r] ?: emptySet()
            Text("Changes apply the next time ${ROLE_LABEL[r]?.lowercase()}s open the app or sync.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            CapabilityCatalog.GROUPS.forEach { group ->
                val caps = CapabilityCatalog.ALL.filter { it.group == group && (it.addon == null || it.addon in pm.addons) }
                if (caps.isEmpty()) return@forEach
                Text(group, style = MaterialTheme.typography.titleSmall)
                PtCard(Modifier.fillMaxWidth()) {
                    caps.forEach { cap -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(cap.label); Text(cap.description, color = c.textSecondary, style = MaterialTheme.typography.bodySmall) }
                        PtSwitch(cap.label, cap.key in allowed, { on -> scope.launch {
                            when (val res = g.staffAdmin.setPermission(r, cap.key, on)) { is ApiResult.Ok -> loader.set(res.value); else -> toast(res.message) }
                        } })
                    } }
                }
            }
            TextButton({ resetting = true }) { Text("Reset ${ROLE_LABEL[r]?.lowercase()} to defaults") }
            if (resetting) Confirm("Reset ${ROLE_LABEL[r]}?", "Every permission for this role goes back to PharmaTrack's default.", "Reset", onConfirm = {
                scope.launch { when (val res = g.staffAdmin.resetPermissions(r)) { is ApiResult.Ok -> { loader.set(res.value); toast("Reset to defaults") }; else -> toast(res.message) } }
            }, onDismiss = { resetting = false })
        }
    }
}
