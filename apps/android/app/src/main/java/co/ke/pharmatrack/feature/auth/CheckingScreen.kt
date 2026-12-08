package co.ke.pharmatrack.feature.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.designsystem.Banner
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.PtButton
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.designsystem.Tone

/**
 * "Checking everything" after sign-in and on start. Phase 1 loads the
 * pharmacy context (with an offline copy); Phase 2 adds upload/download of
 * sales and stock, as the Expo app's /checking does.
 */
@Composable
fun CheckingScreen(graph: AppGraph, onDone: (Boolean) -> Unit) {
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    var step by remember { mutableStateOf("Loading your pharmacy…") }
    LaunchedEffect(attempt) {
        error = null
        val s = graph.session.load()
        when {
            s.signedOut -> onDone(false)
            s.me != null -> {
                // The signed-in person is the one selling (staff-session.ts adoptSignedInUser).
                runCatching { adoptSignedInUser(graph) }
                if (graph.store.device() != null) {
                    step = "Uploading sales and downloading changes…"
                    graph.engine.syncNow()
                }
                onDone(true)
            }
            else -> error = s.error
        }
    }
    Column(Modifier.fillMaxSize().padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.lg, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Checking everything", style = MaterialTheme.typography.titleLarge)
        if (error == null) {
            CircularProgressIndicator(color = Pt.colors.green600)
            Text(step, color = Pt.colors.textSecondary, textAlign = TextAlign.Center)
        } else {
            Banner(error!!, Tone.Danger)
            PtButton("Try again", { attempt++ }, Modifier.fillMaxWidth())
            PtButton("Sign out", { onDone(false) }, Modifier.fillMaxWidth(), kind = co.ke.pharmatrack.designsystem.ButtonKind.Secondary)
        }
    }
}

/** Make the signed-in user the current seller: roster details when known, else the session's. */
suspend fun adoptSignedInUser(graph: AppGraph) {
    val user = (graph.auth.session() as? co.ke.pharmatrack.data.net.ApiResult.Ok)?.value?.user ?: return
    graph.online.signedIn(user.id)
    val me = graph.session.state.value.me
    val member = graph.db.roster().get(user.id)
    val perms = member?.let { graph.till.permissionsOf(it) }?.takeIf { it.isNotEmpty() } ?: me?.permissions.orEmpty()
    graph.store.setStaff(co.ke.pharmatrack.data.sync.CurrentStaff(user.id, member?.name ?: user.name ?: "Me", member?.role ?: me?.role ?: "cashier", perms))
}
