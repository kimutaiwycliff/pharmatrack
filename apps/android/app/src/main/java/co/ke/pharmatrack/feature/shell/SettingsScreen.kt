package co.ke.pharmatrack.feature.shell

import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.BuildConfig
import co.ke.pharmatrack.data.repo.SessionState
import co.ke.pharmatrack.designsystem.ButtonKind
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.PtButton
import co.ke.pharmatrack.designsystem.PtCard
import co.ke.pharmatrack.designsystem.PtTopBar
import co.ke.pharmatrack.designsystem.Segmented
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.ui.Phase0Screen
import kotlinx.coroutines.launch

/** Phase 1 settings: appearance, branch, version, upgrade check and sign out. */
@Composable
fun SettingsScreen(graph: AppGraph, session: SessionState, onBack: () -> Unit, onSignOut: () -> Unit, onUpgradeCheck: () -> Unit, onPrinter: () -> Unit, open: (String) -> Unit = {}) {
    val theme by graph.prefs.theme.collectAsState("system")
    val scope = rememberCoroutineScope()
    val c = Pt.colors
    Scaffold(topBar = { PtTopBar("Settings", onBack) }, containerColor = c.bg) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            PtCard(Modifier.fillMaxWidth()) {
                Text("Pharmacy", style = MaterialTheme.typography.titleSmall)
                // Each needs the internet; the server re-checks every permission.
                val links = listOfNotNull(
                    "profile" to "My profile, PIN & password",
                    ("organization" to "Pharmacy details").takeIf { session.can("settings.organization") },
                    ("receipt" to "Receipt").takeIf { session.can("settings.organization") },
                    ("branches" to "Branches").takeIf { session.can("branches.manage") || session.can("settings.organization") },
                    "payment-methods" to "Ways to pay",
                    ("services" to "Appointment services").takeIf { session.can("appointment_services.manage") && session.hasFeature("appointments") },
                    ("devices" to "Devices & approvals").takeIf { session.can("devices.manage") },
                    ("permissions" to "Roles & permissions").takeIf { session.me?.role == "owner" },
                    ("billing" to "Billing").takeIf { session.can("billing.manage") },
                )
                links.forEach { (id, label) -> PtButton(label, { open(id) }, Modifier.fillMaxWidth(), kind = ButtonKind.Ghost) }
            }
            PtCard(Modifier.fillMaxWidth()) {
                Text("Appearance", style = MaterialTheme.typography.titleSmall)
                val options = listOf("light", "dark", "system")
                Segmented(listOf("Light", "Dark", "System"), options.indexOf(theme).coerceAtLeast(0), { i -> scope.launch { graph.prefs.setTheme(options[i]) } }, Modifier.fillMaxWidth())
            }
            val branches = session.me?.branches.orEmpty()
            if (branches.size > 1 && session.me?.branchLocked == false) {
                PtCard(Modifier.fillMaxWidth()) {
                    Text("Branch on this phone", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        branches.forEach { b -> FilterChip(b.id == session.branchId, { scope.launch { graph.session.setBranch(b.id) } }, { Text(b.name) }) }
                    }
                }
            }
            PtCard(Modifier.fillMaxWidth()) {
                Text("This phone", style = MaterialTheme.typography.titleSmall)
                PtButton("Printer & scanner", onPrinter, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
            }
            PtCard(Modifier.fillMaxWidth()) {
                Text("About", style = MaterialTheme.typography.titleSmall)
                Text("PharmaTrack ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", color = c.textSecondary)
                val channel by graph.prefs.updateChannel.collectAsState("stable")
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Early updates")
                        Text("Get new versions a few days before everyone else, to help us test.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                    }
                    co.ke.pharmatrack.designsystem.PtSwitch("Early updates", channel == "beta", { on -> scope.launch { graph.prefs.setUpdateChannel(if (on) "beta" else "stable"); graph.updater.check() } })
                }
                // A test screen for the 1.x → 2.0 cut-over ("install over 1.3 on a TEST phone"): test builds only.
                if (co.ke.pharmatrack.BuildConfig.DEBUG) PtButton("Upgrade check", onUpgradeCheck, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
            }
            var confirmLogout by remember { mutableStateOf(false) }
            PtButton("Log out", { confirmLogout = true }, Modifier.fillMaxWidth(), kind = ButtonKind.Danger)
            if (confirmLogout) co.ke.pharmatrack.ui.Confirm("Log out?", "Sales on this phone stay saved and keep syncing. Staff can still sell with their PIN.", "Log out",
                danger = true, onConfirm = onSignOut, onDismiss = { confirmLogout = false })
        }
    }
}

/** The Phase 0 checks (old data readable, scanner, server), kept for the cut-over test. */
@Composable
fun UpgradeCheckScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Phase0Screen(onBack)
}
