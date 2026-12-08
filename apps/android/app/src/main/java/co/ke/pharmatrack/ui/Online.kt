package co.ke.pharmatrack.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.launch
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.designsystem.ErrorState
import co.ke.pharmatrack.designsystem.NeedsInternet
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.Skeleton
import co.ke.pharmatrack.designsystem.Space

/** One online load: loading, its value, or the problem (offline / server). */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
    /** [signIn]: refused because nobody is signed in online (a till unlocked by PIN offline). */
    data class Failed(val message: String, val offline: Boolean, val signIn: Boolean = false) : Load<Nothing>
}

/** Holds a load that re-runs when [keys] change or [reload] is called. */
class Loader<T>(internal val state: MutableState<Load<T>>, private val busy: MutableState<Boolean>, private val bump: () -> Unit) {
    val value: Load<T> get() = state.value
    /** Loading again while the last result is still on screen (pull to refresh). */
    val refreshing: Boolean get() = busy.value && state.value is Load.Ready
    fun reload() = bump()
    /** Replace the shown value after a successful edit, without a reload. */
    fun set(v: T) { state.value = Load.Ready(v) }
}

@Composable
fun <T> rememberLoader(vararg keys: Any?, load: suspend () -> ApiResult<T>): Loader<T> {
    val state = remember { mutableStateOf<Load<T>>(Load.Loading) }
    val busy = remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(*keys, tick) {
        if (state.value !is Load.Ready) state.value = Load.Loading
        busy.value = true
        try {
            state.value = when (val r = load()) {
                is ApiResult.Ok -> Load.Ready(r.value)
                is ApiResult.Http -> Load.Failed(r.message, false, signIn = r.status == 401)
                is ApiResult.Network -> Load.Failed(r.message, true)
            }
        } finally { busy.value = false }
    }
    return remember(state) { Loader(state, busy) { tick++ } }
}

/** Pull down to load again (Dashboard, Inventory, Sales history, Appointments). */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun Refreshable(refreshing: Boolean, onRefresh: () -> Unit, modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(refreshing, onRefresh, modifier, content = content)
}

/** Skeleton while loading, NeedsInternet / error with retry on failure, else [content]. */
@Composable
fun <T> Loaded(loader: Loader<T>, what: String = "This screen", modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    when (val v = loader.value) {
        Load.Loading -> Column(modifier.fillMaxWidth().padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            repeat(6) { Skeleton(Modifier.fillMaxWidth(), height = 56.dp) }
        }
        is Load.Failed -> when {
            v.offline -> NeedsInternet(what, loader::reload, modifier)
            v.signIn -> SignInToOpen(what, loader::reload, modifier)
            else -> ErrorState(v.message, loader::reload, modifier)
        }
        is Load.Ready -> content(v.value)
    }
}

/** A yes/no question before something that can't be undone. */
@Composable
fun Confirm(title: String, message: String, confirm: String, danger: Boolean = false, onConfirm: () -> Unit, onDismiss: () -> Unit, cancel: String = "Cancel") =
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(message) },
        confirmButton = { TextButton({ onDismiss(); onConfirm() }) { Text(confirm, color = if (danger) Pt.colors.red else Pt.colors.green600) } },
        dismissButton = { TextButton(onDismiss) { Text(cancel) } })

/**
 * An online screen refused because the till was unlocked by PIN offline and the app
 * no longer has that PIN (it restarted): ask for it once, sign in online, reload.
 */
@Composable
private fun SignInToOpen(what: String, reload: () -> Unit, modifier: Modifier = Modifier) {
    val g = co.ke.pharmatrack.LocalGraph.current
    val staff: co.ke.pharmatrack.data.sync.CurrentStaff? by g.store.observeStaff().collectAsState(null)
    var asking by remember { mutableStateOf(false) }
    co.ke.pharmatrack.designsystem.EmptyState(
        "Enter your PIN to open this",
        "$what needs you signed in online. Selling works without it; your PIN signs you in now that the internet is back.",
        androidx.compose.material.icons.Icons.Outlined.Lock,
        staff?.let { { co.ke.pharmatrack.designsystem.PtButton("Enter PIN", { asking = true }) } },
        modifier,
    )
    val s = staff
    if (asking && s != null) PinSignInDialog(s.id, s.name, onDone = { asking = false; reload() }, onDismiss = { asking = false })
}

@Composable
private fun PinSignInDialog(memberId: String, name: String, onDone: () -> Unit, onDismiss: () -> Unit) {
    val g = co.ke.pharmatrack.LocalGraph.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("PIN for $name") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(Space.md), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
            co.ke.pharmatrack.designsystem.PinDots(4, pin.length, error != null)
            error?.let { Text(it, color = Pt.colors.red) }
            co.ke.pharmatrack.designsystem.NumberPad(onDigit = { d ->
                if (busy || pin.length >= 4) return@NumberPad
                pin += d; error = null
                if (pin.length == 4) scope.launch {
                    busy = true
                    try {
                        g.till.verifyPin(memberId, pin)
                        if (g.online.signInWith(memberId, pin)) onDone()
                        else { error = "Couldn't sign in online. Check the internet and try again."; pin = "" }
                    } catch (e: co.ke.pharmatrack.data.sync.TillError) { error = e.message; pin = "" }
                    busy = false
                }
            }, onBackspace = { pin = pin.dropLast(1) })
        }
    }, confirmButton = {}, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}
