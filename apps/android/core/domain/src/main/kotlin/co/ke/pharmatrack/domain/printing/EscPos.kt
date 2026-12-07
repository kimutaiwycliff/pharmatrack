package co.ke.pharmatrack.domain.printing

import java.io.ByteArrayOutputStream
import java.text.Normalizer

/**
 * ESC/POS bytes for generic 58/80 mm thermal printers (port of
 * packages/core/src/printing/escpos.ts, byte for byte; fixtures in
 * packages/core/fixtures/printing.json).
 */
enum class Align(val code: Int) { Left(0), Center(1), Right(2) }

private val FOLD = mapOf(
    "×" to "x", "–" to "-", "—" to "-", "‘" to "'", "’" to "'", "“" to "\"", "”" to "\"", "•" to "*", "…" to "...", "·" to ".",
    "€" to "EUR", "£" to "GBP", "©" to "(c)", "®" to "(R)", "™" to "TM", "°" to "o", "µ" to "u", "½" to "1/2", "¼" to "1/4", " " to " ",
)
private val COMBINING = Regex("[̀-ͯ]")
private val PRINTABLE = Regex("^[\\x20-\\x7E]+$")

/** Text a basic thermal printer can print: folded to printable ASCII, code point by code point. */
fun toPrinterText(s: String): String {
    val out = StringBuilder()
    var i = 0
    while (i < s.length) {
        val cp = s.codePointAt(i)
        val ch = String(Character.toChars(cp))
        i += Character.charCount(cp)
        val folded = FOLD[ch]
        when {
            folded != null -> out.append(folded)
            (cp in 0x20..0x7E) || cp == '\n'.code -> out.append(ch)
            else -> {
                val base = Normalizer.normalize(ch, Normalizer.Form.NFKD).replace(COMBINING, "")
                out.append(if (PRINTABLE.matches(base)) base else "?")
            }
        }
    }
    return out.toString()
}

/** JS Math.round: halves go up. */
internal fun jsRound(x: Double): Long = Math.floor(x + 0.5).toLong()

class EscPos {
    private val out = ByteArrayOutputStream()

    private fun push(vararg b: Int): EscPos = apply { b.forEach { out.write(it and 0xFF) } }

    /** ESC @ reset; ESC t 0 code page PC437. */
    fun init() = push(ESC, 0x40, ESC, 0x74, 0x00)
    fun align(a: Align) = push(ESC, 0x61, a.code)
    fun bold(on: Boolean) = push(ESC, 0x45, if (on) 1 else 0)

    /** GS ! — width/height multiplier 1–8 each. */
    fun size(width: Double = 1.0, height: Double = 1.0): EscPos {
        val w = jsRound(width).coerceIn(1, 8).toInt() - 1
        val h = jsRound(height).coerceIn(1, 8).toInt() - 1
        return push(GS, 0x21, (w shl 4) or h)
    }

    fun text(s: String): EscPos = apply { toPrinterText(s).forEach { out.write(it.code) } }
    fun line(s: String = "") = text(s).push(LF)
    fun feed(lines: Int = 1) = push(ESC, 0x64, lines.coerceIn(0, 255))
    /** GS V 66 3 — feed to the cutter, partial cut. */
    fun cut() = push(GS, 0x56, 0x42, 0x03)
    /** ESC p 0 t1 t2 — pulse the cash drawer on pin 2. */
    fun openDrawer() = push(ESC, 0x70, 0x00, 0x19, 0xFA)

    /** GS v 0 — 1-bit raster, MSB first, in bands of 48 rows (cheap printers garble tall images). */
    fun raster(width: Int, height: Int, data: ByteArray): EscPos {
        val rowBytes = (width + 7) / 8
        var y0 = 0
        while (y0 < height) {
            val h = minOf(BAND, height - y0)
            push(GS, 0x76, 0x30, 0x00, rowBytes and 0xFF, (rowBytes shr 8) and 0xFF, h and 0xFF, (h shr 8) and 0xFF)
            for (i in y0 * rowBytes until (y0 + h) * rowBytes) out.write(if (i < data.size) data[i].toInt() and 0xFF else 0)
            y0 += BAND
        }
        return this
    }

    fun raw(b: ByteArray) = apply { out.write(b) }
    fun bytes(): ByteArray = out.toByteArray()

    companion object {
        private const val ESC = 0x1B
        private const val GS = 0x1D
        private const val LF = 0x0A
        private const val BAND = 48

        /** DLE EOT n — real-time status: 1 printer, 2 offline cause, 3 error cause, 4 paper. */
        fun statusRequest(n: Int): ByteArray = byteArrayOf(0x10, 0x04, n.toByte())
    }
}
