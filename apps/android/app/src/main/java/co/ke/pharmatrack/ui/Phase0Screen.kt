package co.ke.pharmatrack.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import co.ke.pharmatrack.BuildConfig
import co.ke.pharmatrack.legacy.UpgradeProbe
import co.ke.pharmatrack.legacy.UpgradeReport
import co.ke.pharmatrack.net.HealthCheck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Phase0Screen() {
    Scaffold(
        topBar = {
            LargeTopAppBar(title = { Text("PharmaTrack 2.0 · Phase 0 checks") })
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${BuildConfig.APPLICATION_ID}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            item { Section("1 · Upgrade check") { UpgradeCheck() } }
            item { Section("2 · Camera scanner") { ScannerTest() } }
            item { Section("3 · Server") { ServerCheck() } }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun UpgradeCheck() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<UpgradeReport?>(null) }
    Text(
        "Install this build over PharmaTrack 1.3 on a TEST phone, then run the check. " +
            "It copies the old data and reads the copy; nothing is changed or sent anywhere.",
        style = MaterialTheme.typography.bodySmall,
    )
    Button(onClick = { scope.launch { report = withContext(Dispatchers.IO) { UpgradeProbe.run(context) } } }) {
        Text(if (report == null) "Run upgrade check" else "Run again")
    }
    report?.let { r ->
        val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        val lines = buildList {
            add(if (r.installedOverOldApp) "✔ Installed as an UPDATE over the old app" else "✘ Not an in-place update (fresh install or no old data)")
            add("First installed ${fmt.format(Date(r.firstInstallTime))}, updated ${fmt.format(Date(r.lastUpdateTime))}")
            r.secureStore.forEach { (k, v) -> add("$k: $v") }
            r.database?.let { d ->
                add("Old database: schema v${d.userVersion}, ${d.tables} tables, ${d.products} products, ${d.rosterStaff} staff")
                add("Waiting to sync: ${d.unsyncedTotal} (${d.outboxPendingByType.entries.joinToString { "${it.key} ${it.value}" }.ifEmpty { "none" }}; old queue ${d.queuedSalesPending})")
                add("Rejected outbox items: ${d.outboxRejected} · open shifts: ${d.openLocalShifts}")
            }
            r.databaseError?.let { add("Old database: $it") }
        }
        Text(lines.joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ServerCheck() {
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<String?>(null) }
    OutlinedButton(onClick = { result = "Checking…"; scope.launch { result = HealthCheck.run() } }) {
        Text("Check ${BuildConfig.API_URL.removePrefix("https://")}")
    }
    result?.let { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
}
