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

    @Test fun discountIsCappedByProduct() {
        val items = ok(Cart.add(emptyList(), para, 5))
        val (next, applied) = Cart.setDiscount(items, items[0].key, 25.0)!!
        assertEquals(10.0, applied, 0.0)
        assertEquals(10.0, next[0].discountPercent, 0.0)
        assertEquals(0.0, Cart.clampDiscount(Double.NaN, null), 0.0)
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
