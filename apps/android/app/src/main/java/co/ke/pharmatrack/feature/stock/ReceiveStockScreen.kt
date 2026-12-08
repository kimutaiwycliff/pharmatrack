package co.ke.pharmatrack.feature.stock

import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.net.getOrNull
import co.ke.pharmatrack.data.repo.SessionState
import co.ke.pharmatrack.data.stock.ReceiveLine
import co.ke.pharmatrack.data.stock.ReceiveResult
import co.ke.pharmatrack.data.stock.StockProduct
import co.ke.pharmatrack.data.stock.StockRepository
import co.ke.pharmatrack.designsystem.Banner
import co.ke.pharmatrack.designsystem.ButtonKind
import co.ke.pharmatrack.designsystem.EmptyState
import co.ke.pharmatrack.designsystem.MoneyText
import co.ke.pharmatrack.designsystem.NeedsInternet
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.PtButton
import co.ke.pharmatrack.designsystem.PtCard
import co.ke.pharmatrack.designsystem.PtTextField
import co.ke.pharmatrack.designsystem.PtTopBar
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.designsystem.Tone
import co.ke.pharmatrack.domain.Barcode
import co.ke.pharmatrack.domain.Money
import co.ke.pharmatrack.scan.ScanEvents
import co.ke.pharmatrack.ui.Confirm
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Invoice fields shared by Receive stock and Receive delivery (ADR-025). */
data class InvoiceDraft(val number: String = "", val date: String = nairobiToday().toString(), val total: String = "", val notes: String = "")

fun invoiceProblem(d: InvoiceDraft, needNumber: Boolean = true): String? = when {
    needNumber && d.number.isBlank() -> "Enter the supplier's invoice number"
    d.date.isBlank() -> "Enter the invoice date"
    runCatching { LocalDate.parse(d.date).isAfter(nairobiToday()) }.getOrDefault(true) -> "The invoice date can't be in the future"
    d.total.isNotBlank() && runCatching { Money.toCents(d.total) }.isFailure -> "Check the invoice total"
    else -> null
}

@Composable
fun InvoiceFields(d: InvoiceDraft, onChange: (InvoiceDraft) -> Unit, linesTotalCents: Long?, showTotal: Boolean, showErrors: Boolean) {
    PtCard(Modifier.fillMaxWidth()) {
        Text("Supplier invoice", style = MaterialTheme.typography.titleSmall)
        PtTextField(d.number, { onChange(d.copy(number = it.take(80))) }, "Invoice no. *", placeholder = "e.g. INV-20431",
            error = if (showErrors && d.number.isBlank()) "Copy it from the supplier's invoice" else null)
        DateField(d.date, { onChange(d.copy(date = it)) }, "Invoice date", max = nairobiToday())
        if (showTotal) {
            PtTextField(d.total, { onChange(d.copy(total = it.filter { c -> c.isDigit() || c == '.' }.take(12))) }, "Total on invoice (KES, optional)", keyboardType = KeyboardType.Decimal)
            val total = d.total.takeIf { it.isNotBlank() }?.let { runCatching { Money.toCents(it) }.getOrNull() }
            if (total != null && linesTotalCents != null) {
                val diff = linesTotalCents - total
                Text(if (diff == 0L) "Matches the items: ${Money.formatKES(total)}"
                    else "The items add up to ${Money.formatKES(linesTotalCents)}, which is ${Money.formatKES(kotlin.math.abs(diff))} ${if (diff < 0) "less" else "more"} than the invoice. Check the quantities and costs, or save it and it will be flagged for review.",
                    color = if (diff == 0L) Pt.colors.green600 else Pt.colors.amber, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

fun duplicateMessage(number: String, receivedAt: String?) =
    "Invoice $number from this supplier was already received${receivedAt?.let { " on ${prettyDate(it)}" } ?: ""}. Receiving it again adds the stock a second time.\n\nOnly continue if this is a different invoice that happens to have the same number."

/** Receive a delivery that wasn't ordered: build the list, then save it as one supplier invoice. */
@Composable
fun ReceiveStockScreen(g: AppGraph, session: SessionState, fixedProductId: String?, onBack: () -> Unit, openOrder: (String) -> Unit, camera: () -> Unit, toast: (String) -> Unit) {
    val c = Pt.colors
    val canCost = session.can("cost.view")
    var branch by remember { mutableStateOf(session.branchId) }
    var supplier by remember { mutableStateOf<String?>(null) }
    var invoice by remember { mutableStateOf(InvoiceDraft()) }
    var showErrors by remember { mutableStateOf(false) }
    val lines = remember { mutableStateListOf<ReceiveLine>() }
    var picked by remember { mutableStateOf<StockProduct?>(null) }
    var batch by remember { mutableStateOf("") }
    var expiry by remember { mutableStateOf("") }
    var packs by remember { mutableStateOf("1") }
    var cost by remember { mutableStateOf("") }
    var lineErrors by remember { mutableStateOf(false) }
    var barcode by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<StockProduct>>(emptyList()) }
    var saving by remember { mutableStateOf(false) }
    var dupe by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf<ReceiveResult.Saved?>(null) }
    var key by remember { mutableStateOf(StockRepository.newKey()) }
    val scope = rememberCoroutineScope()
    val suppliers by androidx.compose.runtime.produceState(emptyList<StockRepository.Supplier>()) { value = g.stock.suppliers().getOrNull().orEmpty() }
    val openOrders by androidx.compose.runtime.produceState(emptyList<StockRepository.OpenOrder>(), branch) {
        value = if (branch != null && session.can("purchasing.receive")) g.stock.openOrders(branch!!).getOrNull().orEmpty() else emptyList()
    }

    fun select(p: StockProduct, b: String? = null, e: String? = null) {
        picked = p; batch = b ?: ""; expiry = e ?: ""; packs = "1"; lineErrors = false
        cost = p.costPriceCents?.let { Money.fromCents(it * maxOf(1, p.unitsPerPack)) } ?: ""
        results = emptyList(); query = ""
    }
    fun lookup(raw: String) = scope.launch {
        val br = branch ?: return@launch
        val e = Barcode.parse(raw.trim())
        val exp = e.expiryDate?.toString()
        val r = g.stock.lookup(e.gtin ?: raw.trim(), br).getOrNull() ?: run { toast("Couldn't look up that barcode — check the connection"); return@launch }
        val p = r.product ?: run { toast("This barcode isn't in your products yet. Add it under Products first."); return@launch }
        if (fixedProductId != null && p.id != fixedProductId) { toast("That pack is ${p.name}, not the product you're receiving."); return@launch }
        select(p, e.batchNumber, exp)
        toast(if (e.batchNumber != null && exp != null) "Batch and expiry filled from the pack" else "${p.name} selected — enter the batch and expiry")
    }
    LaunchedEffect(Unit) { ScanEvents.scans.collect { lookup(it) } }
    LaunchedEffect(fixedProductId, branch) { if (fixedProductId != null && picked == null) g.stock.product(fixedProductId).getOrNull()?.let { select(it) } }
    LaunchedEffect(query, branch) {
        if (query.trim().length < 2 || branch == null) { results = emptyList(); return@LaunchedEffect }
        delay(250); results = g.stock.searchForReceive(query.trim(), branch!!).getOrNull().orEmpty().take(8)
    }
    val linesTotal = if (canCost) lines.sumOf { (it.packCostCents ?: 0) * it.packs } else null

    fun save(confirmDuplicate: Boolean = false) = scope.launch {
        invoiceProblem(invoice, needNumber = false)?.let { showErrors = true; toast(it); return@launch }
        if (invoice.number.isBlank()) { showErrors = true; toast("Enter the supplier's invoice number"); return@launch }
        saving = true
        val total = invoice.total.takeIf { it.isNotBlank() }?.let { Money.toCents(it) }
        when (val r = g.stock.receive(branch!!, supplier, invoice.number, invoice.date, total, invoice.notes, lines.toList(), confirmDuplicate, key)) {
            is ReceiveResult.Saved -> { done = r; toast("Invoice ${r.invoiceNumber ?: ""} saved · ${r.batches} batch${if (r.batches == 1) "" else "es"} added to stock") }
            is ReceiveResult.Duplicate -> dupe = r.receivedAt ?: r.existingDate ?: ""
            is ReceiveResult.Failed -> toast(r.message)
        }
        saving = false
    }

    Scaffold(topBar = { PtTopBar("Receive stock", onBack) { IconButton(camera) { Icon(Icons.Outlined.PhotoCamera, "Scan with camera") } } }, containerColor = c.bg) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(Space.lg).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            if (!session.can("stock.receive")) { EmptyState("Not allowed", "You don't have permission to receive stock. Ask the owner or a manager."); return@Column }
            if (!g.engine.state.value.online) { NeedsInternet("Receiving stock"); return@Column }
            done?.let { d ->
                PtCard(Modifier.fillMaxWidth()) {
                    Text("${d.batches} batch${if (d.batches == 1) "" else "es"} added to stock", style = MaterialTheme.typography.titleMedium)
                    Text("Saved as invoice ${d.invoiceNumber ?: ""}: open it any time to trace where this stock went.", color = c.textSecondary)
                }
                PtButton("Receive another delivery", { done = null; lines.clear(); invoice = InvoiceDraft(); supplier = null; key = StockRepository.newKey() }, Modifier.fillMaxWidth())
                PtButton("Done", onBack, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
                return@Column
            }
            val branches = session.me?.branches.orEmpty()
            if (branch == null) {
                Text("Which branch is receiving this stock?", style = MaterialTheme.typography.titleMedium)
                Text("New batches are added to one branch's shelves.", color = c.textSecondary)
                branches.forEach { b -> PtButton(b.name, { branch = b.id }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary) }
                return@Column
            }
            co.ke.pharmatrack.ui.PickerField("Supplier",
                remember(suppliers) { listOf(co.ke.pharmatrack.ui.PickOption(null, "No supplier")) + suppliers.sortedBy { it.name.lowercase() }.map { co.ke.pharmatrack.ui.PickOption(it.id, it.name, detail = it.phone) } },
                supplier, { supplier = it }, placeholder = "No supplier")
            val relevant = openOrders.filter { supplier == null || it.supplierId == supplier }.sortedBy { it.status == "draft" }
            if (lines.isEmpty() && relevant.isNotEmpty()) PtCard(Modifier.fillMaxWidth()) {
                Text(if (supplier != null) "This supplier has an open order${if (relevant.size > 1) "s" else ""}" else "Is this delivery from an order?", style = MaterialTheme.typography.titleSmall)
                Text("Receive it against the order: the drugs, quantities and costs are filled in for you.", color = c.textSecondary)
                relevant.take(3).forEach { o -> PtButton("${o.poNumber} · ${if (supplier == null) "${o.supplierName ?: "No supplier"} · " else ""}${Words.count(o.itemCount, "item")} — Receive", { openOrder(o.id) }, Modifier.fillMaxWidth(), kind = ButtonKind.Ghost) }
            }
            InvoiceFields(invoice, { invoice = it }, linesTotal, canCost, showErrors)

            PtCard(Modifier.fillMaxWidth()) {
                Text("Add an item", style = MaterialTheme.typography.titleSmall)
                PtTextField(barcode, { barcode = it }, "Scan, or type a barcode and press Enter", imeAction = ImeAction.Search, onDone = { if (barcode.trim().length >= 3) { lookup(barcode); barcode = "" } })
                PtTextField(query, { query = it }, "Or search by name")
                results.forEach { p -> Text("${Words.withStrength(p.name, p.strength)} · ${p.stockOnHand} in stock", Modifier.fillMaxWidth().heightIn(min = 48.dp).wrapContentHeight(androidx.compose.ui.Alignment.CenterVertically).clickable { select(p) }.padding(vertical = Space.sm)) }
                if (query.trim().length >= 2 && results.isEmpty()) Text("No products match “${query.trim()}”.", color = c.textSecondary)
                picked?.let { p ->
                    val upp = maxOf(1, p.unitsPerPack)
                    val unitLabel = p.packLabel ?: if (upp > 1) "pack" else p.baseUnit
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${Words.withStrength(p.name, p.strength)}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        if (fixedProductId == null) IconButton({ picked = null }) { Icon(Icons.Outlined.Close, "Change product") }
                    }
                    PtTextField(batch, { batch = it.take(80) }, "Batch number", placeholder = "As printed on the pack", error = if (lineErrors && batch.isBlank()) "Enter the batch number from the pack" else null)
                    val days = runCatching { ChronoUnit.DAYS.between(nairobiToday(), LocalDate.parse(expiry)) }.getOrNull()
                    DateField(expiry, { expiry = it }, "Expiry date", min = nairobiToday().plusDays(1),
                        error = if (lineErrors && expiry.isBlank()) "Enter the expiry date" else if (days != null && days <= 0) "This batch has already expired — don't receive it" else null)
                    if (days != null && days in 1..181) Text(if (days < 60) "Short-dated — expires in ${Words.count(days, "day")}" else "Short-dated — expires in about ${days / 30} months", color = c.amber, style = MaterialTheme.typography.bodySmall)
                    PtTextField(packs, { packs = it.filter(Char::isDigit).take(6) }, "Qty (${unitLabel}s)", keyboardType = KeyboardType.Number,
                        error = if (lineErrors && (packs.toIntOrNull() ?: 0) <= 0) "Enter how many were delivered" else null)
                    if (upp > 1) Text("= ${(packs.toIntOrNull() ?: 0) * upp} ${p.baseUnit}s", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                    if (canCost) PtTextField(cost, { cost = it.filter { ch -> ch.isDigit() || ch == '.' }.take(10) }, "Cost per $unitLabel (KES)", keyboardType = KeyboardType.Decimal)
                    PtButton("Add to receiving list", {
                        val n = packs.toIntOrNull() ?: 0
                        if (batch.isBlank() || expiry.isBlank() || n <= 0 || (days != null && days <= 0)) { lineErrors = true; return@PtButton }
                        val pc = if (canCost && cost.isNotBlank()) runCatching { Money.toCents(cost) }.getOrNull() else null
                        lines += ReceiveLine(p, batch.trim(), expiry, n, pc)
                        toast("${p.name} added to receive list")
                        if (fixedProductId == null) picked = null else { batch = ""; expiry = ""; packs = "1" }
                    }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
                }
            }

            if (lines.isNotEmpty()) {
                Text("Receiving list", style = MaterialTheme.typography.titleSmall)
                lines.forEachIndexed { i, l ->
                    PtCard(Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(l.product.name, style = MaterialTheme.typography.titleSmall)
                                Text("${l.packs} ${l.product.packLabel ?: "packs"} × ${maxOf(1, l.product.unitsPerPack)} = ${Words.count(l.packs * maxOf(1, l.product.unitsPerPack), "unit")}", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                                Text("Batch ${l.batchNumber} · Exp ${prettyDate(l.expiryDate)}", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                            }
                            l.packCostCents?.let { MoneyText(it * l.packs) }
                            IconButton({ lines.removeAt(i) }) { Icon(Icons.Outlined.Close, "Remove ${l.product.name}") }
                        }
                    }
                }
                linesTotal?.let { Row(Modifier.fillMaxWidth()) { Text("Total value", Modifier.weight(1f)); MoneyText(it, style = MaterialTheme.typography.titleMedium) } }
                PtButton("Save invoice & add to stock (${lines.size})", { save() }, Modifier.fillMaxWidth(), loading = saving, large = true)
            } else Text("Tip: a small square barcode fills in the batch number and expiry for you. A striped barcode only finds the product, so type those two from the pack.", color = c.textTertiary, style = MaterialTheme.typography.bodySmall)
        }
    }
    dupe?.let { at -> Confirm("Same invoice number again?", duplicateMessage(invoice.number.trim(), at.ifEmpty { null }), "It's a different invoice", onConfirm = { save(true) }, onDismiss = { dupe = null }) }
}
