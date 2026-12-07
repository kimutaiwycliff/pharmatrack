package co.ke.pharmatrack.domain

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

class ImportRowsFixtureTest {
    /** A spreadsheet cell from JSON: null, a number (Double) or text. */
    private fun cell(e: JsonElement): Any? = when {
        e is JsonNull -> null
        e is JsonPrimitive && e.isString -> e.content
        e is JsonPrimitive -> e.doubleOrNull ?: e.booleanOrNull?.toString()
        else -> e.toString()
    }
    private fun strings(e: JsonElement) = e.jsonArray.map { it.jsonPrimitive.content }
    private fun map(e: JsonElement) = e.jsonObject.mapValues { it.value.jsonPrimitive.content }

    @Test fun guessField() = checkAll(Fixtures.load("importRows", "guessField"), { ImportRows.guessField(it.input.jsonPrimitive.content) }, { g, w -> g == w.jsonPrimitive.content })
    @Test fun autoMapping() = checkAll(Fixtures.load("importRows", "autoMapping"), { ImportRows.autoMapping(strings(it.input)) }, { g, w -> g == map(w) })
    @Test fun cleanNumber() = checkAll(Fixtures.load("importRows", "cleanNumber"), { ImportRows.cleanNumber(cell(it.input)) }, { g, w -> g == w.jsonPrimitive.content })
    @Test fun cleanDate() = checkAll(Fixtures.load("importRows", "cleanDate"), { ImportRows.cleanDate(cell(it.input)) }, { g, w -> g == (w as? JsonPrimitive)?.contentOrNull })

    @Test fun toImportRows() = checkAll(Fixtures.load("importRows", "toImportRows"), { c ->
        val o = c.input.jsonObject
        val headers = strings(o.getValue("headers"))
        ImportRows.toImportRows(headers, o.getValue("rows").jsonArray.map { r -> r.jsonArray.map(::cell) }, ImportRows.autoMapping(headers), o.getValue("hasBranch").jsonPrimitive.booleanOrNull == true)
    }, { g, w ->
        val want = w.jsonArray.map { r -> val x = r.jsonObject; ImportRows.Row(map(x.getValue("data")), strings(x.getValue("problems")), strings(x.getValue("warnings"))) }
        g == want
    })
}
