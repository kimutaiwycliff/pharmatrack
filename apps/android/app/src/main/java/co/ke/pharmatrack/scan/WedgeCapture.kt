package co.ke.pharmatrack.scan

import android.view.InputDevice
import android.view.KeyEvent
import co.ke.pharmatrack.domain.WedgeTiming

/**
 * Buffers keys from a hardware (wedge) scanner: fast bursts ending in Enter
 * or a 100 ms pause, at least 3 characters, 300 ms apart (packages/core
 * wedgeTiming). Only keys from external keyboard devices are taken, and only
 * when no text field has focus, so typing is never intercepted.
 */
class WedgeCapture(private val onScan: (String) -> Unit) {
    private val buf = StringBuilder()
    private var lastKeyAt = 0L
    private var lastScanAt = 0L
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val flushLater = Runnable { flush() }

    /** True when the event was consumed as part of a scan. */
    fun handle(e: KeyEvent, typingInField: Boolean): Boolean {
        val dev = e.device ?: return false
        val external = !dev.isVirtual && (dev.sources and InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD && (android.os.Build.VERSION.SDK_INT < 29 || dev.isExternal)
        if (!external || typingInField) return false
        if (e.action != KeyEvent.ACTION_DOWN) return e.keyCode != KeyEvent.KEYCODE_BACK && buf.isNotEmpty()
        val now = e.eventTime
        if (e.keyCode == KeyEvent.KEYCODE_ENTER || e.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) { flush(); return true }
        if (buf.isNotEmpty() && WedgeTiming.isStaleGap(now - lastKeyAt)) buf.clear()
        val uni = e.getUnicodeChar(e.metaState)
        val ch = WedgeTiming.keyChar(if (uni > 0) uni.toChar() else null, e.isCtrlPressed, e.isAltPressed, e.isMetaPressed, e.keyCode == KeyEvent.KEYCODE_RIGHT_BRACKET)
            ?: return false
        buf.append(ch)
        lastKeyAt = now
        handler.removeCallbacks(flushLater)
        handler.postDelayed(flushLater, WedgeTiming.COMPLETION_TIMEOUT_MS)
        return true
    }

    private fun flush() {
        handler.removeCallbacks(flushLater)
        val code = buf.toString().trim()
        buf.clear()
        val now = android.os.SystemClock.uptimeMillis()
        if (WedgeTiming.canAcceptScan(code.length, now, lastScanAt)) { lastScanAt = now; onScan(code) }
    }
}
