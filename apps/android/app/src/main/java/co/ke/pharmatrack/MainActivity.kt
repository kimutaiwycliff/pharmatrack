package co.ke.pharmatrack

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import co.ke.pharmatrack.designsystem.PharmaTrackTheme
import co.ke.pharmatrack.feature.auth.GoogleCallback
import co.ke.pharmatrack.nav.AppRoot
import co.ke.pharmatrack.nav.RootViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val graph get() = (application as PharmaTrackApp).graph

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        handleDeepLink(intent)
        setContent {
            val theme by graph.prefs.theme.collectAsState("system")
            PharmaTrackTheme(theme) {
                val vm: RootViewModel = viewModel { RootViewModel(graph) }
                AppRoot(graph, vm)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleDeepLink(intent)
    }

    /** Google sign-in comes back as pharmatrack://…?cookie=<Set-Cookie> (Better Auth's Expo proxy). */
    private fun handleDeepLink(intent: Intent?) {
        val uri: Uri = intent?.data ?: return
        if (uri.scheme != "pharmatrack") return
        val cookie = uri.getQueryParameter("cookie")
        lifecycleScope.launch {
            if (cookie.isNullOrBlank()) {
                GoogleCallback.report(false)
            } else {
                graph.auth.completeGoogleSignIn(cookie)
                GoogleCallback.report(true)
            }
        }
        setIntent(Intent(intent).setData(null))
    }
}
