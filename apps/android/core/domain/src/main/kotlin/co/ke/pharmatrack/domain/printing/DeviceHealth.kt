package co.ke.pharmatrack.domain.printing

import kotlin.math.roundToLong

/** Printer and scanner health for the POS badges (packages/core/src/printing/status.ts). */
enum class DeviceTone { Ok, Warn, Down, None }

data class DeviceHealth(val tone: DeviceTone, val label: String, val detail: String? = null)

data class PrinterReplies(val reachable: Boolean, val printer: Int? = null, val offline: Int? = null, val paper: Int? = null, val error: String? = null)

object Health {
    fun isStatusByte(b: Int?): Boolean = b != null && (b and 0x93) == 0x12

    fun printer(r: PrinterReplies?, configured: Boolean): DeviceHealth {
        if (!configured) return DeviceHealth(DeviceTone.None, "No printer", "Set up a receipt printer in Settings → Printer & scanner.")
        if (r == null) return DeviceHealth(DeviceTone.Warn, "Printer…", "Checking the printer.")
        if (!r.reachable) return DeviceHealth(DeviceTone.Down, "Printer offline", r.error ?: "Can't reach the printer — check it's on, paired or plugged in, and in range.")
        val p = r.printer?.takeIf(::isStatusByte)
        val o = r.offline?.takeIf(::isStatusByte)
        val s = r.paper?.takeIf(::isStatusByte)
        val answered = p != null || o != null || s != null
        return when {
            (o != null && o and 0x20 != 0) || (s != null && s and 0x60 != 0) -> DeviceHealth(DeviceTone.Down, "Out of paper", "Load a new paper roll.")
            o != null && o and 0x04 != 0 -> DeviceHealth(DeviceTone.Down, "Cover open", "Close the printer cover.")
            p != null && p and 0x08 != 0 -> DeviceHealth(DeviceTone.Down, "Printer offline", "The printer reports it is offline (error or paper).")
            s != null && s and 0x0C != 0 -> DeviceHealth(DeviceTone.Warn, "Paper low", "The paper roll is nearly finished.")
            !answered -> DeviceHealth(DeviceTone.Ok, "Printer connected", "Connected. This printer doesn't report paper status, so keep an eye on the roll.")
            else -> DeviceHealth(DeviceTone.Ok, "Printer ready")
        }
    }

    private fun jsRound(x: Double) = Math.floor(x + 0.5).roundToLong()

    private fun ago(ms: Long): String {
        val m = jsRound(ms / 60_000.0)
        if (m < 1) return "just now"
        if (m < 60) return "$m min ago"
        val h = jsRound(m / 60.0)
        return if (h < 24) "$h h ago" else "${jsRound(h / 24.0)} d ago"
    }

    fun scanner(connected: Boolean?, name: String?, lastScanAt: Long?, now: Long): DeviceHealth {
        val n = if (!name.isNullOrEmpty()) " ($name)" else ""
        val last = if (lastScanAt != null && lastScanAt != 0L) "Last scan ${ago(now - lastScanAt)}." else "No scans yet."
        if (connected == true) return DeviceHealth(DeviceTone.Ok, "Scanner connected", "Connected$n. $last")
        if (connected == false) return DeviceHealth(DeviceTone.Down, "Scanner disconnected", "No scanner connected — check it's switched on and paired, or use the camera.")
        if (lastScanAt != null && lastScanAt != 0L && now - lastScanAt < 30 * 60_000) return DeviceHealth(DeviceTone.Ok, "Scanner working", last)
        return DeviceHealth(DeviceTone.Warn, if (lastScanAt != null && lastScanAt != 0L) "Scanner idle" else "Scanner: no scans yet", "$last Scan any barcode to check it works.")
    }
}
