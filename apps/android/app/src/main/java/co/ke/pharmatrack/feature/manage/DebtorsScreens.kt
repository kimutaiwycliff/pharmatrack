package co.ke.pharmatrack.feature.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.repo.SessionState
import co.ke.pharmatrack.data.manage.Statement
import co.ke.pharmatrack.designsystem.ButtonKind
import co.ke.pharmatrack.designsystem.EmptyState
import co.ke.pharmatrack.designsystem.MoneyText
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.PtButton
import co.ke.pharmatrack.designsystem.PtCard
import co.ke.pharmatrack.designsystem.PtTextField
import co.ke.pharmatrack.designsystem.PtTopBar
import co.ke.pharmatrack.designsystem.Segmented
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.designsystem.StatusBadge
import co.ke.pharmatrack.designsystem.Tone
import co.ke.pharmatrack.domain.Money
import co.ke.pharmatrack.domain.Nairobi
import co.ke.pharmatrack.feature.stock.prettyDate
import co.ke.pharmatrack.ui.Loaded
import co.ke.pharmatrack.ui.rememberLoader
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun Page(title: String, onBack: () -> Unit, actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
         refreshing: Boolean = false, onRefresh: (() -> Unit)? = null, content: @Composable () -> Unit) =
    Scaffold(topBar = { PtTopBar(title, onBack, actions) }, containerColor = Pt.colors.bg) { pad ->
        val body: @Composable () -> Unit = {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Space.lg).widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(Space.sm)) { content() }
        }
        if (onRefresh != null) co.ke.pharmatrack.ui.Refreshable(refreshing, onRefresh, Modifier.fillMaxSize().padding(pad)) { body() }
        else androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().padding(pad)) { body() }
    }

fun at(iso: String?) = iso?.let { runCatching { Nairobi.dateTime(java.time.Instant.parse(it).toEpochMilli()) }.getOrNull() } ?: "—"

/** Debtors: who owes what (ADR-026). */
@Composable
fun DebtorsScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, open: (String) -> Unit) {
    var q by remember { mutableStateOf("") }
    var owing by remember { mutableStateOf(true) }
    val loader = rememberLoader(q, owing) { delay(250); g.debtors.list(q.trim(), owing, 0) }
    Page("Debtors", onBack) {
        if (!session.can("credit.manage")) { EmptyState("Not available", "Ask the owner for access to Debtors."); return@Page }
        PtTextField(q, { q = it }, "Search name or phone", imeAction = androidx.compose.ui.text.input.ImeAction.Search)
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) { FilterChip(owing, { owing = true }, { Text("Owing") }); FilterChip(!owing, { owing = false }, { Text("Everyone with credit") }) }
        Loaded(loader, "Debtors") { l ->
            PtCard(Modifier.fillMaxWidth()) { Text("Owed to you", color = Pt.colors.textSecondary); MoneyText(l.outstandingCents, style = MaterialTheme.typography.headlineSmall); Text("${l.total} customer${if (l.total == 1) "" else "s"}", color = Pt.colors.textSecondary) }
            if (l.debtors.isEmpty()) EmptyState(if (q.isBlank()) "Nobody owes anything" else "No customers match", "Credit sales from the till show up here.")
            l.debtors.forEach { d -> PtCard(Modifier.fillMaxWidth().clickable { open(d.customerId) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(d.name, style = MaterialTheme.typography.titleSmall); Text(listOfNotNull(d.phone, "${d.creditSales} credit sales", d.lastPaymentAt?.let { "paid ${prettyDate(it)}" }).joinToString(" · "), color = Pt.colors.textSecondary, style = MaterialTheme.typography.bodySmall) }
                    MoneyText(d.balanceCents, style = MaterialTheme.typography.titleSmall, color = if (d.balanceCents > 0) Pt.colors.red else Pt.colors.text)
                }
            } }
        }
    }
}

/** One customer's statement: every credit sale, payment and write-off, with record payment / write off. */
@Composable
fun StatementScreen(g: AppGraph, session: SessionState, customerId: String, onBack: () -> Unit, openSale: (String) -> Unit, toast: (String) -> Unit) {
    val loader = rememberLoader(customerId) { g.debtors.statement(customerId) }
    var dialog by remember { mutableStateOf<String?>(null) }
    val c = Pt.colors
    Page("Statement", onBack) {
        Loaded(loader, "This statement") { s ->
            Text(s.name, style = MaterialTheme.typography.titleLarge); s.phone?.let { Text(it, color = c.textSecondary) }
            PtCard(Modifier.fillMaxWidth()) { Text("Owes now", color = c.textSecondary); MoneyText(s.balanceCents, style = MaterialTheme.typography.headlineSmall, color = if (s.balanceCents > 0) c.red else c.text) }
            if (s.balanceCents > 0) Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                PtButton("Record payment", { dialog = "repayment" })
                if (session.can("credit.write_off")) PtButton("Write off", { dialog = "write_off" }, kind = ButtonKind.Secondary)
            }
            s.entries.reversed().forEach { e -> PtCard(Modifier.fillMaxWidth().clickable(enabled = e.saleId != null) { e.saleId?.let(openSale) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(when (e.kind) { "sale" -> "Credit sale${e.receipt?.let { " · $it" } ?: ""}"; "repayment" -> "Payment · ${if (e.method == "mpesa") "M-Pesa${e.reference?.let { " $it" } ?: ""}" else "Cash"}"
                        "write_off" -> "Written off"; else -> "Reversed" }, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text((if (e.kind == "sale") "+" else "−") + Money.formatKES(e.amountCents), color = if (e.kind == "sale") c.red else c.green600)
                }
                Text("${at(e.at)}${e.by?.let { " · $it" } ?: ""}${e.branch?.let { " · $it" } ?: ""} · balance ${Money.formatKES(e.balanceCents)}", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                e.note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            } }
            dialog?.let { kind -> EntryDialog(g, s, kind, onDone = { st -> loader.set(st); dialog = null }, onDismiss = { dialog = null }, toast = toast) }
        }
    }
}

@Composable
private fun EntryDialog(g: AppGraph, s: Statement, kind: String, onDone: (Statement) -> Unit, onDismiss: () -> Unit, toast: (String) -> Unit) {
    var amount by remember { mutableStateOf(Money.fromCents(s.balanceCents)) }
    var method by remember { mutableStateOf(0) }
    var code by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (kind == "repayment") "Record payment" else "Write off") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text("${s.name} owes ${Money.formatKES(s.balanceCents)}")
            PtTextField(amount, { amount = it.filter { ch -> ch.isDigit() || ch == '.' } }, "Amount (KES)", keyboardType = KeyboardType.Decimal)
            if (kind == "repayment") {
                Segmented(listOf("Cash", "M-Pesa"), method, { method = it }, Modifier.fillMaxWidth())
                if (method == 1) PtTextField(code, { code = it.uppercase().filter(Char::isLetterOrDigit).take(10) }, "M-Pesa code")
                else Text("Cash goes into your open shift's drawer.", color = Pt.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            PtTextField(note, { note = it.take(300) }, if (kind == "write_off") "Reason (required)" else "Note (optional)")
            error?.let { Text(it, color = Pt.colors.red) }
        }
    }, confirmButton = { TextButton({
        val cents = runCatching { Money.toCents(amount) }.getOrNull()
        error = when {
            cents == null || cents <= 0 -> "Enter the amount"
            cents > s.balanceCents -> "That's more than ${s.name} owes (${Money.formatKES(s.balanceCents)})."
            kind == "repayment" && method == 1 && code.isBlank() -> "Enter the M-Pesa code from the customer's message"
            kind == "write_off" && note.trim().length < 3 -> "Say why the debt is written off"
            else -> null
        }
        if (error != null || busy) return@TextButton
        scope.launch {
            busy = true
            val cash = kind == "repayment" && method == 0
            // The server puts cash in the cashier's open shift: make sure this phone's shift has uploaded first.
            if (cash && g.store.device() != null) g.engine.syncNow(force = true)
            when (val r = g.debtors.record(s.customerId, kind, cents!!, if (kind == "repayment") (if (method == 0) "cash" else "mpesa") else null, code, note)) {
                is ApiResult.Ok -> {
                    if (cash) g.store.staff()?.let { st -> g.db.shifts().openFor(st.id)?.let { sh -> g.db.shifts().addCash(sh.clientId, cents) } }
                    toast(if (kind == "repayment") "Payment of ${Money.formatKES(cents)} recorded${if (cash && !r.value.second) " — no open shift, so it isn't in a drawer count" else ""}" else "Written off")
                    onDone(r.value.first)
                }
                else -> error = r.message
            }
            busy = false
        }
    }) { Text(if (kind == "repayment") "Record payment" else "Write off") } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}
