package co.ke.pharmatrack.domain

import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/**
 * Bulk import, the pure parts (apps/web/lib/inventory/importRows.ts, checked
 * against fixtures/importRows.json): guess which field a spreadsheet column is,
 * and clean the messy values real pharmacy sheets hold ("KES 1,200", "03/2027",
 * Excel serial dates). Cells are String, Double (numbers) or null.
 */
object ImportRows {
    data class Field(val key: String, val label: String, val required: Boolean, val hint: String?)

    val FIELDS = listOf(
        Field("name", "Name", true, null),
        Field("generic_name", "Generic name", false, "blank → from the catalogue"),
        Field("selling_price", "Selling price", false, "per unit, KES"),
        Field("pack_selling_price", "Pack selling price", false, "per pack — becomes a pack size when a unit price is also given"),
        Field("brand_name", "Brand", false, null),
        Field("manufacturer", "Manufacturer", false, null),
        Field("gtin", "Barcode / GTIN", false, null),
        Field("barcode_raw", "Old item code", false, "your previous POS code — searchable at the till"),
        Field("strength", "Strength", false, null),
        Field("dosage_form", "Dosage form", false, null),
        Field("base_unit", "Base unit", false, "tablet, ml, bottle… (default: unit)"),
        Field("category", "Category", false, "e.g. Pain & Fever — blank → suggested"),
        Field("subcategory", "Subcategory", false, "e.g. Gout"),
        Field("pack_label", "Pack name", false, "Box, Strip…"),
        Field("units_per_pack", "Units per pack", false, null),
        Field("cost_price", "Cost price", false, "per unit, KES"),
        Field("pack_cost_price", "Pack cost price", false, "per pack"),
        Field("reorder_level", "Reorder level", false, null),
        Field("supplier", "Supplier", false, "added to your suppliers if new"),
        Field("is_controlled", "Controlled?", false, "yes/no"),
        Field("requires_prescription", "Requires Rx?", false, "yes/no"),
        Field("opening_qty", "Opening stock qty", false, "needs branch + expiry"),
        Field("batch_number", "Batch number", false, null),
        Field("expiry_date", "Expiry date", false, "any common format")
    )

    private val EXACT = mapOf(
        "name" to "name",
        "product name" to "name",
        "product" to "name",
        "item" to "name",
        "item name" to "name",
        "drug" to "name",
        "drug name" to "name",
        "description" to "name",
        "item description" to "name",
        "product description" to "name",
        "medicine" to "name",
        "generic name" to "generic_name",
        "generic" to "generic_name",
        "inn" to "generic_name",
        "molecule" to "generic_name",
        "old item code" to "barcode_raw",
        "item code" to "barcode_raw",
        "code" to "barcode_raw",
        "sku" to "barcode_raw",
        "product code" to "barcode_raw",
        "smallest unit sold" to "base_unit",
        "unit sold" to "base_unit",
        "sold per" to "base_unit",
        "supplier" to "supplier",
        "default supplier" to "supplier",
        "vendor" to "supplier",
        "selling price per unit" to "selling_price",
        "selling price per pack" to "pack_selling_price",
        "cost price per pack" to "pack_cost_price",
        "cost price per unit" to "cost_price",
        "qty in stock" to "opening_qty",
        "prescription only" to "requires_prescription",
        "ppb reg no" to "",
        "review note" to "",
        "notes" to "",
        "note" to "",
        "brand" to "brand_name",
        "brand name" to "brand_name",
        "trade name" to "brand_name",
        "manufacturer" to "manufacturer",
        "maker" to "manufacturer",
        "mfr" to "manufacturer",
        "company" to "manufacturer",
        "gtin" to "gtin",
        "barcode" to "gtin",
        "bar code" to "gtin",
        "ean" to "gtin",
        "upc" to "gtin",
        "strength" to "strength",
        "dose" to "strength",
        "dosage" to "strength",
        "dosage form" to "dosage_form",
        "form" to "dosage_form",
        "formulation" to "dosage_form",
        "base unit" to "base_unit",
        "unit" to "base_unit",
        "uom" to "base_unit",
        "unit of measure" to "base_unit",
        "category" to "category",
        "department" to "category",
        "dept" to "category",
        "group" to "category",
        "subcategory" to "subcategory",
        "sub category" to "subcategory",
        "subcat" to "subcategory",
        "sub department" to "subcategory",
        "pack" to "pack_label",
        "pack name" to "pack_label",
        "pack type" to "pack_label",
        "packaging" to "pack_label",
        "units per pack" to "units_per_pack",
        "pack size" to "units_per_pack",
        "pack qty" to "units_per_pack",
        "qty per pack" to "units_per_pack",
        "cost price" to "cost_price",
        "cost" to "cost_price",
        "buying price" to "cost_price",
        "buy price" to "cost_price",
        "unit cost" to "cost_price",
        "selling price" to "selling_price",
        "price" to "selling_price",
        "sell price" to "selling_price",
        "retail price" to "selling_price",
        "retail" to "selling_price",
        "unit price" to "selling_price",
        "sp" to "selling_price",
        "rrp" to "selling_price",
        "reorder level" to "reorder_level",
        "reorder" to "reorder_level",
        "min stock" to "reorder_level",
        "minimum stock" to "reorder_level",
        "controlled" to "is_controlled",
        "is controlled" to "is_controlled",
        "narcotic" to "is_controlled",
        "prescription" to "requires_prescription",
        "requires prescription" to "requires_prescription",
        "rx" to "requires_prescription",
        "pom" to "requires_prescription",
        "opening qty" to "opening_qty",
        "opening stock" to "opening_qty",
        "quantity" to "opening_qty",
        "qty" to "opening_qty",
        "stock" to "opening_qty",
        "qty on hand" to "opening_qty",
        "quantity on hand" to "opening_qty",
        "soh" to "opening_qty",
        "balance" to "opening_qty",
        "batch number" to "batch_number",
        "batch" to "batch_number",
        "batch no" to "batch_number",
        "lot" to "batch_number",
        "lot no" to "batch_number",
        "expiry date" to "expiry_date",
        "expiry" to "expiry_date",
        "exp date" to "expiry_date",
        "exp" to "expiry_date",
        "expiration" to "expiry_date",
        "expires" to "expiry_date",
        "best before" to "expiry_date"
    )

    /** A number as JavaScript's String(n) prints it (12, 12.5, 0.1). */
    fun jsNum(d: Double): String = when {
        d.isNaN() || d.isInfinite() -> ""
        d == 0.0 -> "0"
        else -> BigDecimal(d.toString()).stripTrailingZeros().toPlainString()
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("\\(.*?\\)"), " ").replace(Regex("[^a-z0-9]+"), " ").trim()

    /** Which of our fields a spreadsheet column most likely is ("" = no idea). */
    fun guessField(header: String): String {
        val h = norm(header)
        if (h.isEmpty()) return ""
        EXACT[h]?.let { return it }
        fun has(vararg w: String) = w.any { Regex("\\b$it").containsMatchIn(h) }
        val pack = has("pack", "box", "carton", "strip")
        return when {
            has("expir", "exp") -> "expiry_date"
            has("batch", "lot") -> "batch_number"
            has("barcode", "gtin", "ean") -> "gtin"
            has("cost", "buying", "purchase") -> if (pack) "pack_cost_price" else "cost_price"
            has("price", "selling", "retail", "rrp") -> if (pack) "pack_selling_price" else "selling_price"
            has("reorder", "minimum", "min") -> "reorder_level"
            pack && has("size", "units", "per") -> "units_per_pack"
            has("qty", "quantity", "stock", "balance", "on hand") -> "opening_qty"
            has("supplier", "vendor") -> "supplier"
            has("manufactur") -> "manufacturer"
            has("brand") -> "brand_name"
            has("strength") -> "strength"
            has("form") -> "dosage_form"
            has("sub") -> "subcategory"
            has("categor", "department", "class") -> "category"
            has("controlled", "narcotic") -> "is_controlled"
            has("prescription", "rx") -> "requires_prescription"
            has("name", "item", "product", "description", "drug") -> "name"
            else -> ""
        }
    }

    /** field → header: the first header that guesses to each field wins. */
    fun autoMapping(headers: List<String>): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        for (h in headers) { val f = guessField(h); if (f.isNotEmpty() && f !in m) m[f] = h }
        if ("name" !in m && "generic_name" in m) { m["name"] = m.remove("generic_name")!! }
        return m
    }

    /** "KES 1,200.50" → "1200.5"; "" when there's no number. */
    fun cleanNumber(v: Any?): String {
        if (v is Double) return jsNum(v)
        val s = (v?.toString() ?: "").replace(Regex("kes|ksh?s?\\.?|/=|,|\\s", RegexOption.IGNORE_CASE), "")
        val m = Regex("-?\\d+(?:\\.\\d+)?").find(s) ?: return ""
        return jsNum(m.value.toDouble())
    }

    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private fun fullYear(y: Int) = if (y < 100) 2000 + y else y
    private fun lastDay(y: Int, m: Int) = if (m in 1..12) YearMonth.of(y, m).lengthOfMonth() else 0
    private fun ymd(y: Int, m: Int, d: Int): String? {
        if (m < 1 || m > 12 || d < 1 || d > lastDay(y, m) || y < 2000 || y > 2100) return null
        return "%04d-%02d-%02d".format(y, m, d)
    }

    /**
     * Expiry in whatever shape the sheet has → yyyy-MM-dd, or null. Day-first
     * (Kenyan) for 03/04/2027; month-only expiries mean the end of that month.
     */
    fun cleanDate(v: Any?): String? {
        if (v is Double) {
            if (v > 30000 && v < 80000) {
                val d = LocalDate.of(1899, 12, 30).plusDays(Math.round(v))
                return ymd(d.year, d.monthValue, d.dayOfMonth)
            }
            return null
        }
        val s = (v?.toString() ?: "").trim().lowercase()
        if (s.isEmpty()) return null
        Regex("^(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})").find(s)?.let { val g = it.groupValues; return ymd(g[1].toInt(), g[2].toInt(), g[3].toInt()) }
        Regex("^(\\d{1,2})[-/.](\\d{1,2})[-/.](\\d{2,4})$").find(s)?.let { val g = it.groupValues; return ymd(fullYear(g[3].toInt()), g[2].toInt(), g[1].toInt()) }
        Regex("^(\\d{4})[-/.](\\d{1,2})$").find(s)?.let { val g = it.groupValues; val y = g[1].toInt(); val m = g[2].toInt(); return ymd(y, m, lastDay(y, m)) }
        Regex("^(\\d{1,2})[-/.](\\d{2,4})$").find(s)?.let { val g = it.groupValues; val y = fullYear(g[2].toInt()); val m = g[1].toInt(); return ymd(y, m, lastDay(y, m)) }
        Regex("^(?:(\\d{1,2})[\\s-]+)?([a-z]{3})[a-z]*\\.?[\\s,-]*(\\d{2,4})$").find(s)?.let {
            val g = it.groupValues; val mon = MONTHS.indexOf(g[2]) + 1
            if (mon == 0) return null
            val y = fullYear(g[3].toInt())
            return ymd(y, mon, if (g[1].isNotEmpty()) g[1].toInt() else lastDay(y, mon))
        }
        if (Regex("^\\d+(\\.\\d+)?$").matches(s)) return cleanDate(s.toDouble())
        return null
    }

    private fun cellText(v: Any?) = when (v) { null -> ""; is Double -> jsNum(v); else -> v.toString().trim() }
    private fun num(s: String?): Double = s?.toDoubleOrNull() ?: if (s.isNullOrEmpty()) 0.0 else Double.NaN

    private val NUMERIC = setOf("selling_price", "cost_price", "pack_selling_price", "pack_cost_price", "units_per_pack", "reorder_level", "opening_qty")

    data class Row(val data: Map<String, String>, val problems: List<String>, val warnings: List<String>)

    /** The header row: of the first 15, the one whose cells we recognise most. */
    fun findHeaderRow(rows: List<List<Any?>>): Int {
        var best = 0; var bestScore = -1
        rows.take(15).forEachIndexed { i, r -> val score = autoMapping(r.map(::cellText)).size; if (score > bestScore) { best = i; bestScore = score } }
        return best
    }

    /** Spreadsheet rows → what POST /api/inventory/import takes, using [mapping] (field → header). */
    fun toImportRows(headers: List<String>, rows: List<List<Any?>>, mapping: Map<String, String>, hasBranch: Boolean): List<Row> {
        val idx = LinkedHashMap<String, Int>()
        for ((field, header) in mapping) { val i = if (header.isNotEmpty()) headers.indexOf(header) else -1; if (i >= 0) idx[field] = i }
        return rows.filter { cols -> cols.any { cellText(it) != "" } }.map { cols ->
            val data = LinkedHashMap<String, String>()
            val problems = mutableListOf<String>()
            for ((f, i) in idx) {
                val v = cols.getOrNull(i)
                when {
                    f in NUMERIC -> cleanNumber(v).takeIf { it.isNotEmpty() }?.let { data[f] = it }
                    f == "expiry_date" -> { val raw = cellText(v); if (raw.isNotEmpty()) { val d = cleanDate(v); if (d != null) data["expiry_date"] = d else problems += "can't read expiry \"$raw\"" } }
                    else -> cellText(v).takeIf { it.isNotEmpty() }?.let { data[f] = it }
                }
            }
            val units = num(data["units_per_pack"]).let { if (it >= 1) Math.round(it).toInt() else 1 }
            if (data["selling_price"] == null && data["pack_selling_price"] != null) {
                data["selling_price"] = jsNum(Math.round(num(data["pack_selling_price"]) * 100 / units) / 100.0)
                data.remove("pack_selling_price")
            }
            if (data["pack_selling_price"] != null && units <= 1) data.remove("pack_selling_price")
            if (data["cost_price"] == null && data["pack_cost_price"] != null) data["cost_price"] = jsNum(Math.round(num(data["pack_cost_price"]) * 100 / units) / 100.0)
            data.remove("pack_cost_price")
            if (data["units_per_pack"] != null) data["units_per_pack"] = units.toString()
            data["opening_qty"]?.let { data["opening_qty"] = maxOf(0L, Math.round(num(it))).toString() }

            if (data["name"] == null) problems += "missing name"
            if (!(num(data["selling_price"]) > 0)) problems += "no selling price"
            val warnings = mutableListOf<String>()
            if (num(data["opening_qty"]) > 0) {
                if (!hasBranch) warnings += "stock skipped — no branch selected"
                else if (data["expiry_date"] == null) warnings += "stock skipped — no expiry date"
            }
            val unitCost = num(data["cost_price"]); val price = num(data["selling_price"])
            if (unitCost > 0 && price > 0 && unitCost >= price) warnings += "cost is not below the selling price"
            else if (unitCost > 0 && price > unitCost * 5) warnings += "price is over 5× the unit cost (${jsNum(unitCost)}) — is it per unit?"
            Row(data, problems, warnings)
        }
    }
}
