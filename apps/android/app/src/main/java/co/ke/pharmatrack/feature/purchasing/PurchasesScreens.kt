package co.ke.pharmatrack.feature.purchasing

import co.ke.pharmatrack.domain.Words
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.db.KvRow
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.net.getOrNull
import co.ke.pharmatrack.data.repo.SessionState
import co.ke.pharmatrack.data.stock.OrderLine
import co.ke.pharmatrack.data.stock.StockProduct
import co.ke.pharmatrack.data.stock.StockRepository
import co.ke.pharmatrack.data.stock.Suggestion
import co.ke.pharmatrack.designsystem.Banner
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
import co.ke.pharmatrack.feature.stock.DateField
import co.ke.pharmatrack.feature.stock.nairobiToday
import co.ke.pharmatrack.feature.stock.prettyDate
import co.ke.pharmatrack.ui.Loaded
import co.ke.pharmatrack.ui.rememberLoader
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

val STATUS = mapOf("draft" to ("Draft" to Tone.Neutral), "sent" to ("Sent" to Tone.Info), "partially_received" to ("Partly received" to Tone.Warning),
    "received" to ("Received" to Tone.Success), "cancelled" to ("Cancelled" to Tone.Neutral))

@Composable
fun PoBadge(status: String) { val (l, t) = STATUS[status] ?: (status to Tone.Neutral); StatusBadge(l, t) }

/** Purchases: orders (with Receive on sent ones) and supplier invoices. */
@Composable
fun PurchasesScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, openOrder: (String, Boolean) -> Unit, newOrder: () -> Unit, openInvoice: (String) -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("open") }
    var q by remember { mutableStateOf("") }
    var flagged by remember { mutableStateOf(false) }
    val orders = rememberLoader(status, session.branchId) { g.purchasing.orders(status, session.branchId) }
    val invoices = rememberLoader(q, flagged) { delay(250); g.purchasing.invoices(q.trim(), flagged, 0) }
    val c = Pt.colors
    val canReceive = session.can("purchasing.receive")
    Scaffold(topBar = { PtTopBar("Purchases", onBack) { if (session.can("purchasing.manage")) IconButton(newOrder) { Icon(Icons.Outlined.Add, "New order") } } }, containerColor = c.bg) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(Space.lg).widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            if (!session.can("purchasing.manage") && !canReceive) { EmptyState("Not available", "Ask the owner for purchasing access."); return@Column }
            Segmented(listOf("Orders", "Supplier invoices"), tab, { tab = it }, Modifier.fillMaxWidth())
            if (tab == 0) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    listOf("open" to "Open", "draft" to "Drafts", "sent" to "Sent", "partially_received" to "Partly received", "received" to "Received", "cancelled" to "Cancelled", "all" to "All")
                        .forEach { (k, l) -> FilterChip(status == k, { status = k }, { Text(l) }) }
                }
                if (session.can("purchasing.manage")) PtButton("New order (restock planner)", newOrder, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
                Loaded(orders, "Purchase orders") { list ->
                    if (list.isEmpty()) EmptyState("No orders here", "Use the restock planner to order what's running low.")
                    list.forEach { o -> PtCard(Modifier.fillMaxWidth().clickable { openOrder(o.id, false) }) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                            Text(o.supplierName ?: "No supplier", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f)); PoBadge(o.status)
                        }
                        Text("${o.poNumber}${o.invoiceNumber?.let { " · inv $it" } ?: ""} · ${o.itemCount} item${if (o.itemCount == 1) "" else "s"} · created ${prettyDate(o.createdAt)}${o.expectedDate?.takeIf { o.status != "received" }?.let { " · due ${prettyDate(it)}" } ?: ""}",
                            color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            o.totalCents?.let { MoneyText(it, Modifier.weight(1f)) } ?: Row(Modifier.weight(1f)) {}
                            if (canReceive && (o.status == "sent" || o.status == "partially_received")) PtButton("Receive", { openOrder(o.id, true) }, kind = ButtonKind.Secondary)
                        }
                    } }
                }
            } else {
                PtTextField(q, { q = it }, "Search invoices", placeholder = "Invoice no., supplier or PO", imeAction = androidx.compose.ui.text.input.ImeAction.Search)
                FilterChip(flagged, { flagged = !flagged }, { Text("Needs a look") })
                Loaded(invoices, "Supplier invoices") { (list, _) ->
                    if (list.isEmpty()) EmptyState(if (q.isBlank() && !flagged) "No supplier invoices yet" else "No invoices match")
                    list.forEach { i -> PtCard(Modifier.fillMaxWidth().clickable { openInvoice(i.id) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(i.invoiceNumber ?: "No invoice number", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            if (i.invoiceNumber == null || i.differenceCents != null) StatusBadge("Needs a look", Tone.Warning)
                        }
                        Text("${i.supplierName ?: "No supplier"} · ${prettyDate(i.invoiceDate)} · ${Words.count(i.lineCount, "line")}${i.poNumber?.let { " · $it" } ?: ""}", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                        (i.invoiceTotalCents ?: i.linesTotalCents)?.let { MoneyText(it) }
                    } }
                }
            }
        }
    }
}

// ── Restock planner (web PRs #96/#97) ───────────────────────────────────────
private data class PlanLine(val productId: String, val name: String, val strength: String?, val baseUnit: String, val packLabel: String?, val unitsPerPack: Int,
                            val packs: Int, val costCents: Long?, val supplierId: String?, val hint: String, val reason: String)

private val REASON = mapOf("out_of_stock" to ("Out of stock" to Tone.Danger), "low_stock" to ("Low" to Tone.Warning), "demand" to ("Selling fast" to Tone.Info), "manual" to ("Added" to Tone.Neutral))
private val START = listOf("all" to "All suggestions", "urgent" to "Out of stock & low", "pick" to "I'll pick")
private val START_HINT = mapOf("all" to "Out of stock, low and selling fast are ticked.", "urgent" to "Only what has run out or is below its reorder level is ticked.",
    "pick" to "Nothing is ticked. Search for drugs to add, or open the suggestions below.")
fun tickedByDefault(reason: String, startWith: String) = when { reason == "manual" -> true; startWith == "pick" -> false; startWith == "urgent" -> reason != "demand"; else -> true }

/** Restock planner: suggestions sized from sales, Start with, tick / search-pick, one draft per supplier. */
@Composable
fun RestockPlannerScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, openOrder: (String) -> Unit, toast: (String) -> Unit) {
    val c = Pt.colors
    val canCost = session.can("cost.view")
    val branch = session.branchId
    var window by remember { mutableIntStateOf(30) }
    var cover by remember { mutableIntStateOf(30) }
    var costBasis by remember { mutableStateOf("last") }
    var expected by remember { mutableStateOf("") }
    var startWith by remember { mutableStateOf("all") }
    LaunchedEffect(Unit) { g.db.kv().get("pt.restock.startWith")?.let { if (it in START.map { s -> s.first }) startWith = it } }
    val edits = remember { mutableStateMapOf<String, PlanLine>() }
    val ticks = remember { mutableStateMapOf<String, Boolean>() }
    val removed = remember { mutableStateMapOf<String, Boolean>() }
    var showRest by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<StockProduct>>(emptyList()) }
    var creating by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val loader = rememberLoader(branch, window, cover, costBasis) {
        if (branch == null) ApiResult.Http(400, "Pick a branch to restock — Settings → Branch on this phone.", null, null) else g.purchasing.suggestions(branch, window, cover, costBasis)
    }
    val suppliers by produceState(emptyList<StockRepository.Supplier>()) { value = g.stock.suppliers().getOrNull().orEmpty() }
    LaunchedEffect(search, branch) { if (search.trim().length < 2 || branch == null) { results = emptyList(); return@LaunchedEffect }; delay(250); results = g.stock.searchForReceive(search.trim(), branch).getOrNull().orEmpty().take(8) }
    fun fromSuggestion(s: Suggestion) = PlanLine(s.productId, s.name, s.strength, s.baseUnit, s.packLabel, s.unitsPerPack, s.suggestedPacks, s.costPerPackCents, s.supplierId,
        listOfNotNull("${s.stockOnHand} ${s.baseUnit}s on hand", if (s.avgDaily > 0) "sells ${s.avgDaily}/day" else "no recent sales", s.onOrder.takeIf { it > 0 }?.let { "$it on order" }).joinToString(" · "), s.reason)

    Scaffold(topBar = { PtTopBar("Restock planner", onBack) }, containerColor = c.bg) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(Space.lg).widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Text("Items that are out, low or won't last, sized from recent sales and grouped by supplier. Choose what to start with, tick what you want, then create draft orders.", color = c.textSecondary)
            PtCard(Modifier.fillMaxWidth()) {
                Text("Based on sales from the last", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xs)) { listOf(7, 14, 30, 60, 90).forEach { d -> FilterChip(window == d, { window = d }, { Text("${Words.count(d, "day")}") }) } }
                Text("Order enough for", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xs)) { listOf(7, 14, 21, 30, 45, 60, 90).forEach { d -> FilterChip(cover == d, { cover = d }, { Text("${Words.count(d, "day")}") }) } }
                if (canCost) Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    FilterChip(costBasis == "last", { costBasis = "last" }, { Text("Last purchase cost") }); FilterChip(costBasis == "avg", { costBasis = "avg" }, { Text("Average cost (6 months)") })
                }
                DateField(expected, { expected = it }, "Delivery needed by", min = nairobiToday())
            }
            Segmented(START.map { it.second }, START.indexOfFirst { it.first == startWith }, { i ->
                startWith = START[i].first; ticks.clear(); showRest = false; scope.launch { g.db.kv().put(KvRow("pt.restock.startWith", startWith)) }
            }, Modifier.fillMaxWidth())
            Text(START_HINT[startWith]!!, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            Loaded(loader, "The restock planner") { suggestions ->
                val lines = (suggestions.map { edits[it.productId] ?: fromSuggestion(it) } + edits.values.filter { e -> suggestions.none { it.productId == e.productId } })
                    .filter { removed[it.productId] != true }
                fun included(l: PlanLine) = ticks[l.productId] ?: tickedByDefault(l.reason, startWith)
                fun reveal(id: String) {}
                PtTextField(search, { search = it }, if (startWith == "pick") "Search a drug to add it to this order…" else "Add another product to order…")
                results.forEach { p ->
                    val on = lines.firstOrNull { it.productId == p.id }
                    Row(Modifier.fillMaxWidth().clickable {
                        if (on != null) { if (!included(on)) { ticks[on.productId] = true; toast("${on.name} picked · ${Words.count(on.packs, "pack")} suggested") } }
                        else { val upp = maxOf(1, p.unitsPerPack)
                            edits[p.id] = PlanLine(p.id, p.name, p.strength, p.baseUnit, p.packLabel, upp, 1, p.costPriceCents?.let { it * upp }, null, "${p.stockOnHand} ${p.baseUnit}s on hand", "manual"); ticks.remove(p.id) }
                        search = ""; reveal(p.id)
                    }.padding(vertical = Space.sm), verticalAlignment = Alignment.CenterVertically) {
                        Text("${Words.withStrength(p.name, p.strength)}", Modifier.weight(1f))
                        when { on != null && included(on) -> Text("✓ Picked", color = c.green600); on != null && on.reason != "manual" -> Text("${REASON[on.reason]!!.first} · suggest ${Words.count(on.packs, "pack")}", color = c.textSecondary); else -> Text("${p.stockOnHand} on hand", color = c.textSecondary) }
                    }
                }
                val picked = lines.filter(::included)
                val shown = if (startWith == "pick") picked else lines
                if (lines.isEmpty()) EmptyState("Nothing needs restocking for ${Words.count(cover, "day")}", "Try a longer cover period, or add products manually above.")
                else if (shown.isEmpty()) EmptyState("Your order is empty", "Search for a drug above to add it, or pick from the ${lines.size} suggestions below.")
                if (startWith != "pick" && lines.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    PtButton("Select all", { lines.forEach { ticks[it.productId] = true } }, kind = ButtonKind.Ghost); PtButton("Clear all", { lines.forEach { ticks[it.productId] = false } }, kind = ButtonKind.Ghost)
                }
                shown.groupBy { it.supplierId }.toSortedMap(compareBy(nullsLast()) { id -> suppliers.firstOrNull { it.id == id }?.name ?: "~" }).forEach { (sid, group) ->
                    PtCard(Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(group.all(::included), { v -> group.forEach { ticks[it.productId] = v } })
                            Text(sid?.let { id -> suppliers.firstOrNull { it.id == id }?.name ?: "Supplier" } ?: "No supplier yet", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            Text("${group.count(::included)} of ${group.size} ticked", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                        }
                        if (canCost) MoneyText(group.filter(::included).sumOf { (it.costCents ?: 0) * it.packs }, style = MaterialTheme.typography.titleSmall)
                        if (sid == null) Text("Pick a supplier for these items below, or create the order without one and set it later.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                        group.forEach { l -> PlanRow(l, included(l), canCost, suppliers, { ticks[l.productId] = it }, { edits[l.productId] = it }, { removed[l.productId] = true }) }
                    }
                }
                if (startWith == "pick") {
                    val rest = lines.filterNot(::included)
                    if (rest.isNotEmpty()) PtCard(Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth().clickable { showRest = !showRest }) { Text("Suggestions you haven't picked · ${rest.size}", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall); Text(if (showRest) "Hide" else "Show", color = c.green600) }
                        if (showRest) rest.sortedBy { listOf("out_of_stock", "low_stock", "demand", "manual").indexOf(it.reason) }.forEach { l ->
                            Row(Modifier.fillMaxWidth().clickable { ticks[l.productId] = true }.padding(vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(false, { ticks[l.productId] = true }); Column(Modifier.weight(1f)) { Text(l.name); Text(l.hint, color = c.textSecondary, style = MaterialTheme.typography.bodySmall) }
                                StatusBadge(REASON[l.reason]!!.first, REASON[l.reason]!!.second)
                            }
                        }
                    }
                }
                val groups = picked.groupBy { it.supplierId }
                Text("${picked.size} of ${lines.size} selected${if (groups.isNotEmpty()) " · ${groups.size} supplier${if (groups.size == 1) "" else "s"}" else ""}", color = c.textSecondary)
                if (canCost) Text("Budget ${Money.formatKES(picked.sumOf { (it.costCents ?: 0) * it.packs })}", style = MaterialTheme.typography.titleMedium)
                PtButton(when { picked.isEmpty() -> "Pick items to order"; groups.size == 1 -> "Create draft order"; else -> "Create ${groups.size} draft orders" }, {
                    scope.launch {
                        creating = true; val made = mutableListOf<String>()
                        for ((sid, ls) in groups) {
                            when (val r = g.purchasing.create(branch!!, sid, expected.ifEmpty { null }, ls.map { OrderLine(it.productId, it.packs, it.unitsPerPack, it.packLabel, it.costCents) }, canCost, "po-" + java.util.UUID.randomUUID())) {
                                is ApiResult.Ok -> { made += r.value.first; ls.forEach { removed[it.productId] = true } }
                                else -> { toast(r.message); break }
                            }
                        }
                        creating = false
                        if (made.size == 1) { toast("Draft order created — review it, then send it to the supplier"); openOrder(made[0]) }
                        else if (made.size > 1) { toast("${made.size} draft orders created, one per supplier"); onBack() }
                    }
                }, Modifier.fillMaxWidth(), enabled = picked.isNotEmpty(), loading = creating, large = true)
            }
        }
    }
}

@Composable
private fun PlanRow(l: PlanLine, on: Boolean, canCost: Boolean, suppliers: List<StockRepository.Supplier>, tick: (Boolean) -> Unit, edit: (PlanLine) -> Unit, remove: () -> Unit) {
    val c = Pt.colors
    Column(Modifier.fillMaxWidth().padding(vertical = Space.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(on, tick)
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalAlignment = Alignment.CenterVertically) {
                    Text("${Words.withStrength(l.name, l.strength)}", style = MaterialTheme.typography.titleSmall, color = if (on) c.text else c.textSecondary)
                    StatusBadge(REASON[l.reason]!!.first, REASON[l.reason]!!.second)
                }
                Text(l.hint, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            if (on && canCost) l.costCents?.let { MoneyText(it * l.packs) }
            if (l.reason == "manual") IconButton(remove) { Icon(Icons.Outlined.Close, "Remove ${l.name}") }
        }
        if (on) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 48.dp)) {
                IconButton({ edit(l.copy(packs = maxOf(1, l.packs - 1))) }) { Icon(Icons.Outlined.Remove, "Fewer") }
                Text("${l.packs}", style = MaterialTheme.typography.titleMedium)
                IconButton({ edit(l.copy(packs = l.packs + 1)) }) { Icon(Icons.Outlined.Add, "More") }
                Text("× ${l.packLabel ?: if (l.unitsPerPack > 1) "pack of ${l.unitsPerPack}" else l.baseUnit}${if (l.unitsPerPack > 1) " = ${l.packs * l.unitsPerPack} ${l.baseUnit}s" else ""}", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            if (canCost) PtTextField(l.costCents?.let { Money.fromCents(it) } ?: "", { v -> edit(l.copy(costCents = v.filter { it.isDigit() || it == '.' }.takeIf { it.isNotBlank() }?.let { runCatching { Money.toCents(it) }.getOrNull() })) },
                "Cost per pack (KES)", Modifier.padding(start = 48.dp), keyboardType = KeyboardType.Decimal)
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 48.dp), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                FilterChip(l.supplierId == null, { edit(l.copy(supplierId = null)) }, { Text("No supplier") })
                suppliers.forEach { s -> FilterChip(l.supplierId == s.id, { edit(l.copy(supplierId = s.id)) }, { Text(s.name) }) }
            }
        }
    }
}
