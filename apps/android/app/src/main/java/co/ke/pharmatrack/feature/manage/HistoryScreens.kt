package co.ke.pharmatrack.feature.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.manage.ShiftRow
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.repo.SessionState
import co.ke.pharmatrack.designsystem.ButtonKind
import co.ke.pharmatrack.designsystem.EmptyState
import co.ke.pharmatrack.designsystem.MoneyText
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.PtButton
import co.ke.pharmatrack.designsystem.PtCard
import co.ke.pharmatrack.designsystem.PtTextField
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.designsystem.StatusBadge
import co.ke.pharmatrack.designsystem.Tone
import co.ke.pharmatrack.domain.Money
import co.ke.pharmatrack.domain.Nairobi
import co.ke.pharmatrack.domain.printing.Receipts
import co.ke.pharmatrack.feature.till.receiptFromPayload
import co.ke.pharmatrack.hardware.PrinterError
import co.ke.pharmatrack.ui.Loaded
import co.ke.pharmatrack.ui.rememberLoader
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant

/** Date ranges for the history lists, as Nairobi days. */
enum class Range(val label: String, val days: Int?) { Today("Today", 1), Week("7 days", 7), Month("30 days", 30), All("All", null) }

private fun rangeFrom(r: Range): String? = r.days?.let { Instant.ofEpochMilli(Nairobi.dayStart(System.currentTimeMillis()) - (it - 1) * 86_400_000L).toString() }

@Composable
private fun RangeChips(range: Range, onPick: (Range) -> Unit) =
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        Range.entries.forEach { r -> FilterChip(r == range, { onPick(r) }, { Text(r.label) }) }
    }

@Composable
private fun Pager(page: Int, total: Int, per: Int, onPage: (Int) -> Unit) {
    if (total <= per) return
    val last = (total + per - 1) / per
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        PtButton("Newer", { onPage(page - 1) }, kind = ButtonKind.Secondary, enabled = page > 1)
        Text("${(page - 1) * per + 1}–${minOf(page * per, total)} of $total", Modifier.weight(1f), color = Pt.colors.textSecondary)
        PtButton("Older", { onPage(page + 1) }, kind = ButtonKind.Secondary, enabled = page < last)
    }
}

fun methodLabel(m: String) = when (m) { "cash" -> "Cash"; "mpesa" -> "M-Pesa"; "card" -> "Card"; "split" -> "Split"; "credit" -> "On credit"; else -> m }

/** Every sale in the pharmacy (or only the person's own without sales.view_all), from the server. */
@Composable
fun SalesHistoryScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, onThisPhone: () -> Unit, open: (String) -> Unit) {
    var q by remember { mutableStateOf("") }
    var range by remember { mutableStateOf(Range.Today) }
    var page by remember { mutableIntStateOf(1) }
    val loader = rememberLoader(q, range, page) { if (q.isNotBlank()) delay(300); g.history.sales(q, rangeFrom(range), null, page) }
    Page("Sales history", onBack, actions = { TextButton(onThisPhone) { Text("This phone") } }, refreshing = loader.refreshing, onRefresh = loader::reload) {
        if (!session.can("sales.view_all")) Text("Showing your own sales.", color = Pt.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        PtTextField(q, { q = it; page = 1 }, "Receipt number")
        RangeChips(range) { range = it; page = 1 }
        Loaded(loader, "Sales history") { p ->
            if (p.sales.isNotEmpty()) PtCard(Modifier.fillMaxWidth()) {
                Text("${p.total} sale${if (p.total == 1) "" else "s"}${if (p.total > 50) " · this page" else ""}", color = Pt.colors.textSecondary)
                MoneyText(p.sales.sumOf { it.totalCents }, style = MaterialTheme.typography.headlineSmall)
            }
            if (p.sales.isEmpty()) EmptyState(if (q.isBlank()) "No sales in this period" else "No receipt matches", "Sales sync here from every till.")
            p.sales.forEach { s -> PtCard(Modifier.fillMaxWidth().clickable { open(s.id) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(s.receipt ?: "—", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    MoneyText(s.totalCents, style = MaterialTheme.typography.titleSmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Text(listOfNotNull(at(s.at), s.cashier, "${s.items} item${if (s.items == 1) "" else "s"}", s.customer).joinToString(" · "),
                        color = Pt.colors.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    StatusBadge(methodLabel(s.method), if (s.method == "credit") Tone.Warning else Tone.Neutral)
                }
            } }
            Pager(page, p.total, 50) { page = it }
        }
    }
}

/** One server sale: lines, payment, and a reprint of its receipt. */
@Composable
fun SaleDetailScreen(g: AppGraph, saleId: String, onBack: () -> Unit, toast: (String) -> Unit) {
    val loader = rememberLoader(saleId) { g.history.sale(saleId) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val c = Pt.colors
    Page("Sale", onBack) {
        Loaded(loader, "This sale") { d ->
            val doc = remember(d) { runCatching { receiptFromPayload(d.payload, d.branch) }.getOrNull() }
            if (doc == null) { EmptyState("Couldn't show this receipt"); return@Loaded }
            Text(doc.receiptNumber, style = MaterialTheme.typography.titleLarge)
            Text("${doc.dateText} · ${d.cashier} · ${doc.paymentLabel}", color = c.textSecondary)
            PtCard(Modifier.fillMaxWidth()) {
                doc.lines.forEach { l -> Row { Column(Modifier.weight(1f)) { Text(l.name); Text(l.qtyLabel, color = c.textSecondary, style = MaterialTheme.typography.bodySmall) }; MoneyText(l.totalCents) } }
                if (doc.discountCents > 0) Row { Text("Discount", Modifier.weight(1f), color = c.textSecondary); Text("−" + Money.formatKES(doc.discountCents), color = c.textSecondary) }
                Row { Text("Total", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); MoneyText(doc.totalCents, style = MaterialTheme.typography.titleMedium) }
                doc.mpesaReference?.let { Text("M-Pesa $it", color = c.textSecondary) }
                doc.customer?.let { Text("Customer: $it${doc.customerPhone?.let { p -> " · $p" } ?: ""}", color = c.textSecondary) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                PtButton("Reprint receipt", { scope.launch { try { g.printer.printReceipt(doc, false); toast("Printing…") } catch (e: PrinterError) { toast(e.message ?: "Couldn't print") } } }, Modifier.weight(1f))
                PtButton("Share PDF", { runCatching { co.ke.pharmatrack.share.Share.receiptPdf(context, doc, g.printer.paper) }.onFailure { toast("Couldn't make the PDF") } }, Modifier.weight(1f), kind = ButtonKind.Secondary)
            }
            Surface(shape = RoundedCornerShape(8.dp), color = c.mutedStrong) {
                Text(Receipts.preview(doc, g.printer.paper).joinToString("\n"), fontFamily = FontFamily.Monospace, fontSize = 10.sp, modifier = Modifier.padding(Space.sm))
            }
        }
    }
}

/** Every till session in the pharmacy, with totals and variance; managers can close a shift left open. */
@Composable
fun ShiftHistoryScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, open: (String) -> Unit) {
    var range by remember { mutableStateOf(Range.Week) }
    var page by remember { mutableIntStateOf(1) }
    val loader = rememberLoader(range, page) { g.history.shifts(rangeFrom(range), null, page) }
    Page("Shift history", onBack) {
        RangeChips(range) { range = it; page = 1 }
        Loaded(loader, "Shift history") { p ->
            if (p.shifts.isEmpty()) EmptyState("No shifts in this period")
            p.shifts.forEach { s -> ShiftCard(s, Modifier.clickable { open(s.id) }) }
            Pager(page, p.total, 50) { page = it }
        }
    }
}

@Composable
private fun ShiftCard(s: ShiftRow, modifier: Modifier = Modifier) {
    val c = Pt.colors
    PtCard(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.cashier, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            if (s.closedAt == null) StatusBadge("Open", Tone.Success) else VarianceBadge(s.varianceCents)
        }
        val opened = at(s.openedAt); val closed = s.closedAt?.let(::at)
        val span = when { closed == null -> opened; closed.take(10) == opened.take(10) -> "$opened – ${closed.drop(11)}"; else -> "$opened – $closed" }
        Text(listOfNotNull(span, s.branch).joinToString(" · "), color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        Row { Text("${s.saleCount} sale${if (s.saleCount == 1) "" else "s"}", Modifier.weight(1f), color = c.textSecondary); MoneyText(s.totalCents) }
    }
}

/** Same thresholds as web/1.x (lib/shifts/variance.ts): within ±KES 50 is balanced, KES 500+ is serious. */
@Composable
private fun VarianceBadge(v: Long?) {
    val kes = v?.let { kotlin.math.abs(it) / 100 }
    when {
        v == null || kes == null -> StatusBadge("No count", Tone.Neutral)
        v == 0L -> StatusBadge("Balanced", Tone.Success)
        kes < 50 -> StatusBadge((if (v > 0) "Over " else "Short ") + Money.formatKESShort(kotlin.math.abs(v)) + " · OK", Tone.Success)
        else -> StatusBadge((if (v > 0) "Over " else "Short ") + Money.formatKES(kotlin.math.abs(v)), if (kes >= 500) Tone.Danger else Tone.Warning)
    }
}

@Composable
fun ShiftDetailScreen(g: AppGraph, session: SessionState, shiftId: String, onBack: () -> Unit, toast: (String) -> Unit) {
    val loader = rememberLoader(shiftId) { g.history.shiftDetail(shiftId) }
    var closing by remember { mutableStateOf(false) }
    val c = Pt.colors
    Page("Shift", onBack) {
        Loaded(loader, "This shift") { s ->
            Text(s.cashier, style = MaterialTheme.typography.titleLarge)
            Text("Opened ${at(s.openedAt)}" + (s.closedAt?.let { " · closed ${at(it)}" } ?: " · still open"), color = c.textSecondary)
            PtCard(Modifier.fillMaxWidth()) {
                @Composable fun line(label: String, cents: Long?, strong: Boolean = false) = Row {
                    Text(label, Modifier.weight(1f), color = if (strong) c.text else c.textSecondary, style = if (strong) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium)
                    Text(cents?.let(Money::formatKES) ?: "—", style = if (strong) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium)
                }
                line("Sales (${s.saleCount})", s.totalCents, strong = true)
                line("Cash", s.cashCents); line("M-Pesa", s.mpesaCents); line("Card", s.cardCents)
                if (s.creditCents > 0) line("On credit", s.creditCents)
                if (s.splitCents > 0) Text("Includes ${Money.formatKES(s.splitCents)} of split payments, counted above by method.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            PtCard(Modifier.fillMaxWidth()) {
                Text("Cash drawer", style = MaterialTheme.typography.titleSmall)
                @Composable fun line(label: String, cents: Long?) = Row { Text(label, Modifier.weight(1f), color = c.textSecondary); Text(cents?.let(Money::formatKES) ?: "—") }
                line("Opening float", s.floatCents); line("Cash sales", s.cashCents)
                if (s.repaymentsCents > 0) line("Debt repayments (cash)", s.repaymentsCents)
                line("Expected", s.floatCents + s.cashCents + s.repaymentsCents)
                line("Counted", s.closingCents)
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Variance", Modifier.weight(1f)); if (s.closedAt != null) VarianceBadge(s.varianceCents) else Text("—") }
            }
            s.notes?.let { PtCard(Modifier.fillMaxWidth()) { Text("Notes", style = MaterialTheme.typography.titleSmall); Text(it) } }
            if (s.closedAt == null && session.can("shifts.close_others")) {
                PtButton("Close this shift", { closing = true }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
                Text("For a shift left open on another till. Your own shift closes from the Shift screen.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            if (closing) ForceCloseDialog(g, s, onDone = { closing = false; toast("Shift closed"); loader.reload() }, onDismiss = { closing = false })
        }
    }
}

@Composable
private fun ForceCloseDialog(g: AppGraph, s: ShiftRow, onDone: () -> Unit, onDismiss: () -> Unit) {
    var cash by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Close ${s.cashier}'s shift") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text("If you counted the drawer, enter the cash. Leave it empty if nobody counted — then no variance is recorded.", color = Pt.colors.textSecondary)
            PtTextField(cash, { cash = it.filter { ch -> ch.isDigit() || ch == '.' } }, "Cash counted (KES, optional)", keyboardType = KeyboardType.Decimal)
            PtTextField(note, { note = it.take(500) }, "Note (optional)")
            error?.let { Text(it, color = Pt.colors.red) }
        }
    }, confirmButton = { TextButton({
        val cents = if (cash.isBlank()) null else runCatching { Money.toCents(cash) }.getOrNull()
        if (cash.isNotBlank() && cents == null) { error = "Enter the cash as a number"; return@TextButton }
        if (busy) return@TextButton
        scope.launch {
            busy = true
            when (val r = g.history.forceClose(s.id, cents, note)) { is ApiResult.Ok -> onDone(); else -> error = r.message }
            busy = false
        }
    }) { Text("Close shift", color = Pt.colors.red) } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}
