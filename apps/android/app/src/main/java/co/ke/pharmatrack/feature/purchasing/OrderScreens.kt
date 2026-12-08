package co.ke.pharmatrack.feature.purchasing

import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.heightIn
import co.ke.pharmatrack.domain.Words
import co.ke.pharmatrack.designsystem.PtSwitch

import android.content.Intent
import android.net.Uri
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.net.getOrNull
import co.ke.pharmatrack.data.repo.SessionState
import co.ke.pharmatrack.data.stock.DeliveryBatch
import co.ke.pharmatrack.data.stock.OrderLine
import co.ke.pharmatrack.data.stock.OrderView
import co.ke.pharmatrack.data.stock.PoItem
import co.ke.pharmatrack.data.stock.PurchaseOrder
import co.ke.pharmatrack.data.stock.ReceiveResult
import co.ke.pharmatrack.data.stock.StockProduct
import co.ke.pharmatrack.data.stock.StockRepository
import co.ke.pharmatrack.designsystem.Banner
import co.ke.pharmatrack.designsystem.ButtonKind
import co.ke.pharmatrack.designsystem.EmptyState
import co.ke.pharmatrack.designsystem.MoneyText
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
import co.ke.pharmatrack.domain.Phone
import co.ke.pharmatrack.feature.stock.DateField
import co.ke.pharmatrack.feature.stock.InvoiceDraft
import co.ke.pharmatrack.feature.stock.InvoiceFields
import co.ke.pharmatrack.feature.stock.duplicateMessage
import co.ke.pharmatrack.feature.stock.invoiceProblem
import co.ke.pharmatrack.feature.stock.nairobiToday
import co.ke.pharmatrack.feature.stock.prettyDate
import co.ke.pharmatrack.scan.ScanEvents
import co.ke.pharmatrack.ui.Confirm
import co.ke.pharmatrack.ui.Loaded
import co.ke.pharmatrack.ui.rememberLoader
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate

private fun packText(i: PoItem) = i.packLabel ?: if (i.unitsPerPack > 1) "pack of ${i.unitsPerPack}" else (i.baseUnit ?: "unit")

/** WhatsApp text for the supplier (web whatsappText). */
fun whatsappOrder(v: OrderView, prices: Boolean): String = buildString {
    val o = v.order
    append("Hello ${o.supplierName ?: "there"}, please supply the following for ${v.org?.name ?: "our pharmacy"}${o.branchName?.let { " ($it)" } ?: ""}:\n\n*Purchase order ${o.poNumber}*\n")
    o.items.forEachIndexed { i, it -> append("${i + 1}. ${it.name}${it.strength?.let { s -> " $s" } ?: ""} — ${it.ordered} × ${packText(it)}${it.unitCostCents?.takeIf { prices }?.let { c -> " @ ${Money.formatKES(c)}" } ?: ""}\n") }
    if (prices) o.totalCents?.let { append("\nEstimated total: ${Money.formatKES(it)}\n") }
    o.expectedDate?.let { append("Needed by: ${prettyDate(it)}\n") }
    append("\nKindly confirm availability and quote the PO number on your invoice. Thank you.")
}

/** One purchase order: lines, send, cancel, delete, WhatsApp/email, invoice number, deliveries; or straight into receiving. */
@Composable
fun OrderScreen(g: AppGraph, session: SessionState, id: String, startReceiving: Boolean, onBack: () -> Unit, openInvoice: (String) -> Unit, camera: () -> Unit, toast: (String) -> Unit) {
    val loader = rememberLoader(id) { g.purchasing.order(id) }
    var receiving by remember { mutableStateOf(startReceiving) }
    Loaded(loader, "This order") { v ->
        if (receiving && v.order.receivable && session.can("purchasing.receive")) ReceiveDeliveryScreen(g, session, v.order, onBack = { receiving = false }, camera = camera, toast = toast,
            onDone = { receiving = false; loader.reload() })
        else OrderDetail(g, session, v, onBack, { receiving = true }, openInvoice, loader::reload, toast)
    }
}

@Composable
private fun OrderDetail(g: AppGraph, session: SessionState, v: OrderView, onBack: () -> Unit, receive: () -> Unit, openInvoice: (String) -> Unit, reload: () -> Unit, toast: (String) -> Unit) {
    val o = v.order
    val c = Pt.colors
    val manage = session.can("purchasing.manage")
    val canCost = session.can("cost.view")
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val draft = remember(o.id, o.items) { mutableStateMapOf<String, Int>().apply { o.items.forEach { put(it.id, it.ordered) } } }
    val costs = remember(o.id, o.items) { mutableStateMapOf<String, Long?>().apply { o.items.forEach { put(it.id, it.unitCostCents) } } }
    val gone = remember(o.id) { mutableStateListOf<String>() }
    var invoiceNo by remember(o.id) { mutableStateOf(o.invoiceNumber ?: "") }
    var prices by remember { mutableStateOf(canCost) }
    var emailOpen by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<String?>(null) }
    fun act(block: suspend () -> ApiResult<*>, ok: String, after: () -> Unit = reload) = scope.launch { when (val r = block()) { is ApiResult.Ok -> { toast(ok); after() }; else -> toast(r.message) } }
    val dirty = o.status == "draft" && (gone.isNotEmpty() || o.items.any { draft[it.id] != it.ordered || costs[it.id] != it.unitCostCents })

    Scaffold(topBar = { PtTopBar(o.supplierName ?: "Purchase order", onBack) }, containerColor = c.bg) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(Space.lg).widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) { Text(o.poNumber, style = MaterialTheme.typography.titleMedium); PoBadge(o.status) }
            Text("${o.branchName ?: ""} · created ${prettyDate(o.createdAt)}${o.expectedDate?.let { " · needed by ${prettyDate(it)}" } ?: ""}", color = c.textSecondary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                if (o.receivable && session.can("purchasing.receive")) PtButton("Receive delivery", receive)
                if (manage && o.status != "cancelled") {
                    PtButton("WhatsApp", {
                        val phone = o.supplierPhone?.let { Phone.normalizeKe(it).removePrefix("+") }
                        val url = (if (phone != null) "https://wa.me/$phone?text=" else "https://wa.me/?text=") + Uri.encode(whatsappOrder(v, prices && canCost))
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        if (o.status == "draft") ask = "sent"
                    }, kind = ButtonKind.Secondary)
                    PtButton("Email", { emailOpen = true }, kind = ButtonKind.Secondary)
                }
                if (manage && o.status == "draft") PtButton("Mark as sent", { act({ g.purchasing.send(o.id) }, "Marked as sent") }, kind = ButtonKind.Secondary)
            }
            if (manage && canCost) Row(verticalAlignment = Alignment.CenterVertically) { Text("Prices on WhatsApp / email", Modifier.weight(1f)); PtSwitch("Prices on WhatsApp / email", prices, { prices = it }) }
            PtCard(Modifier.fillMaxWidth()) {
                Text("Items", style = MaterialTheme.typography.titleSmall)
                o.items.filter { it.id !in gone }.forEach { i ->
                    Column(Modifier.fillMaxWidth().padding(vertical = Space.xs)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${Words.withStrength(i.name, i.strength)}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            if (canCost) (costs[i.id])?.let { MoneyText(it * (draft[i.id] ?: i.ordered)) }
                            if (o.status == "draft" && manage) IconButton({ if (o.items.size - gone.size <= 1) toast("An order needs at least one item — delete the draft instead") else gone += i.id }) { Icon(Icons.Outlined.Close, "Remove ${i.name}") }
                        }
                        if (o.status == "draft" && manage) Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton({ draft[i.id] = maxOf(1, (draft[i.id] ?: 1) - 1) }) { Icon(Icons.Outlined.Remove, "Fewer") }
                            Text("${draft[i.id]}"); IconButton({ draft[i.id] = (draft[i.id] ?: 0) + 1 }) { Icon(Icons.Outlined.Add, "More") }
                            Text("× ${packText(i)}", color = c.textSecondary)
                        } else Text("Ordered ${i.ordered} × ${packText(i)}${if (i.received > 0) " · ${i.received} received" else ""}", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                        if (o.status == "draft" && manage && canCost) PtTextField(costs[i.id]?.let { Money.fromCents(it) } ?: "", { s -> costs[i.id] = s.filter { ch -> ch.isDigit() || ch == '.' }.takeIf { it.isNotBlank() }?.let { runCatching { Money.toCents(it) }.getOrNull() } },
                            "Cost per pack (KES)", keyboardType = KeyboardType.Decimal)
                    }
                }
                if (dirty) PtButton("Save changes", {
                    act({ g.purchasing.setLines(o.id, o.items.filter { it.id !in gone && it.productId != null }.map { OrderLine(it.productId!!, draft[it.id] ?: it.ordered, it.unitsPerPack, it.packLabel, costs[it.id]) }, canCost) }, "Order updated")
                }, Modifier.fillMaxWidth())
                if (canCost) o.totalCents?.let { Row { Text("Total", Modifier.weight(1f)); MoneyText(it, style = MaterialTheme.typography.titleMedium) } }
            }
            if (manage && o.status != "cancelled") PtCard(Modifier.fillMaxWidth()) {
                PtTextField(invoiceNo, { invoiceNo = it.take(80) }, "Supplier invoice no.", placeholder = "From the supplier's invoice or proforma")
                if (invoiceNo.trim() != (o.invoiceNumber ?: "")) PtButton("Save invoice number", { act({ g.purchasing.setInvoiceNumber(o.id, invoiceNo) }, "Invoice number saved") }, kind = ButtonKind.Ghost)
                else if (o.invoiceNumber == null) Text("Not known yet. You'll enter it when the delivery arrives.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            PtCard(Modifier.fillMaxWidth()) {
                Text("Deliveries", style = MaterialTheme.typography.titleSmall)
                if (v.deliveries.isEmpty()) Text("No deliveries received against this order yet.", color = c.textSecondary)
                v.deliveries.forEach { d -> Row(Modifier.fillMaxWidth().clickable { openInvoice(d.id) }.padding(vertical = Space.xs)) {
                    Text("${d.invoiceNumber ?: "No invoice number"} · ${prettyDate(d.invoiceDate)} · ${Words.count(d.lineCount, "line")}", Modifier.weight(1f)); Text("Open", color = c.green600)
                } }
            }
            if (manage && o.status == "draft") PtButton("Delete draft", { ask = "delete" }, Modifier.fillMaxWidth(), kind = ButtonKind.Ghost)
            if (manage && (o.status == "sent" || o.status == "partially_received")) PtButton("Cancel order", { ask = "cancel" }, Modifier.fillMaxWidth(), kind = ButtonKind.Ghost)
        }
    }
    when (ask) {
        "delete" -> Confirm("Delete draft?", "Delete draft ${o.poNumber}? This can't be undone.", "Delete", danger = true, onConfirm = { act({ g.purchasing.delete(o.id) }, "Draft deleted", onBack) }, onDismiss = { ask = null })
        "cancel" -> Confirm("Cancel ${o.poNumber}?", if (o.status == "partially_received") "Stock already received stays in inventory; nothing more will be expected." else "The supplier won't be notified automatically — let them know too.",
            "Cancel order", danger = true, onConfirm = { act({ g.purchasing.cancel(o.id) }, "Order cancelled") }, onDismiss = { ask = null })
        "sent" -> Confirm("Sent it on WhatsApp?", "Mark ${o.poNumber} as sent so it's expected.", "Mark as sent", onConfirm = { act({ g.purchasing.send(o.id) }, "Marked as sent") }, onDismiss = { ask = null })
    }
    if (emailOpen) {
        var to by remember { mutableStateOf(o.supplierEmail ?: "") }
        var msg by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { emailOpen = false }, title = { Text("Email ${o.poNumber}") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                PtTextField(to, { to = it.trim() }, "Supplier email", placeholder = "orders@supplier.co.ke", keyboardType = KeyboardType.Email)
                PtTextField(msg, { msg = it.take(2000) }, "Message (optional)", placeholder = "Anything to add for the supplier…", singleLine = false)
                Text("The PDF is attached ${if (prices && canCost) "with" else "without"} prices. Drafts are marked as sent.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = { TextButton({ emailOpen = false; act({ g.purchasing.email(o.id, to, msg, prices && canCost) }, "${o.poNumber} emailed to $to") }, enabled = to.contains('@')) { Text("Send") } },
            dismissButton = { TextButton({ emailOpen = false }) { Text("Cancel") } })
    }
}

private data class Row1(val number: String = "", val expiry: String = "", val packs: String = "1", val cost: String = "", val bonus: Boolean = false)
private data class Extra(val product: StockProduct, val rows: List<Row1>)

/** Check a delivery in against the order: lines filled in, extras, free packs, invoice, close short. */
@Composable
fun ReceiveDeliveryScreen(g: AppGraph, session: SessionState, o: PurchaseOrder, onBack: () -> Unit, camera: () -> Unit, toast: (String) -> Unit, onDone: () -> Unit) {
    val c = Pt.colors
    val canCost = session.can("cost.view")
    val open = o.items.filter { it.productId != null }
    val ticked = remember(o.id) { mutableStateMapOf<String, Boolean>().apply { open.forEach { put(it.id, it.received < it.ordered) } } }
    val rows = remember(o.id) { mutableStateMapOf<String, List<Row1>>().apply { open.forEach { put(it.id, listOf(Row1(packs = maxOf(1, it.ordered - it.received).toString(), cost = it.unitCostCents?.let { c -> Money.fromCents(c) } ?: ""))) } } }
    val extras = remember(o.id) { mutableStateListOf<Extra>() }
    var invoice by remember { mutableStateOf(InvoiceDraft(number = o.invoiceNumber ?: "")) }
    var showErrors by remember { mutableStateOf(false) }
    var close by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<StockProduct>>(emptyList()) }
    var saving by remember { mutableStateOf(false) }
    var dupe by remember { mutableStateOf<String?>(null) }
    val key = remember(o.id) { "po-rcv-" + java.util.UUID.randomUUID() }
    val scope = rememberCoroutineScope()
    val today = nairobiToday()

    fun addExtra(p: StockProduct, fill: Row1 = Row1()) {
        open.firstOrNull { it.productId == p.id }?.let { ticked[it.id] = true; toast("${p.name} is on this order — it's ticked above"); return }
        val i = extras.indexOfFirst { it.product.id == p.id }
        val base = fill.copy(cost = fill.cost.ifEmpty { p.costPriceCents?.let { Money.fromCents(it * maxOf(1, p.unitsPerPack)) } ?: "" })
        if (i < 0) extras += Extra(p, listOf(base)) else extras[i] = extras[i].copy(rows = extras[i].rows + base)
    }
    LaunchedEffect(Unit) { ScanEvents.scans.collect { raw ->
        val e = Barcode.parse(raw)
        val codes = listOfNotNull(e.gtin, e.raw)
        val fill = Row1(e.batchNumber ?: "", e.expiryDate?.toString() ?: "")
        val line = open.firstOrNull { it.gtin in codes || it.barcodeRaw in codes }
        if (line != null) {
            ticked[line.id] = true
            val rs = rows[line.id]!!
            val idx = rs.indexOfFirst { !it.bonus && (it.number.isBlank() || it.expiry.isBlank()) }
            rows[line.id] = if (idx >= 0) rs.mapIndexed { i, r -> if (i == idx) r.copy(number = fill.number.ifEmpty { r.number }, expiry = fill.expiry.ifEmpty { r.expiry }) else r }
                else if (fill.number.isNotEmpty() && rs.none { it.number == fill.number }) rs + fill.copy(packs = "1", cost = rs.first().cost) else rs
            toast("Matched ${line.name}${e.batchNumber?.let { " · batch $it" } ?: ""}")
        } else scope.launch {
            val p = g.stock.lookup(e.gtin ?: raw.trim(), o.branchId).getOrNull()?.product
            if (p == null) toast("That barcode isn't on this order or in your products") else { addExtra(p, fill); toast("${p.name} isn't on this order — added as an extra item") }
        }
    } }
    LaunchedEffect(search) { if (search.trim().length < 2) { results = emptyList(); return@LaunchedEffect }; delay(250); results = g.stock.searchForReceive(search.trim(), o.branchId).getOrNull().orEmpty().take(8) }

    fun batches(name: String, rs: List<Row1>, problems: MutableList<String>) = rs.mapIndexed { n, r ->
        val where = "$name${if (rs.size > 1) " (${if (r.bonus) "free packs" else "batch ${n + 1}"})" else ""}"
        if (r.number.isBlank()) problems += "$where: batch number missing"
        if (r.expiry.isBlank()) problems += "$where: expiry date missing" else if (!LocalDate.parse(r.expiry).isAfter(today)) problems += "$where: already expired"
        if ((r.packs.toIntOrNull() ?: 0) <= 0) problems += "$where: quantity missing"
        DeliveryBatch(r.number, r.expiry, r.packs.toIntOrNull() ?: 0, if (r.bonus) 0 else r.cost.takeIf { it.isNotBlank() }?.let { runCatching { Money.toCents(it) }.getOrNull() }, r.bonus)
    }
    val anyShort = open.any { i -> val got = if (ticked[i.id] == true) rows[i.id]!!.filter { !it.bonus }.sumOf { it.packs.toIntOrNull() ?: 0 } else 0; i.received + got < i.ordered }

    fun submit(confirm: Boolean = false) = scope.launch {
        invoiceProblem(invoice)?.let { showErrors = true; toast(it); return@launch }
        val problems = mutableListOf<String>()
        val lines = open.filter { ticked[it.id] == true }.associate { it.id to batches(it.name, rows[it.id]!!, problems) }
        val ex = extras.associate { it.product.id to batches(it.product.name, it.rows, problems) }
        if (lines.isEmpty() && ex.isEmpty()) { toast("Tick at least one item that arrived"); return@launch }
        problems.firstOrNull()?.let { toast(it); return@launch }
        saving = true
        val total = invoice.total.takeIf { it.isNotBlank() }?.let { Money.toCents(it) }
        when (val r = g.purchasing.receive(o.id, lines, ex, close, invoice.number, invoice.date, total, canCost, confirm, key)) {
            is ReceiveResult.Saved -> { toast("Invoice ${invoice.number.trim()} saved · ${r.batches} batch${if (r.batches == 1) "" else "es"} added to stock — ${if (g.purchasing.lastComplete) "order complete" else "order still has items outstanding"}"); onDone() }
            is ReceiveResult.Duplicate -> dupe = r.receivedAt ?: r.existingDate ?: ""
            is ReceiveResult.Failed -> toast(r.message)
        }
        saving = false
    }

    Scaffold(topBar = { PtTopBar("Receive delivery", onBack) { IconButton(camera) { Icon(Icons.Outlined.PhotoCamera, "Scan with camera") } } }, containerColor = c.bg) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(Space.lg).widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            InvoiceFields(invoice, { invoice = it }, if (canCost) (open.filter { ticked[it.id] == true }.flatMap { rows[it.id]!! } + extras.flatMap { it.rows })
                .filter { !it.bonus }.sumOf { (it.cost.toBigDecimalOrNull()?.let { c -> Money.toCents(c.toPlainString()) } ?: 0) * (it.packs.toIntOrNull() ?: 0) } else null, canCost, showErrors)
            Banner("Drugs and quantities come from the order. Scan each pack's barcode to fill in its batch number and expiry, or type them. Untick anything that didn't arrive; anything extra the supplier sent goes at the bottom.", Tone.Success)
            open.forEach { i ->
                val on = ticked[i.id] == true
                PtCard(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, { ticked[i.id] = it })
                        Column(Modifier.weight(1f)) {
                            Text("${Words.withStrength(i.name, i.strength)}", style = MaterialTheme.typography.titleSmall)
                            val out = maxOf(0, i.ordered - i.received)
                            Text("Ordered ${i.ordered} × ${packText(i)}${if (i.received > 0) " · ${i.received} already received" else ""}${if (out == 0) " · complete" else " · $out outstanding"}", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (on) BatchEditor(rows[i.id]!!, canCost, i.unitCostCents) { rows[i.id] = it }
                }
            }
            PtCard(Modifier.fillMaxWidth()) {
                Text("Items not on the order", style = MaterialTheme.typography.titleSmall)
                Text("A substitute or something extra on the same invoice? Scan it, or search for it here.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                PtTextField(search, { search = it }, "Search a drug that came but wasn't ordered…", imeAction = androidx.compose.ui.text.input.ImeAction.Search)
                results.forEach { p -> Text("${Words.withStrength(p.name, p.strength)} · ${p.stockOnHand} on hand", Modifier.fillMaxWidth().heightIn(min = 48.dp).wrapContentHeight(androidx.compose.ui.Alignment.CenterVertically).clickable { addExtra(p); search = "" }.padding(vertical = Space.sm)) }
                extras.forEachIndexed { idx, x ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(x.product.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f)); StatusBadge("Not ordered")
                        IconButton({ extras.removeAt(idx) }) { Icon(Icons.Outlined.Close, "Remove ${x.product.name}") }
                    }
                    BatchEditor(x.rows, canCost, null) { extras[idx] = x.copy(rows = it) }
                }
            }
            if (anyShort) Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(close, { close = it }); Text("Some items are short — close the order anyway (no more deliveries expected)") }
            PtButton("Confirm receipt", { submit() }, Modifier.fillMaxWidth(), loading = saving, large = true)
        }
    }
    dupe?.let { at -> Confirm("Same invoice number again?", duplicateMessage(invoice.number.trim(), at.ifEmpty { null }), "It's a different invoice", onConfirm = { submit(true) }, onDismiss = { dupe = null }) }
}

@Composable
private fun BatchEditor(rows: List<Row1>, canCost: Boolean, orderedCost: Long?, set: (List<Row1>) -> Unit) {
    val c = Pt.colors
    val paid = rows.count { !it.bonus }
    rows.forEachIndexed { n, r ->
        Column(Modifier.fillMaxWidth().padding(start = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            if (r.bonus) Text("Free (bonus) packs", color = c.green600, style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                PtTextField(r.number, { v -> set(rows.mapIndexed { i, x -> if (i == n) x.copy(number = v.take(80)) else x }) }, "Batch no.", Modifier.weight(1f), placeholder = "e.g. AMX2310")
                PtTextField(r.packs, { v -> set(rows.mapIndexed { i, x -> if (i == n) x.copy(packs = v.filter(Char::isDigit).take(6)) else x }) }, if (r.bonus) "Free packs" else "Packs", Modifier.weight(0.6f), keyboardType = KeyboardType.Number)
            }
            DateField(r.expiry, { v -> set(rows.mapIndexed { i, x -> if (i == n) x.copy(expiry = v) else x }) }, "Expiry", min = nairobiToday().plusDays(1))
            if (canCost && !r.bonus) {
                PtTextField(r.cost, { v -> set(rows.mapIndexed { i, x -> if (i == n) x.copy(cost = v.filter { ch -> ch.isDigit() || ch == '.' }) else x }) }, "Cost / pack", keyboardType = KeyboardType.Decimal)
                val cents = r.cost.takeIf { it.isNotBlank() }?.let { runCatching { Money.toCents(it) }.getOrNull() }
                if (orderedCost != null && cents != null && cents != orderedCost) Text("Ordered at ${Money.formatKES(orderedCost)}/pack — invoice is ${if (cents > orderedCost) "higher" else "lower"} by ${Money.formatKES(kotlin.math.abs(cents - orderedCost))}", color = c.amber, style = MaterialTheme.typography.bodySmall)
            }
            if (r.bonus || paid > 1) TextButton({ set(rows.filterIndexed { i, _ -> i != n }) }) { Text(if (r.bonus) "Remove free packs" else "Remove batch", color = c.red) }
        }
    }
    Row { TextButton({ set(rows + Row1(cost = rows.firstOrNull()?.cost ?: "")) }) { Text("Another batch of this item") }; TextButton({ set(rows + Row1(bonus = true)) }) { Text("Free (bonus) packs") } }
}

/** A supplier invoice: what came in, what's been sold since, corrections. */
@Composable
fun InvoiceScreen(g: AppGraph, session: SessionState, id: String, onBack: () -> Unit, openOrder: (String) -> Unit, toast: (String) -> Unit) {
    val loader = rememberLoader(id) { g.purchasing.invoice(id) }
    var editing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val c = Pt.colors
    Scaffold(topBar = { PtTopBar("Supplier invoice", onBack) }, containerColor = c.bg) { pad ->
        Loaded(loader, "This invoice", Modifier.padding(pad)) { inv ->
            Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(Space.lg).widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                val r = inv.row
                Text(r.invoiceNumber ?: "No invoice number", style = MaterialTheme.typography.titleLarge)
                Text("${prettyDate(r.invoiceDate)} · ${r.supplierName ?: "No supplier recorded"} · ${r.branchName ?: ""}", color = c.textSecondary)
                val poId = inv.purchaseOrderId
                if (poId != null) PtButton("Purchase order ${r.poNumber ?: ""}", { openOrder(poId) }, kind = ButtonKind.Ghost) else Text("Received without a purchase order", color = c.textSecondary)
                if (session.can("cost.view")) PtCard(Modifier.fillMaxWidth()) {
                    r.linesTotalCents?.let { Row { Text("Items add up to", Modifier.weight(1f)); MoneyText(it) } }
                    r.invoiceTotalCents?.let { Row { Text("Total on invoice", Modifier.weight(1f)); MoneyText(it) } }
                    when { r.invoiceTotalCents == null -> Text("Enter the invoice total to check it", color = c.textSecondary); r.differenceCents == null -> Text("Totals match", color = c.green600)
                        else -> Text("Differs by ${Money.formatKES(kotlin.math.abs(r.differenceCents ?: 0))}", color = c.amber) }
                }
                inv.notes?.let { Text("Notes: $it") }
                inv.items.forEach { i -> PtCard(Modifier.fillMaxWidth()) {
                    Text(i.name, style = MaterialTheme.typography.titleSmall)
                    Text("Batch ${i.batchNumber ?: "—"} · exp ${prettyDate(i.expiry)}${if (i.poLine) " · on the order" else if (inv.purchaseOrderId != null) " · not on the order" else ""}", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                    Text("${i.packs} × ${i.packLabel ?: "unit"} = ${i.units}${when { i.packCostCents == 0L -> " · Free (bonus)"; i.packCostCents != null -> " · ${Money.formatKES(i.packCostCents ?: 0)} each"; else -> "" }}", style = MaterialTheme.typography.bodySmall)
                    Text(if (i.remaining == null) "Batch no longer exists (product deleted)" else "Sold ${i.sold}${if (i.adjusted != 0) " · adjusted ${i.adjusted}" else ""} · ${i.remaining} left", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                } }
                if (inv.trail.isNotEmpty()) { Text("History", style = MaterialTheme.typography.titleSmall)
                    inv.trail.forEach { (a, who) -> Text("${when (a) { "supplier_invoice.receive" -> "Received and added to stock"; "supplier_invoice.edit" -> "Invoice details corrected"; else -> a ?: "" }}${who?.let { " · $it" } ?: ""}", color = c.textSecondary) } }
                if (session.can("purchasing.manage") || session.can("stock.adjust")) PtButton("Correct invoice details", { editing = true }, kind = ButtonKind.Secondary)
            }
            if (editing) {
                var d by remember { mutableStateOf(InvoiceDraft(inv.row.invoiceNumber ?: "", inv.row.invoiceDate ?: nairobiToday().toString(), inv.row.invoiceTotalCents?.let { Money.fromCents(it) } ?: "")) }
                var dup by remember { mutableStateOf(false) }
                fun save(confirm: Boolean) = scope.launch {
                    invoiceProblem(d)?.let { toast(it); return@launch }
                    val canTotal = session.can("cost.view")
                    when (val res = g.purchasing.correctInvoice(id, d.number, d.date, d.total.takeIf { it.isNotBlank() }?.let { Money.toCents(it) }, canTotal, confirm)) {
                        is ApiResult.Ok -> { toast("Invoice details saved"); editing = false; loader.reload() }
                        is ApiResult.Http -> if (res.code == "duplicate_invoice") dup = true else toast(res.message)
                        is ApiResult.Network -> toast(res.message)
                    }
                }
                AlertDialog(onDismissRequest = { editing = false }, title = { Text("Correct invoice details") }, text = { InvoiceFields(d, { d = it }, null, session.can("cost.view"), true) },
                    confirmButton = { TextButton({ save(false) }) { Text("Save") } }, dismissButton = { TextButton({ editing = false }) { Text("Cancel") } })
                if (dup) Confirm("Same invoice number again?", "Another invoice from this supplier already has this number.", "Use it anyway", onConfirm = { save(true) }, onDismiss = { dup = false })
            }
        }
    }
}
