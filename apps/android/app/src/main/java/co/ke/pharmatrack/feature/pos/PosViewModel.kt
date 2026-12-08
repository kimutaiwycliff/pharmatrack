package co.ke.pharmatrack.feature.pos

import co.ke.pharmatrack.domain.Words
import co.ke.pharmatrack.domain.Money
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.pos.PosRepository
import co.ke.pharmatrack.data.db.KvRow
import co.ke.pharmatrack.data.db.LocalShiftEntity
import co.ke.pharmatrack.data.db.ProductRow
import co.ke.pharmatrack.data.pos.PaymentMethods
import co.ke.pharmatrack.data.pos.forSale
import co.ke.pharmatrack.data.sync.CurrentStaff
import co.ke.pharmatrack.data.sync.NetworkError
import co.ke.pharmatrack.data.sync.StockShortError
import co.ke.pharmatrack.data.sync.TillError
import co.ke.pharmatrack.domain.pos.Cart
import co.ke.pharmatrack.domain.pos.CartChange
import co.ke.pharmatrack.domain.pos.CartItem
import co.ke.pharmatrack.domain.pos.SellUnit
import co.ke.pharmatrack.domain.printing.ReceiptDoc
import co.ke.pharmatrack.domain.sync.PaymentInput
import co.ke.pharmatrack.domain.sync.SalePayloadError
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer

enum class ToastKind { Info, Success, Error }
data class Toast(val text: String, val kind: ToastKind = ToastKind.Info, val undo: (() -> Unit)? = null)

/** A finished sale on screen: its receipt, and whether cash changed hands (cash drawer). */
data class SaleDone(val receipt: ReceiptDoc, val cashTaken: Boolean, val clientId: String)

data class PosState(
    val query: String = "",
    val results: List<ProductRow> = emptyList(),
    val quickAdd: List<ProductRow> = emptyList(),
    val recent: List<ProductRow> = emptyList(),
    val loading: Boolean = false,
    val cart: List<CartItem> = emptyList(),
    val staff: CurrentStaff? = null,
    val shift: LocalShiftEntity? = null,
    val methods: PaymentMethods = PaymentMethods(),
    /** M-Pesa prompts work: null = still checking. */
    val stkAvailable: Boolean? = null,
    val stkNote: String? = null,
    val checkingOut: Boolean = false,
    /** Why the last checkout failed, shown inside the payment sheet (a snackbar would sit behind it). */
    val checkoutError: String? = null,
    /** Products pinned to Quick add on this phone. */
    val pinned: Set<String> = emptySet(),
    val done: SaleDone? = null,
)

/**
 * The till (apps/mobile app/(tabs)/pos.tsx + store/cart.ts + features/pos/actions.ts).
 * Everything here works offline; online only adds live stock checks and M-Pesa prompts.
 */
class PosViewModel(private val g: AppGraph) : ViewModel() {
    private val _state = MutableStateFlow(PosState())
    val state: StateFlow<PosState> = _state.asStateFlow()
    private val _toasts = MutableSharedFlow<Toast>(extraBufferCapacity = 8)
    val toasts: SharedFlow<Toast> = _toasts
    private var searchJob: Job? = null
    private var saveJob: Job? = null
    private val topUps = HashSet<String>()
    private val cartSer = ListSerializer(CartItem.serializer())
    /** Recent products, newest first. Shown only between sales (see [setCart]) so the list never jumps mid-sale. */
    private var recentAll: List<ProductRow> = emptyList()

    init {
        g.engine.cartIsEmpty = { _state.value.cart.isEmpty() }
        viewModelScope.launch {
            val saved = g.db.kv().get(CART_KEY)?.let { runCatching { g.store.json.decodeFromString(cartSer, it) }.getOrNull() }.orEmpty()
                .filter { it.quantity > 0 && it.productId.isNotEmpty() }
            _state.update { it.copy(cart = saved, methods = g.pos.cachedMethods().normalized(), recent = runCatching { g.pos.recent() }.getOrDefault(emptyList()).also { recentAll = it },
                pinned = runCatching { g.pos.pins().toSet() }.getOrDefault(emptySet())) }
            refreshLimits()
        }
        viewModelScope.launch {
            g.store.observeStaff().distinctUntilChanged().flatMapLatest { s ->
                _state.update { it.copy(staff = s) }
                if (s == null) flowOf(null) else g.db.shifts().observeOpenFor(s.id)
            }.collectLatest { sh -> _state.update { it.copy(shift = sh) } }
        }
        // After every sync: fresh stock caps and quick-add tiles; the owner's ways to pay
        // are re-read at most every 5 minutes ("tills pick up changes when they next sync").
        viewModelScope.launch { g.engine.state.map { it.lastSyncAt to it.counts.pendingSales }.distinctUntilChanged().collectLatest {
            refreshLimits(); search(_state.value.query, immediate = true)
            if (g.engine.state.value.online && System.currentTimeMillis() - methodsCheckedAt > 5 * 60_000) checkMpesa()
            refreshTopSellers()
        } }
        // Whatever updates the saved ways to pay (this check, Settings on this phone) shows at once.
        viewModelScope.launch { g.db.kv().observe(PosRepository.METHODS_KEY).distinctUntilChanged().collect {
            val m = g.pos.cachedMethods().normalized(); _state.update { it.copy(methods = m) }
        } }
        viewModelScope.launch { g.engine.state.map { it.online }.distinctUntilChanged().collectLatest { if (it) checkMpesa() } }
    }

    private fun toast(t: String, k: ToastKind = ToastKind.Info, undo: (() -> Unit)? = null) { _toasts.tryEmit(Toast(t, k, undo)) }

    // ── Search ───────────────────────────────────────────────────────────────
    fun search(q: String, immediate: Boolean = false) {
        _state.update { it.copy(query = q) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            if (!immediate && q.isNotBlank()) delay(120)
            _state.update { it.copy(loading = true) }
            val res = runCatching { g.pos.search(q) }.getOrElse { toast("Couldn't load products on this phone. Search again — if it keeps happening, restart the app.", ToastKind.Error); emptyList() }
            val quick = if (q.isBlank()) runCatching { g.pos.quickAdd() }.getOrDefault(emptyList()) else _state.value.quickAdd
            _state.update { it.copy(results = res, quickAdd = quick, loading = false) }
        }
    }

    /** Enter in the search box: one match adds it. */
    /**
     * Enter in the search box. A barcode (a pack's or the product's) is looked up
     * like a scan, so a pack barcode adds the pack — not one loose unit (found on
     * a device test). Otherwise one match adds it.
     */
    fun submitSearch() = viewModelScope.launch {
        val q = _state.value.query.trim()
        if (q.isNotEmpty() && !q.contains(' ')) {
            val target = g.pos.findByScan(q)
            if (target != null) {
                if (addNow(target.product, target.unit, 1, quiet = true)) {
                    remember(target.product); search("", immediate = true)
                    toast("Added ${target.product.name}${target.unit?.let { " · ${it.label}" } ?: ""}", ToastKind.Success)
                }
                return@launch
            }
        }
        _state.value.results.singleOrNull()?.let { add(it) }
    }

    // ── Cart ─────────────────────────────────────────────────────────────────
    private fun setCart(items: List<CartItem>) {
        _state.update { it.copy(cart = items, recent = if (items.isEmpty()) recentAll else it.recent) }
        g.engine.noteActivity()
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            if (items.isNotEmpty()) delay(300)
            g.db.kv().put(KvRow(CART_KEY, g.store.json.encodeToString(cartSer, items)))
        }
    }

    private suspend fun limitOf(productId: String) = maxOf(0, g.pos.product(productId)?.stockOnHand ?: 0)

    private suspend fun refreshLimits() {
        val ids = _state.value.cart.map { it.productId }.distinct()
        if (ids.isEmpty()) return
        // Read stock first (suspends), then apply it to the cart as it is NOW: a sale
        // may have emptied it meanwhile, and writing the old cart back would put the
        // last customer's items into the next sale (found on a device test, 2026-12-07).
        val limits = ids.associateWith { limitOf(it) }
        val current = _state.value.cart
        if (current.isEmpty()) return
        val refreshed = Cart.refreshLimits(current, limits)
        if (refreshed != current) setCart(refreshed)
    }

    fun add(p: ProductRow, unit: SellUnit? = null, count: Int = 1, quiet: Boolean = false) = viewModelScope.launch { addNow(p, unit, count, quiet) }

    private suspend fun addNow(p: ProductRow, unit: SellUnit?, count: Int, quiet: Boolean, retried: Boolean = false): Boolean {
        val limit = limitOf(p.id) // suspends: read the cart only after it
        when (val r = Cart.add(_state.value.cart, p.forSale(), limit, unit, count)) {
            is CartChange.Ok -> { setCart(r.items); if (!quiet) remember(p); return true }
            is CartChange.NoPrice -> { toast("${r.productName} has no price yet. Set its selling price in Products first.", ToastKind.Error); return false }
            is CartChange.Limit -> return if (!retried && topUp(r)) addNow(p, unit, count, quiet, true) else false
        }
    }

    /** Over the cap: online, ask the server for the branch's live stock once, then retry. */
    private suspend fun topUp(r: CartChange.Limit): Boolean {
        val left = maxOf(0, r.limit - r.inCartElsewhere)
        val base = if (left > 0) "Only $left of ${r.productName} in stock as of the last sync" else "No ${r.productName} in stock as of the last sync"
        if (!g.engine.state.value.online) { toast("$base. Connect to the internet to check again.", ToastKind.Error); return false }
        if (!topUps.add(r.productId)) return false
        try {
            toast("Checking stock for ${r.productName}…")
            val gained = g.engine.checkStock(r.productId)
            if (gained > 0) { refreshLimits(); return true }
            val now = maxOf(0, limitOf(r.productId) - r.inCartElsewhere)
            toast(if (now > 0) "Only $now of ${r.productName} in stock for this branch" else "${r.productName} is out of stock for this branch", ToastKind.Error)
        } catch (e: NetworkError) {
            toast("$base. Couldn't reach the server to check again — check your connection and try again.", ToastKind.Error)
        } finally { topUps.remove(r.productId) }
        return false
    }

    private fun remember(p: ProductRow) {
        recentAll = (listOf(p) + recentAll.filter { it.id != p.id }).take(8)
        val ids = recentAll.map { it.id }
        viewModelScope.launch { runCatching { g.pos.saveRecent(ids) } }
    }

    // ── Quick add: pins and the branch's best sellers ────────────────────────
    private var topSellersAt = 0L

    /** At most every 30 min, when someone is signed in online: the branch's best sellers from every till. */
    private suspend fun refreshTopSellers() {
        if (!g.engine.state.value.online || !g.api.cookies.hasSession()) return
        if (System.currentTimeMillis() - topSellersAt < 30 * 60_000) return
        val branch = g.store.branch()?.id ?: return
        topSellersAt = System.currentTimeMillis()
        runCatching { g.pos.refreshTopSellers(branch) }
        if (_state.value.query.isBlank()) _state.update { it.copy(quickAdd = runCatching { g.pos.quickAdd() }.getOrDefault(it.quickAdd)) }
    }

    /** Long-press a product: pin it to Quick add on this phone, or unpin it. */
    fun togglePin(p: ProductRow) = viewModelScope.launch {
        val pinned = g.pos.togglePin(p.id)
        _state.update { it.copy(pinned = if (pinned) it.pinned + p.id else it.pinned - p.id, quickAdd = runCatching { g.pos.quickAdd() }.getOrDefault(it.quickAdd)) }
        toast(if (pinned) "Pinned ${Words.withStrength(p.name, p.strength)} to Quick add" else "Removed ${p.name} from Quick add", ToastKind.Success)
    }

    /** A barcode from the camera, a wedge scanner or the search box. */
    fun scan(raw: String) = viewModelScope.launch {
        g.printer.markScan()
        val target = g.pos.findByScan(raw)
        if (target == null) { toast("No product found for \"${raw.trim()}\"", ToastKind.Error); return@launch }
        if (addNow(target.product, target.unit, 1, quiet = true)) {
            remember(target.product)
            toast("Added ${target.product.name}${target.unit?.let { " · ${it.label}" } ?: ""}", ToastKind.Success)
        }
    }

    fun setQty(key: String, qty: Int) = viewModelScope.launch {
        when (val r = Cart.setSellQty(_state.value.cart, key, qty)) {
            is CartChange.Ok -> setCart(r.items)
            is CartChange.Limit -> if (topUp(r)) (Cart.setSellQty(_state.value.cart, key, qty) as? CartChange.Ok)?.let { setCart(it.items) }
            else -> Unit
        }
    }

    fun setUnit(key: String, unit: SellUnit?) = viewModelScope.launch {
        when (val r = Cart.setSellUnit(_state.value.cart, key, unit)) {
            is CartChange.Ok -> setCart(r.items)
            is CartChange.Limit -> toast(if (r.limit - r.inCartElsewhere > 0) "Only ${r.limit - r.inCartElsewhere} of ${r.productName} in stock" else "${r.productName} is out of stock", ToastKind.Error)
            else -> Unit
        }
    }

    suspend fun packsFor(productId: String) = g.pos.packsFor(productId)

    fun canDiscount() = _state.value.staff?.can("pos.discount") == true

    fun setDiscount(key: String, cents: Long) {
        if (!canDiscount()) { toast("You don't have permission to give discounts", ToastKind.Error); return }
        val (items, applied) = Cart.setDiscount(_state.value.cart, key, cents) ?: run { toast("That line is no longer in the cart", ToastKind.Error); return }
        setCart(items)
        if (applied < cents) toast("${items.first { it.key == key }.productName}: discount capped at ${Money.formatKES(applied)}")
    }

    fun remove(key: String) {
        val items = _state.value.cart
        val index = items.indexOfFirst { it.key == key }.takeIf { it >= 0 } ?: return
        val line = items[index]
        setCart(items.filterNot { it.key == key })
        toast("Removed ${line.productName}", undo = {
            viewModelScope.launch {
                val limit = limitOf(line.productId)
                val back = Cart.restore(_state.value.cart, line, index, limit)
                if (back != null) setCart(back) else if (_state.value.cart.none { it.key == line.key }) toast("Only ${limitOf(line.productId)} of ${line.productName} in stock", ToastKind.Error)
            }
        })
    }

    /** Empty the cart, with Undo (a mis-tap would otherwise lose a whole order). */
    fun clear() {
        val before = _state.value.cart
        if (before.isEmpty()) return
        setCart(emptyList())
        toast("Cart cleared", undo = {
            viewModelScope.launch { if (_state.value.cart.isEmpty()) { setCart(before); refreshLimits() } }
        })
    }

    fun dismissCheckoutError() = _state.update { it.copy(checkoutError = null) }

    // ── Payments ─────────────────────────────────────────────────────────────
    private var mpesaRetry: Job? = null

    private var methodsCheckedAt = 0L

    fun checkMpesa() {
        methodsCheckedAt = System.currentTimeMillis()
        mpesaRetry?.cancel()
        mpesaRetry = viewModelScope.launch {
            for (wait in listOf(0L, 2_000L, 8_000L, 30_000L)) {
                delay(wait)
                val r = g.pos.mpesaAvailability()
                val v = (r as? co.ke.pharmatrack.data.net.ApiResult.Ok)?.value
                if (v != null) {
                    val note = when { v.available -> null; !v.planAllowed -> "M-Pesa prompts aren't included in your plan. Use Till/Paybill for M-Pesa payments."
                        !v.configured -> "M-Pesa prompts aren't set up for this pharmacy yet. Use Till/Paybill for M-Pesa payments."
                        else -> "M-Pesa prompts aren't available right now. Use Till/Paybill for M-Pesa payments." }
                    _state.update { it.copy(stkAvailable = v.available, stkNote = note, methods = (v.methods ?: it.methods).normalized()) }
                    return@launch
                }
                _state.update { it.copy(stkAvailable = false, stkNote = "Couldn't check whether M-Pesa prompts are available. Use Till/Paybill for now — we'll check again when you're online.") }
            }
        }
    }

    val pos get() = g.pos

    /** Commit the sale on this phone (stock, receipt number, outbox) and show its receipt. */
    fun checkout(payment: PaymentInput, till: Boolean = false, onDone: () -> Unit = {}) {
        val s = _state.value
        if (s.checkingOut || s.cart.isEmpty()) return
        val staff = s.staff ?: run { toast("Choose who is selling first", ToastKind.Error); return }
        val shift = s.shift ?: run { toast("Clock in before taking sales", ToastKind.Error); return }
        _state.update { it.copy(checkingOut = true, checkoutError = null) }
        fun fail(m: String) { _state.update { it.copy(checkoutError = m) }; toast(m, ToastKind.Error) }
        viewModelScope.launch {
            try {
                g.engine.refresh()
                if (g.engine.state.value.lock.locked) { fail("Selling is locked — sync first"); return@launch }
                val lines = s.cart.map { it.toLineInput() }
                val sale = try {
                    g.till.commitSale(lines, payment, staff, shift.clientId)
                } catch (e: StockShortError) {
                    // One live stock check, then one retry (pos.tsx).
                    if (g.engine.state.value.online && runCatching { g.engine.checkStock(e.productId) }.getOrDefault(0) > 0) g.till.commitSale(lines, payment, staff, shift.clientId) else throw e
                }
                val ref = when (payment) { is PaymentInput.Mpesa -> payment.reference; is PaymentInput.Split -> payment.reference; else -> null }?.trim()?.ifEmpty { null }
                val doc = buildReceipt(s.cart, payment, till, sale.receiptNumber, sale.soldAtMs, staff.name, g.store.branch(), receiptProfileOf(g.session.state.value.me?.receipt), ref)
                val cash = payment is PaymentInput.Cash || (payment is PaymentInput.Split && payment.cashCents > 0)
                setCart(emptyList())
                _state.update { it.copy(done = SaleDone(doc, cash, sale.clientId)) }
                onDone()
            } catch (e: StockShortError) {
                fail(e.message ?: "Not enough stock"); refreshLimits()
            } catch (e: TillError) {
                fail(e.message ?: "Couldn't record the sale")
            } catch (e: SalePayloadError) {
                fail(e.message ?: "Couldn't record the sale")
            } catch (e: Exception) {
                fail("Couldn't record the sale on this phone. Nothing was charged — try again.")
            } finally {
                _state.update { it.copy(checkingOut = false) }
            }
        }
    }

    fun closeReceipt() = _state.update { it.copy(done = null) }

    companion object {
        const val CART_KEY = "pos_cart_v2"
        fun fmtPct(p: Double) = if (p % 1.0 == 0.0) p.toLong().toString() else p.toString()
    }
}
