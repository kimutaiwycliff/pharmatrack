package co.ke.pharmatrack.feature.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.Modifier
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.manage.SyncIssue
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
import co.ke.pharmatrack.domain.Money
import co.ke.pharmatrack.ui.Loaded
import co.ke.pharmatrack.ui.rememberLoader
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.kes(k: String) = s(k)?.let { runCatching { Money.formatKES(Money.toCents(it)) }.getOrNull() } ?: "KES 0"

/** What each kind means, how to describe one, and what to do about it (same words as the web inbox). */
private class Kind(val label: String, val tone: Tone, val help: String, val describe: (SyncIssue) -> String)

private val KINDS = mapOf(
    "oversell" to Kind("Sold more than the shelf", Tone.Danger,
        "While this till was offline, the same stock was also sold on another till or removed (e.g. a write-off), so the count says more was sold than there was. Count the shelf and adjust.") { i ->
        "${i.details.s("product_name") ?: i.product ?: "Item"}: ${i.details.s("unbacked")} of ${i.details.s("sold")} sold with no stock left" },
    "price_mismatch" to Kind("Different price charged", Tone.Warning,
        "The device sold at its last-synced price; the price has since changed. The sale keeps what the customer actually paid.") { i ->
        "${i.details.s("product_name") ?: "Item"}: charged ${i.details.kes("charged_unit_price")} vs current ${i.details.kes("current_unit_price")} × ${i.details.s("quantity")}" },
    "mpesa_unverified" to Kind("M-Pesa to confirm", Tone.Warning,
        "Recorded offline from a till/paybill code. Check it against your M-Pesa statement, then resolve.") { i ->
        i.details.kes("amount") + (i.details.s("reference")?.let { " · code $it" } ?: " · no code entered") },
    "late_sync" to Kind("Synced after midnight", Tone.Warning,
        "A sale reached the server after its day's deadline. Usually a missed sync — check the device is syncing nightly.") { i ->
        "Sold ${at(i.details.s("sold_at"))}" + (if (i.details.s("override_client_id") != null) " · under a manager override" else "") },
    "override_used" to Kind("Manager unlocked a device", Tone.Info,
        "Selling was unlocked with a manager PIN after a missed midnight sync.") { i ->
        "${i.details.s("pending_sales") ?: "0"} sales were waiting" + (if ((i.details["manager_permitted"] as? JsonPrimitive)?.booleanOrNull == false) " · this person isn't allowed to override" else "") },
    "shift_conflict" to Kind("Shift auto-closed", Tone.Info,
        "The same person opened a shift on a device while one was still open elsewhere; the older shift was closed.") { "An older open shift was closed automatically" },
    "credit_unpermitted" to Kind("Credit sale by someone not allowed", Tone.Warning,
        "A till synced a sale on credit made by staff without “Sell on credit”. The debt is on Debtors. Check it with the customer, then resolve.") { i ->
        "${i.details.kes("amount")} · ${i.details.s("customer_name") ?: ""} ${i.details.s("customer_phone") ?: ""}".trim() },
    "receipt_clash" to Kind("Receipt number used twice", Tone.Warning,
        "Two different sales came in with the same receipt number, so this one was saved with a suffix. Both sales are kept, with their stock and payments. Check both against the till; nothing was lost.") { i ->
        "${i.details.s("receipt_number") ?: ""} saved as ${i.details.s("saved_as") ?: ""} · ${i.details.kes("total")} (the other sale: ${i.details.kes("other_total")})" },
    "rejected_sale" to Kind("Sale couldn't be recorded", Tone.Danger,
        "The full sale is saved here. Record it manually if it really happened (e.g. the cashier lost access mid-shift).") { i ->
        val p = i.details["payload"] as? JsonObject
        "${p?.s("receipt_number") ?: ""} ${p?.let { if (it.s("total_amount") != null) it.kes("total_amount") else "" } ?: ""} — ${i.details.s("message") ?: i.details.s("code") ?: ""}".trim() },
)

@Composable
fun SyncIssuesScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, openSale: (String) -> Unit, toast: (String) -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    val loader = rememberLoader(tab) { g.syncIssues.list(resolved = tab == 1) }
    var resolving by remember { mutableStateOf<SyncIssue?>(null) }
    val c = Pt.colors
    Page("Sync issues", onBack) {
        if (!session.can("devices.manage")) { EmptyState("Not available", "Ask the owner for access to devices."); return@Page }
        Text("Things selling devices did offline that need a look. Nothing here was lost — every sale is kept.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        Segmented(listOf("Open", "Resolved"), tab, { tab = it }, Modifier.fillMaxWidth())
        Loaded(loader, "Sync issues") { list ->
            if (list.isEmpty()) EmptyState(if (tab == 0) "All clear" else "Nothing resolved yet", if (tab == 0) "No offline sync issues need attention." else null)
            list.forEach { i ->
                val k = KINDS[i.kind] ?: Kind(i.kind, Tone.Neutral, "") { "" }
                PtCard(Modifier.fillMaxWidth().clickable(enabled = i.saleId != null) { i.saleId?.let(openSale) }) {
                    StatusBadge(k.label, k.tone)
                    k.describe(i).takeIf { it.isNotBlank() }?.let { Text(it) }
                    Text(listOfNotNull(i.device?.let { d -> "$d${i.deviceCode?.let { " ($it)" } ?: ""}" }, i.receipt?.let { "receipt $it" }, i.branch, at(i.at)).joinToString(" · "),
                        color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                    if (tab == 0 && k.help.isNotEmpty()) Text(k.help, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                    i.note?.let { Text("Note: $it", style = MaterialTheme.typography.bodySmall) }
                    if (tab == 0) PtButton("Resolve…", { resolving = i }, kind = ButtonKind.Secondary)
                }
            }
            resolving?.let { i -> ResolveDialog(g, i, onDone = { resolving = null; toast("Resolved"); loader.set(list.filter { it.id != i.id }) }, onDismiss = { resolving = null }) }
        }
    }
}

@Composable
private fun ResolveDialog(g: AppGraph, i: SyncIssue, onDone: () -> Unit, onDismiss: () -> Unit) {
    var note by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Resolve") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            PtTextField(note, { note = it.take(500) }, "What did you do? (optional)")
            error?.let { Text(it, color = Pt.colors.red) }
        }
    }, confirmButton = { TextButton({
        if (busy) return@TextButton
        scope.launch { busy = true; when (val r = g.syncIssues.resolve(i.id, note)) { is ApiResult.Ok -> onDone(); else -> error = r.message }; busy = false }
    }) { Text("Resolve") } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}
