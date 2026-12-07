package co.ke.pharmatrack.feature.till

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.BuildConfig
import co.ke.pharmatrack.data.db.RosterEntity
import co.ke.pharmatrack.data.repo.SessionState
import co.ke.pharmatrack.data.sync.SyncOutcome
import co.ke.pharmatrack.data.sync.SyncStatus
import co.ke.pharmatrack.data.sync.SyncUiState
import co.ke.pharmatrack.data.sync.TillError
import co.ke.pharmatrack.domain.sync.SellingLock
import co.ke.pharmatrack.designsystem.Banner
import co.ke.pharmatrack.designsystem.ButtonKind
import co.ke.pharmatrack.designsystem.EmptyState
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.PtButton
import co.ke.pharmatrack.designsystem.PtCard
import co.ke.pharmatrack.designsystem.PtTextField
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.designsystem.StatusBadge
import co.ke.pharmatrack.designsystem.Tone
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

fun timeAgo(ms: Long?, now: Long = System.currentTimeMillis()): String {
    if (ms == null) return "never"
    val m = (now - ms) / 60_000
    return when { m < 1 -> "just now"; m < 60 -> "$m min ago"; m < 60 * 24 -> "${m / 60} h ago"; else -> "${m / 1440} day${if (m / 1440 == 1L) "" else "s"} ago" }
}

fun countdown(ms: Long): String { val m = maxOf(0, ms) / 60_000; return if (m >= 60) "${m / 60}h ${(m % 60).toString().padStart(2, '0')}m" else "${m}m" }

private val HHMM = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneOffset.ofHours(3))
fun nairobiTime(ms: Long): String = HHMM.format(Instant.ofEpochMilli(ms))

/** POS header line: dot + "Synced 3 min ago" + waiting / attention / deadline badges. Tap → Sync screen. */
@Composable
fun SyncStatusBar(s: SyncUiState, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
    val c = Pt.colors
    val dot = when { s.status == SyncStatus.Revoked || s.status == SyncStatus.Error -> c.red; s.status == SyncStatus.Offline || !s.online -> c.textTertiary; else -> c.green }
    val pulse by rememberInfiniteTransition(label = "sync").animateFloat(0.35f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "pulse")
    val label = when {
        s.device == null -> "Phone not registered"
        s.status == SyncStatus.Syncing -> "Syncing…"
        s.status == SyncStatus.Revoked -> "Phone removed — register again"
        !s.online && s.lastSyncAt != null -> "Offline · synced ${timeAgo(s.lastSyncAt, now)}"
        s.lastSyncAt != null -> "Synced ${timeAgo(s.lastSyncAt, now)}"
        else -> "Not synced yet"
    }
    Row(modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onOpen).padding(horizontal = Space.sm, vertical = Space.xs)
        .semantics { contentDescription = "$label. Open sync details" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        Box(Modifier.size(9.dp).alpha(if (s.status == SyncStatus.Syncing) pulse else 1f).clip(CircleShape).background(dot))
        Text(label, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        if (s.lock.warnDeadline && s.lock.msToDeadline != null) StatusBadge(countdown(s.lock.msToDeadline!!), Tone.Warning)
        if (s.counts.pending > 0) StatusBadge("${s.counts.pending} waiting", Tone.Warning)
        if (s.counts.rejected > 0) StatusBadge("${s.counts.rejected} need attention", Tone.Danger)
    }
}

/** Non-blocking notes above the till. */
@Composable
fun SyncBanners(s: SyncUiState, onOpen: () -> Unit) {
    if (s.device == null) return
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.md), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        if (s.lock.warnDeadline && s.counts.pendingSales > 0) Banner("Sync before midnight — ${s.counts.pendingSales} sale(s) waiting", Tone.Warning, Modifier.clickable(onClick = onOpen))
        if (s.counts.pendingCloses > 0) Banner("Shift closed — waiting to sync. Connect to upload it.", Tone.Warning, Modifier.clickable(onClick = onOpen))
        if (s.lock.underOverride && s.override != null) Banner("Unlocked by ${s.override!!.managerName} until ${nairobiTime(s.override!!.until)} — sync as soon as you can", Tone.Warning, Modifier.clickable(onClick = onOpen))
        if (s.subscriptionInactive) Banner("Subscription inactive — renew to keep syncing", Tone.Danger, Modifier.clickable(onClick = onOpen))
    }
}

/** "Selling is locked": sync now, or a manager unlocks until 12:00 with their PIN. */
@Composable
fun SellingLockCard(g: AppGraph, s: SyncUiState, toast: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var syncing by remember { mutableStateOf(false) }
    var managers by remember { mutableStateOf<List<RosterEntity>>(emptyList()) }
    var pick by remember { mutableStateOf<RosterEntity?>(null) }
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(s.lock.overrideAvailable) {
        managers = g.db.roster().all().filter { it.isActive && it.pinHash != null && "sync.override" in g.till.permissionsOf(it) }
    }
    val reason = s.lock.reason ?: return
    Column(Modifier.fillMaxWidth().padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Icon(Icons.Outlined.Lock, null, tint = Pt.colors.amber, modifier = Modifier.size(40.dp).align(Alignment.CenterHorizontally))
        Text("Selling is locked", style = MaterialTheme.typography.titleLarge, modifier = Modifier.align(Alignment.CenterHorizontally))
        Text(SellingLock.message(reason), color = Pt.colors.textSecondary)
        if (s.counts.pendingSales > 0) Text("${s.counts.pendingSales} sale(s) waiting to upload")
        if (!s.online) Text("This phone is offline", color = Pt.colors.amber)
        s.lastError?.let { Banner(it, Tone.Danger) }
        PtButton("Sync now", {
            scope.launch {
                syncing = true
                val r = g.engine.syncNow(force = true)
                syncing = false
                toast(when (r.outcome) {
                    SyncOutcome.Synced -> "Synced — selling unlocked"
                    SyncOutcome.Offline -> co.ke.pharmatrack.data.sync.SyncEngine.OFFLINE_MESSAGE
                    SyncOutcome.Unregistered -> "Register this phone first — ask a manager or owner to sign in."
                    else -> r.message ?: "Couldn't sync"
                })
            }
        }, Modifier.fillMaxWidth(), loading = syncing, large = true)
        if (s.lock.overrideAvailable && managers.isNotEmpty()) {
            PtCard(Modifier.fillMaxWidth()) {
                Text("Manager unlock", style = MaterialTheme.typography.titleSmall)
                Text("Selling unlocks until 12:00 today. This is recorded for the owner.", color = Pt.colors.textSecondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) { managers.forEach { m -> FilterChip(pick?.id == m.id, { pick = m; error = null }, { Text(m.name) }) } }
                if (pick != null) {
                    PtTextField(pin, { pin = it.filter(Char::isDigit).take(4) }, "${pick!!.name}'s PIN", keyboardType = KeyboardType.NumberPassword, password = true, error = error)
                    PtButton("Unlock", {
                        scope.launch {
                            try { g.till.managerOverride(pick!!.id, pin); toast("Unlocked until ${s.lock.overrideUntil?.let(::nairobiTime) ?: "12:00"}") }
                            catch (e: TillError) { error = e.message; pin = "" }
                        }
                    }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, enabled = pin.length == 4)
                }
            }
        }
    }
}

/** An unregistered (or removed) phone: a manager registers it, or approval brings it in. */
@Composable
fun DeviceGate(g: AppGraph, s: SyncUiState, session: SessionState, onSignIn: () -> Unit, onRegistered: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("Counter phone") }
    var branch by remember { mutableStateOf(session.branchId) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val canRegister = session.can("devices.manage") && !session.stale && s.online
    Column(Modifier.fillMaxWidth().padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Icon(Icons.Outlined.PhoneAndroid, null, tint = Pt.colors.green600, modifier = Modifier.size(40.dp).align(Alignment.CenterHorizontally))
        Text(if (s.status == SyncStatus.Revoked) "This phone was removed" else "Register this phone as a till", style = MaterialTheme.typography.titleLarge)
        Text("Registered phones sell offline and upload sales automatically.", color = Pt.colors.textSecondary)
        if (!canRegister) {
            Banner(if (!s.online) "Registering a phone needs the internet once." else "Ask a manager to register this phone", Tone.Info)
            PtButton("Sign in as manager", onSignIn, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
            return@Column
        }
        PtTextField(name, { name = it.take(60) }, "Phone name", placeholder = "e.g. Counter phone")
        val branches = session.me?.branches.orEmpty()
        if (branches.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) { branches.forEach { b -> FilterChip(b.id == branch, { branch = b.id }, { Text(b.name) }) } }
        error?.let { Banner(it, Tone.Danger) }
        PtButton("Register phone", {
            if (name.trim().length < 2) { error = "Name this phone, e.g. Counter phone"; return@PtButton }
            scope.launch {
                busy = true; error = null
                error = g.till.register(g.api, name, branch.takeIf { branches.size > 1 }, BuildConfig.VERSION_NAME)
                busy = false
                if (error == null) onRegistered()
            }
        }, Modifier.fillMaxWidth(), loading = busy, large = true)
    }
}

@Composable
fun SimpleGate(title: String, message: String, action: String, onAction: () -> Unit) =
    EmptyState(title, message, action = { PtButton(action, onAction) })
