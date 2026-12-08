package co.ke.pharmatrack.feature.pos

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.designsystem.Banner
import co.ke.pharmatrack.designsystem.ButtonKind
import co.ke.pharmatrack.designsystem.MoneyText
import co.ke.pharmatrack.designsystem.NumberPad
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.PtButton
import co.ke.pharmatrack.designsystem.PtTextField
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.designsystem.Tone
import co.ke.pharmatrack.domain.Money
import co.ke.pharmatrack.domain.Phone
import co.ke.pharmatrack.domain.pos.Cart
import co.ke.pharmatrack.domain.sync.PaymentInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Method(val label: String) { Cash("Cash"), Mpesa("M-Pesa"), Till("Till/Paybill"), Card("Card"), Split("Split"), Credit("Credit") }
private val MPESA_CODE = Regex("^[A-Z0-9]{10}$")

/** Take payment. Every method records on this phone; M-Pesa prompts and Split need internet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaymentSheet(vm: PosViewModel, s: PosState, online: Boolean, onDismiss: () -> Unit) {
    val total = Cart.totals(s.cart).total
    val (rxRequired, controlled) = Cart.needsPrescriptionCheck(s.cart)
    var rxSeen by remember { mutableStateOf(false) }
    val rxOk = !rxRequired || rxSeen
    val m = s.methods
    val stk = s.stkAvailable == true
    val methods = buildList {
        if (m.cash) add(Method.Cash)
        if (m.mpesa && stk) add(Method.Mpesa)
        if (m.mpesa) add(Method.Till)
        if (m.card) add(Method.Card)
        if (m.split && stk) add(Method.Split)
        if (m.credit && s.staff?.can("pos.credit") == true) add(Method.Credit)
    }
    // Remember the METHOD, not its position: M-Pesa prompts can appear a moment later and
    // shift the tabs, which would otherwise move the cashier onto another way to pay.
    var chosen by remember { mutableStateOf<Method?>(null) }
    val method = chosen?.takeIf { it in methods } ?: methods.firstOrNull() ?: Method.Cash
    val tab = methods.indexOf(method).coerceAtLeast(0)
    val c = Pt.colors
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.xl).navigationBarsPadding().padding(bottom = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Text("Total to pay", color = c.textSecondary)
            MoneyText(total, style = MaterialTheme.typography.displaySmall, short = true)
            s.checkoutError?.let { co.ke.pharmatrack.designsystem.Banner(it, Tone.Danger) }
            if (rxRequired) {
                Row(Modifier.fillMaxWidth().clickable { rxSeen = !rxSeen }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(rxSeen, { rxSeen = it }); Text("Prescription seen", style = MaterialTheme.typography.titleSmall)
                }
                Text(if (controlled) "This sale has controlled items — they are logged in the PPB controlled-substances register under your name."
                    else "This sale has prescription-only items. Check the prescription before taking payment.", color = c.textSecondary)
            }
            if (methods.size > 1) PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp) {
                methods.forEachIndexed { i, mm -> Tab(tab == i, { chosen = mm; vm.dismissCheckoutError() }, enabled = !((mm == Method.Mpesa || mm == Method.Split) && !online),
                    text = { Text(if (mm == Method.Till && methods.size >= 5) "Till" else mm.label) }) }
            }
            val mpesaTab = method == Method.Till || method == Method.Mpesa || method == Method.Split
            if (mpesaTab && m.mpesa && !online && stk) Text("M-Pesa prompts and Split need internet — use Till/Paybill for M-Pesa paid to the shop.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            else if (mpesaTab && m.mpesa && !stk && s.stkNote != null) Text(s.stkNote, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            if (rxRequired && !rxSeen) Text("Tick “Prescription seen” above to complete the sale.", color = c.amber, style = MaterialTheme.typography.bodySmall)
            when (method) {
                Method.Cash -> CashPane(total, rxOk, s.checkingOut) { vm.checkout(PaymentInput.Cash(it)) }
                Method.Mpesa -> MpesaFlow(vm, total, rxOk, s.checkingOut) { ref, verified -> vm.checkout(PaymentInput.Mpesa(ref, verified)) }
                Method.Till -> TillPane(total, rxOk, s.checkingOut) { vm.checkout(PaymentInput.Mpesa(it, false), till = true) }
                Method.Card -> CardPane(total, rxOk, s.checkingOut) { vm.checkout(PaymentInput.Card(it)) }
                Method.Split -> SplitPane(vm, total, rxOk, s.checkingOut)
                Method.Credit -> CreditPane(vm, total, rxOk, online, s.checkingOut)
            }
        }
    }
}

@Composable
private fun CashPane(total: Long, rxOk: Boolean, busy: Boolean, pay: (Long) -> Unit) {
    var digits by remember { mutableStateOf("") }
    var exact by remember { mutableLongStateOf(-1L) }
    val tendered = if (exact >= 0) exact else (digits.toLongOrNull() ?: 0) * 100
    val change = tendered - total
    val c = Pt.colors
    // The common case in one tap: the customer hands over the exact amount.
    PtButton("Exact cash · ${Money.formatKESShort(total)} · Complete", { pay(total) }, Modifier.fillMaxWidth(), enabled = total > 0 && rxOk && !busy,
        kind = co.ke.pharmatrack.designsystem.ButtonKind.Secondary, large = true)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        Cart.quickCash(total).drop(1).forEach { v -> AssistChip({ exact = v; digits = "" }, { Text(Money.formatKESShort(v)) }) }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Column { Text("Cash received", color = c.textSecondary); MoneyText(tendered, style = MaterialTheme.typography.headlineSmall, short = true) }
        Column(horizontalAlignment = Alignment.End) {
            Text(if (change >= 0) "Change" else "Short by", color = c.textSecondary)
            MoneyText(kotlin.math.abs(change), style = MaterialTheme.typography.headlineSmall, color = if (change >= 0) c.green600 else c.red, short = true)
        }
    }
    NumberPad({ exact = -1; if (digits.length < 7) digits = (digits + it).trimStart('0') }, { exact = -1; digits = digits.dropLast(1) })
    val ok = tendered >= total && total > 0 && rxOk
    if (!ok && rxOk) Text("Enter the cash received — at least ${Money.formatKESShort(total)}.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
    PtButton(if (ok) "Complete · change ${Money.formatKESShort(change)}" else "Complete sale", { pay(tendered) }, Modifier.fillMaxWidth(), enabled = ok, loading = busy, large = true)
}

@Composable
private fun TillPane(total: Long, rxOk: Boolean, busy: Boolean, pay: (String?) -> Unit) {
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Text("M-Pesa paid to the shop's till/paybill · ${Money.formatKES(total)}")
    PtTextField(code, { code = it.uppercase().filter(Char::isLetterOrDigit).take(10); error = null }, "M-Pesa code (optional)", error = error)
    PtButton("Record M-Pesa payment", {
        if (code.isNotEmpty() && !MPESA_CODE.matches(code)) error = "M-Pesa codes are 10 letters/numbers — or leave it blank" else pay(code.ifEmpty { null })
    }, Modifier.fillMaxWidth(), enabled = rxOk, loading = busy, large = true)
}

@Composable
private fun CardPane(total: Long, rxOk: Boolean, busy: Boolean, pay: (String?) -> Unit) {
    var code by remember { mutableStateOf("") }
    Text("Charge ${Money.formatKES(total)} on the card terminal, then record it here.")
    PtTextField(code, { code = it.uppercase().take(40) }, "Approval code (optional)")
    Text("It's on the terminal slip. Only record the payment once the slip prints.", color = Pt.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
    PtButton("Card approved", { pay(code.trim().ifEmpty { null }) }, Modifier.fillMaxWidth(), enabled = rxOk && code.trim().length != 1, loading = busy, large = true)
}

/**
 * M-Pesa prompt to the customer's phone, then the payment status is checked
 * with Safaricom (every 3 s, up to 3 min) like the web till: verified only
 * when M-Pesa reports it paid. A manual confirmation is recorded as unverified
 * so the owner sees it under "M-Pesa to confirm".
 */
@Composable
fun MpesaFlow(vm: PosViewModel, amount: Long, rxOk: Boolean, busy: Boolean, confirm: (String?, Boolean) -> Unit) {
    var phone by remember { mutableStateOf("") }
    var phase by remember { mutableStateOf("phone") }
    var requestId by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var receipt by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var codeError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val c = Pt.colors

    fun send() = scope.launch {
        sending = true; message = null
        when (val r = vm.pos.sendStk(phone.trim(), amount)) {
            is ApiResult.Ok -> { requestId = r.value.checkoutRequestId; status = "pending"; phase = "waiting" }
            is ApiResult.Http -> message = if (r.status >= 500) "Could not send the M-Pesa prompt. Check the number and try again." else r.message
            is ApiResult.Network -> message = if (r.timeout) "${r.message} The prompt may still reach the customer — ask before resending." else r.message
        }
        sending = false
    }

    LaunchedEffect(requestId) {
        val id = requestId ?: return@LaunchedEffect
        val until = System.currentTimeMillis() + 180_000
        while (System.currentTimeMillis() < until) {
            delay(3_000)
            val r = vm.pos.stkStatus(id) as? ApiResult.Ok ?: continue
            status = r.value.status; message = r.value.message; receipt = r.value.receipt
            if (r.value.status != "pending") break
        }
    }

    when (phase) {
        "phone" -> {
            PtTextField(phone, { phone = it.take(20) }, "Customer phone", placeholder = "0712 345 678", keyboardType = KeyboardType.Phone)
            message?.let { Banner(it, Tone.Danger) }
            PtButton("Send M-Pesa prompt · ${Money.formatKES(amount)}", { send() }, Modifier.fillMaxWidth(), enabled = phone.count(Char::isDigit) >= 9 && rxOk, loading = sending, large = true)
            PtButton("Enter code manually instead", { phase = "manual" }, Modifier.fillMaxWidth(), kind = ButtonKind.Ghost)
        }
        "waiting" -> {
            Text("Request sent to ${Phone.normalizeKe(phone)}", style = MaterialTheme.typography.titleSmall)
            when (status) {
                "paid" -> Banner("Paid${receipt?.let { " · $it" } ?: ""}", Tone.Success)
                "cancelled", "failed" -> Banner(message ?: "M-Pesa declined the payment.", Tone.Danger)
                else -> { Text("Ask the customer to enter their M-Pesa PIN.", color = c.textSecondary); LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.green600) }
            }
            if (status == "paid") PtButton("Complete sale", { confirm(receipt, true) }, Modifier.fillMaxWidth(), enabled = rxOk, loading = busy, large = true)
            else {
                PtButton("Resend prompt", { send() }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, loading = sending)
                PtButton("Customer paid — enter code", { phase = "manual" }, Modifier.fillMaxWidth(), kind = ButtonKind.Ghost)
            }
        }
        else -> {
            PtTextField(code, { code = it.uppercase().filter(Char::isLetterOrDigit).take(10); codeError = null }, "M-Pesa code (optional)", error = codeError)
            Text("Recorded as not yet confirmed: the owner can check it against the M-Pesa statement.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            PtButton("Confirm — customer paid", {
                if (code.isNotEmpty() && !MPESA_CODE.matches(code)) codeError = "Must be 10 characters — or leave it blank" else confirm(code.ifEmpty { null }, false)
            }, Modifier.fillMaxWidth(), enabled = rxOk, loading = busy, large = true)
            PtButton("Back", { phase = if (requestId != null) "waiting" else "phone" }, Modifier.fillMaxWidth(), kind = ButtonKind.Ghost)
        }
    }
}

@Composable
private fun SplitPane(vm: PosViewModel, total: Long, rxOk: Boolean, busy: Boolean) {
    var digits by remember { mutableStateOf("") }
    val cash = (digits.toLongOrNull() ?: 0) * 100
    val mpesa = total - cash
    Text("Cash part", color = Pt.colors.textSecondary)
    MoneyText(cash, style = MaterialTheme.typography.headlineSmall)
    NumberPad({ if (digits.length < 7) digits = (digits + it).trimStart('0') }, { digits = digits.dropLast(1) })
    if (cash >= total && cash > 0) Banner("The cash part must be less than the total — use Cash instead.", Tone.Danger)
    else if (cash > 0) {
        Text("M-Pesa part: ${Money.formatKES(mpesa)}", style = MaterialTheme.typography.titleSmall)
        MpesaFlow(vm, mpesa, rxOk, busy) { ref, verified -> vm.checkout(PaymentInput.Split(cash, mpesa, ref, verified)) }
    }
}

/** Sell on credit (ADR-026): the customer's name and a real Kenyan mobile; nothing is taken now. */
@Composable
private fun CreditPane(vm: PosViewModel, total: Long, rxOk: Boolean, online: Boolean, busy: Boolean) {
    var phone by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var typed by remember { mutableStateOf(false) }
    var known by remember { mutableStateOf<String?>(null) }
    var showErrors by remember { mutableStateOf(false) }
    val phoneError = Phone.keMobileError(phone)
    val c = Pt.colors
    LaunchedEffect(phone, phoneError, online) {
        known = null
        if (phoneError != null || !online) return@LaunchedEffect
        delay(300)
        known = "Checking this number…"
        when (val r = vm.pos.lookupDebtor(Phone.normalizeKe(phone))) {
            is ApiResult.Ok -> {
                val cust = r.value.customer
                if (cust != null && !typed) name = cust.full_name
                known = when {
                    cust == null -> null
                    r.value.balance > 0 -> "${cust.full_name} already owes ${Money.formatKES(Math.round(r.value.balance * 100))}. After this sale: ${Money.formatKES(Math.round(r.value.balance * 100) + total)}."
                    else -> "Existing customer: ${cust.full_name}. Owes nothing now."
                }
            }
            else -> known = null
        }
    }
    Text("The customer pays later. No money is taken now.", color = c.textSecondary)
    Text("Customer will owe ${Money.formatKES(total)}", style = MaterialTheme.typography.titleSmall)
    PtTextField(phone, { phone = it.take(20) }, "Customer phone", placeholder = "0712 345 678", keyboardType = KeyboardType.Phone, error = phoneError.takeIf { showErrors || phone.length >= 10 })
    Text("A Safaricom, Airtel or Telkom mobile. You'll use it to follow up the payment.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
    known?.let { Text(it, color = c.textSecondary) }
    if (!online) Text("Offline: the debt is recorded when this till syncs.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
    PtTextField(name, { name = it.take(120); typed = true }, "Customer name", error = if (showErrors && name.trim().length < 2) "Enter the customer's name" else null)
    PtButton("Record credit sale", {
        showErrors = true
        if (phoneError == null && name.trim().length >= 2) vm.checkout(PaymentInput.Credit(name, phone))
    }, Modifier.fillMaxWidth(), enabled = rxOk, loading = busy, large = true)
}
