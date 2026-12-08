package co.ke.pharmatrack.feature.stock

import co.ke.pharmatrack.domain.Words
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import co.ke.pharmatrack.data.stock.Shelf
import co.ke.pharmatrack.data.stock.TakeDetail
import co.ke.pharmatrack.data.stock.TakeItem
import co.ke.pharmatrack.data.stock.TakeLine
import co.ke.pharmatrack.designsystem.Banner
import co.ke.pharmatrack.designsystem.ButtonKind
import co.ke.pharmatrack.designsystem.EmptyState
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.PtButton
import co.ke.pharmatrack.designsystem.PtCard
import co.ke.pharmatrack.designsystem.PtTextField
import co.ke.pharmatrack.designsystem.PtTopBar
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.designsystem.StatusBadge
import co.ke.pharmatrack.designsystem.Tone
import co.ke.pharmatrack.domain.Barcode
import co.ke.pharmatrack.domain.Money
import co.ke.pharmatrack.scan.ScanEvents
import co.ke.pharmatrack.ui.Confirm
import co.ke.pharmatrack.ui.Loaded
import co.ke.pharmatrack.ui.rememberLoader
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.Instant
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Stock take: pick a shelf to count (or set up from the catalogue); resume or approve open counts. */
@Composable
fun StockTakeIndexScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, openSession: (String) -> Unit, toast: (String) -> Unit) {
    val branch = session.branchId
    val loader = rememberLoader(branch) { if (branch == null) ApiResult.Http(400, "Pick a branch first — Settings → Branch on this phone.", null, null) else g.stockTake.index(branch) }
    var setup by remember { mutableStateOf(false) }
    var hide by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()
    val c = Pt.colors
    Scaffold(topBar = { PtTopBar("Stock take", onBack) }, containerColor = c.bg) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(Space.lg).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            if (!session.can("stock.count")) { EmptyState("Not allowed", "You don't have permission to do stock takes. Ask the owner or a manager."); return@Column }
            Loaded(loader, "Starting a count") { idx ->
                if (idx.canSetup) Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    FilterChip(!setup, { setup = false }, { Text("Count the shelf") }); FilterChip(setup, { setup = true }, { Text("Set up from catalogue") })
                }
                Text(if (setup) "Walk your shelves and add products, prices and stock together." else "Count one shelf at a time. Counting keeps working without internet.", color = c.textSecondary)
                idx.sessions.filter { it.status == "review" && idx.canAdjust }.forEach { s -> PtCard(Modifier.fillMaxWidth().clickable { openSession(s.id) }) {
                    Text("Waiting for your approval", style = MaterialTheme.typography.titleSmall, color = c.amber); Text("${s.title} · ${s.lines} counted by ${s.createdBy ?: "staff"}") } }
                idx.sessions.filter { it.status == "draft" || (it.status == "review" && !idx.canAdjust) }.forEach { s -> PtCard(Modifier.fillMaxWidth().clickable { openSession(s.id) }) {
                    Text("In progress", style = MaterialTheme.typography.titleSmall); Text(if (s.status == "review") "${s.title} · Waiting for approval" else "${s.title} · ${s.lines} counted · ${if (s.kind == "setup") "Setup" else "Count"}") } }
                if (!setup) Row(Modifier.fillMaxWidth().clickable { hide = !hide }, verticalAlignment = Alignment.CenterVertically) { Checkbox(hide, { hide = it }); Text("Hide recorded quantities while counting") }
                Text("Pick a shelf to ${if (setup) "set up" else "count"}", style = MaterialTheme.typography.titleSmall)
                idx.shelves.flatMap { listOf(it to 0) + it.children.map { ch -> ch to 1 } }.forEach { (sh, depth) ->
                    val stale = sh.lastCounted == null || runCatching { ChronoUnit.DAYS.between(Instant.parse(sh.lastCounted), Instant.now()) > 90 }.getOrDefault(true)
                    Row(Modifier.fillMaxWidth().clickable {
                        scope.launch {
                            when (val r = g.stockTake.start(branch!!, if (setup) "setup" else "count", sh, hide)) {
                                is ApiResult.Ok -> { if (r.value.second) toast("Continuing the ${sh.name} count already in progress"); openSession(r.value.first) }
                                is ApiResult.Network -> toast("Starting a count needs the internet. Counts already started work offline.")
                                is ApiResult.Http -> toast(r.message)
                            }
                        }
                    }.padding(start = (depth * 20).dp, top = Space.sm, bottom = Space.sm), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(sh.name, style = if (depth == 0) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyLarge)
                            Text(if (setup) "${sh.catalog} common medicines · ${sh.products} added" else "${Words.count(sh.products, "product")} · ${sh.lastCounted?.let { "counted ${prettyDate(it)}" } ?: "never counted"}",
                                color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                        }
                        if (!setup && stale && sh.products > 0) StatusBadge("Due", Tone.Warning)
                    }
                }
            }
        }
    }
}

private data class Draft(val packs: String = "", val loose: String = "")

/** Counting one shelf: packs + loose per batch, batches found, prices; review and post. */
@Composable
fun StockTakeSessionScreen(g: AppGraph, session: SessionState, id: String, onBack: () -> Unit, toast: (String) -> Unit) {
    var q by remember { mutableStateOf<String?>(null) }
    val loader = rememberLoader(id, q) { g.stockTake.detail(id, q) }
    Scaffold(topBar = { PtTopBar("Stock take", onBack) }, containerColor = Pt.colors.bg) { pad ->
        Loaded(loader, "This stock take", Modifier.padding(pad)) { d -> SessionBody(g, d, Modifier.padding(pad), onSearch = { q = it }, reload = loader::reload, onBack = onBack, toast = toast) }
    }
}

@Composable
private fun SessionBody(g: AppGraph, d: TakeDetail, modifier: Modifier, onSearch: (String) -> Unit, reload: () -> Unit, onBack: () -> Unit, toast: (String) -> Unit) {
    val c = Pt.colors
    val lines = remember(d.id) { mutableStateMapOf<String, TakeLine>().apply { d.lines.forEach { put(it.id, it) } } }
    val drafts = remember(d.id) { mutableStateMapOf<String, Draft>() }
    var open by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf(0) }
    var review by remember { mutableStateOf<JsonObject?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmCancel by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var flushJob by remember { mutableStateOf<Job?>(null) }
    val editable = d.status == "draft" || d.status == "review"
    LaunchedEffect(d.id) { pending = g.stockTake.queued(d.id).size; if (g.stockTake.flush(d.id)) pending = 0 }

    fun save(l: TakeLine) {
        lines[l.id] = l
        scope.launch { g.stockTake.queue(d.id, listOf(l)); pending = g.stockTake.queued(d.id).size }
        flushJob?.cancel(); flushJob = scope.launch { delay(800); if (g.stockTake.flush(d.id)) pending = 0 }
    }
    fun lineFor(item: TakeItem, batchId: String?): TakeLine? = lines.values.firstOrNull { it.productId == item.productId && it.catalogId == item.catalogId && it.batchId == batchId && !it.delete && (batchId != null) }
    fun setCount(item: TakeItem, batchId: String, packs: String, loose: String) {
        drafts[batchId] = Draft(packs, loose)
        val upp = maxOf(1, item.unitsPerPack)
        val counted = (packs.toIntOrNull() ?: 0) * upp + (loose.toIntOrNull() ?: 0)
        val existing = lineFor(item, batchId)
        if (packs.isBlank() && loose.isBlank()) { existing?.let { save(it.copy(delete = true)) }; return }
        save((existing ?: TakeLine(UUID.randomUUID().toString(), item.productId, item.catalogId, batchId)).copy(counted = counted, delete = false))
    }

    LaunchedEffect(d.id) { ScanEvents.scans.collect { raw ->
        val e = Barcode.parse(raw)
        val codes = listOfNotNull(e.gtin, e.raw, e.gtin?.let(Barcode::normalizeGTIN))
        val item = d.items.firstOrNull { it.barcodes.any { b -> b in codes } }
        if (item != null) {
            open = item.key
            if (e.batchNumber != null && e.expiryDate != null && item.batches.none { it.batchNumber == e.batchNumber }) {
                save(TakeLine(UUID.randomUUID().toString(), item.productId, item.catalogId, null, e.batchNumber, e.expiryDate.toString(), e.gtin, 0)); toast("${item.name}: batch added — enter how many")
            }
        } else { filter = e.gtin ?: raw; toast("Not on this shelf — search below to add it") }
    } }

    Column(modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(Space.lg).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Text(d.title, style = MaterialTheme.typography.titleLarge)
        Text(if (pending == 0) "All changes saved" else "$pending change(s) waiting to save", color = if (pending == 0) c.green600 else c.amber, style = MaterialTheme.typography.bodySmall)
        when (d.status) { "posted" -> Banner("This stock take is finished and has updated your stock.", Tone.Success); "cancelled" -> Banner("This stock take was cancelled.", Tone.Info)
            "review" -> Banner("Waiting for an owner or manager to approve.", Tone.Warning) }
        PtTextField(filter, { filter = it }, "Filter, or scan a barcode")
        if (filter.length >= 2) PtButton("Not on this shelf? Search for “$filter”", { onSearch(filter) }, kind = ButtonKind.Ghost)
        val shown = d.items.filter { filter.isBlank() || it.name.contains(filter, true) || it.barcodes.any { b -> b.contains(filter) } }
        if (shown.isEmpty()) EmptyState("Nothing on this shelf", "Search to add a product.")
        shown.forEach { item ->
            val counted = lines.values.filter { (it.productId == item.productId && it.catalogId == item.catalogId) && !it.delete }
            PtCard(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().clickable { open = if (open == item.key) null else item.key }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(item.name, style = MaterialTheme.typography.titleSmall); item.detail?.let { Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall) } }
                    if (counted.isNotEmpty()) StatusBadge("${counted.sumOf { it.counted }} counted", Tone.Success)
                    if (item.controlled) StatusBadge("Controlled", Tone.Danger)
                }
                if (open == item.key && editable) {
                    val upp = maxOf(1, item.unitsPerPack)
                    item.batches.forEach { b ->
                        val dr = drafts[b.id] ?: lineFor(item, b.id)?.let { l -> Draft((l.counted / upp).toString().takeIf { upp > 1 } ?: "", (if (upp > 1) l.counted % upp else l.counted).toString()) } ?: Draft()
                        Text("Batch ${b.batchNumber} · exp ${prettyDate(b.expiry)}${if (!d.hidden && b.qty != null) " · recorded ${b.qty}" else ""}", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                            if (upp > 1) PtTextField(dr.packs, { setCount(item, b.id, it.filter(Char::isDigit).take(6), dr.loose) }, "Packs ×$upp", Modifier.weight(1f), keyboardType = KeyboardType.Number)
                            PtTextField(dr.loose, { setCount(item, b.id, dr.packs, it.filter(Char::isDigit).take(6)) }, if (upp > 1) "Loose ${item.baseUnit}s" else "${item.baseUnit}s", Modifier.weight(1f), keyboardType = KeyboardType.Number)
                        }
                    }
                    if (item.batches.isNotEmpty()) PtButton("None on shelf", { item.batches.forEach { b -> setCount(item, b.id, "", "0") } }, kind = ButtonKind.Ghost)
                    counted.filter { it.batchId == null }.forEach { l ->
                        Text("Found batch ${l.batchNumber ?: ""}", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                            PtTextField(l.counted.takeIf { it > 0 }?.toString() ?: "", { v -> save(l.copy(counted = v.filter(Char::isDigit).take(6).toIntOrNull() ?: 0)) }, "${item.baseUnit}s", Modifier.weight(1f), keyboardType = KeyboardType.Number)
                            PtTextField(l.expiryDate?.take(7) ?: "", { v -> val ym = runCatching { YearMonth.parse(v.take(7)) }.getOrNull(); save(l.copy(expiryDate = ym?.atEndOfMonth()?.toString())) },
                                "Expiry month", Modifier.weight(1f), placeholder = "2027-06 (year-month)", error = if (l.expiryDate == null) "Add the expiry month, e.g. 2027-06" else null)
                        }
                        var confirmRemove by remember(l.id) { mutableStateOf(false) }
                        PtButton("Remove this batch", { confirmRemove = true }, kind = ButtonKind.Ghost)
                        if (confirmRemove) co.ke.pharmatrack.ui.Confirm("Remove this batch?", "What you typed for it is removed from this count.", "Remove", danger = true,
                            onConfirm = { save(l.copy(delete = true)) }, onDismiss = { confirmRemove = false })
                    }
                    PtButton("Add what's on the shelf", { save(TakeLine(UUID.randomUUID().toString(), item.productId, item.catalogId, null, null, null, null, 0)) }, kind = ButtonKind.Secondary)
                    if (item.needsPrice && d.canEditPrice) {
                        var price by remember(item.key) { mutableStateOf(counted.firstOrNull()?.sellingPriceCents?.let { Money.fromCents(it) } ?: "") }
                        PtTextField(price, { price = it.filter { ch -> ch.isDigit() || ch == '.' } }, "Selling price per ${item.baseUnit} (KES)", keyboardType = KeyboardType.Decimal)
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                            item.suggestedSellCents?.let { s -> PtButton("Use ${Money.formatKES(s)}", { price = Money.fromCents(s) }, kind = ButtonKind.Ghost) }
                            PtButton("Confirm price", {
                                val cents = runCatching { Money.toCents(price) }.getOrNull()
                                if (cents == null || cents <= 0) toast("Type your price") else if (counted.isEmpty()) toast("Count it first, then confirm the price")
                                else counted.forEach { save(it.copy(sellingPriceCents = cents, priceConfirmed = true)) }
                            }, kind = ButtonKind.Secondary)
                        }
                    }
                }
            }
        }
        if (editable) {
            PtButton("Review and post", {
                scope.launch {
                    if (lines.values.any { !it.delete && it.batchId == null && it.expiryDate == null }) { toast("Add the expiry month for every batch you found."); return@launch }
                    if (!g.stockTake.flush(d.id)) { toast("Some counts haven't saved yet. Try again in a moment."); return@launch }
                    pending = 0
                    when (val r = g.stockTake.preview(d.id)) { is ApiResult.Ok -> review = r.value; is ApiResult.Network -> toast("Reviewing and posting need the internet. Your counts are saved on this phone."); else -> toast(r.message) }
                }
            }, Modifier.fillMaxWidth(), large = true)
            if (d.status == "draft") PtButton("Cancel this stock take", { confirmCancel = true }, Modifier.fillMaxWidth(), kind = ButtonKind.Ghost)
        }
    }

    review?.let { p ->
        val s = p["summary"] as? JsonObject
        fun n(o: JsonObject?, k: String) = (o?.get(k) as? JsonPrimitive)?.contentOrNull
        val needsApproval = (p["needsApproval"] as? JsonPrimitive)?.contentOrNull == "true"
        val reasons = (s?.get("approvalReasons") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        val label = when { d.status == "review" && d.canAdjust -> "Approve and post"; needsApproval -> "Send for approval"; d.kind == "setup" -> "Add to my stock"; else -> "Post the count" }
        AlertDialog(onDismissRequest = { review = null }, title = { Text("Check before you post") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Text("${n(s, "counted") ?: 0} counted · ${(n(s, "counted")?.toIntOrNull() ?: 0) - (n(s, "changed")?.toIntOrNull() ?: 0)} matched the records")
                if (d.kind == "count") Text("+${n(s, "unitsFound") ?: 0} found · −${n(s, "unitsMissing") ?: 0} missing${n(s, "valueMissing")?.let { " (${Money.formatKES(Money.toCents(it))})" } ?: ""}")
                else Text("${n(s, "newProducts") ?: 0} new products · ${n(s, "unpriced") ?: 0} need a price")
                if (needsApproval || reasons.isNotEmpty()) Text("An owner or manager needs to approve this: ${reasons.joinToString("; ")}.", color = c.amber)
                if ((n(s, "unpriced")?.toIntOrNull() ?: 0) > 0) Text("Products without a confirmed price are added off sale until you price them.", color = c.textSecondary)
            }
        }, confirmButton = { TextButton({
            scope.launch { busy = true
                when (val r = g.stockTake.post(d.id)) {
                    is ApiResult.Ok -> { val st = (r.value["status"] as? JsonPrimitive)?.contentOrNull
                        toast(if (st == "review") "Sent for approval" else if (d.kind == "setup") "Added to your stock" else "Stock updated"); review = null; onBack() }
                    else -> toast(r.message) }
                busy = false }
        }) { Text(label) } }, dismissButton = { Row {
            if (d.status == "review" && d.canAdjust) TextButton({ scope.launch { g.stockTake.setStatus(d.id, "reopen"); toast("Sent back for a recount"); review = null; reload() } }) { Text("Send back") }
            TextButton({ review = null }) { Text("Keep counting") } } })
    }
    if (confirmCancel) Confirm("Cancel this stock take?", "Nothing you counted will change your stock.", "Cancel stock take", danger = true,
        onConfirm = { scope.launch { g.stockTake.setStatus(d.id, "cancel"); toast("Stock take cancelled"); onBack() } }, onDismiss = { confirmCancel = false })
    @Suppress("UNUSED_EXPRESSION") busy
}
