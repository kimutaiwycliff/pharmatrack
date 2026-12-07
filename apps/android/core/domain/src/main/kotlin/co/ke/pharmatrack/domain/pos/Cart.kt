package co.ke.pharmatrack.domain.pos

import co.ke.pharmatrack.domain.sync.CartLineInput
import co.ke.pharmatrack.domain.sync.LineCents
import co.ke.pharmatrack.domain.sync.SalePayload
import kotlinx.serialization.Serializable

// The till's cart (port of apps/mobile/src/features/pos/logic/cart.ts and the
// cart store's operations). Quantities are BASE units; a pack line holds
// packs × unitCount. All lines of a product share one stock cap.

@Serializable
data class SellUnit(val packSizeId: String, val label: String, val unitCount: Int, val priceCents: Long)

@Serializable
data class CartItem(
    val productId: String,
    val productName: String,
    val productStrength: String?,
    val quantity: Int,
    /** Cents per base unit. */
    val unitPrice: Long,
    val discountPercent: Double = 0.0,
    val baseUnit: String,
    val isControlled: Boolean,
    val requiresPrescription: Boolean,
    /** What this phone may still sell of the product (shared by its lines). */
    val stockOnHand: Int,
    val maxDiscountPercent: Double?,
    val sellUnit: SellUnit? = null,
) {
    val key get() = Cart.key(productId, sellUnit)
    val unitsPerSell get() = sellUnit?.unitCount ?: 1
    val sellQty get() = quantity / unitsPerSell
    val sellPriceCents get() = sellUnit?.priceCents ?: unitPrice
    val sellUnitLabel get() = sellUnit?.label ?: baseUnit
    val totals: LineCents get() = SalePayload.lineCents(toLineInput())

    fun toLineInput() = CartLineInput(productId, productName, productStrength, baseUnit, quantity, unitPrice, discountPercent, isControlled,
        sellUnit?.let { CartLineInput.SellUnit(it.packSizeId, it.unitCount, it.priceCents) })
}

/** What the till needs to add a product. */
data class ProductForSale(
    val productId: String, val name: String, val strength: String?, val baseUnit: String, val priceCents: Long,
    val isControlled: Boolean, val requiresPrescription: Boolean, val maxDiscountPercent: Double?,
)

data class CartTotals(val subtotal: Long, val discount: Long, val total: Long, val count: Int)

sealed interface CartChange {
    data class Ok(val items: List<CartItem>, val key: String) : CartChange
    /** Not enough stock on this phone: [limit] base units in all, [wanted] asked for. */
    data class Limit(val productId: String, val productName: String, val limit: Int, val wanted: Int, val inCartElsewhere: Int) : CartChange
    data class NoPrice(val productName: String) : CartChange
}

object Cart {
    fun key(productId: String, unit: SellUnit?) = "$productId|${unit?.packSizeId ?: ""}"

    fun totals(items: List<CartItem>): CartTotals {
        var sub = 0L; var disc = 0L; var count = 0
        items.forEach { val t = it.totals; sub += t.gross; disc += t.discount; count += it.sellQty }
        return CartTotals(sub, disc, sub - disc, count)
    }

    fun baseQtyInCart(items: List<CartItem>, productId: String, exceptKey: String? = null) =
        items.filter { it.productId == productId && it.key != exceptKey }.sumOf { it.quantity }

    /** Most [line] can be set to, in its sell units. */
    fun lineCap(items: List<CartItem>, line: CartItem) = maxOf(0, (line.stockOnHand - baseQtyInCart(items, line.productId, line.key)) / line.unitsPerSell)

    fun remainingFor(items: List<CartItem>, productId: String, stockOnHand: Int) = maxOf(0, stockOnHand - baseQtyInCart(items, productId))

    fun needsPrescriptionCheck(items: List<CartItem>): Pair<Boolean, Boolean> {
        val controlled = items.any { it.isControlled }
        return (controlled || items.any { it.requiresPrescription }) to controlled
    }

    fun clampDiscount(percent: Double, cap: Double?): Double = if (!percent.isFinite()) 0.0 else maxOf(0.0, minOf(percent, cap ?: 100.0))

    private fun withLimit(items: List<CartItem>, productId: String, limit: Int) = items.map { if (it.productId == productId) it.copy(stockOnHand = limit) else it }

    /** Add [count] sell units of [p] (in [unit], or base units). [limit] = sellable base units on this phone. */
    fun add(items: List<CartItem>, p: ProductForSale, limit: Int, unit: SellUnit? = null, count: Int = 1): CartChange {
        if ((unit?.priceCents ?: p.priceCents) <= 0) return CartChange.NoPrice(p.name)
        val list = withLimit(items, p.productId, limit)
        val k = key(p.productId, unit)
        val existing = list.firstOrNull { it.key == k }
        val per = unit?.unitCount ?: 1
        val next = (existing?.quantity ?: 0) + maxOf(1, count) * per
        val elsewhere = baseQtyInCart(list, p.productId, k)
        if (elsewhere + next > limit) return CartChange.Limit(p.productId, p.name, limit, next, elsewhere)
        val out = if (existing != null) list.map { if (it.key == k) it.copy(quantity = next, maxDiscountPercent = p.maxDiscountPercent) else it }
        else list + CartItem(p.productId, p.name, p.strength, next, p.priceCents, 0.0, p.baseUnit, p.isControlled, p.requiresPrescription, limit, p.maxDiscountPercent, unit)
        return CartChange.Ok(out, k)
    }

    /** Set a line to [qty] of its sell unit (min 1). */
    fun setSellQty(items: List<CartItem>, key: String, qty: Int): CartChange {
        val line = items.firstOrNull { it.key == key } ?: return CartChange.Ok(items, key)
        val n = maxOf(1, qty)
        if (n > lineCap(items, line)) return CartChange.Limit(line.productId, line.productName, line.stockOnHand, n * line.unitsPerSell, baseQtyInCart(items, line.productId, key))
        return CartChange.Ok(items.map { if (it.key == key) it.copy(quantity = n * it.unitsPerSell) else it }, key)
    }

    /** Switch a line between loose units and a pack, merging with a line already in that unit. */
    fun setSellUnit(items: List<CartItem>, key: String, unit: SellUnit?): CartChange {
        val line = items.firstOrNull { it.key == key } ?: return CartChange.Ok(items, key)
        val nextKey = key(line.productId, unit)
        if (nextKey == key) return CartChange.Ok(items, key)
        val per = unit?.unitCount ?: 1
        val converted = if (unit != null) maxOf(1, line.quantity / per) * per else line.quantity
        val target = items.firstOrNull { it.key == nextKey }
        val rest = items.filter { it.key != key && it.key != nextKey }
        val free = line.stockOnHand - baseQtyInCart(rest, line.productId)
        var quantity = (target?.quantity ?: 0) + converted
        if (quantity > free) quantity = (free / per) * per
        if (quantity <= 0) return CartChange.Limit(line.productId, line.productName, line.stockOnHand, converted, baseQtyInCart(rest, line.productId))
        val merged = (target ?: line).copy(sellUnit = unit, quantity = quantity, discountPercent = target?.discountPercent ?: line.discountPercent)
        val out = items.mapNotNull { when (it.key) { key -> merged; nextKey -> null; else -> it } }
        return CartChange.Ok(out, nextKey)
    }

    /** Returns the new items and the percent actually applied (capped by the product). */
    fun setDiscount(items: List<CartItem>, key: String, percent: Double): Pair<List<CartItem>, Double>? {
        val line = items.firstOrNull { it.key == key } ?: return null
        val applied = clampDiscount(percent, line.maxDiscountPercent)
        return items.map { if (it.key == key) it.copy(discountPercent = applied) else it } to applied
    }

    /** Put a removed line back at [index] (Undo). Null when it no longer fits or is already back. */
    fun restore(items: List<CartItem>, line: CartItem, index: Int, limit: Int): List<CartItem>? {
        if (items.any { it.key == line.key }) return null
        if (baseQtyInCart(items, line.productId) + line.quantity > limit) return null
        val at = index.coerceIn(0, items.size)
        return (items.take(at) + line + items.drop(at)).map { if (it.productId == line.productId) it.copy(stockOnHand = limit) else it }
    }

    /** Re-cap lines after a sync or stock check. */
    fun refreshLimits(items: List<CartItem>, limits: Map<String, Int>) = items.map { limits[it.productId]?.let { l -> it.copy(stockOnHand = l) } ?: it }

    /** Quick tendered amounts: exact, then the next 50/100/200/500/1000 above. */
    fun quickCash(totalCents: Long, stepsKes: List<Int> = listOf(50, 100, 200, 500, 1000)): List<Long> {
        if (totalCents <= 0) return emptyList()
        val out = mutableListOf(totalCents)
        for (kes in stepsKes) {
            val step = kes * 100L
            val next = ((totalCents + step - 1) / step) * step
            val above = if (next == totalCents) next + step else next
            if (above !in out) out += above
        }
        return listOf(out.first()) + out.drop(1).sorted()
    }

    sealed interface ByAmount {
        data object Empty : ByAmount
        data class TooSmall(val unitPriceCents: Long) : ByAmount
        data class Options(val options: List<Pair<Int, Long>>, val exact: Boolean) : ByAmount
    }

    /** "Sell KES 100 worth": the whole quantities nearest the amount. */
    fun sellByAmount(amountCents: Long, unitPriceCents: Long): ByAmount {
        if (amountCents <= 0 || unitPriceCents <= 0) return ByAmount.Empty
        if (amountCents < unitPriceCents) return ByAmount.TooSmall(unitPriceCents)
        val lower = (amountCents / unitPriceCents).toInt()
        if (lower * unitPriceCents == amountCents) return ByAmount.Options(listOf(lower to amountCents), true)
        return ByAmount.Options(listOf(lower to lower * unitPriceCents, (lower + 1) to (lower + 1) * unitPriceCents), false)
    }
}
