package co.ke.pharmatrack.nav

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.ui.NavDisplay
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.model.DeviceRequest
import co.ke.pharmatrack.designsystem.FullScreenLoading
import co.ke.pharmatrack.feature.auth.CheckingScreen
import co.ke.pharmatrack.feature.auth.DeviceApprovalScreen
import co.ke.pharmatrack.feature.auth.ForgotPasswordScreen
import co.ke.pharmatrack.feature.auth.LoginScreen
import co.ke.pharmatrack.feature.shell.MainShell
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Where the app is as a whole. */
enum class Phase { Starting, ImportFailed, SignedOut, Checking, Ready }

/** Screens on the signed-out side. */
sealed interface AuthRoute {
    data object Login : AuthRoute
    data object ForgotPassword : AuthRoute
    data class Approval(val request: DeviceRequest, val retry: suspend () -> Boolean) : AuthRoute
}

class RootViewModel(private val graph: AppGraph) : ViewModel() {
    private val _phase = MutableStateFlow(Phase.Starting)
    val phase = _phase.asStateFlow()

    private val _importError = MutableStateFlow<String?>(null)
    val importError = _importError.asStateFlow()

    init { start() }

    fun start() = viewModelScope.launch {
            _phase.value = Phase.Starting
            // Sales the 1.x app hasn't uploaded must be in this app before anyone
            // signs in, registers the phone again or sells.
            val imported = graph.importLegacy()
            if (imported is co.ke.pharmatrack.legacy.LegacyImport.Outcome.Failed) {
                _importError.value = imported.reason
                _phase.value = Phase.ImportFailed
                return@launch
            }
            // A 1.x sign-in carries over (same cookie store). A registered phone
            // sells without a session: staff switch by PIN, offline.
            _phase.value = when {
                graph.api.cookies.hasSession() -> Phase.Checking
                graph.store.device() != null -> { graph.session.load(); Phase.Ready }
                else -> Phase.SignedOut
            }
    }

    fun signedIn() { _phase.value = Phase.Checking }

    fun checked(ok: Boolean) = viewModelScope.launch {
        _phase.value = if (ok || graph.store.device() != null) Phase.Ready else Phase.SignedOut
    }

    /** "Sign in as manager" from the till: the phone stays registered. */
    fun requestSignIn() { _phase.value = Phase.SignedOut }

    fun signOut() = viewModelScope.launch {
        graph.auth.signOut()
        graph.online.forget()
        graph.notifier.clearCalls()
        graph.session.clear()
        graph.store.setStaff(null)
        _phase.value = if (graph.store.device() != null) Phase.Ready else Phase.SignedOut
    }
}

@Composable
fun AppRoot(graph: AppGraph, vm: RootViewModel) {
    val phase by vm.phase.collectAsState()
    when (phase) {
        Phase.Starting -> FullScreenLoading()
        Phase.ImportFailed -> ImportFailedScreen(vm.importError.collectAsState().value, onRetry = { vm.start() })
        Phase.SignedOut -> SignedOutFlow(graph, onSignedIn = vm::signedIn)
        Phase.Checking -> CheckingScreen(graph, onDone = vm::checked)
        Phase.Ready -> MainShell(graph, onSignOut = { vm.signOut() }, onSignIn = vm::requestSignIn)
    }
}

@Composable
private fun SignedOutFlow(graph: AppGraph, onSignedIn: () -> Unit) {
    val stack = remember { mutableStateListOf<AuthRoute>(AuthRoute.Login) }
    LaunchedEffect(Unit) { graph.session.clear() }
    NavDisplay(
        backStack = stack,
        onBack = { if (stack.size > 1) stack.removeAt(stack.lastIndex) },
        transitionSpec = { slideInHorizontally { it / 4 } + fadeIn() togetherWith slideOutHorizontally { -it / 8 } + fadeOut() },
        popTransitionSpec = { slideInHorizontally { -it / 8 } + fadeIn() togetherWith slideOutHorizontally { it / 4 } + fadeOut() },
        entryProvider = { route ->
            when (route) {
                AuthRoute.Login -> NavEntry(route) {
                    LoginScreen(
                        graph,
                        onSignedIn = onSignedIn,
                        onForgot = { stack.add(AuthRoute.ForgotPassword) },
                        onNeedsApproval = { req, retry -> stack.add(AuthRoute.Approval(req, retry)) },
                    )
                }
                AuthRoute.ForgotPassword -> NavEntry(route) { ForgotPasswordScreen(graph, onBack = { stack.removeAt(stack.lastIndex) }) }
                is AuthRoute.Approval -> NavEntry(route) {
                    DeviceApprovalScreen(graph, route.request, onBack = { stack.removeAt(stack.lastIndex) }, onApproved = {
                        if (route.retry()) onSignedIn() else stack.removeAt(stack.lastIndex)
                    })
                }
            }
        },
    )
}

/** The 1.x database is on the phone but couldn't be read. Nothing is deleted; the till stays closed until it imports. */
@Composable
private fun ImportFailedScreen(reason: String?, onRetry: () -> Unit) {
    androidx.compose.foundation.layout.Column(
        androidx.compose.ui.Modifier.fillMaxSize().padding(co.ke.pharmatrack.designsystem.Space.xl),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(co.ke.pharmatrack.designsystem.Space.lg, androidx.compose.ui.Alignment.CenterVertically),
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
    ) {
        androidx.compose.material3.Text("Finishing the update", style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
        androidx.compose.material3.Text(
            "PharmaTrack couldn't move this phone's sales from the previous version yet. They are still safe on the phone. Try again. If it keeps happening, contact PharmaTrack support before using this phone to sell — don't uninstall the app.",
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, color = co.ke.pharmatrack.designsystem.Pt.colors.textSecondary,
        )
        reason?.let { androidx.compose.material3.Text("Details: $it", style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = co.ke.pharmatrack.designsystem.Pt.colors.textTertiary, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
        co.ke.pharmatrack.designsystem.PtButton("Try again", onRetry, androidx.compose.ui.Modifier.fillMaxWidth())
    }
}
