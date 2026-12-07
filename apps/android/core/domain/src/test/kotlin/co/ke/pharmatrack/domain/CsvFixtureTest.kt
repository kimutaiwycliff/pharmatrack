package co.ke.pharmatrack.domain

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

class CsvFixtureTest {
    @Test fun toCsv() = checkAll(
        Fixtures.load("csv", "toCSV"),
        { c ->
            val o = c.input.jsonObject
            Csv.of(o.getValue("headers").jsonArray.map { it.jsonPrimitive.content },
                o.getValue("rows").jsonArray.map { r -> r.jsonArray.map { v -> (v as JsonPrimitive).let { p -> if (p.isString) p.content else p.doubleOrNull } } })
        },
        { got, want -> got == want.jsonPrimitive.content },
    )
}
