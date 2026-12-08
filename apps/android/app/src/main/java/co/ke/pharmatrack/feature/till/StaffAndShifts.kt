package co.ke.pharmatrack.feature.till

import co.ke.pharmatrack.domain.Words
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.db.LocalShiftEntity
import co.ke.pharmatrack.data.db.RosterEntity
import co.ke.pharmatrack.data.sync.SyncOutcome
import co.ke.pharmatrack.data.sync.TillError
import co.ke.pharmatrack.designsystem.Banner
import co.ke.pharmatrack.designsystem.ButtonKind
import co.ke.pharmatrack.designsystem.EmptyState
import co.ke.pharmatrack.designsystem.MoneyText
import co.ke.pharmatrack.designsystem.NumberPad
import co.ke.pharmatrack.designsystem.PinDots
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.PtButton
import co.ke.pharmatrack.designsystem.PtCard
import co.ke.pharmatrack.designsystem.PtTextField
import co.ke.pharmatrack.designsystem.PtTopBar
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.designsystem.StatusBadge
import co.ke.pharmatrack.designsystem.TabularNums
import co.ke.pharmatrack.designsystem.Tone
import co.ke.pharmatrack.domain.Money
import kotlinx.coroutines.launch

private val ROLE = mapOf("owner" to "Owner", "manager" to "Manager", "pharmacist" to "Pharmacist", "cashier" to "Cashier")

/** Choose who is selling, then their PIN — checked on this phone, works offline. */
@Composable
fun SwitchUserScreen(g: AppGraph, onBack: (() -> Unit)?, onSignInOnline: () -> Unit, onDone: () -> Unit, toast: (String) -> Unit) {
    val roster by g.db.roster().observeAll().collectAsState(emptyList())
    val current by g.store.observeStaff().collectAsState(null)
    val device by g.store.observeDevice().collectAsState(null)
    var pick by remember { mutableStateOf<RosterEntity?>(null) }
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val sellers = roster.filter { it.isActive && "pos.sell" in g.till.permissionsOf(it) }
    val c = Pt.colors

    Scaffold(topBar = { PtTopBar(if (pick == null) "Who is selling?" else "${pick!!.name}, enter your PIN", onBack = if (pick != null) ({ pick = null; pin = ""; error = null }) else onBack) }, containerColor = c.bg) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(Space.lg), horizontalAlignment = Alignment.CenterHorizontally) {
            when {
                device == null -> EmptyState("Phone not registered", "Sign in online and register this phone to sell on it.", action = { PtButton("Sign in", onSignInOnline) })
                sellers.isEmpty() -> EmptyState("No staff downloaded yet", "Connect and sync once so this phone knows who can sell.", action = { PtButton("Sign in online instead", onSignInOnline, kind = ButtonKind.Secondary) })
                pick == null -> {
                    LazyColumn(Modifier.weight(1f).widthIn(max = 520.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        items(sellers, key = { it.id }) { m ->
                            ListItem(
                                headlineContent = { Text(m.name) },
                                supportingContent = { Text((ROLE[m.role] ?: m.role) + (if (m.pinHash == null) " · no PIN" else "") + (if (current?.id == m.id) " · selling now" else "")) },
                                leadingContent = { Icon(Icons.Outlined.Person, null) },
                                colors = ListItemDefaults.colors(containerColor = c.surface),
                                modifier = Modifier.clickable { if (m.pinHash == null) toast("${m.name} has no PIN yet — set one in Settings while online") else { pick = m; pin = ""; error = null } },
                            )
                        }
                    }
                    PtButton("Sign in online instead", onSignInOnline, kind = ButtonKind.Ghost)
                }
                else -> {
                    Text("Works offline — checked on this phone", color = c.textSecondary)
                    PinDots(4, pin.length, error != null, Modifier.padding(vertical = Space.xl))
                    error?.let { Text(it, color = c.red, textAlign = TextAlign.Center) }
                    NumberPad(
                        onDigit = { d ->
                            if (pin.length >= 4) return@NumberPad
                            pin += d; error = null
                            if (pin.length == 4) scope.launch {
                                try {
                                    val m = g.till.verifyPin(pick!!.id, pin)
                                    g.till.switchTo(g.till.toStaff(m))
                                    g.online.unlocked(m.id, pin)
                                    toast("Selling as ${m.name}")
                                    onDone()
                                } catch (e: TillError) { error = e.message; pin = "" }
                            }
                        },
                        onBackspace = { pin = pin.dropLast(1) },
                        modifier = Modifier.widthIn(max = 360.dp).padding(top = Space.lg),
                    )
                }
            }
        }
    }
}

/** Clock in (opening float) and clock out (cash count → variance). No connection needed. */
@Composable
fun ShiftsScreen(g: AppGraph, onBack: (() -> Unit)?, onChooseStaff: () -> Unit, toast: (String) -> Unit) {
    val staff by g.store.observeStaff().collectAsState(null)
    val open by g.db.shifts().observeOpen().collectAsState(emptyList())
    val mine = open.lastOrNull { it.cashierId == staff?.id }
    val others = open.filter { it.cashierId != staff?.id }
    var digits by remember(mine?.clientId) { mutableStateOf("") }
    var notes by remember(mine?.clientId) { mutableStateOf("") }
    var confirmZero by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<LocalShiftEntity, Long?>?>(null) }
    var syncNote by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var forceClose by remember { mutableStateOf<LocalShiftEntity?>(null) }
    val scope = rememberCoroutineScope()
    val c = Pt.colors
    val cents = (digits.toLongOrNull() ?: 0) * 100

    fun close() = scope.launch {
        val s = mine ?: return@launch
        busy = true
        try {
            val v = g.till.closeShift(s.clientId, cents, notes.trim().ifEmpty { null })
            result = s to v
            digits = ""; notes = ""
            val r = g.engine.syncNow(force = true)
            syncNote = when (r.outcome) {
                SyncOutcome.Synced -> null
                SyncOutcome.Offline -> "No connection — the shift and its sales are saved on this phone and will upload when you're back online."
                else -> r.message
            }
        } catch (e: TillError) { toast(e.message ?: "Couldn't close the shift") } finally { busy = false }
    }

    Scaffold(topBar = { PtTopBar("Shift", onBack) }, containerColor = c.bg) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(Space.lg).widthIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            val done = result
            when {
                done != null -> ShiftSummary(done.first, done.second, syncNote) { result = null; syncNote = null }
                staff == null -> EmptyState("Who is selling?", "Choose who is selling on this phone first.", action = { PtButton("Choose", onChooseStaff) })
                mine == null -> {
                    Text("Clock in, ${staff!!.name}", style = MaterialTheme.typography.titleLarge)
                    Text("Opening float — cash in the drawer now. Leave at KES 0 if it starts empty.", color = c.textSecondary)
                    MoneyText(cents, style = MaterialTheme.typography.displaySmall)
                    NumberPad({ if (digits.length < 7) digits = (digits + it).trimStart('0') }, { digits = digits.dropLast(1) })
                    PtButton("Clock in", {
                        scope.launch { busy = true; try { g.till.openShift(staff!!, cents); digits = ""; toast("Shift started") } catch (e: TillError) { toast(e.message ?: "Couldn't start your shift. Please try again.") } finally { busy = false } }
                    }, Modifier.fillMaxWidth(), loading = busy, large = true)
                }
                else -> {
                    PtCard(Modifier.fillMaxWidth()) {
                        Text("${mine.cashierName ?: staff!!.name} · on shift", style = MaterialTheme.typography.titleMedium)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Opening float", color = c.textSecondary); MoneyText(mine.openingFloatCents) }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Cash sales", color = c.textSecondary); MoneyText(mine.cashSalesCents) }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Sales", color = c.textSecondary); Text("${mine.salesCount}", style = MaterialTheme.typography.bodyLarge.merge(TabularNums)) }
                    }
                    Text("End shift", style = MaterialTheme.typography.titleMedium)
                    Text("Cash counted in the drawer. Count every note and coin in the till, including the opening float.", color = c.textSecondary)
                    MoneyText(cents, style = MaterialTheme.typography.displaySmall)
                    NumberPad({ if (digits.length < 7) digits = (digits + it).trimStart('0') }, { digits = digits.dropLast(1) })
                    PtTextField(notes, { notes = it.take(1000) }, "Note (optional)", singleLine = false)
                    PtButton("Clock out", { if (digits.isEmpty()) confirmZero = true else close() }, Modifier.fillMaxWidth(), kind = ButtonKind.Danger, loading = busy, large = true)
                }
            }
            if (others.isNotEmpty() && staff?.can("shifts.close_others") == true && result == null) {
                Text("Other open shifts on this phone", style = MaterialTheme.typography.titleSmall)
                others.forEach { s ->
                    PtCard(Modifier.fillMaxWidth()) {
                        Text(s.cashierName ?: "Cashier", style = MaterialTheme.typography.titleSmall)
                        Text("Opened ${timeAgo(s.openedAt)} · ${Words.count(s.salesCount, "sale")}", color = c.textSecondary)
                        PtButton("Close their shift", { forceClose = s }, kind = ButtonKind.Secondary)
                    }
                }
            }
        }
    }
    if (confirmZero) AlertDialog(onDismissRequest = { confirmZero = false }, title = { Text("Close with KES 0 counted?") },
        text = { Text("Nothing was entered for the cash in the drawer.") },
        confirmButton = { TextButton({ confirmZero = false; close() }) { Text("Close with KES 0", color = c.red) } },
        dismissButton = { TextButton({ confirmZero = false }) { Text("Enter amount") } })
    forceClose?.let { s -> AlertDialog(onDismissRequest = { forceClose = null }, title = { Text("Close ${s.cashierName ?: "their"}'s shift?") },
        text = { Text("Use this when they forgot to clock out. No cash count is recorded — it's marked as force-closed by you.") },
        confirmButton = { TextButton({ forceClose = null; scope.launch { runCatching { g.till.closeShift(s.clientId, null, "Force-closed on this phone by ${staff?.name}", staff?.id) }.onFailure { toast(it.message ?: "Couldn't close it") } } }) { Text("Close shift", color = c.red) } },
        dismissButton = { TextButton({ forceClose = null }) { Text("Cancel") } }) }
}

/** The closed shift: expected cash vs counted, and the variance in plain words. */
@Composable
private fun ShiftSummary(s: LocalShiftEntity, variance: Long?, syncNote: String?, onDone: () -> Unit) {
    val c = Pt.colors
    val expected = s.openingFloatCents + s.cashSalesCents
    val counted = variance?.let { expected + it }
    val kes = variance?.let { kotlin.math.abs(it) / 100 } ?: 0
    val (label, tone) = when {
        variance == null -> "No count" to Tone.Neutral
        variance == 0L -> "Balanced" to Tone.Success
        // Within the ±KES 50 tolerance: say so, rather than "Balanced" beside "KES 18 less".
        kes < 50 -> "Within tolerance" to Tone.Success
        else -> (if (variance > 0) "Over" else "Short") to (if (kes >= 500) Tone.Danger else Tone.Warning)
    }
    PtCard(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Shift closed", style = MaterialTheme.typography.titleMedium); StatusBadge(label, tone)
        }
        listOf("Opening float" to s.openingFloatCents, "Cash sales" to s.cashSalesCents, "Expected cash" to expected).forEach { (l, v) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(l, color = c.textSecondary); MoneyText(v) }
        }
        counted?.let { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Counted cash", color = c.textSecondary); MoneyText(it) } }
        Text(when { variance == null -> "No cash count was recorded for this shift."; variance == 0L -> "Counted cash matches what was expected."
            variance > 0 -> "Counted ${Money.formatKES(variance)} more than expected."; else -> "Counted ${Money.formatKES(-variance)} less than expected." })
        Text("Worked out on this phone. The server confirms it once the shift has synced.", color = c.textTertiary, style = MaterialTheme.typography.bodySmall)
    }
    syncNote?.let { Banner(it, Tone.Warning) }
    PtButton("Done", onDone, Modifier.fillMaxWidth())
}
