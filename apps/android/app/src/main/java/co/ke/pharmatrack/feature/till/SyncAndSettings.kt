package co.ke.pharmatrack.feature.till

import co.ke.pharmatrack.domain.Words
import co.ke.pharmatrack.designsystem.PtSwitch

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.db.OutboxEntity
import co.ke.pharmatrack.data.sync.SyncStatus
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
import co.ke.pharmatrack.domain.Money
import co.ke.pharmatrack.domain.Nairobi
import co.ke.pharmatrack.domain.printing.DeviceTone
import co.ke.pharmatrack.domain.printing.Health
import co.ke.pharmatrack.domain.printing.Paper
import co.ke.pharmatrack.domain.printing.ReceiptDoc
import co.ke.pharmatrack.domain.printing.ReceiptLine
import co.ke.pharmatrack.domain.printing.Receipts
import co.ke.pharmatrack.domain.sync.SellingLock
import co.ke.pharmatrack.hardware.Hardware
import co.ke.pharmatrack.hardware.PrinterChoice
import co.ke.pharmatrack.hardware.PrinterError
import co.ke.pharmatrack.hardware.PrinterKind
import co.ke.pharmatrack.print.PrinterSettings
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

fun DeviceTone.badge() = when (this) { DeviceTone.Ok -> Tone.Success; DeviceTone.Warn -> Tone.Warning; DeviceTone.Down -> Tone.Danger; DeviceTone.None -> Tone.Neutral }

/** Sync & this device: status, what's waiting, what the server refused. */
@Composable
fun SyncScreen(g: AppGraph, onBack: () -> Unit, toast: (String) -> Unit) {
    val s by g.engine.state.collectAsState()
    val pending by g.db.outbox().observePending(100).collectAsState(emptyList())
    val rejected by g.db.outbox().observeRejected(200).collectAsState(emptyList())
    var dismiss by remember { mutableStateOf<OutboxEntity?>(null) }
    var syncing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val c = Pt.colors
    Scaffold(topBar = { PtTopBar("Sync & this device", onBack) }, containerColor = c.bg) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(Space.lg).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            val d = s.device
            if (d == null) { EmptyState("Phone not registered", "Register it from the POS tab to sell offline."); return@Column }
            PtCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(d.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    when (s.status) {
                        SyncStatus.Idle -> StatusBadge("Up to date", Tone.Success); SyncStatus.Syncing -> StatusBadge("Syncing…", Tone.Info)
                        SyncStatus.Offline -> StatusBadge("Offline", Tone.Warning); SyncStatus.Error -> StatusBadge("Needs a retry", Tone.Danger)
                        SyncStatus.Revoked -> StatusBadge("Phone removed", Tone.Danger)
                    }
                }
                Text("Device ${d.code} · ${d.branchName ?: "branch"} · ${if (s.online) "online" else "offline"}", color = c.textSecondary)
                Text("Last full sync: ${timeAgo(s.lastSyncAt)}", color = c.textSecondary)
                s.deadline?.let { Text("Sync again before: ${nairobiTime(it)}${s.lock.msToDeadline?.takeIf { m -> m > 0 }?.let { m -> " (in ${countdown(m)})" } ?: ""}", color = c.textSecondary) }
                s.lock.reason?.let { Banner(SellingLock.message(it), Tone.Warning) }
                s.lastError?.let { Banner(it, Tone.Danger) }
                s.progress?.let { Text(it.label, color = c.textSecondary) }
                s.lastResult?.let { Text("Last run: ${it.pushed} uploaded, ${Words.count(it.productsUpdated, "product")} updated, ${it.deleted} removed", color = c.textTertiary, style = MaterialTheme.typography.bodySmall) }
                PtButton("Sync now", { scope.launch { syncing = true; val r = g.engine.syncNow(force = true); syncing = false; toast(if (r.ok) "All synced" else r.message ?: "Couldn't sync") } }, Modifier.fillMaxWidth(), loading = syncing)
            }
            Text("Waiting to upload (${pending.size})", style = MaterialTheme.typography.titleSmall)
            if (pending.isEmpty()) Text("Nothing waiting.", color = c.textSecondary)
            pending.forEach { o -> PtCard(Modifier.fillMaxWidth()) {
                Text(o.summary); Text(timeAgo(o.createdAt), color = c.textTertiary, style = MaterialTheme.typography.bodySmall)
                o.errorMessage?.let { Text(it, color = c.amber, style = MaterialTheme.typography.bodySmall) }
            } }
            if (rejected.isNotEmpty()) {
                Text("Needs attention (${rejected.size})", style = MaterialTheme.typography.titleSmall, color = c.red)
                rejected.forEach { o -> PtCard(Modifier.fillMaxWidth()) {
                    Text(o.summary, style = MaterialTheme.typography.titleSmall)
                    Text(o.errorMessage ?: "Refused by the server", color = c.red)
                    Text("${o.errorCode ?: ""} · ${Nairobi.dateTime(o.createdAt)}", color = c.textTertiary, style = MaterialTheme.typography.bodySmall)
                    PtButton("Dismiss", { dismiss = o }, kind = ButtonKind.Secondary)
                } }
            }
        }
    }
    dismiss?.let { o -> AlertDialog(onDismissRequest = { dismiss = null }, title = { Text("Dismiss this item?") },
        text = { Text("The server did NOT record it. Only dismiss once it has been recorded manually (for example on pharmatrack.co.ke).") },
        confirmButton = { TextButton({ dismiss = null; scope.launch { g.till.dismiss(o.seq) } }) { Text("Dismiss", color = c.red) } },
        dismissButton = { TextButton({ dismiss = null }) { Text("Keep") } }) }
}

private val SAMPLE = ReceiptDoc(shopName = "Your Pharmacy", receiptNumber = "R-000123", dateText = "15/10/2026 14:05", cashier = "Jane",
    lines = listOf(ReceiptLine("Paracetamol 500mg", "20 tablets", 4000), ReceiptLine("Amoxicillin 500mg Capsules", "21 capsules", 21000, 1000)),
    subtotalCents = 25000, discountCents = 1000, totalCents = 24000, paymentLabel = "Cash", paidCents = 50000, changeCents = 26000)

/** Printer & scanner: choose the printer, paper, copies, auto-print, cash drawer; test the scanner. */
@Composable
fun PrinterSettingsScreen(g: AppGraph, onBack: () -> Unit, toast: (String) -> Unit) {
    val hw by g.printer.state.collectAsState()
    val devices by g.hardware.observeInputDevices().collectAsState(emptyList())
    val settings = hw.settings
    var choices by remember { mutableStateOf<List<PrinterChoice>?>(null) }
    var btNote by remember { mutableStateOf<String?>(null) }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("9100") }
    var netError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var testScan by remember { mutableStateOf("") }
    var scanResult by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val c = Pt.colors
    fun save(s: PrinterSettings) = scope.launch { g.printer.save(s); if (s.target != null) g.printer.refreshStatus() }

    fun find() = scope.launch {
        val (supported, enabled) = g.hardware.bluetoothState()
        btNote = if (supported && !enabled) "Bluetooth is off — switch it on." else null
        try { choices = g.hardware.findPrinters() } catch (e: PrinterError) { btNote = e.message; choices = emptyList() }
    }
    val askBt = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) find() else btNote = "Allow “Nearby devices” for PharmaTrack to find Bluetooth printers." }
    LaunchedEffect(settings.target) { if (settings.target != null) g.printer.refreshStatus() }

    Scaffold(topBar = { PtTopBar("Printer & scanner", onBack) }, containerColor = c.bg) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(Space.lg).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            PtCard(Modifier.fillMaxWidth()) {
                Text("Receipt printer", style = MaterialTheme.typography.titleMedium)
                val h = hw.printer ?: Health.printer(null, settings.target != null)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) { StatusBadge(h.label, h.tone.badge()); settings.target?.let { Text(it.label, color = c.textSecondary) } }
                h.detail?.let { Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall) }
                settings.target?.let { t ->
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        PtButton("Check now", { scope.launch { busy = "check"; g.printer.refreshStatus(); busy = null } }, kind = ButtonKind.Secondary, loading = busy == "check")
                        PtButton("Print test page", { scope.launch { busy = "test"; try { g.printer.printTestPage(t, g.printer.paper, null); toast("Test page sent") } catch (e: PrinterError) { toast(e.message ?: "Couldn't print") }; busy = null } }, kind = ButtonKind.Secondary, loading = busy == "test")
                    }
                    PtButton("Forget ${t.label}", { save(settings.copy(target = null)) }, kind = ButtonKind.Ghost)
                }
            }
            PtCard(Modifier.fillMaxWidth()) {
                Text("Choose the printer", style = MaterialTheme.typography.titleMedium)
                Text("Pair a Bluetooth printer in Android's Bluetooth settings first (the PIN is usually 0000 or 1234). A Sunmi's own printer shows as “Built-in printer”.", color = c.textSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    PtButton("Find printers", { if (Build.VERSION.SDK_INT >= 31) askBt.launch(Manifest.permission.BLUETOOTH_CONNECT) else find() }, kind = ButtonKind.Secondary)
                    PtButton("Bluetooth settings", { runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } }, kind = ButtonKind.Ghost)
                }
                btNote?.let { Banner(it, Tone.Warning) }
                choices?.let { list ->
                    if (list.isEmpty()) Text("No printers found. Pair one, or plug in a USB printer, then try again.", color = c.textSecondary)
                    list.forEach { ch -> PtButton(ch.target.label + if (ch.recommended) "  ★" else "", {
                        scope.launch {
                            if (ch.target.kind == PrinterKind.Usb && !g.hardware.requestUsbPermission(ch.target.address)) { toast("Allow PharmaTrack to use the USB printer"); return@launch }
                            g.printer.save(settings.copy(target = ch.target)); g.printer.refreshStatus(); toast("${ch.target.label} selected")
                        }
                    }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary) }
                }
                Text("Network printer", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    PtTextField(host, { host = it.trim() }, "IP address", Modifier.weight(2f), placeholder = "192.168.1.100", keyboardType = KeyboardType.Uri)
                    PtTextField(port, { port = it.filter(Char::isDigit).take(5) }, "Port", Modifier.weight(1f), keyboardType = KeyboardType.Number)
                }
                netError?.let { Text(it, color = c.red) }
                PtButton("Use network printer", {
                    Hardware.parseNetworkTarget(host, port).onSuccess { netError = null; save(settings.copy(target = it)); toast("${it.label} selected") }.onFailure { netError = it.message }
                }, kind = ButtonKind.Secondary)
                Text("Hold the printer's FEED button while switching it on to print its IP address.", color = c.textTertiary, style = MaterialTheme.typography.bodySmall)
            }
            PtCard(Modifier.fillMaxWidth()) {
                Text("Receipt options", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    FilterChip(g.printer.paper == Paper.MM58, { save(settings.copy(paper = "58mm")) }, { Text("58 mm (small)") })
                    FilterChip(g.printer.paper == Paper.MM80, { save(settings.copy(paper = "80mm")) }, { Text("80 mm (standard)") })
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) { (1..3).forEach { n -> FilterChip(settings.copies == n, { save(settings.copy(copies = n)) }, { Text("$n cop${if (n == 1) "y" else "ies"}") }) } }
                Toggle("Print automatically after each sale", settings.autoPrint, settings.target != null) { save(settings.copy(autoPrint = it)) }
                Toggle("Open the cash drawer for cash sales", settings.openDrawer, settings.target != null) { save(settings.copy(openDrawer = it)) }
                Text("Sample receipt", style = MaterialTheme.typography.titleSmall)
                Surface(shape = RoundedCornerShape(8.dp), color = c.mutedStrong) {
                    Text(Receipts.preview(SAMPLE, g.printer.paper).joinToString("\n"), fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.padding(Space.md))
                }
            }
            PtCard(Modifier.fillMaxWidth()) {
                Text("Barcode scanner", style = MaterialTheme.typography.titleMedium)
                val sc = g.hardware.pickScanner(devices)
                val h = if (devices.isEmpty() && hw.lastScanAt == null) null else Health.scanner(if (devices.isEmpty()) null else true, sc?.name, hw.lastScanAt, System.currentTimeMillis())
                h?.let { Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) { StatusBadge(it.label, it.tone.badge()) }; it.detail?.let { d -> Text(d, color = c.textSecondary, style = MaterialTheme.typography.bodySmall) } }
                if (devices.isNotEmpty()) Text("Connected: " + devices.joinToString { it.name }, color = c.textSecondary)
                Text("Set the scanner to keyboard (HID) mode with Enter after each code. Test it here:", color = c.textSecondary)
                PtTextField(testScan, { testScan = it }, "Scan a barcode", onDone = {
                    g.printer.markScan()
                    val e = co.ke.pharmatrack.domain.Barcode.parse(testScan.trim())
                    scanResult = if (e.gtin != null) "Read GTIN ${e.gtin}${e.batchNumber?.let { b -> ", batch $b" } ?: ""} — the scanner works." else "Read \"${testScan.trim()}\""
                    testScan = ""
                })
                scanResult?.let { Banner(it, Tone.Success) }
            }
        }
    }
}

@Composable
private fun Toggle(label: String, on: Boolean, enabled: Boolean, set: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text(label, Modifier.weight(1f)); PtSwitch(label, on, set, enabled = enabled) }

/** Sales made on this phone (synced or waiting), newest first, with reprint. */
@Composable
fun LocalSalesScreen(g: AppGraph, onBack: () -> Unit, toast: (String) -> Unit) {
    val rows by g.db.outbox().observeSales(200).collectAsState(emptyList())
    val branch by androidx.compose.runtime.produceState<co.ke.pharmatrack.data.sync.BranchInfo?>(null) { value = g.store.branch() }
    var open by remember { mutableStateOf<ReceiptDoc?>(null) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val c = Pt.colors
    Scaffold(topBar = { PtTopBar("Sales on this phone", onBack) }, containerColor = c.bg) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(Space.lg).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            if (rows.isEmpty()) EmptyState("No sales on this phone yet")
            rows.forEach { o ->
                val doc = runCatching { receiptFromPayload(g.store.json.parseToJsonElement(o.payload).jsonObject, branch) }.getOrNull()
                PtCard(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(doc?.receiptNumber ?: o.clientId.take(8), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        doc?.let { MoneyText(it.totalCents, style = MaterialTheme.typography.titleSmall) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.CenterVertically) {
                        Text("${doc?.dateText ?: ""} · ${doc?.paymentLabel ?: ""}", color = c.textSecondary, modifier = Modifier.weight(1f))
                        when (o.status) { "synced" -> StatusBadge("Synced", Tone.Success); "pending" -> StatusBadge("Waiting", Tone.Warning); else -> StatusBadge("Refused", Tone.Danger) }
                    }
                    if (doc != null) PtButton("Receipt", { open = doc }, kind = ButtonKind.Ghost)
                }
            }
        }
    }
    open?.let { d -> AlertDialog(onDismissRequest = { open = null }, title = { Text("Receipt ${d.receiptNumber}") }, text = {
        Surface(shape = RoundedCornerShape(8.dp), color = c.mutedStrong) { Text(Receipts.preview(d, g.printer.paper).joinToString("\n"), fontFamily = FontFamily.Monospace, fontSize = 10.sp, modifier = Modifier.padding(Space.sm).verticalScroll(rememberScrollState())) }
    }, confirmButton = { TextButton({ scope.launch { try { g.printer.printReceipt(d, false); toast("Printing…") } catch (e: PrinterError) { toast(e.message ?: "Couldn't print") } } }) { Text("Reprint") } },
        dismissButton = { Row { TextButton({ runCatching { co.ke.pharmatrack.share.Share.receiptPdf(context, d, g.printer.paper) } }) { Text("Share PDF") }; TextButton({ open = null }) { Text("Close") } } }) }
}

/** Rebuild a receipt from a stored sale payload (outboxSaleToReceipt). */
fun receiptFromPayload(p: JsonObject, branch: co.ke.pharmatrack.data.sync.BranchInfo?): ReceiptDoc {
    fun s(o: JsonObject, k: String) = o[k]?.jsonPrimitive?.contentOrNull
    fun cents(o: JsonObject, k: String) = s(o, k)?.let { Money.toCents(it) }
    val lines = p["items"]!!.jsonArray.map { e -> val o = e.jsonObject
        val q = o["quantity"]!!.jsonPrimitive.content.toInt()
        val unit = (o["sell_unit"] as? JsonObject)?.get("unit_count")?.jsonPrimitive?.content?.toIntOrNull()
        val base = s(o, "base_unit") ?: "unit"
        val qty = if (unit != null && unit > 1) "${Math.round(q.toDouble() / unit)} × pack of $unit" else "$q $base${if (q == 1 || base.endsWith("s")) "" else "s"}"
        val net = cents(o, "line_total") ?: 0
        val gross = Math.round(q * (s(o, "unit_price")?.toDouble() ?: 0.0) * 100)
        ReceiptLine(s(o, "product_name")!! + (s(o, "product_strength")?.let { " $it" } ?: ""), qty, net, (gross - net).takeIf { (s(o, "discount_percent")?.toDouble() ?: 0.0) > 0 && it > 0 })
    }
    val total = cents(p, "total_amount") ?: 0
    val disc = lines.sumOf { it.discountCents ?: 0 } + (cents(p, "discount_amount") ?: 0)
    val method = s(p, "payment_method")
    val label = when (method) { "cash" -> "Cash"; "mpesa" -> "M-Pesa"; "card" -> "Card"; "credit" -> "On credit"
        "split" -> "Cash ${Money.formatKES(cents(p, "cash_amount") ?: 0)} + M-Pesa"; else -> method ?: "" }
    val soldAt = java.time.Instant.parse(s(p, "sold_at")!!).toEpochMilli()
    return ReceiptDoc(shopName = branch?.name ?: "PharmaTrack", address = branch?.address, phone = branch?.phone, receiptNumber = s(p, "receipt_number") ?: "",
        dateText = Nairobi.dateTime(soldAt), lines = lines, subtotalCents = total + disc, discountCents = disc, totalCents = total, paymentLabel = label,
        paidCents = if (method == "cash") maxOf(cents(p, "amount_tendered") ?: total, total) else if (method == "credit") null else total,
        changeCents = if (method == "cash") cents(p, "change_given") else 0, owedCents = if (method == "credit") total else null,
        customerPhone = s(p, "customer_phone"), customer = s(p, "customer_name"), mpesaReference = s(p, "mpesa_reference"))
}

