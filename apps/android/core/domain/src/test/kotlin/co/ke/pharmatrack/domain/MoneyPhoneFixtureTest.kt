package co.ke.pharmatrack.domain

import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Test

class MoneyPhoneFixtureTest {
    @Test fun toCents() = checkAll(
        Fixtures.load("money", "toCents"),
        { Money.toCents(it.input.jsonPrimitive.content) },
        { got, want -> got == want.jsonPrimitive.long },
    )

    @Test fun fromCents() = checkAll(
        Fixtures.load("money", "fromCents"),
        { Money.fromCents(it.input.jsonPrimitive.long) },
        { got, want -> got == want.jsonPrimitive.content },
    )

    @Test fun formatKES() = checkAll(
        Fixtures.load("money", "formatKES"),
        { Money.formatKES(it.input.jsonPrimitive.long) },
        { got, want -> got == want.jsonPrimitive.content },
    )

    @Test fun applyDiscount() = checkAll(
        Fixtures.load("money", "applyDiscount"),
        { Money.applyDiscount(it.input.pair[0].jsonPrimitive.long, it.input.pair[1].jsonPrimitive.double) },
        { got, want -> got == want.jsonPrimitive.long },
    )

    @Test fun normalizeKePhone() = checkAll(
        Fixtures.load("phone", "normalizeKePhone"),
        { Phone.normalizeKe(it.input.jsonPrimitive.content) },
        { got, want -> got == want.jsonPrimitive.content },
    )
}
