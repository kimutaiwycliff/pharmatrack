package co.ke.pharmatrack.domain

import co.ke.pharmatrack.domain.barcode.Code128
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

class Code128FixtureTest {
    @Test fun encode() = checkAll(
        Fixtures.load("code128", "encode"),
        { c -> Code128.encode(c.input.jsonPrimitive.content) },
        { got, want -> got == want.jsonArray.map { it.jsonPrimitive.int } },
    )
}
