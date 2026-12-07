package co.ke.pharmatrack.domain

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

class BarcodeFixtureTest {
    private fun s(o: kotlinx.serialization.json.JsonObject, k: String) = o[k]?.let { if (it is JsonNull) null else it.jsonPrimitive.contentOrNull }

    @Test fun normalizeGTIN() = checkAll(
        Fixtures.load("barcode", "normalizeGTIN"),
        { Barcode.normalizeGTIN(it.input.jsonPrimitive.content) },
        { got, want -> got == want.jsonPrimitive.content },
    )

    @Test fun parseBarcode() = checkAll(
        Fixtures.load("barcode", "parseBarcode"),
        { Barcode.parse(it.input.jsonPrimitive.content) },
        { got, want ->
            val w = want.jsonObject
            got.type.name == s(w, "type") && got.gtin == s(w, "gtin") && got.batchNumber == s(w, "batchNumber") &&
                got.expiryDate?.toString() == s(w, "expiryDate") && got.serialNumber == s(w, "serialNumber")
        },
    )
}

class WedgeFixtureTest {
    @Test fun scanFromSearchBox() = checkAll(
        Fixtures.load("wedge", "scanFromSearchBox"),
        { WedgeTiming.scanFromSearchBox(it.input.pair[0].jsonPrimitive.content, it.input.pair[1].jsonPrimitive.content) },
        { got, want -> got == (if (want is JsonNull) null else want.jsonPrimitive.content) },
    )
}
