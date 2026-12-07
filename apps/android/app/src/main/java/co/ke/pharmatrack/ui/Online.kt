package co.ke.pharmatrack.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
    data class Failed(val message: String, val offline: Boolean) : Load<Nothing>
}

/** Holds a load that re-runs when [keys] change or [reload] is called. */
class Loader<T>(internal val state: MutableState<Load<T>>, private val bump: () -> Unit) {
    val value: Load<T> get() = state.value
    fun reload() = bump()
    /** Replace the shown value after a successful edit, without a reload. */
    fun set(v: T) { state.value = Load.Ready(v) }
}

@Composable
fun <T> rememberLoader(vararg keys: Any?, load: suspend () -> ApiResult<T>): Loader<T> {
    val state = remember { mutableStateOf<Load<T>>(Load.Loading) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(*keys, tick) {
        if (state.value !is Load.Ready) state.value = Load.Loading
        state.value = when (val r = load()) {
            is ApiResult.Ok -> Load.Ready(r.value)
            is ApiResult.Http -> Load.Failed(r.message, false)
            is ApiResult.Network -> Load.Failed(r.message, true)
        }
    }
    return remember(state) { Loader(state) { tick++ } }
}

/** Skeleton while loading, NeedsInternet / error with retry on failure, else [content]. */
@Composable
fun <T> Loaded(loader: Loader<T>, what: String = "This screen", modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    when (val v = loader.value) {
        Load.Loading -> Column(modifier.fillMaxWidth().padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            repeat(6) { Skeleton(Modifier.fillMaxWidth(), height = 56.dp) }
        }
        is Load.Failed -> if (v.offline) NeedsInternet(what, loader::reload, modifier) else ErrorState(v.message, loader::reload, modifier)
        is Load.Ready -> content(v.value)
    }
}

/** A yes/no question before something that can't be undone. */
@Composable
fun Confirm(title: String, message: String, confirm: String, danger: Boolean = false, onConfirm: () -> Unit, onDismiss: () -> Unit) =
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(message) },
        confirmButton = { TextButton({ onDismiss(); onConfirm() }) { Text(confirm, color = if (danger) Pt.colors.red else Pt.colors.green600) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
