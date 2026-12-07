package co.ke.pharmatrack.domain

import co.ke.pharmatrack.domain.sync.CartLineInput
import co.ke.pharmatrack.domain.sync.Clock
import co.ke.pharmatrack.domain.sync.ClockAnchors
import co.ke.pharmatrack.domain.sync.LockReason
import co.ke.pharmatrack.domain.sync.Lockout
import co.ke.pharmatrack.domain.sync.LockoutState
import co.ke.pharmatrack.domain.sync.OutboxRef
import co.ke.pharmatrack.domain.sync.OverrideRecord
import co.ke.pharmatrack.domain.sync.PaymentInput
import co.ke.pharmatrack.domain.sync.PushResult
import co.ke.pharmatrack.domain.sync.PushResults
import co.ke.pharmatrack.domain.sync.SalePayload
import co.ke.pharmatrack.domain.sync.SellingLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import org.junit.Test

/** JSON equality with numbers compared by value (550 == 550.0), as JS sees them. */
fun sameJson(a: JsonElement, b: JsonElement): Boolean = when {
    a is JsonNull || b is JsonNull -> a is JsonNull && b is JsonNull
    a is JsonObject && b is JsonObject -> a.keys == b.keys && a.keys.all { sameJson(a.getValue(it), b.getValue(it)) }
    a is JsonArray && b is JsonArray -> a.size == b.size && a.indices.all { sameJson(a[it], b[it]) }
    a is JsonPrimitive && b is JsonPrimitive -> when {
        a.isString || b.isString -> a.isString && b.isString && a.content == b.content
        a.booleanOrNull != null || b.booleanOrNull != null -> a.booleanOrNull == b.booleanOrNull
        else -> a.doubleOrNull == b.doubleOrNull
    }
    else -> false
}

private fun JsonElement?.s(): String? = if (this == null || this is JsonNull) null else jsonPrimitive.contentOrNull
private fun JsonElement?.l(): Long? = if (this == null || this is JsonNull) null else jsonPrimitive.longOrNull

class SyncFixtureTest {
    private val carts by lazy {
        Fixtures.load("sync", "carts").associate { c -> c.input.jsonPrimitive.content to c.expected!!.jsonArray.map(::line) }
    }
    private val payments by lazy { Fixtures.load("sync", "payments").associate { c -> c.input.jsonPrimitive.content to payment(c.expected!!.jsonObject) } }

    private fun line(e: JsonElement): CartLineInput {
        val o = e.jsonObject
        return CartLineInput(o["productId"].s()!!, o["productName"].s()!!, o["productStrength"].s(), o["baseUnit"].s()!!, o["quantity"]!!.jsonPrimitive.int,
            o["unitPriceCents"]!!.jsonPrimitive.long, o["discountPercent"]!!.jsonPrimitive.double, o["isControlled"]!!.jsonPrimitive.boolean,
            o["sellUnit"]?.takeIf { it !is JsonNull }?.jsonObject?.let { CartLineInput.SellUnit(it["packSizeId"].s()!!, it["unitCount"]!!.jsonPrimitive.int, it["packPriceCents"]!!.jsonPrimitive.long) })
    }

    private fun payment(o: JsonObject): PaymentInput = when (o["method"].s()) {
        "cash" -> PaymentInput.Cash(o["tenderedCents"].l()!!)
        "mpesa" -> PaymentInput.Mpesa(o["reference"].s(), o["verified"]!!.jsonPrimitive.boolean)
        "card" -> PaymentInput.Card(o["reference"].s())
        "credit" -> PaymentInput.Credit(o["customerName"].s()!!, o["customerPhone"].s()!!)
        else -> error("unknown payment")
    }

    @Test fun lineCents() = checkAll(Fixtures.load("sync", "lineCents"), { SalePayload.lineCents(line(it.input)) },
        { g, w -> g.gross == w.jsonObject["gross"].l() && g.discount == w.jsonObject["discount"].l() && g.net == w.jsonObject["net"].l() })

    @Test fun buildSalePayload() = checkAll(Fixtures.load("sync", "buildSalePayload"), { c ->
        val o = c.input.jsonObject
        val pay = if (o["payment"].s() == "split") { val sp = o["split"]!!.jsonArray; PaymentInput.Split(sp[0].jsonPrimitive.long, sp[1].jsonPrimitive.long, " QX1 ", true) }
            else payments.getValue(o["payment"].s()!!)
        val customer = o["customer"]?.jsonArray
        SalePayload.build("33333333-3333-4333-8333-333333333333", "D01-261204-0007", "user_1", "sh-abc12345",
            java.time.Instant.parse("2026-12-04T09:30:15.123Z").toEpochMilli(), carts.getValue(o["cart"].s()!!), pay,
            overrideClientId = o["override"].s(), customerName = customer?.get(0).s(), customerPhone = customer?.get(1).s(),
            discountCents = o["discountCents"].l() ?: 0)
    }, { g, w -> sameJson(g, w) })

    @Test fun cashCollected() = checkAll(Fixtures.load("sync", "cashCollected"), { c ->
        val m = c.input.pair[0].jsonPrimitive.content
        val p = if (m == "split") PaymentInput.Split(1000, 650, null, true) else payments.getValue(m)
        SalePayload.cashCollectedCents(p, c.input.pair[1].jsonPrimitive.long)
    }, { g, w -> g == w.jsonPrimitive.long })

    @Test fun computeLock() = checkAll(Fixtures.load("sync", "computeLock"), { c ->
        val o = c.input.jsonObject
        val ov = o["override"]?.takeIf { it !is JsonNull }?.jsonObject?.let {
            OverrideRecord(it["client_id"].s()!!, it["manager_id"].s()!!, it["manager_name"].s()!!, it["at"].l()!!, it["until"].l()!!, it["deadline"].l()!!) }
        SellingLock.compute(o["now"].l()!!, o["registered"]!!.jsonPrimitive.boolean, o["revoked"]!!.jsonPrimitive.boolean,
            o["clockTampered"]!!.jsonPrimitive.boolean, o["deadline"].l(), ov)
    }, { g, w -> val o = w.jsonObject
        g.locked == o["locked"]!!.jsonPrimitive.boolean && g.reason?.key == o["reason"].s() && g.underOverride == o["underOverride"]!!.jsonPrimitive.boolean &&
            g.overrideAvailable == o["overrideAvailable"]!!.jsonPrimitive.boolean && g.overrideUntil == o["overrideUntil"].l() &&
            g.warnDeadline == o["warnDeadline"]!!.jsonPrimitive.boolean && g.msToDeadline == o["msToDeadline"].l() })

    @Test fun lockMessage() = checkAll(Fixtures.load("sync", "lockMessage"),
        { c -> SellingLock.message(LockReason.entries.first { it.key == c.input.jsonPrimitive.content }) }, { g, w -> g == w.jsonPrimitive.content })

    private fun anchors(e: JsonElement): ClockAnchors { val o = e.jsonObject
        return ClockAnchors(o["lastServerTime"].l(), o["lastDeviceTimeAtSync"].l(), o["lastSeenDeviceTime"].l(), o["tampered"]!!.jsonPrimitive.boolean) }

    @Test fun clock() = checkAll(Fixtures.load("sync", "clock"), { c ->
        val o = c.input.jsonObject
        when (o["op"].s()) {
            "observe" -> Clock.observe(anchors(o["a"]!!), o["now"].l()!!)
            "after" -> Clock.afterSync(o["server"].l()!!, o["device"].l()!!)
            else -> Clock.trustedNow(anchors(o["a"]!!), o["now"].l()!!)
        }
    }, { g, w -> if (g is Long) g == w.jsonPrimitive.long else g == anchors(w) })

    @Test fun lockout() = checkAll(Fixtures.load("sync", "lockout"), { c ->
        val s = c.input.jsonObject["s"]!!.jsonObject.let { LockoutState(it["failedAttempts"]!!.jsonPrimitive.int, it["lockedUntil"].l()) }
        Lockout.afterAttempt(s, c.input.jsonObject["ok"]!!.jsonPrimitive.boolean, 1_000_000) to Lockout.minutesLeft(s, 1_000_000)
    }, { g, w -> val n = w.jsonObject["next"]!!.jsonObject
        g.first.failedAttempts == n["failedAttempts"]!!.jsonPrimitive.int && g.first.lockedUntil == n["lockedUntil"].l() && g.second == w.jsonObject["minutesLeft"]!!.jsonPrimitive.int })

    @Test fun reducePushResults() = checkAll(Fixtures.load("sync", "reducePushResults"), { c ->
        val o = c.input.jsonObject
        PushResults.reduce(o["batch"]!!.jsonArray.map { OutboxRef(it.jsonObject["seq"].l()!!, it.jsonObject["client_id"].s()!!) },
            o["results"]!!.jsonArray.map { val r = it.jsonObject
                PushResult(r["client_id"].s()!!, r["status"].s()!!, r["server_id"].s(), r["flags"]?.jsonArray?.map { f -> f.jsonPrimitive.content }, r["code"].s(), r["message"].s()) })
    }, { g, w -> val o = w.jsonObject
        g.retryCount == o["retryCount"]!!.jsonPrimitive.int &&
            g.synced.map { listOf(it.seq.toString(), it.serverId, it.flags.joinToString(",")) } == o["synced"]!!.jsonArray.map { val x = it.jsonObject; listOf(x["seq"].l().toString(), x["serverId"].s(), x["flags"]!!.jsonArray.joinToString(",") { f -> f.jsonPrimitive.content }) } &&
            g.rejected.map { Triple(it.seq, it.code, it.message) } == o["rejected"]!!.jsonArray.map { val x = it.jsonObject; Triple(x["seq"].l()!!, x["code"].s()!!, x["message"].s()!!) } &&
            (g.stoppedAt?.let { Triple(it.seq, it.code, it.message) }) == o["stoppedAt"]?.takeIf { it !is JsonNull }?.jsonObject?.let { Triple(it["seq"].l()!!, it["code"].s()!!, it["message"].s()!!) } })
}
