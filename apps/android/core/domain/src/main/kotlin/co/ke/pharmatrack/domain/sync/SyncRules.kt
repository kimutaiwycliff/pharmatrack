package co.ke.pharmatrack.domain.sync

import co.ke.pharmatrack.domain.Phone
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant

// Ports of packages/core/src/sync/{payload,lock,clock,lockout,push-result}.ts,
// checked against packages/core/fixtures/sync.json.

private fun jsRound(x: Double): Long = Math.floor(x + 0.5).toLong()
private fun kes(cents: Double): Double = jsRound(cents) / 100.0
private fun JsonObject.with(vararg kv: Pair<String, JsonElement>) = JsonObject(this + kv)

/** A cart line as the sale needs it. Quantity is in BASE units. */
data class CartLineInput(
    val productId: String,
    val productName: String,
    val productStrength: String?,
    val baseUnit: String,
    val quantity: Int,
    val unitPriceCents: Long,
    val discountPercent: Double,
    val isControlled: Boolean,
    val sellUnit: SellUnit? = null,
    /** The till's discount as an amount off the whole line; when set it wins over [discountPercent]. */
    val discountCents: Long? = null,
) {
    data class SellUnit(val packSizeId: String, val unitCount: Int, val packPriceCents: Long)
}

sealed interface PaymentInput {
    data class Cash(val tenderedCents: Long) : PaymentInput
    data class Mpesa(val reference: String?, val verified: Boolean) : PaymentInput
    data class Card(val reference: String?) : PaymentInput
    data class Split(val cashCents: Long, val mpesaCents: Long, val reference: String?, val verified: Boolean) : PaymentInput
    data class Credit(val customerName: String, val customerPhone: String) : PaymentInput
}

class SalePayloadError(message: String) : Exception(message)

data class LineCents(val gross: Long, val discount: Long, val net: Long)

object SalePayload {
    fun lineCents(l: CartLineInput): LineCents {
        val gross = l.sellUnit?.let { jsRound(l.quantity.toDouble() / it.unitCount) * it.packPriceCents } ?: (l.unitPriceCents * l.quantity)
        val discount = l.discountCents?.coerceIn(0, gross) ?: jsRound(gross * l.discountPercent / 100.0)
        return LineCents(gross, discount, gross - discount)
    }

    /** The percent stored with the line (2 decimals, display only): the amount wins for the money. */
    fun storedPercent(l: CartLineInput): Double {
        if (l.discountCents == null) return l.discountPercent
        val c = lineCents(l)
        return if (c.gross <= 0) 0.0 else minOf(100.0, jsRound(c.discount * 10000.0 / c.gross) / 100.0)
    }

    fun effectiveUnitPriceCents(l: CartLineInput): Double = l.sellUnit?.let { it.packPriceCents.toDouble() / it.unitCount } ?: l.unitPriceCents.toDouble()

    fun totalCents(lines: List<CartLineInput>): Long = lines.sumOf { lineCents(it).net }

    fun cashCollectedCents(p: PaymentInput, totalCents: Long): Long = when (p) {
        is PaymentInput.Cash -> totalCents
        is PaymentInput.Split -> p.cashCents
        else -> 0
    }

    /** The `sale` push item, exactly as packages/core's buildSalePayload builds it. */
    fun build(
        clientId: String, receiptNumber: String, cashierId: String, shiftClientId: String?, soldAtMs: Long,
        lines: List<CartLineInput>, payment: PaymentInput, overrideClientId: String? = null,
        customerName: String? = null, customerPhone: String? = null, discountCents: Long = 0,
    ): JsonObject {
        if (lines.isEmpty()) throw SalePayloadError("The cart is empty")
        for (l in lines) {
            if (l.quantity <= 0) throw SalePayloadError("Bad quantity for ${l.productName}")
            if (l.unitPriceCents < 0) throw SalePayloadError("Bad price for ${l.productName}")
            if (l.discountPercent < 0 || l.discountPercent > 100) throw SalePayloadError("Bad discount for ${l.productName}")
            if (l.discountCents != null && l.discountCents < 0) throw SalePayloadError("Bad discount for ${l.productName}")
            l.sellUnit?.let { u ->
                if (u.packSizeId.isEmpty() || u.unitCount < 1) throw SalePayloadError("Bad pack size for ${l.productName}")
                if (u.packPriceCents < 0) throw SalePayloadError("Bad pack price for ${l.productName}")
                if (l.quantity % u.unitCount != 0) throw SalePayloadError("${l.productName}: quantity must be whole packs")
            }
        }
        if (discountCents < 0) throw SalePayloadError("Bad discount amount")
        val linesCents = totalCents(lines)
        if (discountCents > linesCents) throw SalePayloadError("The discount is bigger than the sale")
        val total = linesCents - discountCents

        val common = buildJsonObject {
            put("type", "sale"); put("client_id", clientId); put("receipt_number", receiptNumber); put("cashier_id", cashierId)
            put("shift_client_id", shiftClientId); put("sold_at", iso(soldAtMs))
            put("items", buildJsonArray {
                lines.forEach { l -> add(buildJsonObject {
                    put("product_id", l.productId); put("product_name", l.productName); put("product_strength", l.productStrength)
                    put("base_unit", l.baseUnit); put("quantity", l.quantity); put("unit_price", kes(effectiveUnitPriceCents(l)))
                    put("discount_percent", storedPercent(l)); put("line_total", kes(lineCents(l).net.toDouble())); put("is_controlled", l.isControlled)
                    put("sell_unit", l.sellUnit?.let { buildJsonObject { put("pack_size_id", it.packSizeId); put("unit_count", it.unitCount) } } ?: JsonNull)
                }) }
            })
            put("discount_amount", kes(discountCents.toDouble())); put("total_amount", kes(total.toDouble()))
            put("customer_name", customerName); put("customer_phone", customerPhone); put("override_client_id", overrideClientId)
        }
        fun pay(method: String, cash: Double?, mpesa: Double?, ref: String?, verified: Boolean, tendered: Double?, change: Double?) = common.with(
            "payment_method" to JsonPrimitive(method), "cash_amount" to JsonPrimitive(cash), "mpesa_amount" to JsonPrimitive(mpesa),
            "mpesa_reference" to JsonPrimitive(ref), "mpesa_verified" to JsonPrimitive(verified),
            "amount_tendered" to JsonPrimitive(tendered), "change_given" to JsonPrimitive(change),
        )
        fun trimmed(s: String?) = s?.trim()?.ifEmpty { null }
        return when (payment) {
            is PaymentInput.Cash -> {
                if (payment.tenderedCents < total) throw SalePayloadError("Cash tendered doesn't cover the total")
                pay("cash", null, null, null, true, kes(payment.tenderedCents.toDouble()), kes((payment.tenderedCents - total).toDouble()))
            }
            is PaymentInput.Mpesa -> pay("mpesa", null, null, trimmed(payment.reference), payment.verified, kes(total.toDouble()), 0.0)
            is PaymentInput.Card -> pay("card", null, null, null, true, kes(total.toDouble()), 0.0)
                .with("card_reference" to JsonPrimitive(trimmed(payment.reference)))
            is PaymentInput.Credit -> {
                val name = payment.customerName.trim()
                if (name.length < 2) throw SalePayloadError("Enter the customer's name for a credit sale")
                Phone.keMobileError(payment.customerPhone)?.let { throw SalePayloadError(it) }
                pay("credit", null, null, null, true, 0.0, 0.0).with(
                    "customer_name" to JsonPrimitive(name.take(120)), "customer_phone" to JsonPrimitive(Phone.normalizeKe(payment.customerPhone)),
                )
            }
            is PaymentInput.Split -> {
                if (payment.cashCents < 0 || payment.mpesaCents < 0 || kotlin.math.abs(payment.cashCents + payment.mpesaCents - total) > 1) {
                    throw SalePayloadError("Cash + M-Pesa must add up to the total")
                }
                pay("split", kes(payment.cashCents.toDouble()), kes(payment.mpesaCents.toDouble()), trimmed(payment.reference), payment.verified,
                    kes(payment.cashCents.toDouble()), 0.0)
            }
        }
    }

    /** JS toISOString: always milliseconds and "Z". */
    fun iso(instantString: String): String {
        val i = Instant.parse(instantString)
        return java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(java.time.ZoneOffset.UTC).format(i)
    }
    fun iso(ms: Long): String = iso(Instant.ofEpochMilli(ms).toString())
}

// ── Trusted clock and tamper detection ───────────────────────────────────────
data class ClockAnchors(val lastServerTime: Long? = null, val lastDeviceTimeAtSync: Long? = null, val lastSeenDeviceTime: Long? = null, val tampered: Boolean = false)

object Clock {
    const val BACKWARD_TOLERANCE_MS = 5 * 60_000L

    fun observe(a: ClockAnchors, now: Long): ClockAnchors {
        val last = a.lastSeenDeviceTime
        val wentBack = last != null && now < last - BACKWARD_TOLERANCE_MS
        return a.copy(tampered = a.tampered || wentBack, lastSeenDeviceTime = if (last == null) now else maxOf(last, now))
    }

    fun afterSync(serverTime: Long, deviceNow: Long) = ClockAnchors(serverTime, deviceNow, deviceNow, false)

    fun trustedNow(a: ClockAnchors, deviceNow: Long): Long =
        if (a.lastServerTime == null || a.lastDeviceTimeAtSync == null) deviceNow else a.lastServerTime + (deviceNow - a.lastDeviceTimeAtSync)
}

// ── PIN lockout ──────────────────────────────────────────────────────────────
data class LockoutState(val failedAttempts: Int, val lockedUntil: Long?)

object Lockout {
    const val MAX_FAILED_ATTEMPTS = 5
    const val LOCKOUT_MS = 15 * 60 * 1000L

    fun minutesLeft(s: LockoutState, now: Long): Int =
        if (s.lockedUntil == null || s.lockedUntil <= now) 0 else Math.ceil((s.lockedUntil - now) / 60000.0).toInt()

    fun afterAttempt(s: LockoutState, ok: Boolean, now: Long): LockoutState {
        if (ok) return LockoutState(0, null)
        val prior = if (s.lockedUntil != null && s.lockedUntil <= now) 0 else s.failedAttempts
        val failed = prior + 1
        return LockoutState(failed, if (failed >= MAX_FAILED_ATTEMPTS) now + LOCKOUT_MS else null)
    }
}

// ── Selling lock ─────────────────────────────────────────────────────────────
enum class LockReason(val key: String) {
    Unregistered("unregistered"), Revoked("revoked"), ClockChanged("clock_changed"), NeverSynced("never_synced"), Deadline("deadline"), OverrideExpired("override_expired");
}

data class OverrideRecord(val clientId: String, val managerId: String, val managerName: String, val at: Long, val until: Long, val deadline: Long)

data class LockState(
    val locked: Boolean = false,
    val reason: LockReason? = null,
    val underOverride: Boolean = false,
    val overrideAvailable: Boolean = false,
    val overrideUntil: Long? = null,
    val warnDeadline: Boolean = false,
    val msToDeadline: Long? = null,
)

object SellingLock {
    const val OVERRIDE_GRACE_MS = 12 * 3_600_000L
    const val WARN_BEFORE_DEADLINE_MS = 3 * 3_600_000L

    fun compute(now: Long, registered: Boolean, revoked: Boolean, clockTampered: Boolean, deadline: Long?, override: OverrideRecord?): LockState {
        if (!registered) return LockState(locked = true, reason = LockReason.Unregistered)
        if (revoked) return LockState(locked = true, reason = LockReason.Revoked)
        if (clockTampered) return LockState(locked = true, reason = LockReason.ClockChanged)
        if (deadline == null) return LockState(locked = true, reason = LockReason.NeverSynced)
        val ms = deadline - now
        if (ms > 0) return LockState(msToDeadline = ms, warnDeadline = ms <= WARN_BEFORE_DEADLINE_MS)
        val graceEnd = deadline + OVERRIDE_GRACE_MS
        val ov = override?.takeIf { it.deadline == deadline }
        if (ov != null) {
            return if (now < ov.until) LockState(msToDeadline = ms, underOverride = true, overrideUntil = ov.until)
            else LockState(locked = true, reason = LockReason.OverrideExpired, msToDeadline = ms)
        }
        val available = now < graceEnd
        return LockState(locked = true, reason = LockReason.Deadline, msToDeadline = ms, overrideAvailable = available, overrideUntil = if (available) graceEnd else null)
    }

    fun message(reason: LockReason, device: String = "phone"): String {
        val cap = device.replaceFirstChar(Char::uppercase)
        return when (reason) {
            LockReason.Unregistered -> "Ask a manager to register this $device"
            LockReason.Revoked -> "This $device was removed from the pharmacy. A manager must register it again."
            LockReason.ClockChanged -> "$cap clock was changed — connect to sync"
            LockReason.NeverSynced -> "Connect to the internet and sync once to start selling"
            LockReason.Deadline -> "Yesterday's sales were not synced before midnight. Connect to sync, or ask a manager to unlock until 12:00."
            LockReason.OverrideExpired -> "The manager unlock ended at 12:00. Connect to the internet and sync to keep selling."
        }
    }
}

// ── Push results ─────────────────────────────────────────────────────────────
data class PushResult(val clientId: String, val status: String, val serverId: String? = null, val flags: List<String>? = null, val code: String? = null, val message: String? = null)
data class OutboxRef(val seq: Long, val clientId: String)

data class PushOutcome(
    val synced: List<Synced>,
    val rejected: List<Problem>,
    val stoppedAt: Problem?,
    val retryCount: Int,
) {
    data class Synced(val seq: Long, val serverId: String?, val flags: List<String>)
    data class Problem(val seq: Long, val code: String, val message: String)
}

object PushResults {
    /** Match by position when the client_id agrees, else by client_id (shift open + close share one). */
    fun reduce(batch: List<OutboxRef>, results: List<PushResult>): PushOutcome {
        val synced = mutableListOf<PushOutcome.Synced>()
        val rejected = mutableListOf<PushOutcome.Problem>()
        var stopped: PushOutcome.Problem? = null
        var retries = 0
        val byId = LinkedHashMap<String, PushResult>()
        results.forEach { byId.putIfAbsent(it.clientId, it) }
        batch.forEachIndexed { i, item ->
            val positional = results.getOrNull(i)
            val r = if (positional != null && positional.clientId == item.clientId) positional else byId[item.clientId]
            fun retry(code: String, message: String) { retries++; if (stopped == null) stopped = PushOutcome.Problem(item.seq, code, message) }
            when (r?.status) {
                null -> retry("no_result", "The server didn't answer for this item")
                "synced" -> synced += PushOutcome.Synced(item.seq, r.serverId, r.flags ?: emptyList())
                "duplicate" -> synced += PushOutcome.Synced(item.seq, r.serverId, emptyList())
                "rejected" -> rejected += PushOutcome.Problem(item.seq, r.code ?: "", r.message ?: "")
                "retry" -> retry(r.code ?: "", r.message ?: "")
                else -> retry("bad_result", "Unrecognised server answer")
            }
        }
        return PushOutcome(synced, rejected, stopped, retries)
    }
}
