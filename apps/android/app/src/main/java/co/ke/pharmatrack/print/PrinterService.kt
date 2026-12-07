package co.ke.pharmatrack.print

import co.ke.pharmatrack.data.db.KvRow
import co.ke.pharmatrack.data.db.PtDatabase
import co.ke.pharmatrack.domain.Nairobi
import co.ke.pharmatrack.domain.printing.DeviceHealth
import co.ke.pharmatrack.domain.printing.Health
import co.ke.pharmatrack.domain.printing.Paper
import co.ke.pharmatrack.domain.printing.ReceiptDoc
import co.ke.pharmatrack.domain.printing.Receipts
import co.ke.pharmatrack.hardware.Hardware
import co.ke.pharmatrack.hardware.PrinterError
import co.ke.pharmatrack.hardware.PrinterTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Per-phone printer settings (Settings → Printer & scanner). */
@Serializable
data class PrinterSettings(
    val target: PrinterTarget? = null,
    /** "58mm" | "80mm"; null = the default (80 mm). */
    val paper: String? = null,
    val autoPrint: Boolean = false,
    val openDrawer: Boolean = false,
    val copies: Int = 1,
)

data class HardwareState(val settings: PrinterSettings = PrinterSettings(), val printer: DeviceHealth? = null, val lastScanAt: Long? = null)

/** Prints receipts with the shared ESC/POS layout and tracks printer health for the POS badges. */
class PrinterService(private val db: PtDatabase, private val hw: Hardware, private val scope: CoroutineScope) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _state = MutableStateFlow(HardwareState())
    val state = _state.asStateFlow()

    init {
        scope.launch {
            val s = db.kv().get(KEY)?.let { runCatching { json.decodeFromString(PrinterSettings.serializer(), it) }.getOrNull() } ?: PrinterSettings()
            val last = db.kv().get(LAST_SCAN)?.toLongOrNull()
            _state.update { it.copy(settings = s, printer = Health.printer(null, s.target != null).takeIf { s.target == null }, lastScanAt = last) }
        }
    }

    val paper: Paper get() = Paper.of(_state.value.settings.paper)

    suspend fun save(s: PrinterSettings) {
        db.kv().put(KvRow(KEY, json.encodeToString(PrinterSettings.serializer(), s)))
        _state.update { it.copy(settings = s, printer = if (s.target == null) Health.printer(null, false) else it.printer) }
    }

    suspend fun refreshStatus(): DeviceHealth {
        val t = _state.value.settings.target
        val h = if (t == null) Health.printer(null, false) else Health.printer(hw.status(t), true)
        _state.update { it.copy(printer = h) }
        return h
    }

    /** Throws [PrinterError] with a message to show. The drawer opens only for cash (incl. the cash part of split). */
    suspend fun printReceipt(doc: ReceiptDoc, cashTaken: Boolean) {
        val s = _state.value.settings
        val t = s.target ?: throw PrinterError("none", "No receipt printer is set up — More → Settings → Printer & scanner.")
        hw.send(t, Receipts.encode(doc, Receipts.EncodeOptions(paper, openDrawer = s.openDrawer && cashTaken, copies = s.copies.toDouble())))
        scope.launch { refreshStatus() }
    }

    suspend fun printTestPage(t: PrinterTarget, paper: Paper, shopName: String?) {
        hw.send(t, Receipts.testPage(paper, t.label, shopName, Nairobi.dateTime(System.currentTimeMillis())))
        refreshStatus()
    }

    /** A scan was read (heartbeat for the scanner badge); saved at most once a minute. */
    fun markScan() {
        val now = System.currentTimeMillis()
        val prev = _state.value.lastScanAt
        _state.update { it.copy(lastScanAt = now) }
        if (prev == null || now - prev > 60_000) scope.launch { db.kv().put(KvRow(LAST_SCAN, now.toString())) }
    }


    companion object {
        const val KEY = "printer_settings"
        const val LAST_SCAN = "last_hw_scan_at"
    }
}
