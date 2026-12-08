package co.ke.pharmatrack.feature.manage

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import co.ke.pharmatrack.domain.Words
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.manage.DayPoint
import co.ke.pharmatrack.data.manage.Mix
import co.ke.pharmatrack.data.manage.RecentSale
import co.ke.pharmatrack.data.manage.TopProduct
import co.ke.pharmatrack.data.repo.SessionState
import co.ke.pharmatrack.designsystem.EmptyState
import co.ke.pharmatrack.designsystem.MoneyText
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.PtCard
import co.ke.pharmatrack.designsystem.Segmented
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.designsystem.StatusBadge
import co.ke.pharmatrack.designsystem.Tone
import co.ke.pharmatrack.domain.Money
import co.ke.pharmatrack.domain.Nairobi
import co.ke.pharmatrack.ui.Loaded
import co.ke.pharmatrack.ui.rememberLoader
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import androidx.compose.ui.draw.clip

/** Branch filter: hidden for branch-locked staff and single-branch pharmacies. null = all branches. */
@Composable
fun BranchChips(session: SessionState, branchId: String?, onPick: (String?) -> Unit) {
    val me = session.me ?: return
    if (me.branchLocked || me.branches.size < 2) return
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        FilterChip(branchId == null, { onPick(null) }, { Text("All branches") })
        me.branches.forEach { b -> FilterChip(branchId == b.id, { onPick(b.id) }, { Text(b.name) }) }
    }
}

/** Branch the person works on when they can't choose; otherwise the phone's branch. */
fun defaultBranch(session: SessionState): String? = session.me?.let { if (it.branchLocked) it.branchId else session.branchId }

@Composable
private fun Kpi(label: String, modifier: Modifier = Modifier, value: @Composable () -> Unit) =
    PtCard(modifier) { Text(label, color = Pt.colors.textSecondary, style = MaterialTheme.typography.bodySmall); value() }

@Composable
private fun KpiRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm), content = content)

private val DAY = DateTimeFormatter.ofPattern("EEE")
private val DM = DateTimeFormatter.ofPattern("d MMM")

/** Bars of [values] with labels under them; the tallest bar fills the height. */
@Composable
fun BarChart(values: List<Long>, labels: List<String>, modifier: Modifier = Modifier, color: Color = Pt.colors.green) {
    val c = Pt.colors
    val max = (values.maxOrNull() ?: 0).coerceAtLeast(1)
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(140.dp)) {
            val n = values.size.coerceAtLeast(1)
            val slot = size.width / n; val w = slot * 0.62f
            drawLine(c.border, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
            values.forEachIndexed { i, v ->
                val h = (v.toFloat() / max) * (size.height - 4.dp.toPx())
                if (h > 0) drawRoundRect(color, Offset(i * slot + (slot - w) / 2, size.height - h), Size(w, h), CornerRadius(4.dp.toPx()))
            }
        }
        Row(Modifier.fillMaxWidth()) { labels.forEach { Text(it, Modifier.weight(1f), color = c.textTertiary, style = MaterialTheme.typography.labelSmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center) } }
    }
}

@Composable
private fun MixCard(mix: Mix) {
    val c = Pt.colors
    val parts = listOf(Triple("Cash", mix.cashCents, c.green), Triple("M-Pesa", mix.mpesaCents, c.green600), Triple("Card", mix.cardCents, c.blue), Triple("On credit", mix.creditCents, c.amber)).filter { it.second > 0 }
    PtCard(Modifier.fillMaxWidth()) {
        Text("How customers paid", style = MaterialTheme.typography.titleSmall)
        if (parts.isEmpty()) Text("No payments yet", color = c.textSecondary)
        val total = parts.sumOf { it.second }.coerceAtLeast(1)
        Row(Modifier.fillMaxWidth().height(10.dp)) { parts.forEach { (_, v, col) -> Box(Modifier.weight(v.toFloat() / total).fillMaxSize().background(col)) } }
        parts.forEach { (label, v, col) -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Box(Modifier.size(10.dp).background(col, CircleShape)); Text(label, Modifier.weight(1f)); Text("${Math.round(v * 100.0 / total)}%", color = c.textSecondary); MoneyText(v)
        } }
    }
}

/** A card title with an "Export CSV" action. */
@Composable
private fun CardTitle(title: String, onCsv: (() -> Unit)?) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
    onCsv?.let { androidx.compose.material3.TextButton(it) { Text("Export CSV") } }
}

@Composable
private fun TopProducts(title: String, top: List<TopProduct>, onCsv: (() -> Unit)? = null) = PtCard(Modifier.fillMaxWidth()) {
    CardTitle(title, onCsv.takeIf { top.isNotEmpty() })
    if (top.isEmpty()) Text("No sales yet", color = Pt.colors.textSecondary)
    top.forEachIndexed { i, p -> Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${i + 1}. ${p.name}")
            Text(listOfNotNull("${p.qty} sold", p.profitCents?.let { "profit ${Money.formatKES(it)}" }, p.margin?.let { "${Math.round(it * 100)}% margin" }).joinToString(" · "),
                color = Pt.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
        MoneyText(p.revenueCents)
    } }
}

@Composable
private fun RecentList(title: String, list: List<RecentSale>, openSale: (String) -> Unit, onCsv: (() -> Unit)? = null) = PtCard(Modifier.fillMaxWidth()) {
    CardTitle(title, onCsv.takeIf { list.isNotEmpty() })
    if (list.isEmpty()) Text("No sales yet", color = Pt.colors.textSecondary)
    list.forEach { s -> Row(Modifier.fillMaxWidth().clickable { openSale(s.id) }.padding(vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(s.receipt ?: "—"); Text("${at(s.at)} · ${methodLabel(s.method)}", color = Pt.colors.textSecondary, style = MaterialTheme.typography.bodySmall) }
        MoneyText(s.totalCents)
    } }
}

/** Today at a glance: takings, payment mix, the week, best sellers and stock alerts. */
@Composable
fun DashboardScreen(g: AppGraph, session: SessionState, openSale: (String) -> Unit, openInventory: () -> Unit, openReports: (() -> Unit)?, go: (String) -> Unit = {}) {
    var branch by remember { mutableStateOf(defaultBranch(session)) }
    val loader = rememberLoader(branch) { g.insights.dashboard(branch) }
    val c = Pt.colors
    co.ke.pharmatrack.ui.Refreshable(loader.refreshing, loader::reload, Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Space.lg).widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("Today", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() }); Text(co.ke.pharmatrack.domain.Words.day(System.currentTimeMillis()), color = c.textSecondary) }
            openReports?.let { androidx.compose.material3.TextButton(it) { Text("Reports") } }
        }
        BranchChips(session, branch) { branch = it }
        SetupCard(g, go)
        if (session.can("appointments.manage") && session.hasFeature("appointments")) CallsCard(g, branch) { go("call-list") }
        Loaded(loader, "The dashboard") { d ->
            Kpi("Sales today", Modifier.fillMaxWidth()) { MoneyText(d.revenueCents, style = MaterialTheme.typography.headlineMedium) }
            KpiRow {
                Kpi("Transactions", Modifier.weight(1f)) { Text("${d.transactions}", style = MaterialTheme.typography.titleLarge) }
                Kpi("Average sale", Modifier.weight(1f)) { MoneyText(d.avgBasketCents, style = MaterialTheme.typography.titleLarge) }
            }
            if (d.outOfStock + d.lowStock + d.expiring > 0) PtCard(Modifier.fillMaxWidth().clickable(onClick = openInventory)) {
                Text("Stock needing attention", style = MaterialTheme.typography.titleSmall)
                // Each count opens Inventory showing just those products.
                fun show(filter: String) { g.inventoryFilter.value = filter; openInventory() }
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    @Composable fun chip(text: String, tone: Tone, filter: String) = androidx.compose.foundation.layout.Box(
                        Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).clickable(onClickLabel = "Show these products") { show(filter) }.padding(vertical = Space.xs)) { StatusBadge(text, tone) }
                    if (d.outOfStock > 0) chip("${d.outOfStock} out of stock ›", Tone.Danger, "out_of_stock")
                    if (d.lowStock > 0) chip("${d.lowStock} low ›", Tone.Warning, "low_stock")
                    if (d.expiring > 0) chip("${d.expiring} expiring ≤90 days ›", Tone.Warning, "expiring")
                }
                Text("Low = selling products at or below their reorder level.", color = c.textTertiary, style = MaterialTheme.typography.bodySmall)
            }
            MixCard(d.mix)
            PtCard(Modifier.fillMaxWidth()) {
                Row { Text("Last 7 days", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall); MoneyText(d.week.sumOf { it.totalCents }, color = c.textSecondary) }
                BarChart(d.week.map { it.totalCents }, d.week.map { runCatching { LocalDate.parse(it.date).format(DAY) }.getOrDefault("") })
            }
            TopProducts("Best sellers · 30 days", d.top)
            RecentList("Latest sales", d.recent, openSale)
        }
    }
    }
}

private enum class Period(val label: String) { Today("Today"), Week("7 days"), Month("This month"), Last("Last month"), Year("This year") }

private fun bounds(p: Period): Pair<String, String> {
    val today = Instant.now().atOffset(Nairobi.OFFSET).toLocalDate()
    val (a, b) = when (p) {
        Period.Today -> today to today
        Period.Week -> today.minusDays(6) to today
        Period.Month -> today.withDayOfMonth(1) to today
        Period.Last -> today.minusMonths(1).withDayOfMonth(1).let { it to it.plusMonths(1).minusDays(1) }
        Period.Year -> today.withDayOfYear(1) to today
    }
    return a.toString() to b.toString()
}

/** Sales, profit and stock value for a period (reports.view; stock value for the owner). */
@Composable
fun ReportsScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, openSale: (String) -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    var period by remember { mutableStateOf(Period.Week) }
    var branch by remember { mutableStateOf(defaultBranch(session)) }
    val owner = session.me?.role == "owner"
    val tabs = listOfNotNull("Sales", "Profit", "Stock", if (owner) "Stock value" else null)
    Page("Reports", onBack) {
        if (!session.can("reports.view")) { EmptyState("Not available", "Ask the owner for access to reports."); return@Page }
        if (!session.hasFeature("reports")) { EmptyState("Not on your plan", "Your plan doesn't include reports. See Billing."); return@Page }
        Segmented(tabs, tab, { tab = it }, Modifier.fillMaxWidth())
        if (tab < 2) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Period.entries.forEach { p -> FilterChip(p == period, { period = p }, { Text(p.label) }) }
        }
        BranchChips(session, branch) { branch = it }
        val (from, to) = bounds(period)
        when (tab) {
            0 -> SalesTab(g, from, to, branch, openSale, canCost = session.can("cost.view"))
            1 -> ProfitTab(g, from, to, branch, canCost = session.can("cost.view"))
            2 -> InventoryTab(g, branch, canCost = session.can("cost.view"))
            else -> StockValueTab(g, branch)
        }
    }
}

@Composable
private fun SalesTab(g: AppGraph, from: String, to: String, branch: String?, openSale: (String) -> Unit, canCost: Boolean) {
    val loader = rememberLoader(from, to, branch) { g.insights.sales(from, to, branch) }
    val c = Pt.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    fun share(kind: String, headers: List<String>, rows: List<List<Any?>>) =
        runCatching { co.ke.pharmatrack.share.Share.csv(context, co.ke.pharmatrack.domain.Csv.fileName(kind, from, to), headers, rows) }
    Loaded(loader, "This report") { r ->
        Kpi("Sales", Modifier.fillMaxWidth()) {
            MoneyText(r.revenueCents, style = MaterialTheme.typography.headlineMedium)
            Text("${r.count} sale${if (r.count == 1) "" else "s"}${if (r.discountCents > 0) " · ${Money.formatKES(r.discountCents)} discounts" else ""}", color = c.textSecondary)
        }
        KpiRow {
            Kpi("Gross profit", Modifier.weight(1f)) { MoneyText(r.profitCents, style = MaterialTheme.typography.titleLarge) }
            Kpi("Margin", Modifier.weight(1f)) { Text(if (r.revenueCents > 0) "${Math.round(r.profitCents * 1000.0 / r.revenueCents) / 10.0}%" else "—", style = MaterialTheme.typography.titleLarge) }
        }
        if (r.days.size > 1) PtCard(Modifier.fillMaxWidth()) {
            Text("By day", style = MaterialTheme.typography.titleSmall)
            val days = r.days.takeLast(31)
            BarChart(days.map { it.totalCents }, days.mapIndexed { i, d -> if (days.size <= 7 || i % (days.size / 6 + 1) == 0) runCatching { LocalDate.parse(d.date).format(DM) }.getOrDefault("") else "" })
        }
        MixCard(r.mix)
        if (r.cashiers.isNotEmpty()) PtCard(Modifier.fillMaxWidth()) {
            CardTitle("By cashier") { share("sales-by-cashier", listOf("Cashier", "Sales", "Revenue (KES)"), r.cashiers.map { listOf(it.name, it.count, co.ke.pharmatrack.domain.Csv.kes(it.revenueCents)) }) }
            r.cashiers.forEach { k -> Row { Text(k.name, Modifier.weight(1f)); Text("${k.count} · ", color = c.textSecondary); MoneyText(k.revenueCents) } }
        }
        TopProducts("Top products", r.top) {
            val k = co.ke.pharmatrack.domain.Csv::kes
            if (canCost) share("top-products", listOf("Product", "Quantity", "Revenue (KES)", "Cost (KES)", "Profit (KES)", "Margin (%)"),
                r.top.map { p -> listOf(p.name, p.qty, k(p.revenueCents), p.profitCents?.let { k(p.revenueCents - it) }, p.profitCents?.let(k), p.margin?.let { Math.round(it * 1000) / 10.0 }) })
            else share("top-products", listOf("Product", "Quantity", "Revenue (KES)"), r.top.map { p -> listOf(p.name, p.qty, k(p.revenueCents)) })
        }
        RecentList("Transactions${if (r.count > 100) " (latest 100)" else ""}", r.transactions, openSale) {
            share("transactions", listOf("Receipt", "Date", "Payment method", "Total (KES)"),
                r.transactions.map { listOf(it.receipt ?: "", at(it.at), methodLabel(it.method), co.ke.pharmatrack.domain.Csv.kes(it.totalCents)) })
        }
        Text("Profit uses each batch's cost, or the product's cost when a batch has none.", color = c.textTertiary, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ProfitTab(g: AppGraph, from: String, to: String, branch: String?, canCost: Boolean) {
    val loader = rememberLoader(from, to, branch) { g.insights.financial(from, to, branch) }
    val c = Pt.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    Loaded(loader, "This report") { r ->
        KpiRow {
            Kpi("Revenue", Modifier.weight(1f)) { MoneyText(r.revenueCents, style = MaterialTheme.typography.titleLarge) }
            Kpi("Gross profit", Modifier.weight(1f)) { MoneyText(r.profitCents, style = MaterialTheme.typography.titleLarge) }
        }
        KpiRow {
            Kpi("Average sale", Modifier.weight(1f)) { MoneyText(r.avgCents, style = MaterialTheme.typography.titleLarge) }
            Kpi("Discounts", Modifier.weight(1f)) { MoneyText(r.discountCents, style = MaterialTheme.typography.titleLarge) }
        }
        if (r.months.isEmpty()) EmptyState("No sales in this period")
        else androidx.compose.material3.TextButton({
            val k = co.ke.pharmatrack.domain.Csv::kes
            runCatching { co.ke.pharmatrack.share.Share.csv(context, co.ke.pharmatrack.domain.Csv.fileName("financial", from, to),
                if (canCost) listOf("Month", "Transactions", "Revenue (KES)", "Discounts (KES)", "Gross profit (KES)", "Net revenue (KES)") else listOf("Month", "Transactions", "Revenue (KES)", "Discounts (KES)", "Net revenue (KES)"),
                r.months.map { m -> if (canCost) listOf(m.month, m.count, k(m.revenueCents), k(m.discountCents), k(m.profitCents), k(m.revenueCents - m.discountCents))
                    else listOf(m.month, m.count, k(m.revenueCents), k(m.discountCents), k(m.revenueCents - m.discountCents)) }) }
        }) { Text("Export monthly CSV") }
        if (r.months.size > 1) PtCard(Modifier.fillMaxWidth()) {
            Text("Profit by month", style = MaterialTheme.typography.titleSmall)
            BarChart(r.months.map { it.profitCents.coerceAtLeast(0) }, r.months.map { runCatching { LocalDate.parse(it.month + "-01").format(DateTimeFormatter.ofPattern("MMM")) }.getOrDefault(it.month) })
        }
        r.months.reversed().forEach { m -> PtCard(Modifier.fillMaxWidth()) {
            Row { Text(runCatching { LocalDate.parse(m.month + "-01").format(DateTimeFormatter.ofPattern("MMMM yyyy")) }.getOrDefault(m.month), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall); MoneyText(m.revenueCents) }
            Text("${Words.count(m.count, "sale")} · profit ${Money.formatKES(m.profitCents)}${if (m.discountCents > 0) " · discounts ${Money.formatKES(m.discountCents)}" else ""}", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        } }
    }
}

@Composable
private fun StockValueTab(g: AppGraph, branch: String?) {
    val loader = rememberLoader(branch) { g.insights.stockValue(branch) }
    val c = Pt.colors
    Loaded(loader, "Stock value") { v ->
        Kpi("Stock at cost", Modifier.fillMaxWidth()) { MoneyText(v.costCents, style = MaterialTheme.typography.headlineMedium); Text("${Words.count(v.units, "unit")} · ${Words.count(v.products, "product")}", color = c.textSecondary) }
        KpiRow {
            Kpi("At selling price", Modifier.weight(1f)) { MoneyText(v.retailCents, style = MaterialTheme.typography.titleLarge) }
            Kpi("Potential profit", Modifier.weight(1f)) { MoneyText(v.profitCents, style = MaterialTheme.typography.titleLarge); v.marginPercent?.let { Text("$it% margin", color = c.textSecondary) } }
        }
        if (v.expiredProducts > 0) Kpi("Expired stock (at cost)", Modifier.fillMaxWidth()) { MoneyText(v.expiredCostCents, color = c.red); Text("${Words.count(v.expiredProducts, "product")} — write it off in Inventory", color = c.textSecondary) }
        if (v.missingCost > 0) Text("${Words.count(v.missingCost, "product")} have no cost price, so they aren't in the cost or profit figures.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
    }
}

private val STOCK_FILTERS = listOf("all" to "All", "out_of_stock" to "Out of stock", "low_stock" to "Low stock", "expiring" to "Expiring", "controlled" to "Controlled")
private fun stockStatus(s: String) = when (s) { "out_of_stock" -> "Out of stock" to Tone.Danger; "low_stock" -> "Low stock" to Tone.Warning; "expiring" -> "Expiring" to Tone.Warning; else -> "OK" to Tone.Success }

/** Inventory report (1.x InventorySummary): counts, filters, every product's stock, CSV. */
@Composable
private fun InventoryTab(g: AppGraph, branch: String?, canCost: Boolean) {
    val loader = rememberLoader(branch) { g.insights.inventory(branch) }
    var filter by remember { mutableStateOf("all") }
    var shown by remember { mutableIntStateOf(100) }
    val c = Pt.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    Loaded(loader, "The inventory report") { r ->
        KpiRow {
            Kpi("Products", Modifier.weight(1f)) { Text("${r.totalSkus}", style = MaterialTheme.typography.titleLarge) }
            Kpi("Out of stock", Modifier.weight(1f)) { Text("${r.outOfStock}", style = MaterialTheme.typography.titleLarge, color = if (r.outOfStock > 0) c.red else c.text) }
        }
        KpiRow {
            Kpi("Low stock", Modifier.weight(1f)) { Text("${r.lowStock}", style = MaterialTheme.typography.titleLarge, color = if (r.lowStock > 0) c.amber else c.text) }
            Kpi("Expiring ≤90 days", Modifier.weight(1f)) { Text("${r.expiring}", style = MaterialTheme.typography.titleLarge, color = if (r.expiring > 0) c.amber else c.text) }
        }
        val counts = mapOf("all" to r.totalSkus, "out_of_stock" to r.outOfStock, "low_stock" to r.lowStock, "expiring" to r.expiring, "controlled" to r.controlled)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            STOCK_FILTERS.forEach { (k, l) -> FilterChip(filter == k, { filter = k; shown = 100 }, { Text("$l (${counts[k] ?: 0})") }) }
        }
        val items = r.items.filter { when (filter) { "all" -> true; "controlled" -> it.controlled; else -> it.status == filter } }
        PtCard(Modifier.fillMaxWidth()) {
            CardTitle("${items.size} product${if (items.size == 1) "" else "s"}") {
                val k: (Long?) -> Any? = { it?.let(co.ke.pharmatrack.domain.Csv::kes) ?: "" }
                val head = listOf("Product", "Brand", "Strength", "Form", "Stock on hand", "Reorder level", "Days to expiry", "Status", "Controlled", "Selling price (KES)")
                runCatching { co.ke.pharmatrack.share.Share.csv(context, co.ke.pharmatrack.domain.Csv.fileName("inventory"), if (canCost) head + "Cost price (KES)" else head,
                    items.map { i -> listOf<Any?>(i.name, i.brand ?: "", i.strength ?: "", i.form ?: "", i.stock, i.reorder, i.expiryDays ?: "", stockStatus(i.status).first,
                        if (i.controlled) "Yes" else "No", k(i.priceCents)).let { if (canCost) it + k(i.costCents) else it } }) }
            }
            if (items.isEmpty()) Text("Nothing here", color = c.textSecondary)
            items.take(shown).forEach { i -> Row(Modifier.fillMaxWidth().padding(vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(Words.withStrength(i.name, i.strength))
                    Text(listOfNotNull("${i.stock} in stock", "reorder at ${i.reorder}", i.expiryDays?.takeIf { d -> d <= 90 }?.let { d -> if (d < 0) "expired" else "expires in ${Words.count(d, "day")}" },
                        if (i.controlled) "controlled" else null).joinToString(" · "), color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                }
                stockStatus(i.status).let { (l, t) -> StatusBadge(l, t) }
            } }
            if (items.size > shown) androidx.compose.material3.TextButton({ shown += 100 }) { Text("Show more (${items.size - shown} left)") }
        }
    }
}

/** Steps a step's button opens (1.x SetupCard ROUTE). */
private val SETUP_ROUTE = mapOf("products" to "catalog-seed", "prices" to "products", "stock" to "receive", "first_sale" to "pos")

/** "Get your pharmacy selling" (ADR-019): owners and managers, until the first sale. */
@Composable
private fun SetupCard(g: AppGraph, go: (String) -> Unit) {
    val loader = rememberLoader(Unit) { g.insights.setupGuide() }
    val p = (loader.value as? co.ke.pharmatrack.ui.Load.Ready)?.value ?: return
    if (p.ready) return
    val c = Pt.colors
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val core = p.steps.filter { it.core }
    val next = core.firstOrNull { it.key == p.next }
    PtCard(Modifier.fillMaxWidth()) {
        Text("Get your pharmacy selling", style = MaterialTheme.typography.titleMedium)
        Text("${p.coreDone} of ${p.coreTotal} done · about ${Words.count(p.minutesLeft, "minute")} left", color = c.textSecondary)
        androidx.compose.material3.LinearProgressIndicator(progress = { if (p.coreTotal > 0) p.coreDone.toFloat() / p.coreTotal else 0f }, modifier = Modifier.fillMaxWidth())
        core.forEach { s -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text(if (s.done) "✓" else "○", color = if (s.done || s.key == p.next) c.green else c.textTertiary)
            Text(s.title, Modifier.weight(1f), color = if (s.done) c.textSecondary else c.text)
            s.detail?.let { Text(it, color = c.textTertiary, style = MaterialTheme.typography.bodySmall) }
        } }
        next?.let { n ->
            Text(n.why, color = c.textSecondary)
            SETUP_ROUTE[n.key]?.let { route -> co.ke.pharmatrack.designsystem.PtButton(n.actionLabel, { go(route) }, Modifier.fillMaxWidth()) }
        }
        androidx.compose.material3.TextButton({ scope.launch { if (g.insights.hideSetupGuide() is co.ke.pharmatrack.data.net.ApiResult.Ok) loader.set(null) } }) { Text("Hide this guide") }
    }
}

/** Tomorrow's appointments still to call about (1.x ClientsToCallCard, short form). */
@Composable
private fun CallsCard(g: AppGraph, branch: String?, open: () -> Unit) {
    val list = (rememberLoader(branch) { g.clinical.callList(branch) }.value as? co.ke.pharmatrack.ui.Load.Ready)?.value ?: return
    val toCall = list.tomorrow.count { it.status == "scheduled" && it.outcome == null }
    if (list.today.isEmpty() && list.tomorrow.isEmpty()) return
    PtCard(Modifier.fillMaxWidth().clickable(onClick = open)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Clients to call", style = MaterialTheme.typography.titleSmall)
                Text(if (toCall > 0) "$toCall to call about tomorrow's appointments" else "Everyone for tomorrow has been called", color = Pt.colors.textSecondary)
            }
            Text("${list.today.size} today", color = Pt.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}
