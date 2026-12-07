package co.ke.pharmatrack.feature.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.LocalGraph
import co.ke.pharmatrack.data.model.ApprovedDevice
import co.ke.pharmatrack.data.model.DeviceRequest
import co.ke.pharmatrack.data.model.PairingContext
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.designsystem.Banner
import co.ke.pharmatrack.designsystem.ButtonKind
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.PtButton
import co.ke.pharmatrack.designsystem.PtCard
import co.ke.pharmatrack.designsystem.PtTextField
import co.ke.pharmatrack.designsystem.PtTopBar
import co.ke.pharmatrack.designsystem.Segmented
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.designsystem.TabularNums
import co.ke.pharmatrack.designsystem.Tone
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

private val ROLE_LABEL = mapOf("owner" to "Owner", "manager" to "Manager", "pharmacist" to "Pharmacist", "cashier" to "Cashier")
private val USES = listOf("till" to "Till only", "office" to "Back office", "all" to "Everything")
private val DURATIONS = listOf("always" to "Always", "week" to "7 days", "today" to "Just today")

/** "123 456" for a six-digit code (formatPairingCode). */
fun formatPairingCode(code: String) = if (Regex("^\\d{6}$").matches(code)) "${code.take(3)} ${code.drop(3)}" else code

/**
 * The pharmacy only lets staff use approved devices (ADR-018). Shows the
 * approval code and waits (polls every 3 s) — or an owner/manager standing
 * here approves it with their PIN. Once approved, the sign-in is retried.
 */
@Composable
fun DeviceApprovalScreen(graph: AppGraph, request: DeviceRequest, onBack: () -> Unit, onApproved: suspend () -> Unit) {
    var ctx by remember { mutableStateOf<PairingContext?>(null) }
    var phase by remember { mutableStateOf("pending") }
    var secondsLeft by remember { mutableIntStateOf(0) }
    var mode by remember { mutableIntStateOf(0) }
    var finishing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val c = Pt.colors

    suspend fun finish(device: ApprovedDevice) {
        if (finishing) return
        finishing = true
        phase = "approved"
        graph.devices.adopt(request.secret, device)
        delay(900) // let "Phone approved" register before moving on
        onApproved()
    }

    LaunchedEffect(request.secret) {
        while (phase == "pending") {
            when (val r = graph.devices.status(request.secret)) {
                is ApiResult.Ok -> when (r.value.status) {
                    "pending" -> r.value.context?.let { ctx = it }
                    "approved" -> r.value.device?.let { finish(it) }
                    "declined" -> phase = "declined"
                    else -> phase = "expired"
                }
                is ApiResult.Http -> if (r.status == 404) phase = "expired"
                is ApiResult.Network -> Unit // keep waiting
            }
            delay(3000)
        }
    }
    LaunchedEffect(request.expiresAt) {
        val end = runCatching { Instant.parse(request.expiresAt) }.getOrNull() ?: return@LaunchedEffect
        while (true) {
            secondsLeft = Duration.between(Instant.now(), end).seconds.coerceAtLeast(0).toInt()
            if (secondsLeft == 0 && phase == "pending") phase = "expired"
            if (phase != "pending") break
            delay(1000)
        }
    }

    Scaffold(topBar = { PtTopBar(if (phase == "pending") "Needs approval" else "Device approval", onBack) }, containerColor = c.bg) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(Space.xl),
            verticalArrangement = Arrangement.spacedBy(Space.lg),
        ) {
            if (phase != "pending") {
                val ok = phase == "approved"
                if (ok) Icon(Icons.Outlined.CheckCircle, null, tint = c.green600, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = Space.xxl))
                Text(
                    when (phase) { "approved" -> "Phone approved"; "declined" -> "Approval was declined"; else -> "The approval request expired" },
                    style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    if (ok) "Signing you in…" else "Sign in again to get a new code.",
                    color = c.textSecondary, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
                )
                if (!ok) PtButton("Back to sign in", onBack, Modifier.fillMaxWidth())
                return@Column
            }
            Text(
                "${ctx?.pharmacy ?: "Your pharmacy"} only lets staff use approved devices. Ask the owner or a manager to approve this phone.",
                color = c.textSecondary,
            )
            PtCard(Modifier.fillMaxWidth()) {
                Text("Approval code", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                Text(
                    formatPairingCode(request.code), style = MaterialTheme.typography.displaySmall.merge(TabularNums),
                    modifier = Modifier.semantics { contentDescription = "Approval code ${request.code.toList().joinToString(" ")}" },
                )
                Text("Expires in ${secondsLeft / 60}:${(secondsLeft % 60).toString().padStart(2, '0')}", color = c.textTertiary, style = MaterialTheme.typography.bodySmall)
            }
            val context = ctx
            if (context != null && context.approvers.isNotEmpty()) {
                Segmented(listOf("Approve here", "Approve elsewhere"), mode, { mode = it }, Modifier.fillMaxWidth())
            }
            if (context != null && context.approvers.isNotEmpty() && mode == 0) {
                ApproveHere(context, request) { device -> scope.launch { finish(device) } }
            } else {
                if (context != null && context.approvers.isEmpty()) {
                    Text("Nobody who can approve devices has a till PIN set yet, so approve from their phone or computer:", color = c.textSecondary)
                }
                Text("We've emailed the owner about this phone.", color = c.textSecondary)
                Text("1. The owner opens Settings → Devices.")
                Text("2. Under “Waiting for approval”, they check the code matches, enter their PIN and tap Approve.")
                Banner("Waiting — this screen continues by itself.", Tone.Success)
            }
        }
    }
}

@Composable
private fun ApproveHere(ctx: PairingContext, request: DeviceRequest, onApproved: (ApprovedDevice) -> Unit) {
    val graph = LocalGraph.current
    var approver by remember { mutableStateOf(ctx.approvers.firstOrNull()?.id ?: "") }
    var name by remember { mutableStateOf(if (ctx.suggestedName == "Android phone") "" else ctx.suggestedName) }
    var branch by remember { mutableStateOf(ctx.defaultBranchId ?: ctx.branches.firstOrNull()?.id ?: "") }
    var pin by remember { mutableStateOf("") }
    var use by remember { mutableStateOf(if (ctx.requester?.role == "cashier") "till" else "all") }
    var duration by remember { mutableStateOf("always") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun submit() {
        if (name.trim().length < 2) { error = "Name this phone, e.g. Counter phone"; return }
        if (pin.length < 4) { error = "Enter the 4-digit PIN"; return }
        scope.launch {
            busy = true; error = null
            when (val r = graph.devices.approveWithPin(request.secret, approver, pin, name.trim(), branch, use, duration)) {
                is ApiResult.Ok -> r.value.device?.let(onApproved) ?: run { error = r.value.error ?: "Couldn't approve this phone."; pin = "" }
                is ApiResult.Http -> { error = r.message; pin = "" }
                is ApiResult.Network -> error = "No internet connection. Approving a phone needs to be online once."
            }
            busy = false
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Label("Who is approving?")
        Chips(ctx.approvers.map { it.id to "${it.name} · ${ROLE_LABEL[it.role] ?: it.role}" }, approver) { approver = it }
        PtTextField(name, { name = it }, "Name this phone", placeholder = "e.g. Counter phone")
        if (ctx.branches.size > 1) {
            Label("Branch")
            Chips(ctx.branches.map { it.id to it.name }, branch) { branch = it }
        }
        Label("Used as")
        Chips(USES, use) { use = it }
        Label("Approved for")
        Chips(DURATIONS, duration) { duration = it }
        PtTextField(pin, { pin = it.filter(Char::isDigit).take(4) }, "${ctx.approvers.firstOrNull { it.id == approver }?.name ?: "Approver"}'s PIN",
            keyboardType = KeyboardType.NumberPassword, password = true, onDone = ::submit)
        if (error != null) Banner(error!!, Tone.Danger)
        PtButton("Approve this phone", ::submit, Modifier.fillMaxWidth(), loading = busy)
    }
}

@Composable
private fun Label(text: String) = Text(text, style = MaterialTheme.typography.labelLarge)

@Composable
private fun Chips(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        options.forEach { (id, label) -> FilterChip(selected = id == selected, onClick = { onSelect(id) }, label = { Text(label) }) }
    }
}

