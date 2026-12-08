package co.ke.pharmatrack.domain

import java.math.BigInteger

/**
 * ADR-008 money rules, ported from packages/core/src/money.ts. Integer cents
 * (KES) everywhere; no floating-point arithmetic on amounts.
 * Must match packages/core/fixtures/money.json exactly.
 */
object Money {
    private val DECIMAL = Regex("^-?\\d+(\\.\\d+)?$")
    private val HUNDRED = BigInteger.valueOf(100)

    /** "3.50" → 350. Rounds half-up on a third decimal; rejects anything else. */
    fun toCents(amount: String): Long {
        val s = amount.trim()
        require(DECIMAL.matches(s)) { "Invalid money value: $amount" }
        val neg = s.startsWith("-")
        val parts = s.removePrefix("-").split(".")
        val whole = parts[0]
        val frac = parts.getOrElse(1) { "" }
        var cents = BigInteger(whole) * HUNDRED + BigInteger((frac + "00").substring(0, 2))
        if (frac.length >= 3 && frac[2].digitToInt() >= 5) cents += BigInteger.ONE
        val n = cents.toLong()
        return if (neg) -n else n
    }

    /** 350 → "3.50". */
    fun fromCents(cents: Long): String {
        val abs = kotlin.math.abs(cents)
        val s = "${abs / 100}.${(abs % 100).toString().padStart(2, '0')}"
        return if (cents < 0) "-$s" else s
    }

    /** 12345600 → "KES 123,456.00". */
    fun formatKES(cents: Long): String {
        val (whole, frac) = fromCents(kotlin.math.abs(cents)).split(".")
        val grouped = whole.reversed().chunked(3).joinToString(",").reversed()
        return "${if (cents < 0) "-" else ""}KES $grouped.$frac"
    }

    /** Like [formatKES] but without ".00" for whole shillings ("KES 150"): the till, where reading speed matters. Receipts keep [formatKES]. */
    fun formatKESShort(cents: Long): String = formatKES(cents).let { if (cents % 100 == 0L) it.removeSuffix(".00") else it }

    /** Apply a 0–100 % discount, rounding the discount half-up (JS Math.round). */
    fun applyDiscount(cents: Long, percent: Double): Long {
        require(percent in 0.0..100.0) { "Bad discount %: $percent" }
        return cents - Math.round(cents * percent / 100)
    }

    fun sum(values: Iterable<Long>): Long = values.sum()
}
