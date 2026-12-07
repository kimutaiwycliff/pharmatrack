package co.ke.pharmatrack.domain

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

class DurFixtureTest {
    private fun s(e: kotlinx.serialization.json.JsonElement?) = if (e == null || e is JsonNull) null else e.jsonPrimitive.contentOrNull
    private val rows by lazy { Fixtures.load("dur", "rows").single().expected!!.jsonArray.map { val o = it.jsonObject; Dur.Interaction(s(o["drugA"])!!, s(o["drugB"])!!, s(o["severity"]), s(o["note"])) } }

    @Test fun checkDur() = checkAll(Fixtures.load("dur", "checkDur"), { c ->
        val o = c.input.jsonObject
        Dur.check(o["new"]!!.jsonArray.map { it.jsonPrimitive.content }, s(o["allergies"]), o["active"]!!.jsonArray.map { it.jsonPrimitive.content }, rows)
    }, { g, w -> g.size == w.jsonArray.size && g.zip(w.jsonArray).all { (a, b) -> val x = b.jsonObject; a.type == s(x["type"]) && a.severity == s(x["severity"]) && a.message == s(x["message"]) } })
}
