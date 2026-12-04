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
    LaunchedEffect(attempt) {
        error = null
        val s = graph.session.load()
        when {
            s.signedOut -> onDone(false)
            s.me != null -> onDone(true) // fresh or an offline copy: the till still opens
            else -> error = s.error
        }
    }
    Column(Modifier.fillMaxSize().padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.lg, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Checking everything", style = MaterialTheme.typography.titleLarge)
        if (error == null) {
            CircularProgressIndicator(color = Pt.colors.green600)
            Text("Loading your pharmacy…", color = Pt.colors.textSecondary, textAlign = TextAlign.Center)
        } else {
            Banner(error!!, Tone.Danger)
            PtButton("Try again", { attempt++ }, Modifier.fillMaxWidth())
            PtButton("Sign out", { onDone(false) }, Modifier.fillMaxWidth(), kind = co.ke.pharmatrack.designsystem.ButtonKind.Secondary)
        }
    }
}
