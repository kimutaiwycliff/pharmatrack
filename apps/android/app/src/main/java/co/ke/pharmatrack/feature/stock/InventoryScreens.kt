package co.ke.pharmatrack.feature.stock

import co.ke.pharmatrack.domain.Words
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import co.ke.pharmatrack.data.stock.Batch
import co.ke.pharmatrack.data.stock.InventoryPage
import co.ke.pharmatrack.data.stock.StockProduct
import co.ke.pharmatrack.designsystem.Banner
import co.ke.pharmatrack.designsystem.ButtonKind
import co.ke.pharmatrack.designsystem.EmptyState
import co.ke.pharmatrack.designsystem.ErrorState
import co.ke.pharmatrack.designsystem.MoneyText
import co.ke.pharmatrack.designsystem.NeedsInternet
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
import co.ke.pharmatrack.ui.Confirm
import co.ke.pharmatrack.ui.Loaded
import co.ke.pharmatrack.ui.rememberLoader
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private val FILTERS = listOf("all" to "All", "low_stock" to "Low stock", "out_of_stock" to "Out of stock", "expiring" to "Expiring ≤90d", "controlled" to "Controlled")
fun nairobiToday(): LocalDate = LocalDate.now(ZoneOffset.ofHours(3))
private val DMY = DateTimeFormatter.ofPattern("d MMM yyyy")
fun prettyDate(d: String?) = d?.let { runCatching { LocalDate.parse(it.take(10)).format(DMY) }.getOrNull() } ?: "—"

/** Expired / expiring soon / fine, as a badge (mobile expiry.ts). */
@Composable
fun ExpiryBadge(expiry: String?) {
    if (expiry == null) { StatusBadge("No expiry date"); return }
    val days = ChronoUnit.DAYS.between(nairobiToday(), LocalDate.parse(expiry.take(10)))
    when {
        days < 0 -> StatusBadge("Expired", Tone.Danger)
        days == 0L -> StatusBadge("Expires today", Tone.Warning)
        days == 1L -> StatusBadge("Expires tomorrow", Tone.Warning)
        days <= 90 -> StatusBadge("Expires in ${Words.count(days, "day")}", Tone.Warning)
        else -> StatusBadge("Exp ${prettyDate(expiry)}", Tone.Success)
    }
}

/** Inventory: stock per product at this branch, with status filters (online). */
@Composable
fun InventoryScreen(g: AppGraph, session: SessionState, open: (StockProduct) -> Unit, receive: () -> Unit, stockTake: () -> Unit) {
    var q by remember { mutableStateOf("") }
    var debounced by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("all") }
    val items = remember { mutableStateListOf<StockProduct>() }
    var page by remember { mutableIntStateOf(1) }
    var info by remember { mutableStateOf<InventoryPage?>(null) }
    var error by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var loading by remember { mutableStateOf(true) }
    var reload by remember { mutableIntStateOf(0) }
    val list = rememberLazyListState()
    val c = Pt.colors
    LaunchedEffect(q) { delay(300); debounced = q }
    LaunchedEffect(debounced, status, session.branchId, page, reload) {
        loading = true
        when (val r = g.stock.inventory(session.branchId, debounced.trim(), status, page)) {
            is ApiResult.Ok -> { if (page == 1) items.clear(); items.addAll(r.value.products); info = r.value; error = null }
            is ApiResult.Http -> error = r.message to false
            is ApiResult.Network -> error = r.message to true
        }
        loading = false
    }
    fun restart() { page = 1; items.clear() }
    // Opened from a Dashboard alert: start on that filter.
    LaunchedEffect(Unit) { g.inventoryFilter.collect { f -> if (f != null) { q = ""; debounced = ""; status = f; restart(); g.inventoryFilter.value = null } } }
    val atEnd by remember { derivedStateOf { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= items.size - 3 } }
    LaunchedEffect(atEnd, info) { if (atEnd && !loading && info != null && items.size < info!!.total) page++ }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = Space.lg, end = Space.sm, top = Space.sm), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Inventory", style = MaterialTheme.typography.titleLarge)
                Text("${info?.total?.let { Words.count(it, "product") } ?: "Loading…"} · ${session.branchName ?: "this branch"}", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            if (session.can("stock.count")) PtButton("Stock take", stockTake, kind = ButtonKind.Ghost)
            if (session.can("stock.receive")) IconButton(receive) { Icon(Icons.Outlined.AddBox, "Receive stock") }
        }
        OutlinedTextField(q, { q = it; restart() }, Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.sm), singleLine = true,
            placeholder = { Text("Search name, brand, strength or barcode") }, leadingIcon = { Icon(Icons.Outlined.Search, null) }, shape = RoundedCornerShape(12.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.lg), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            FILTERS.forEach { (k, label) ->
                val n = when (k) { "low_stock" -> info?.lowStock; "out_of_stock" -> info?.outOfStock; "expiring" -> info?.expiring; "controlled" -> info?.controlled; else -> null }
                FilterChip(status == k, { status = k; restart() }, { Text(if (n != null && n > 0) "$label · $n" else label) })
            }
        }
        val e = error
        var pulled by remember { mutableStateOf(false) }
        LaunchedEffect(loading) { if (!loading) pulled = false }
        // Keeps the list on screen until the fresh first page replaces it.
        co.ke.pharmatrack.ui.Refreshable(pulled && loading, { pulled = true; page = 1; reload++ }, Modifier.fillMaxSize()) {
        when {
            e != null && items.isEmpty() -> if (e.second) NeedsInternet("Inventory", { reload++ }) else ErrorState(e.first, { reload++ })
            // First page on its way: placeholders, not a blank screen.
            loading && items.isEmpty() -> Column(Modifier.fillMaxWidth().padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                repeat(6) { co.ke.pharmatrack.designsystem.Skeleton(Modifier.fillMaxWidth(), height = 56.dp) }
            }
            !loading && items.isEmpty() -> if (debounced.isNotBlank() || status != "all") EmptyState("Nothing matches", if (debounced.isNotBlank()) "No products match \"$debounced\"." else "No products in this group right now.",
                action = { PtButton("Clear search and filters", { q = ""; debounced = ""; status = "all"; restart() }, kind = ButtonKind.Secondary) })
                else EmptyState("No products yet", "Add your products, then receive stock to see it here.")
            else -> LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = Space.xxl)) {
                items(items, key = { it.id + (it.earliestExpiry ?: "") }) { p -> InventoryRow(p) { open(p) } }
            }
        }
        }
    }
}

@Composable
private fun InventoryRow(p: StockProduct, onClick: () -> Unit) {
    val c = Pt.colors
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = Space.lg, vertical = Space.md), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(p.name, style = MaterialTheme.typography.titleSmall)
            listOfNotNull(p.brandName, p.strength?.takeIf { Words.withStrength(p.name, it) != p.name }).joinToString(" · ").takeIf { it.isNotEmpty() }?.let { Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall) }
            Text("${Words.qty(p.stockOnHand, p.baseUnit)} in stock", color = if (p.stockOnHand <= 0) c.red else c.textSecondary, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                p.badges.forEach { b -> when (b) {
                    "out_of_stock" -> StatusBadge("Out of stock", Tone.Danger); "low_stock" -> StatusBadge("Low stock", Tone.Warning)
                    "expiring" -> if ((p.expiryDays ?: 0) < 0) StatusBadge(p.earliestExpiry?.let { "Expired ${Words.month(it)}" } ?: "Expired", Tone.Danger)
                        else StatusBadge(p.earliestExpiry?.let { "Expires ${Words.month(it)}" } ?: "Expiring", Tone.Warning); "controlled" -> StatusBadge("Controlled") } }
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            MoneyText(p.sellingPriceCents, style = MaterialTheme.typography.titleSmall)
            p.costPriceCents?.let { Text("Cost ${Money.formatKES(it)}", color = c.textTertiary, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/** A product's batches in the order they sell (FEFO), with adjust / edit / receive / stock card. */
@Composable
fun ProductStockScreen(g: AppGraph, session: SessionState, product: StockProduct, onBack: () -> Unit, receive: () -> Unit, stockCard: () -> Unit, toast: (String) -> Unit) {
    val loader = rememberLoader(product.id, session.branchId) { g.stock.batches(product.id, session.branchId) }
    var adjusting by remember { mutableStateOf<Batch?>(null) }
    var editing by remember { mutableStateOf<Batch?>(null) }
    val c = Pt.colors
    Scaffold(topBar = { PtTopBar(Words.withStrength(product.name, product.strength), onBack) }, containerColor = c.bg) { pad ->
        Loaded(loader, "Batches", Modifier.padding(pad)) { batches ->
            Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(Space.lg).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                    PtCard(Modifier.weight(1f)) { Text("In stock", color = c.textSecondary); Text("${batches.sumOf { maxOf(0, it.remaining) }}", style = MaterialTheme.typography.headlineSmall.merge(TabularNums)) }
                    PtCard(Modifier.weight(1f)) { Text("Batches with stock", color = c.textSecondary); Text("${batches.count { it.remaining > 0 }} of ${batches.size}", style = MaterialTheme.typography.headlineSmall.merge(TabularNums)) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    if (session.can("stock.receive")) PtButton("Receive stock", receive, kind = ButtonKind.Secondary)
                    if (session.can("products.view")) PtButton("Stock card", stockCard, kind = ButtonKind.Ghost)
                }
                Text("Sells first at the top (earliest expiry)", color = c.textTertiary, style = MaterialTheme.typography.bodySmall)
                if (batches.isEmpty()) EmptyState("No batches yet", if (session.branchId == null) "No branch has received this product." else "Nothing received for this product at this branch.")
                batches.forEachIndexed { i, b ->
                    PtCard(Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${i + 1}. ${b.batchNumber}", style = MaterialTheme.typography.titleSmall)
                                if (session.branchId == null) b.branchName?.let { Text(it, color = c.textSecondary) }
                            }
                            Column(horizontalAlignment = Alignment.End) { Text("${b.remaining}", style = MaterialTheme.typography.titleMedium.merge(TabularNums)); Text("of ${b.received}", color = c.textTertiary, style = MaterialTheme.typography.bodySmall) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) { ExpiryBadge(b.expiryDate); if (b.remaining <= 0) StatusBadge("Used up") }
                        Text("Exp ${prettyDate(b.expiryDate)} · Received ${prettyDate(b.receivedAt)}", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                        b.costPerUnitCents?.let { Text("Cost per unit ${Money.formatKES(it)}", color = c.textSecondary, style = MaterialTheme.typography.bodySmall) }
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                            if (session.can("stock.adjust")) PtButton("Adjust stock", { adjusting = b }, kind = ButtonKind.Secondary)
                            if (session.can("stock.receive")) PtButton("Edit", { editing = b }, kind = ButtonKind.Ghost)
                        }
                    }
                }
            }
        }
    }
    adjusting?.let { b -> AdjustSheet(g, product, b, onDone = { adjusting = null; loader.reload(); toast("Stock adjusted") }, onDismiss = { adjusting = null }) }
    editing?.let { b -> EditBatchSheet(g, session, b, onDone = { editing = null; loader.reload(); toast("Batch updated") }, onDismiss = { editing = null }) }
}

private data class Reason(val key: String, val label: String, val set: Boolean, val sign: Int, val field: String)
private val REASONS = listOf(
    Reason("count_correction", "Count correction", true, 1, "Counted quantity"), Reason("damage", "Damage / breakage", false, -1, "Units removed"),
    Reason("expiry", "Expired write-off", false, -1, "Units removed"), Reason("theft_loss", "Theft / loss", false, -1, "Units removed"),
    Reason("return", "Customer return", false, 1, "Units returned"), Reason("other", "Other", true, 1, "New quantity"),
)

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun AdjustSheet(g: AppGraph, p: StockProduct, b: Batch, onDone: () -> Unit, onDismiss: () -> Unit) {
    var reason by remember { mutableStateOf(REASONS[0]) }
    var value by remember { mutableStateOf(b.remaining.toString()) }
    var note by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val n = value.replace(",", "").toIntOrNull()
    val newQty = n?.let { if (reason.set) it else b.remaining + reason.sign * it }
    fun check(): String? = when {
        n == null || n < 0 -> "Enter a whole number"
        newQty!! < 0 -> "Can't remove more than the ${b.remaining} left in this batch"
        newQty == b.remaining -> if (reason.set) "That's already the quantity" else "Enter how many units"
        else -> null
    }
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = Space.xl).padding(bottom = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Text("Adjust stock", style = MaterialTheme.typography.titleLarge)
            Text("Batch ${b.batchNumber} · ${b.remaining} left${b.branchName?.let { " · $it" } ?: ""}", color = Pt.colors.textSecondary)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                REASONS.forEach { r -> FilterChip(reason == r, { reason = r; value = if (r.set) b.remaining.toString() else ""; error = null }, { Text(r.label) }) }
            }
            PtTextField(value, { value = it.filter(Char::isDigit).take(7); error = null }, reason.field, keyboardType = KeyboardType.Number, error = error)
            Text(if (newQty != null && newQty != b.remaining && newQty >= 0) "New quantity for this batch: ${b.remaining} → $newQty" else "Quantities are in base units (${p.baseUnit}s)",
                color = Pt.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            PtTextField(note, { note = it.take(500) }, "Note (optional)", placeholder = "e.g. damaged in transit, stocktake on 12 Jun")
            PtButton("Save adjustment", { error = check(); if (error == null) confirm = true }, Modifier.fillMaxWidth(), loading = busy)
        }
    }
    if (confirm) Confirm("Save adjustment?", "Batch ${b.batchNumber}: ${b.remaining} → $newQty (${if (newQty!! > b.remaining) "+" else ""}${newQty - b.remaining}) — ${reason.label}.", "Save", onConfirm = {
        scope.launch {
            busy = true
            when (val r = g.stock.adjust(b.id, if (reason.set) "set" else "delta", if (reason.set) n!! else reason.sign * n!!, reason.key, note)) {
                is ApiResult.Ok -> onDone()
                else -> error = r.message.ifBlank { "Couldn't adjust the stock. Please try again." }
            }
            busy = false
        }
    }, onDismiss = { confirm = false })
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun EditBatchSheet(g: AppGraph, session: SessionState, b: Batch, onDone: () -> Unit, onDismiss: () -> Unit) {
    var number by remember { mutableStateOf(b.batchNumber) }
    var expiry by remember { mutableStateOf(b.expiryDate?.take(10) ?: "") }
    var cost by remember { mutableStateOf(b.costPerUnitCents?.let { Money.fromCents(it) } ?: "") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val canCost = session.can("cost.view")
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = Space.xl).padding(bottom = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Text("Edit batch", style = MaterialTheme.typography.titleLarge)
            PtTextField(number, { number = it.take(80) }, "Batch number")
            DateField(expiry, { expiry = it }, "Expiry date")
            if (canCost) PtTextField(cost, { cost = it.filter { ch -> ch.isDigit() || ch == '.' }.take(10) }, "Cost per unit (KES, optional)", keyboardType = KeyboardType.Decimal)
            if (canCost) Text("Per base unit (tablet, ml…), not per pack", color = Pt.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            error?.let { Banner(it, Tone.Danger) }
            PtButton("Save", {
                if (number.isBlank()) { error = "Batch number can't be empty"; return@PtButton }
                val costCents = if (cost.isBlank()) null else runCatching { Money.toCents(cost) }.getOrNull() ?: run { error = "Enter a valid amount"; return@PtButton }
                val nChanged = number.trim() != b.batchNumber; val eChanged = expiry != (b.expiryDate?.take(10) ?: ""); val cChanged = canCost && costCents != b.costPerUnitCents
                if (!nChanged && !eChanged && !cChanged) { onDismiss(); return@PtButton }
                scope.launch {
                    busy = true
                    when (val r = g.stock.editBatch(b.id, number.trim().takeIf { nChanged }, expiry.takeIf { eChanged && it.isNotEmpty() }, costCents, cChanged)) {
                        is ApiResult.Ok -> onDone(); else -> error = r.message.ifBlank { "Couldn't save the batch. Please try again." }
                    }
                    busy = false
                }
            }, Modifier.fillMaxWidth(), loading = busy)
        }
    }
}

/** Every receipt, sale and adjustment of a product, newest first, with running stock (ADR-024). */
@Composable
fun StockCardScreen(g: AppGraph, session: SessionState, product: StockProduct, onBack: () -> Unit) {
    val groups = listOf("All" to emptyList(), "Received" to listOf("receive", "import"), "Sold" to listOf("sale"),
        "Adjustments & stock takes" to listOf("adjustment", "stock_take"), "Unit changes & deletes" to listOf("split", "delete", "edit", "other"))
    var group by remember { mutableIntStateOf(0) }
    var limit by remember { mutableIntStateOf(50) }
    val loader = rememberLoader(product.id, session.branchId, group, limit) { g.stock.stockCard(product.id, session.branchId, groups[group].second, 0, limit) }
    val c = Pt.colors
    val label = mapOf("receive" to "Received", "sale" to "Sold", "adjustment" to "Adjusted", "stock_take" to "Stock take", "import" to "Imported",
        "edit" to "Edited", "split" to "Unit changed", "delete" to "Deleted", "other" to "Other change")
    Scaffold(topBar = { PtTopBar("Stock card · ${product.name}", onBack) }, containerColor = c.bg) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                groups.forEachIndexed { i, (l, _) -> FilterChip(group == i, { group = i; limit = 50 }, { Text(l) }) }
            }
            Loaded(loader, "The stock card") { card ->
                LazyColumn(contentPadding = PaddingValues(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                            listOf("Added" to card.added, "Removed" to card.removed, "In stock now" to card.current).forEach { (l, v) ->
                                PtCard(Modifier.weight(1f)) { Text(l, color = c.textSecondary, style = MaterialTheme.typography.bodySmall); Text("$v", style = MaterialTheme.typography.titleMedium.merge(TabularNums)) }
                            }
                        }
                        Text("${card.sold} sold", color = c.textTertiary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = Space.xs))
                    }
                    if (card.movements.isEmpty()) item { EmptyState("No stock movements yet", "Receiving, selling, adjusting or counting this product shows up here.") }
                    items(card.movements, key = { it.id }) { m ->
                        PtCard(Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(label[m.kind] ?: m.kind, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                Text((if (m.delta > 0) "+" else "") + m.delta, style = MaterialTheme.typography.titleSmall.merge(TabularNums), color = if (m.delta < 0) c.red else c.green600)
                            }
                            Text("${co.ke.pharmatrack.domain.Nairobi.dateTime(java.time.Instant.parse(m.createdAt).toEpochMilli())}${m.actorName?.let { " · $it" } ?: ""}", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                            Text(listOfNotNull(m.batchNumber?.let { "Batch $it: ${m.before} → ${m.after}" }, "Stock after ${m.balanceAfter}", m.sourceRef?.let {
                                when (m.sourceType) { "sale" -> "Receipt $it"; "supplier_invoice" -> "Invoice $it"; "stock_adjustment" -> it.replace('_', ' '); else -> it } }, if (m.backfilled) "rebuilt" else null).joinToString(" · "),
                                color = c.textTertiary, style = MaterialTheme.typography.bodySmall)
                            m.note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                    if (card.movements.size < card.total) item { PtButton("Load older", { limit += 50 }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary) }
                }
            }
        }
    }
}
