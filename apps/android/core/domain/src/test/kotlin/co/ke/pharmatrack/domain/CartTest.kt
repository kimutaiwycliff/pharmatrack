package co.ke.pharmatrack.domain

import co.ke.pharmatrack.domain.pos.Cart
import co.ke.pharmatrack.domain.pos.CartChange
import co.ke.pharmatrack.domain.pos.CartItem
import co.ke.pharmatrack.domain.pos.ProductForSale
import co.ke.pharmatrack.domain.pos.SellUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Mirrors apps/mobile/src/features/pos/logic/__tests__ and the cart store's rules.
class CartTest {
    private val para = ProductForSale("p1", "Paracetamol", "500mg", "tablet", 550, false, false, 10.0)
    private val strip = SellUnit("pk1", "Strip of 10", 10, 5000)
    private fun ok(c: CartChange) = (c as CartChange.Ok).items

    @Test fun addMergesAndCapsSharedAcrossUnits() {
        var items = ok(Cart.add(emptyList(), para, limit = 25))
        items = ok(Cart.add(items, para, 25))
        assertEquals(2, items.single().quantity)
        items = ok(Cart.add(items, para, 25, strip, 2)) // 20 tablets as 2 strips
        assertEquals(22, Cart.baseQtyInCart(items, "p1"))
        val refused = Cart.add(items, para, 25, strip) as CartChange.Limit
        assertEquals(30, refused.wanted); assertEquals(2, refused.inCartElsewhere)
        assertEquals(0, Cart.lineCap(items, items.first { it.sellUnit != null }) - 2)
        assertEquals(CartChange.NoPrice("Free"), Cart.add(items, para.copy(name = "Free", priceCents = 0), 10))
    }

    @Test fun totalsUseCoreRounding() {
        val items = listOf(CartItem("p1", "A", null, 7, 333, 12.5, "unit", false, false, 100, null), CartItem("p2", "B", null, 30, 120, 0.0, "tab", true, false, 100, null, strip.copy(priceCents = 1150)))
        val t = Cart.totals(items)
        assertEquals(2331 + 3450, t.subtotal)
        assertEquals(291, t.discount) // round(2331 * 12.5%) = 291.375 → 291
        assertEquals(t.subtotal - t.discount, t.total)
        assertEquals(7 + 3, t.count)
        assertEquals(true to true, Cart.needsPrescriptionCheck(items))
    }

    @Test fun switchUnitMergesAndTrimsToStock() {
        var items = ok(Cart.add(emptyList(), para, 25, count = 23))
        val c = Cart.setSellUnit(items, items[0].key, strip) as CartChange.Ok
        assertEquals(20, c.items.single().quantity) // 2 strips; 23 → floor to whole packs
        items = ok(Cart.add(emptyList(), para, 15, count = 5))
        items = ok(Cart.add(items, para, 15, strip))
        val merged = Cart.setSellUnit(items, items[0].key, strip) as CartChange.Ok
        assertEquals(10, merged.items.single().quantity) // 10 + 10 > 15 → trimmed to 1 strip
    }

    @Test fun discountIsAnAmountCappedByProduct() {
        // 5 tablets × KES 5.50 = KES 27.50; the product allows 10 % → at most KES 2.75 off.
        val items = ok(Cart.add(emptyList(), para, 10, count = 5))
        val (next, applied) = Cart.setDiscount(items, items[0].key, 5_00)!!
        assertEquals(275L, applied)
        assertEquals(275L, next[0].discountCents)
        assertEquals(27_50L - 275, Cart.totals(next).total)
        val (within, ok) = Cart.setDiscount(items, items[0].key, 2_00)!!
        assertEquals(200L, ok); assertEquals(25_50L, Cart.totals(within).total)
        assertEquals(0L, Cart.setDiscount(items, items[0].key, -50)!!.second)
        assertEquals(0.0, Cart.clampDiscount(Double.NaN, null), 0.0)
    }

    @Test fun discountShrinksWhenTheLineDoes() {
        val noCap = para.copy(maxDiscountPercent = null)
        var items = ok(Cart.add(emptyList(), noCap, 10, count = 4)) // KES 22.00
        items = Cart.setDiscount(items, items[0].key, 20_00)!!.first
        items = ok(Cart.setSellQty(items, items[0].key, 1)) // KES 5.50 now
        assertEquals(550L, items[0].discountCents)
        assertEquals(0L, Cart.totals(items).total)
    }

    @Test fun amountGoesIntoTheSaleExactly() {
        // KES 1,000.00 line, KES 3.33 off: a 2-decimal percent (0.33 %) would give KES 3.30.
        val line = CartItem("p1", "A", null, 1, 1000_00, 0.0, "unit", false, false, 10, null, discountCents = 333)
        val input = line.toLineInput()
        assertEquals(1000_00L - 333, co.ke.pharmatrack.domain.sync.SalePayload.lineCents(input).net)
        assertEquals(0.33, co.ke.pharmatrack.domain.sync.SalePayload.storedPercent(input), 0.0)
    }

    @Test fun cartsSavedWithAPercentStillWork() {
        val old = CartItem("p1", "A", null, 7, 333, 12.5, "unit", false, false, 100, null)
        assertEquals(291L, old.totals.discount)
    }

    @Test fun undoRestoresOnlyWhenItFits() {
        val items = ok(Cart.add(emptyList(), para, 5, count = 3))
        val line = items[0]
        assertEquals(listOf(line), Cart.restore(emptyList(), line, 0, 5))
        assertNull(Cart.restore(emptyList(), line, 0, 2))
        assertNull(Cart.restore(items, line, 0, 5))
    }

    @Test fun quickCashAndSellByAmount() {
        assertEquals(listOf(1650_00L, 1700_00L, 1800_00L, 2000_00L), Cart.quickCash(1650_00))
        assertEquals(listOf(100_00L, 150_00L, 200_00L, 500_00L, 1000_00L), Cart.quickCash(100_00))
        assertEquals(Cart.ByAmount.TooSmall(550), Cart.sellByAmount(500, 550))
        val opts = Cart.sellByAmount(10_000, 550) as Cart.ByAmount.Options
        assertEquals(listOf(18 to 9900L, 19 to 10450L), opts.options)
        assertTrue((Cart.sellByAmount(11_000, 550) as Cart.ByAmount.Options).exact)
    }
}
