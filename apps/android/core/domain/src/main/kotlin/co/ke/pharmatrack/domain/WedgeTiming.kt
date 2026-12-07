package co.ke.pharmatrack.domain

/**
 * Keyboard-wedge barcode scanners (USB / Bluetooth HID) type fast and end with
 * Enter. Same thresholds and decisions as packages/core/src/barcode/wedgeTiming.ts,
 * so a scanner behaves the same on web, desktop and this app.
 */
object WedgeTiming {
    /** 2+ characters within this gap → a scanner, not a person. */
    const val SCANNER_THRESHOLD_MS = 50L
    /** Silence after a burst before the buffer is processed. */
    const val COMPLETION_TIMEOUT_MS = 100L
    const val MIN_BARCODE_LENGTH = 3
    /** Minimum gap between two accepted scans (no double reads). */
    const val DEBOUNCE_MS = 300L
    /** A burst this long into a text box is a scanner. */
    const val INPUT_SCAN_MIN_LENGTH = 6
    /** GS1 group separator (FNC1 inside a code). */
    const val GS = '\u001D'

    fun isStaleGap(gapMs: Long) = gapMs > SCANNER_THRESHOLD_MS * 2

    /**
     * What one key adds to a scan buffer, or null to ignore it. In keyboard
     * mode a scanner sends Ctrl+] for the GS1 separator.
     */
    fun keyChar(char: Char?, ctrl: Boolean, alt: Boolean, meta: Boolean, isRightBracketKey: Boolean): Char? {
        if (char == GS) return GS
        if (ctrl && !alt && !meta && (char == ']' || isRightBracketKey)) return GS
        if (ctrl || alt || meta) return null
        return char
    }

    private val TYPED_CODE = listOf(Regex("^\\d{8,14}$"), Regex("^\\(01\\)\\d{14}"), Regex("^01\\d{14}"), Regex("^PT[0-9A-Z]{8,}$"))

    /** Enter in the till's search box: the code to look up, or null for a normal search. */
    fun scanFromSearchBox(burst: String, value: String): String? {
        val typed = value.trim()
        val plain = burst.replace(GS.toString(), "")
        if (plain.length >= INPUT_SCAN_MIN_LENGTH && plain.none(Char::isWhitespace) && plain.any(Char::isDigit) && typed.endsWith(plain)) return burst
        if (TYPED_CODE.any { it.containsMatchIn(typed) }) return typed
        return null
    }

    fun canAcceptScan(bufferLength: Int, now: Long, lastScanTime: Long) = bufferLength >= MIN_BARCODE_LENGTH && now - lastScanTime >= DEBOUNCE_MS
}
