package co.ke.pharmatrack.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/** One case from packages/core/fixtures/<file>.json (written by export-fixtures.ts). */
data class FixtureCase(val input: JsonElement, val expected: JsonElement?, val error: Boolean)

object Fixtures {
    private val dir = File(System.getProperty("pt.fixtures") ?: error("pt.fixtures not set"))

    fun load(file: String, function: String): List<FixtureCase> {
        val root = Json.parseToJsonElement(File(dir, "$file.json").readText()).jsonObject
        val list = root[function]?.jsonArray ?: error("$file.json has no '$function'")
        check(list.isNotEmpty()) { "$file.json '$function' is empty" }
        return list.map { el ->
            val o: JsonObject = el.jsonObject
            FixtureCase(o.getValue("input"), o["expected"], o["error"]?.jsonPrimitive?.booleanOrNull == true)
        }
    }
}

/** Runs every case; collects all mismatches so one run shows them all. */
fun <T> checkAll(cases: List<FixtureCase>, run: (FixtureCase) -> T, matches: (T, JsonElement) -> Boolean) {
    val failures = cases.mapNotNull { c ->
        val result = runCatching { run(c) }
        when {
            c.error && result.isSuccess -> "${c.input}: expected an error, got ${result.getOrNull()}"
            c.error -> null
            result.isFailure -> "${c.input}: threw ${result.exceptionOrNull()}"
            !matches(result.getOrThrow(), c.expected!!) -> "${c.input}: expected ${c.expected}, got ${result.getOrNull()}"
            else -> null
        }
    }
    if (failures.isNotEmpty()) throw AssertionError("${failures.size}/${cases.size} cases differ from TypeScript:\n" + failures.joinToString("\n"))
}

val JsonElement.pair: JsonArray get() = jsonArray
