package co.ke.pharmatrack.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import co.ke.pharmatrack.designsystem.Banner
import co.ke.pharmatrack.designsystem.ButtonKind
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.PtButton
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.designsystem.Tone
import kotlinx.coroutines.launch

/** "A new version is ready" with an Update button; checked once when the shell opens. */
@Composable
fun UpdateBanner(updater: Updater, modifier: Modifier = Modifier) {
    val state by updater.state.collectAsState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { updater.check() }
    when (val s = state) {
        is Updater.State.Available -> Banner(
            if (s.required) "This version is too old to keep selling. Update to ${s.manifest.version} now." else "PharmaTrack ${s.manifest.version} is ready to install.",
            if (s.required) Tone.Danger else Tone.Info, modifier.padding(Space.md), Icons.Outlined.SystemUpdate,
        ) { PtButton("Update", { scope.launch { updater.downloadAndInstall(s.manifest) } }, kind = ButtonKind.Ghost) }
        is Updater.State.Downloading -> Column(modifier.fillMaxWidth().padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Banner("Downloading PharmaTrack ${s.manifest.version}…", Tone.Info)
            LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth(), color = Pt.colors.green600)
        }
        is Updater.State.Installing -> Banner("Installing… Android will ask you to confirm.", Tone.Info, modifier.padding(Space.md))
        is Updater.State.Failed -> Banner(s.message, Tone.Danger, modifier.padding(Space.md))
        Updater.State.Idle -> Unit
    }
}
