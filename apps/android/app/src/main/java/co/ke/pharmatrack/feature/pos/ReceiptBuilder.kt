package co.ke.pharmatrack.feature.pos

import co.ke.pharmatrack.data.sync.BranchInfo
import co.ke.pharmatrack.domain.Money
import co.ke.pharmatrack.domain.Nairobi
import co.ke.pharmatrack.domain.pos.Cart
import co.ke.pharmatrack.domain.pos.CartItem
import co.ke.pharmatrack.domain.printing.ReceiptBranch
import co.ke.pharmatrack.domain.printing.ReceiptDoc
import co.ke.pharmatrack.domain.printing.ReceiptLine
import co.ke.pharmatrack.domain.printing.ReceiptOrg
import co.ke.pharmatrack.domain.printing.ReceiptProfile
import co.ke.pharmatrack.domain.printing.ReceiptProfiles
import co.ke.pharmatrack.domain.sync.PaymentInput
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** How a payment reads on the receipt. One wording everywhere (fresh sale and reprint). */
fun paymentLabel(p: PaymentInput, till: Boolean = false): String = when (p) {
    is PaymentInput.Cash -> "Cash"
    is PaymentInput.Mpesa -> if (till) "M-Pesa till" else "M-Pesa"
    is PaymentInput.Card -> "Card"
    is PaymentInput.Split -> "Cash ${Money.formatKES(p.cashCents)} + M-Pesa"
    is PaymentInput.Credit -> "On credit"
}

/** "2 × Strip of 10" for a pack, else "3 tablets". */
fun qtyLabel(i: CartItem): String = i.sellUnit?.let { "${i.sellQty} × ${it.label}" }
    ?: "${i.quantity} ${i.baseUnit}${if (i.quantity == 1 || i.baseUnit.endsWith("s")) "" else "s"}"

private fun JsonElement.plain(): Any? = when (this) {
    is JsonNull -> null
    is JsonObject -> mapValues { it.value.plain() }
    is JsonArray -> map { it.plain() }
    is JsonPrimitive -> if (isString) content else booleanOrNull ?: doubleOrNull
}

/** The owner's branding from /api/mobile/me (`receipt`), re-validated on the phone. */
fun receiptProfileOf(json: JsonObject?): ReceiptProfile? {
    val org = json?.get("org") as? JsonObject ?: return null
    fun s(k: String) = (org[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    return ReceiptProfile(ReceiptOrg(s("name") ?: return null, s("registration_number"), s("phone"), s("email"), s("address")), ReceiptProfiles.normalize(json["settings"]?.plain()))
}

/** A sale's receipt, branded. Credit sales print "ON CREDIT - TO PAY" instead of Paid. */
fun buildReceipt(
    items: List<CartItem>, payment: PaymentInput, till: Boolean, receiptNumber: String, soldAtMs: Long, cashier: String?,
    branch: BranchInfo?, profile: ReceiptProfile?, mpesaReference: String?,
): ReceiptDoc {
    val t = Cart.totals(items)
    val (paid, change) = when (payment) {
        is PaymentInput.Cash -> payment.tenderedCents to (payment.tenderedCents - t.total)
        is PaymentInput.Split -> (payment.cashCents + payment.mpesaCents) to 0L
        is PaymentInput.Credit -> null to 0L
        else -> t.total to 0L
    }
    val doc = ReceiptDoc(
        shopName = branch?.name ?: "PharmaTrack",
        branchName = branch?.name, address = branch?.address, phone = branch?.phone,
        receiptNumber = receiptNumber, dateText = Nairobi.dateTime(soldAtMs), cashier = cashier,
        customer = (payment as? PaymentInput.Credit)?.customerName?.trim(),
        lines = items.map { i -> val lt = i.totals
            ReceiptLine(i.productName + (i.productStrength?.let { " $it" } ?: ""), qtyLabel(i), lt.net, lt.discount.takeIf { it > 0 }, i.sellPriceCents) },
        subtotalCents = t.subtotal, discountCents = t.discount, totalCents = t.total, paymentLabel = paymentLabel(payment, till),
        paidCents = paid, changeCents = change,
        owedCents = if (payment is PaymentInput.Credit) t.total else null,
        customerPhone = (payment as? PaymentInput.Credit)?.let { co.ke.pharmatrack.domain.Phone.normalizeKe(it.customerPhone) },
        mpesaReference = mpesaReference,
    )
    // Without a profile the branch would print twice (title and header).
    return if (profile != null) ReceiptProfiles.apply(doc, profile, ReceiptBranch(branch?.name, branch?.address, branch?.phone)) else doc.copy(branchName = null)
}
