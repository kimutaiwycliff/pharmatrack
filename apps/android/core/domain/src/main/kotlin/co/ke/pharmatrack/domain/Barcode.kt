package co.ke.pharmatrack.domain

import java.time.LocalDate

/**
 * Barcode parsing (port of packages/core/src/barcode/parser.ts, including the
 * gs1js 0.0.2 element-string splitter it relies on). Checked against
 * packages/core/fixtures/barcode.json.
 */
object Barcode {
    enum class Type { EAN13, EAN8, CODE128, CODE39, GS1_128, DATAMATRIX, QR, UNKNOWN }

    data class Scan(
        val raw: String,
        val type: Type,
        val gtin: String? = null,
        val batchNumber: String? = null,
        /** Local calendar date, as the TS code builds it with `new Date(y, m, d)`. */
        val expiryDate: LocalDate? = null,
        val serialNumber: String? = null,
    )

    private const val FNC1 = '\u001D'
    private val GS1_PREFIXES = listOf("]d2", "]C1", "]e0")
    private val BARE_GS1 = Regex("^01\\d{14}(?:10|11|15|17|21).")
    private val CODE39 = Regex("^[A-Z0-9 $%+\\-./]+$")
    private val TRAILING_EXPIRY = Regex("^(.+?)17(\\d{2}(?:0[1-9]|1[0-2])(?:[0-2]\\d|3[01]))$")

    fun isGS1(raw: String): Boolean =
        raw.contains(FNC1) || GS1_PREFIXES.any { raw.startsWith(it) } || BARE_GS1.containsMatchIn(raw)

    /** GTIN-14 with a leading zero → GTIN-13. */
    fun normalizeGTIN(gtin: String): String = if (gtin.length == 14 && gtin.startsWith("0")) gtin.substring(1) else gtin

    fun detectType(raw: String): Type {
        if (isGS1(raw)) return Type.GS1_128
        val digits = raw.filter { it in '0'..'9' }
        if (digits.length == 13 && digits == raw) return Type.EAN13
        if (digits.length == 8 && digits == raw) return Type.EAN8
        if (CODE39.matches(raw)) return Type.CODE39
        if (raw.isNotEmpty()) return Type.CODE128
        return Type.UNKNOWN
    }

    fun parse(raw: String): Scan = when (val type = detectType(raw)) {
        Type.GS1_128 -> parseGS1(raw).copy(raw = raw, type = type)
        Type.EAN13, Type.EAN8 -> Scan(raw, type, gtin = raw)
        else -> Scan(raw, type)
    }

    fun parseGS1(raw: String): Scan {
        var code = raw
        GS1_PREFIXES.firstOrNull { code.startsWith(it) }?.let { code = code.substring(it.length) }
        if (code.startsWith(FNC1)) code = code.substring(1) // gs1js cleanStart
        val ids = extractIds(code)
        val lookup = ids.associate { it }  // later duplicates win, as in gs1js
        val gtin = lookup["01"]?.let(::normalizeGTIN)
        var expiry = lookup["17"]?.let(::expiry)
        var batch = lookup["10"]
        if (!code.contains(FNC1) && batch != null && lookup["17"] == null) {
            TRAILING_EXPIRY.find(batch)?.let { m ->
                batch = m.groupValues[1]
                expiry = expiry(m.groupValues[2])
            }
        }
        return Scan(raw, Type.GS1_128, gtin = gtin, batchNumber = batch, expiryDate = expiry, serialNumber = lookup["21"])
    }

    /** YYMMDD; day 00 = last day of the month. Overflowing months/days roll over like JS Date. */
    private fun expiry(v: String): LocalDate? {
        if (v.length < 6 || !v.take(6).all(Char::isDigit)) return null
        val year = v.substring(0, 2).toInt() + 2000
        val month = v.substring(2, 4).toInt()
        val day = v.substring(4, 6).toInt()
        val base = LocalDate.of(year, 1, 1)
        return if (day == 0) base.plusMonths(month.toLong()).minusDays(1) else base.plusMonths((month - 1).toLong()).plusDays((day - 1).toLong())
    }

    private val FIXED = mapOf(
        "00" to 20, "01" to 16, "02" to 16, "03" to 16, "04" to 18,
        "11" to 8, "12" to 8, "13" to 8, "14" to 8, "15" to 8, "16" to 8, "17" to 8, "18" to 8, "19" to 8,
        "20" to 4, "31" to 10, "32" to 10, "33" to 10, "34" to 10, "35" to 10, "36" to 10, "41" to 16,
    )

    /** gs1js `extractIds`, quirks included (variable AIs are always 2 digits). */
    private fun extractIds(code: String): List<Pair<String, String>> {
        if (code.length <= 1) return emptyList()
        val ids = mutableListOf<Pair<String, String>>()
        var gap = 1
        var start = 0
        fun sub(from: Int, len: Int): String = if (from >= code.length) "" else code.substring(from, minOf(code.length, from + len))
        while (start < code.length) {
            if (gap > 300) break
            val guess = sub(start, gap)
            if (guess.lastOrNull() != FNC1) {
                val fixed = FIXED[guess]
                if (fixed == null) {
                    if (start + gap >= code.length) {
                        ids += guess.take(2) to guess.drop(2)
                        break
                    }
                    gap++
                } else {
                    ids += guess to sub(start + 2, fixed - 2)
                    start += fixed
                    gap = 1
                }
            } else {
                ids += guess.take(2) to guess.drop(2).dropLast(1)
                start += gap
                gap = 1
            }
        }
        return ids
    }
}
