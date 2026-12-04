package co.ke.pharmatrack.feature.auth

import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.R
import co.ke.pharmatrack.data.model.DeviceRequest
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.repo.SignInOutcome
import co.ke.pharmatrack.designsystem.Banner
import co.ke.pharmatrack.designsystem.ButtonKind
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.PtButton
import co.ke.pharmatrack.designsystem.PtTextField
import co.ke.pharmatrack.designsystem.Segmented
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.designsystem.Tone
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LoginState(
    val busy: Boolean = false,
    val googleBusy: Boolean = false,
    val error: String? = null,
    val captchaOpen: Boolean = false,
)

class LoginViewModel(private val graph: AppGraph) : ViewModel() {
    val state = MutableStateFlow(LoginState())
    private var pendingEmail: Pair<String, String>? = null
    private var onOutcome: ((SignInOutcome) -> Unit)? = null

    private fun attempt(block: suspend () -> SignInOutcome) = viewModelScope.launch {
        state.update { it.copy(busy = true, error = null) }
        val out = block()
        state.update {
            it.copy(busy = false, error = (out as? SignInOutcome.Failed)?.message, captchaOpen = out is SignInOutcome.NeedsCaptcha)
        }
        if (out !is SignInOutcome.NeedsCaptcha) onOutcome?.invoke(out)
    }

    fun signInPin(phone: String, pin: String, done: (SignInOutcome) -> Unit) {
        onOutcome = done
        attempt { graph.auth.signInPin(phone, pin) }
    }

    fun signInEmail(email: String, password: String, done: (SignInOutcome) -> Unit) {
        onOutcome = done
        pendingEmail = email to password
        attempt { graph.auth.signInEmail(email, password, null) }
    }

    /** The Turnstile sheet answered: a token, or null when the server has no check configured. */
    fun captchaResult(token: String?) {
        state.update { it.copy(captchaOpen = false) }
        val (email, password) = pendingEmail ?: return
        attempt {
            val out = graph.auth.signInEmail(email, password, token)
            if (out is SignInOutcome.NeedsCaptcha) SignInOutcome.Failed("The security check didn't go through. Please try again.") else out
        }
    }

    fun captchaDismissed() = state.update { it.copy(captchaOpen = false, error = "Complete the security check to sign in, or use Google or your till PIN.") }

    fun googleUrl(open: (String) -> Unit) = viewModelScope.launch {
        state.update { it.copy(googleBusy = true, error = null) }
        when (val r = graph.auth.googleSignInUrl()) {
            is ApiResult.Ok -> open(r.value)
            else -> state.update { it.copy(error = r.message) }
        }
        state.update { it.copy(googleBusy = false) }
    }

    fun error(message: String?) = state.update { it.copy(error = message) }
}

@Composable
fun LoginScreen(
    graph: AppGraph,
    onSignedIn: () -> Unit,
    onForgot: () -> Unit,
    onNeedsApproval: (DeviceRequest, suspend () -> Boolean) -> Unit,
) {
    val vm: LoginViewModel = viewModel { LoginViewModel(graph) }
    val s by vm.state.collectAsState()
    val context = LocalContext.current
    var mode by rememberSaveable { mutableStateOf(0) } // 0 = till PIN, 1 = email
    var phone by rememberSaveable { mutableStateOf("") }
    var pin by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    val c = Pt.colors

    // Google: the browser tab comes back through MainActivity's deep link.
    LaunchedEffect(Unit) {
        GoogleCallback.results.collect { ok -> if (ok) onSignedIn() else vm.error("Couldn't sign in with Google. Try again, or use your till PIN.") }
    }

    fun handle(out: SignInOutcome, retry: suspend () -> SignInOutcome) {
        when (out) {
            SignInOutcome.SignedIn -> onSignedIn()
            is SignInOutcome.NeedsApproval -> onNeedsApproval(out.request) { retry() == SignInOutcome.SignedIn }
            else -> Unit
        }
    }

    fun submit() {
        if (mode == 0) {
            if (phone.isBlank() || pin.length < 4) { vm.error("Enter your phone number and 4-digit PIN"); return }
            val (p, n) = phone to pin
            vm.signInPin(p, n) { out -> if (out !is SignInOutcome.SignedIn) pin = ""; handle(out) { graph.auth.signInPin(p, n) } }
        } else {
            if (email.isBlank() || password.isEmpty()) { vm.error("Enter your email and password"); return }
            val (e, pw) = email to password
            // A retry after device approval reuses the security check already passed.
            vm.signInEmail(e, pw) { out -> handle(out) { graph.auth.signInEmail(e, pw, null) } }
        }
    }

    Box(Modifier.fillMaxSize().systemBarsPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 440.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(Space.xl),
            verticalArrangement = Arrangement.spacedBy(Space.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(88.dp))
            Text("PharmaTrack", style = MaterialTheme.typography.displaySmall, modifier = Modifier.semantics { heading() })
            Text(
                if (mode == 0) "Sign in with your phone number and till PIN" else "Sign in with your email and password",
                color = c.textSecondary, textAlign = TextAlign.Center,
            )
            Segmented(listOf("Till PIN", "Email"), mode, { mode = it; vm.error(null) }, Modifier.fillMaxWidth())

            AnimatedContent(mode, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "form") { m ->
                Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
                    if (m == 0) {
                        PtTextField(phone, { phone = it }, "Phone number", placeholder = "07XX XXX XXX", keyboardType = KeyboardType.Phone)
                        PtTextField(
                            pin, { v -> pin = v.filter(Char::isDigit).take(4); if (pin.length == 4 && phone.isNotBlank()) submit() },
                            "Till PIN", keyboardType = KeyboardType.NumberPassword, password = true, imeAction = ImeAction.Go, onDone = ::submit,
                        )
                    } else {
                        PtTextField(email, { email = it }, "Email", keyboardType = KeyboardType.Email)
                        PtTextField(password, { password = it }, "Password", password = true, imeAction = ImeAction.Go, onDone = ::submit)
                        PtButton("Forgot password?", onForgot, kind = ButtonKind.Ghost)
                    }
                }
            }

            if (s.error != null) Banner(s.error!!, Tone.Danger)
            PtButton("Sign in", ::submit, Modifier.fillMaxWidth(), loading = s.busy, large = true)

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                HorizontalDivider(Modifier.weight(1f), color = c.border)
                Text("or", color = c.textTertiary, style = MaterialTheme.typography.bodySmall)
                HorizontalDivider(Modifier.weight(1f), color = c.border)
            }
            PtButton("Continue with Google", {
                vm.googleUrl { url -> CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, Uri.parse(url)) }
            }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, loading = s.googleBusy)
        }
    }

    if (s.captchaOpen) {
        CaptchaSheet(baseUrl = graph.api.baseUrl, onResult = vm::captchaResult, onDismiss = vm::captchaDismissed)
    }
}
