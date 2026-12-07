package co.ke.pharmatrack.domain

/** packages/core/src/csv.ts toCSV: report tables for the share sheet. Cells are text or numbers (printed as JavaScript would). */
object Csv {
    private fun text(v: Any?): String = when (v) {
        null -> ""
        is Double -> if (v % 1.0 == 0.0 && kotlin.math.abs(v) < 1e15) v.toLong().toString() else v.toString()
        is Float -> text(v.toDouble())
        else -> v.toString()
    }

    private fun escape(v: Any?): String = text(v).let { s -> if (s.any { it == '"' || it == ',' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s }

    fun of(headers: List<String>, rows: List<List<Any?>>): String =
        (listOf(headers.joinToString(",", transform = ::escape)) + rows.map { r -> r.joinToString(",", transform = ::escape) }).joinToString("\n")

    /** KES from cents as a CSV number cell (12.5, 360). */
    fun kes(cents: Long): Double = cents / 100.0

    /** pharmatrack-transactions-2026-12-01-to-2026-12-07.csv, as 1.x names them. */
    fun fileName(kind: String, from: String? = null, to: String? = null) =
        if (from != null && to != null) "pharmatrack-$kind-$from-to-$to.csv" else "pharmatrack-$kind.csv"
}
