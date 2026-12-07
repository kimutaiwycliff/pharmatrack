package co.ke.pharmatrack.feature.pos

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.SwitchAccount
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.db.ProductRow
import co.ke.pharmatrack.data.repo.SessionState
import co.ke.pharmatrack.data.sync.SyncStatus
import co.ke.pharmatrack.designsystem.ButtonKind
import co.ke.pharmatrack.designsystem.EmptyState
import co.ke.pharmatrack.designsystem.MoneyText
import co.ke.pharmatrack.designsystem.NumberPad
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.PtButton
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.designsystem.StatusBadge
import co.ke.pharmatrack.designsystem.TabularNums
import co.ke.pharmatrack.designsystem.Tone
import co.ke.pharmatrack.domain.Money
import co.ke.pharmatrack.domain.pos.Cart
import co.ke.pharmatrack.domain.pos.CartItem
import co.ke.pharmatrack.domain.pos.SellUnit
import co.ke.pharmatrack.domain.printing.Receipts
import co.ke.pharmatrack.feature.till.DeviceGate
import co.ke.pharmatrack.feature.till.SellingLockCard
import co.ke.pharmatrack.feature.till.SimpleGate
import co.ke.pharmatrack.feature.till.SyncBanners
import co.ke.pharmatrack.feature.till.SyncStatusBar
import co.ke.pharmatrack.hardware.PrinterError
import co.ke.pharmatrack.scan.ScanEvents
import kotlinx.coroutines.launch

/** Where the till sends people. */
interface PosNav {
    fun sync(); fun shifts(); fun switchUser(); fun signIn(); fun camera(); fun printerSettings()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PosScreen(g: AppGraph, session: SessionState, nav: PosNav) {
    val vm: PosViewModel = viewModel { PosViewModel(g) }
    val s by vm.state.collectAsState()
    val sync by g.engine.state.collectAsState()
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var paying by remember { mutableStateOf(false) }
    var cartOpen by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.search("", immediate = true) }
    LaunchedEffect(Unit) {
        vm.toasts.collect { t ->
            scope.launch {
                val r = snack.showSnackbar(t.text, actionLabel = if (t.undo != null) "Undo" else null, duration = if (t.undo != null) SnackbarDuration.Long else SnackbarDuration.Short)
                if (r == SnackbarResult.ActionPerformed) t.undo?.invoke()
            }
        }
    }
    // Wedge scanner (MainActivity) and camera hits go straight to the cart while selling.
    LaunchedEffect(Unit) { ScanEvents.scans.collect { vm.scan(it) } }
    fun toast(m: String) { scope.launch { snack.showSnackbar(m) } }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Space.sm), verticalAlignment = Alignment.CenterVertically) {
                SyncStatusBar(sync, nav::sync, Modifier.weight(1f))
                IconButton(onClick = nav::camera) { Icon(Icons.Outlined.PhotoCamera, "Scan with camera") }
                IconButton(onClick = nav::shifts) { Icon(Icons.Outlined.Schedule, "Shift") }
                IconButton(onClick = nav::switchUser) { Icon(Icons.Outlined.SwitchAccount, "Switch user") }
            }
            SyncBanners(sync, nav::sync)
            when {
                sync.device == null || sync.status == SyncStatus.Revoked -> DeviceGate(g, sync, session, nav::signIn) { scope.launch { g.engine.syncNow(force = true) } }
                sync.lock.locked -> SellingLockCard(g, sync, ::toast)
                s.staff == null -> SimpleGate("Who is selling?", "Choose who is selling on this phone.", "Choose", nav::switchUser)
                s.shift == null -> SimpleGate("Clock in before taking sales", "Start your shift with the cash in the drawer.", "Clock in", nav::shifts)
                else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                    if (maxWidth >= 840.dp) Row(Modifier.fillMaxSize()) {
                        ProductBrowser(vm, s, Modifier.weight(1.3f))
                        Surface(Modifier.weight(1f).fillMaxHeight(), color = Pt.colors.surface, tonalElevation = 1.dp) { CartPanel(vm, s) { paying = true } }
                    } else Column(Modifier.fillMaxSize()) {
                        ProductBrowser(vm, s, Modifier.weight(1f))
                        if (s.cart.isNotEmpty()) CartBar(s) { cartOpen = true }
                    }
                }
            }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 72.dp))
    }

    if (cartOpen) ModalBottomSheet(onDismissRequest = { cartOpen = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        CartPanel(vm, s) { cartOpen = false; paying = true }
    }
    if (paying && s.cart.isNotEmpty()) PaymentSheet(vm, s, sync.online) { paying = false }
    LaunchedEffect(s.done) { if (s.done != null) paying = false }
    s.done?.let { ReceiptSheet(g, it, vm::closeReceipt, nav::printerSettings) }
}

@Composable
private fun CartBar(s: PosState, onOpen: () -> Unit) {
    val t = Cart.totals(s.cart)
    Surface(Modifier.fillMaxWidth().clickable(onClick = onOpen), color = Pt.colors.greenCta) {
        Row(Modifier.navigationBarsPadding().padding(Space.lg), verticalAlignment = Alignment.CenterVertically) {
            Text("${t.count} item${if (t.count == 1) "" else "s"}", color = Pt.colors.onAccent, modifier = Modifier.weight(1f))
            MoneyText(t.total, style = MaterialTheme.typography.titleMedium, color = Pt.colors.onAccent)
            Spacer(Modifier.width(Space.md))
            Text("View cart", color = Pt.colors.onAccent, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun ProductBrowser(vm: PosViewModel, s: PosState, modifier: Modifier) {
    val c = Pt.colors
    Column(modifier.fillMaxHeight()) {
        OutlinedTextField(
            s.query, { vm.search(it) }, Modifier.fillMaxWidth().padding(Space.md),
            placeholder = { Text("Search name, brand or barcode") }, leadingIcon = { Icon(Icons.Outlined.Search, null) },
            trailingIcon = { if (s.query.isNotEmpty()) IconButton({ vm.search("", true) }) { Icon(Icons.Outlined.Close, "Clear search") } },
            singleLine = true, shape = RoundedCornerShape(12.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                // A typed or wedge-scanned barcode goes to scan lookup, anything else is a search.
                val code = co.ke.pharmatrack.domain.WedgeTiming.scanFromSearchBox("", s.query)
                if (code != null) { vm.scan(code); vm.search("", true) } else vm.submitSearch()
            }),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.green600),
        )
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Space.xl)) {
            if (s.query.isBlank() && s.recent.isNotEmpty()) item {
                Text("Recently scanned", style = MaterialTheme.typography.labelLarge, color = c.textSecondary, modifier = Modifier.padding(horizontal = Space.md))
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    s.recent.forEach { p -> AssistChip({ vm.add(p) }, { Text(p.name, maxLines = 1) }) }
                }
            }
            if (s.query.isBlank() && s.quickAdd.isNotEmpty()) item {
                Text("Quick add", style = MaterialTheme.typography.labelLarge, color = c.textSecondary, modifier = Modifier.padding(horizontal = Space.md, vertical = Space.xs))
                Column(Modifier.padding(horizontal = Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    s.quickAdd.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                            row.forEach { p -> Surface({ vm.add(p) }, Modifier.weight(1f), shape = RoundedCornerShape(12.dp), color = c.surface, border = androidx.compose.foundation.BorderStroke(1.dp, c.border)) {
                                Column(Modifier.padding(Space.md)) {
                                    Text(p.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    MoneyText(p.priceCents, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                                }
                            } }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                Text("All products", style = MaterialTheme.typography.labelLarge, color = c.textSecondary, modifier = Modifier.padding(start = Space.md, top = Space.lg, bottom = Space.xs))
            }
            if (s.results.isEmpty() && !s.loading) item {
                EmptyState(if (s.query.isBlank()) "No products on this phone yet — sync first" else "No products match \"${s.query}\"")
            }
            items(s.results, key = { it.id }) { p -> ProductRowItem(p, inCart = s.cart.filter { it.productId == p.id }.sumOf { it.quantity }) { vm.add(p) } }
        }
    }
}

@Composable
private fun ProductRowItem(p: ProductRow, inCart: Int, onAdd: () -> Unit) {
    val c = Pt.colors
    val left = maxOf(0, p.stockOnHand - inCart)
    Row(Modifier.fillMaxWidth().clickable(onClick = onAdd).padding(horizontal = Space.md, vertical = Space.md), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(p.name + (p.strength?.let { " $it" } ?: ""), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, false))
                if (p.isControlled) StatusBadge("Controlled", Tone.Danger) else if (p.requiresPrescription) StatusBadge("Rx", Tone.Info)
            }
            Text(if (left > 0) "$left left" else "Out of stock", color = if (left > 0) c.textSecondary else c.red, style = MaterialTheme.typography.bodySmall)
        }
        Column(horizontalAlignment = Alignment.End) {
            MoneyText(p.priceCents, style = MaterialTheme.typography.titleSmall)
            Text("per ${p.baseUnit}", color = c.textTertiary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun CartPanel(vm: PosViewModel, s: PosState, onPay: () -> Unit) {
    val t = Cart.totals(s.cart)
    val c = Pt.colors
    Column(Modifier.fillMaxWidth().padding(Space.md)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Cart", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (s.cart.isNotEmpty()) TextButton(vm::clear) { Text("Clear") }
        }
        if (s.cart.isEmpty()) EmptyState("The cart is empty", "Search or scan to add items.")
        LazyColumn(Modifier.weight(1f, fill = false)) { items(s.cart, key = { it.key }) { line -> CartLineRow(vm, s, line) } }
        if (t.discount > 0) {
            Row(Modifier.fillMaxWidth()) { Text("Subtotal", color = c.textSecondary, modifier = Modifier.weight(1f)); MoneyText(t.subtotal) }
            Row(Modifier.fillMaxWidth()) { Text("Discount", color = c.textSecondary, modifier = Modifier.weight(1f)); Text("-${Money.formatKES(t.discount)}", style = MaterialTheme.typography.bodyLarge.merge(TabularNums)) }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = Space.sm), verticalAlignment = Alignment.CenterVertically) {
            Text("Total", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            MoneyText(t.total, style = MaterialTheme.typography.headlineSmall)
        }
        PtButton("Pay ${Money.formatKES(t.total)}", onPay, Modifier.fillMaxWidth().navigationBarsPadding(), enabled = s.cart.isNotEmpty(), large = true)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CartLineRow(vm: PosViewModel, s: PosState, line: CartItem) {
    val c = Pt.colors
    val cap = Cart.lineCap(s.cart, line)
    var packs by remember(line.productId) { mutableStateOf<List<SellUnit>>(emptyList()) }
    var editDiscount by remember { mutableStateOf(false) }
    LaunchedEffect(line.productId) { packs = vm.packsFor(line.productId) }
    val dismiss = rememberSwipeToDismissBoxState()
    LaunchedEffect(dismiss.currentValue) { if (dismiss.currentValue == SwipeToDismissBoxValue.EndToStart) vm.remove(line.key) }
    SwipeToDismissBox(dismiss, enableDismissFromStartToEnd = false, backgroundContent = {
        Box(Modifier.fillMaxSize().background(c.red50).padding(end = Space.lg), contentAlignment = Alignment.CenterEnd) { Icon(Icons.Outlined.Delete, "Remove", tint = c.red) }
    }) {
        Column(Modifier.fillMaxWidth().background(c.surface).padding(vertical = Space.sm).animateContentSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(line.productName + (line.productStrength?.let { " $it" } ?: ""), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 2)
                MoneyText(line.totals.net, style = MaterialTheme.typography.titleSmall)
                IconButton({ vm.remove(line.key) }) { Icon(Icons.Outlined.Delete, "Remove ${line.productName}", tint = c.textTertiary) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                IconButton({ vm.setQty(line.key, line.sellQty - 1) }, enabled = line.sellQty > 1) { Icon(Icons.Outlined.Remove, "Fewer") }
                Text("${line.sellQty}", style = MaterialTheme.typography.titleMedium.merge(TabularNums))
                IconButton({ vm.setQty(line.key, line.sellQty + 1) }) { Icon(Icons.Outlined.Add, "More") }
                Text("× ${line.sellUnitLabel} @ ${Money.formatKES(line.sellPriceCents)}", color = c.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            }
            if (packs.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                FilterChip(line.sellUnit == null, { vm.setUnit(line.key, null) }, { Text(line.baseUnit) })
                packs.forEach { p -> FilterChip(line.sellUnit?.packSizeId == p.packSizeId, { vm.setUnit(line.key, p) }, { Text(p.label) }) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                if (vm.canDiscount()) AssistChip({ editDiscount = true }, { Text(line.totals.discount.let { if (it > 0) "Discount −${Money.formatKES(it)}" else "Discount" }) })
                val left = cap - line.sellQty
                if (left <= 5) Text(if (left <= 0) "No more in stock" else "Only $left more ${line.sellUnitLabel}${if (left == 1) "" else "s"} in stock", color = c.amber, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (editDiscount) DiscountDialog(line, { vm.setDiscount(line.key, it); editDiscount = false }) { editDiscount = false }
}

@Composable
private fun DiscountDialog(line: CartItem, apply: (Long) -> Unit, dismiss: () -> Unit) {
    // Whole shillings off this line: easier at the till than a percentage.
    val current = line.totals.discount
    var digits by remember { mutableStateOf(if (current > 0) (current / 100).toString() else "") }
    val cents = (digits.toLongOrNull() ?: 0L) * 100
    val gross = line.grossCents
    val max = line.maxDiscountCents
    AlertDialog(onDismissRequest = dismiss, title = { Text("Discount for ${line.productName}") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text("KES ${digits.ifEmpty { "0" }}", style = MaterialTheme.typography.displaySmall.merge(TabularNums))
            Text("Line ${Money.formatKES(gross)} → ${Money.formatKES(gross - minOf(cents, max))}", style = MaterialTheme.typography.bodyMedium.merge(TabularNums))
            Text(if (line.maxDiscountPercent != null) "Up to ${Money.formatKES(max)} off this line" else "No product limit for ${line.productName}",
                color = if (cents > max) Pt.colors.amber else Pt.colors.textSecondary)
            NumberPad({ if (digits.length < 7) digits = (digits + it).trimStart('0') }, { digits = digits.dropLast(1) })
        }
    }, confirmButton = { TextButton({ apply(cents) }) { Text("Apply discount") } },
        dismissButton = { TextButton({ apply(0) }) { Text("Remove") } })
}

/** The finished sale: receipt preview, print (auto when set), share by WhatsApp, new sale. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReceiptSheet(g: AppGraph, done: SaleDone, onClose: () -> Unit, openPrinterSettings: () -> Unit) {
    val hw by g.printer.state.collectAsState()
    val scope = rememberCoroutineScope()
    var printing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    fun print() = scope.launch {
        printing = true; error = null
        try { g.printer.printReceipt(done.receipt, done.cashTaken) } catch (e: PrinterError) { error = e.message + " You can share it instead." }
        printing = false
    }
    LaunchedEffect(done.clientId) { if (hw.settings.autoPrint && hw.settings.target != null) { kotlinx.coroutines.delay(400); print() } }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.xl).navigationBarsPadding().padding(bottom = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Text("Sale complete", style = MaterialTheme.typography.titleLarge)
            Surface(shape = RoundedCornerShape(8.dp), color = Pt.colors.mutedStrong) {
                Text(Receipts.preview(done.receipt, g.printer.paper).joinToString("\n"), fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.padding(Space.md))
            }
            error?.let { co.ke.pharmatrack.designsystem.Banner(it, Tone.Danger) }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                if (hw.settings.target != null) PtButton("Print", { print() }, Modifier.weight(1f), kind = ButtonKind.Secondary, loading = printing, icon = Icons.Outlined.Print)
                else PtButton("Set up printer", openPrinterSettings, Modifier.weight(1f), kind = ButtonKind.Secondary, icon = Icons.Outlined.Print)
                PtButton("WhatsApp", {
                    val text = whatsappText(done.receipt)
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("whatsapp://send?text=" + Uri.encode(text)))) }
                        .onFailure { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share receipt")) }
                }, Modifier.weight(1f), kind = ButtonKind.Secondary, icon = Icons.Outlined.Share)
                PtButton("PDF", { runCatching { co.ke.pharmatrack.share.Share.receiptPdf(context, done.receipt, g.printer.paper) } }, Modifier.weight(0.7f), kind = ButtonKind.Secondary)
            }
            PtButton("New sale", onClose, Modifier.fillMaxWidth(), large = true)
        }
    }
}

/** Plain-text receipt for WhatsApp (apps/mobile receiptText). */
fun whatsappText(d: co.ke.pharmatrack.domain.printing.ReceiptDoc): String = buildString {
    appendLine("*${d.shopName}*")
    Receipts.headerLines(d).forEach { appendLine(it) }
    appendLine(); appendLine("Receipt ${d.receiptNumber}"); appendLine(d.dateText); appendLine()
    d.lines.forEach { appendLine("• ${it.name} — ${Receipts.qtyText(it)}: ${Money.formatKES(it.totalCents)}") }
    appendLine()
    if (d.discountCents > 0) appendLine("Discount: -${Money.formatKES(d.discountCents)}")
    appendLine("*Total: ${Money.formatKES(d.totalCents)}*")
    val owed = d.owedCents
    if (owed != null) appendLine("ON CREDIT – TO PAY: ${Money.formatKES(owed)}") else appendLine("Paid (${d.paymentLabel}): ${Money.formatKES(d.paidCents ?: d.totalCents)}")
    if ((d.changeCents ?: 0) > 0) appendLine("Change: ${Money.formatKES(d.changeCents!!)}")
    d.mpesaReference?.let { appendLine("M-Pesa ref: $it") }
    d.cashier?.let { appendLine("Served by $it") }
    Receipts.footerLines(d).forEach { appendLine(it) }
    if (!d.qrData.isNullOrEmpty()) append("${d.qrCaption ?: "Scan"}: ${d.qrData}")
}.trim()

