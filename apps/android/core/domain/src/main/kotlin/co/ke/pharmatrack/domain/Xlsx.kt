package co.ke.pharmatrack.domain

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory

/**
 * Reads one sheet of an Excel .xlsx into rows of cells: text (String),
 * numbers (Double — dates stay Excel serial numbers, which ImportRows.cleanDate
 * reads), booleans as "true"/"false", blanks as null. Like the web importer
 * it prefers the template's "Products" sheet, else the first one.
 */
object Xlsx {
    class Unreadable(message: String) : Exception(message)

    private const val MAX_BYTES = 40L * 1024 * 1024

    fun read(input: InputStream, preferSheet: String = "Products"): List<List<Any?>> {
        val parts = HashMap<String, ByteArray>()
        var total = 0L
        try {
            ZipInputStream(input).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (e.isDirectory || !e.name.endsWith(".xml") && !e.name.endsWith(".rels")) continue
                    val b = zip.readBytes(); total += b.size
                    if (total > MAX_BYTES) throw Unreadable("That spreadsheet is too large")
                    parts[e.name.removePrefix("/")] = b
                }
            }
        } catch (e: Unreadable) { throw e } catch (e: Exception) { throw Unreadable("That file isn't a readable .xlsx spreadsheet") }
        val workbook = parts["xl/workbook.xml"] ?: throw Unreadable("That file isn't a readable .xlsx spreadsheet")

        // Sheet names in order → their part paths.
        val sheets = mutableListOf<Pair<String, String>>()
        parse(workbook) { name, a -> if (name == "sheet") sheets += (a.getValue("name") ?: "") to (a.getValue("r:id") ?: a.getValue("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id") ?: "") }
        val targets = HashMap<String, String>()
        parts["xl/_rels/workbook.xml.rels"]?.let { rels -> parse(rels) { name, a -> if (name == "Relationship") targets[a.getValue("Id") ?: ""] = a.getValue("Target") ?: "" } }
        fun path(t: String) = if (t.startsWith("/")) t.removePrefix("/") else "xl/" + t.removePrefix("./")
        val chosen = sheets.firstOrNull { it.first.equals(preferSheet, ignoreCase = true) } ?: sheets.firstOrNull()
        val sheetPath = chosen?.let { targets[it.second] }?.let(::path)?.takeIf { it in parts }
            ?: parts.keys.filter { it.startsWith("xl/worksheets/") && it.endsWith(".xml") }.minOrNull()
            ?: throw Unreadable("That spreadsheet has no sheets")

        val shared = mutableListOf<String>()
        parts["xl/sharedStrings.xml"]?.let { bytes ->
            val sb = StringBuilder(); var inSi = false; var inT = false; var inRPh = false
            parseText(bytes, start = { n -> when (n) { "si" -> { inSi = true; sb.clear() }; "t" -> inT = inSi && !inRPh; "rPh" -> inRPh = true } },
                end = { n -> when (n) { "si" -> { shared += sb.toString(); inSi = false }; "t" -> inT = false; "rPh" -> inRPh = false } },
                chars = { s -> if (inT) sb.append(s) })
        }

        val rows = sortedMapOf<Int, MutableMap<Int, Any?>>()
        var rowIndex = -1; var col = 0; var type = ""; val value = StringBuilder(); var inV = false; var inIsT = false; var nextRow = 0
        parseText(parts.getValue(sheetPath), start = { n, a ->
            when (n) {
                "row" -> { rowIndex = a.getValue("r")?.toIntOrNull()?.minus(1) ?: nextRow; nextRow = rowIndex + 1; col = 0 }
                "c" -> { col = a.getValue("r")?.let(::columnOf) ?: col; type = a.getValue("t") ?: "n"; value.clear() }
                "v" -> inV = true
                "t" -> inIsT = type == "inlineStr"
            }
        }, end = { n ->
            when (n) {
                "v" -> inV = false
                "t" -> inIsT = false
                "c" -> {
                    val raw = value.toString()
                    val cell: Any? = when (type) {
                        "s" -> raw.trim().toIntOrNull()?.let { shared.getOrNull(it) }
                        "inlineStr", "str" -> raw
                        "b" -> if (raw.trim() == "1") "true" else "false"
                        "e" -> null
                        else -> raw.trim().toDoubleOrNull()
                    }
                    if (cell != null && !(cell is String && cell.isEmpty())) rows.getOrPut(rowIndex) { HashMap() }[col] = cell
                    col++
                }
            }
        }, chars = { s -> if (inV || inIsT) value.append(s) })

        if (rows.isEmpty()) return emptyList()
        val width = rows.values.maxOf { r -> (r.keys.maxOrNull() ?: -1) + 1 }
        return (0..rows.lastKey()).map { r -> val cells = rows[r]; List(width) { c -> cells?.get(c) } }
    }

    /** "C12" → 2 (zero-based column). */
    fun columnOf(ref: String): Int = ref.takeWhile { it.isLetter() }.uppercase().fold(0) { acc, ch -> acc * 26 + (ch - 'A' + 1) } - 1

    private fun factory() = SAXParserFactory.newInstance().apply {
        isNamespaceAware = false
        runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
    }

    private fun local(qName: String) = qName.substringAfter(':')

    private fun parse(bytes: ByteArray, onStart: (String, Attributes) -> Unit) =
        factory().newSAXParser().parse(ByteArrayInputStream(bytes), object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, qName: String, a: Attributes) = onStart(local(qName), a)
        })

    private fun parseText(bytes: ByteArray, start: (String, Attributes) -> Unit, end: (String) -> Unit, chars: (String) -> Unit) =
        factory().newSAXParser().parse(ByteArrayInputStream(bytes), object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, qName: String, a: Attributes) = start(local(qName), a)
            override fun endElement(uri: String?, localName: String?, qName: String) = end(local(qName))
            override fun characters(ch: CharArray, s: Int, len: Int) = chars(String(ch, s, len))
        })

    private fun parseText(bytes: ByteArray, start: (String) -> Unit, end: (String) -> Unit, chars: (String) -> Unit) =
        parseText(bytes, { n, _ -> start(n) }, end, chars)
}
