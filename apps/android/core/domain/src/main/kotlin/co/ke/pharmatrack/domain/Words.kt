package co.ke.pharmatrack.domain

import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Wording rules shared by every screen: counts, product names, dates. */
object Words {
    /** "1 product", "1,321 products", "2 boxes", "3 batches". */
    fun count(n: Long, word: String, plural: String? = null): String = "${group(n)} ${if (n == 1L || n == -1L) word else plural ?: pluralOf(word)}"
    fun count(n: Int, word: String, plural: String? = null): String = count(n.toLong(), word, plural)

    /** Just the word for [n]: "sale" / "sales". */
    fun noun(n: Long, word: String, plural: String? = null) = if (n == 1L || n == -1L) word else plural ?: pluralOf(word)
    fun noun(n: Int, word: String, plural: String? = null) = noun(n.toLong(), word, plural)

    /** A stock quantity: "1 tablet", "18 pieces", but "30 ml" and "25 g" (measures don't take an s). */
    fun qty(n: Int, unit: String): String = if (unit.lowercase(Locale.ROOT) in MEASURES) "${group(n.toLong())} $unit" else count(n, unit)
    private val MEASURES = setOf("ml", "g", "mg", "kg", "l", "mcg", "iu", "cc")

    fun pluralOf(word: String): String {
        if (word.isEmpty()) return word
        val w = word.lowercase(Locale.ROOT)
        return when {
            w.endsWith("s") || w.endsWith("x") || w.endsWith("z") || w.endsWith("ch") || w.endsWith("sh") -> word + "es"
            w.endsWith("y") && w.length > 1 && w[w.length - 2] !in "aeiou" -> word.dropLast(1) + "ies"
            else -> word + "s"
        }
    }

    private fun group(n: Long): String {
        val s = kotlin.math.abs(n).toString().reversed().chunked(3).joinToString(",").reversed()
        return if (n < 0) "-$s" else s
    }

    /**
     * A product's name with its strength, unless the name already says it:
     * "Paracetamol" + "500mg" → "Paracetamol 500mg", but
     * "ACECLOFENAC (LYSODOL 100MG) 30'S" + "100mg" stays as it is.
     */
    fun withStrength(name: String, strength: String?): String {
        val st = strength?.trim().orEmpty()
        if (st.isEmpty()) return name
        fun norm(s: String) = s.lowercase(Locale.ROOT).filterNot { it.isWhitespace() }
        return if (norm(name).contains(norm(st))) name else "$name $st"
    }

    private val DAY = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.ENGLISH)
    private val DAY_SHORT = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH)
    private val MONTH = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)

    /** "Tue, 8 Dec 2026" (no year when it is this year, if [today] is given). */
    fun day(date: LocalDate, today: LocalDate? = null): String = if (today != null && today.year == date.year) DAY_SHORT.format(date) else DAY.format(date)

    /** A Nairobi day from epoch ms. */
    fun day(ms: Long, today: LocalDate? = null): String = day(Instant.ofEpochMilli(ms).atOffset(Nairobi.OFFSET).toLocalDate(), today)

    /** "2026-12-08" (or a longer ISO timestamp) → "Tue, 8 Dec 2026"; anything unreadable is returned as is. */
    fun day(iso: String?, today: LocalDate? = null): String {
        if (iso.isNullOrBlank()) return ""
        return runCatching { day(LocalDate.parse(iso.take(10)), today) }.getOrDefault(iso)
    }

    /** "2027-03" or "2027-03-31" → "Mar 2027" (expiry dates). */
    fun month(iso: String?): String {
        if (iso.isNullOrBlank()) return ""
        return runCatching { MONTH.format(LocalDate.parse(if (iso.length == 7) "$iso-01" else iso.take(10))) }.getOrDefault(iso)
    }

    /** Today in Nairobi. */
    fun today(nowMs: Long = System.currentTimeMillis()): LocalDate = Instant.ofEpochMilli(nowMs).atOffset(Nairobi.OFFSET).toLocalDate()
}
