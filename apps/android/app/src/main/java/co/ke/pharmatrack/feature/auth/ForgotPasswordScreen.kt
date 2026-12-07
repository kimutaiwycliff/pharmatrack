package co.ke.pharmatrack.feature.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.designsystem.Banner
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.PtButton
import co.ke.pharmatrack.designsystem.PtTextField
import co.ke.pharmatrack.designsystem.PtTopBar
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.designsystem.Tone
import kotlinx.coroutines.launch

@Composable
fun ForgotPasswordScreen(graph: AppGraph, onBack: () -> Unit) {
    var email by rememberSaveable { mutableStateOf("") }
    var busy by rememberSaveable { mutableStateOf(false) }
    var sent by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun send() {
        if (!email.contains('@')) { error = "Enter the email you sign in with"; return }
        scope.launch {
            busy = true; error = null
            when (val r = graph.auth.requestPasswordReset(email)) {
                is ApiResult.Ok -> sent = true
                else -> error = r.message
            }
            busy = false
        }
    }

    Scaffold(topBar = { PtTopBar("Reset password", onBack) }, containerColor = Pt.colors.bg) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding().padding(Space.xl).widthIn(max = 440.dp),
            verticalArrangement = Arrangement.spacedBy(Space.lg),
        ) {
            if (sent) {
                Banner("If an account uses $email, we've emailed it a link to set a new password. Open it on any device, then sign in here.", Tone.Success)
                PtButton("Back to sign in", onBack, Modifier.fillMaxWidth())
            } else {
                Text("Enter your email and we'll send you a link to set a new password.", color = Pt.colors.textSecondary)
                PtTextField(email, { email = it }, "Email", keyboardType = KeyboardType.Email, imeAction = ImeAction.Send, onDone = ::send)
                if (error != null) Banner(error!!, Tone.Danger)
                PtButton("Send reset link", ::send, Modifier.fillMaxWidth(), loading = busy)
            }
        }
    }
}
