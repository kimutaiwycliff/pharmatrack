package co.ke.pharmatrack.domain

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

class AccessFixtureTest {
    private fun strings(e: kotlinx.serialization.json.JsonElement) = e.jsonArray.map { it.jsonPrimitive.content }
    private fun str(e: kotlinx.serialization.json.JsonElement) = if (e is JsonNull) null else e.jsonPrimitive.contentOrNull

    @Test fun capabilities() = checkAll(Fixtures.load("access", "capabilities"), { Access.CAPABILITIES }, { got, want -> got == strings(want) })

    @Test fun capabilityCatalog() {
        val want = Fixtures.load("access", "capabilityCatalog").single().expected!!.jsonObject
        org.junit.Assert.assertEquals(strings(want.getValue("groups")), CapabilityCatalog.GROUPS)
        val rows = want.getValue("capabilities").jsonArray.map { r -> val o = r.jsonObject
            CapabilityDef(o.getValue("key").jsonPrimitive.content, o.getValue("group").jsonPrimitive.content, o.getValue("label").jsonPrimitive.content,
                o.getValue("description").jsonPrimitive.content, strings(o.getValue("requires")), str(o.getValue("addon"))) }
        org.junit.Assert.assertEquals(rows, CapabilityCatalog.ALL)
        org.junit.Assert.assertEquals(Access.CAPABILITIES, CapabilityCatalog.ALL.map { it.key })
    }

    @Test fun resolvePermissions() = checkAll(
        Fixtures.load("access", "resolvePermissions"),
        { Access.resolvePermissions(it.input.jsonPrimitive.content) },
        { got, want -> got == strings(want) },
    )

    @Test fun homeRouteFor() = checkAll(
        Fixtures.load("access", "homeRouteFor"),
        { val p = strings(it.input); Access.homeRouteFor(p) to Access.hasBackOfficeAccess(p) },
        { got, want -> got.first == want.jsonObject.getValue("home").jsonPrimitive.content && got.second == want.jsonObject.getValue("backOffice").jsonPrimitive.boolean },
    )

    @Test fun hasFeature() = checkAll(
        Fixtures.load("access", "hasFeature"),
        { Access.hasFeature(str(it.input.pair[0]), it.input.pair[1].jsonPrimitive.content) },
        { got, want -> got == want.jsonPrimitive.boolean },
    )

    @Test fun effectivePlanCode() = checkAll(
        Fixtures.load("access", "effectivePlanCode"),
        { Access.effectivePlanCode(str(it.input.pair[0]), str(it.input.pair[1])) },
        { got, want -> got == want.jsonPrimitive.content },
    )

    @Test fun keMobileError() = checkAll(
        Fixtures.load("phone", "keMobileError"),
        { Phone.keMobileError(it.input.jsonPrimitive.content) to Phone.isValidKeMobile(it.input.jsonPrimitive.content) },
        { got, want -> got.first == str(want.jsonObject.getValue("error")) && got.second == want.jsonObject.getValue("valid").jsonPrimitive.boolean },
    )
}
