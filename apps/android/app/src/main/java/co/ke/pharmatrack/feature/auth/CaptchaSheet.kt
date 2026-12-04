package co.ke.pharmatrack.feature.auth

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import co.ke.pharmatrack.designsystem.Banner
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.Radius
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.designsystem.Tone
import org.json.JSONObject

/**
 * Email sign-in is guarded by Cloudflare Turnstile, which only runs on
 * pharmatrack.co.ke itself, so the app shows the site's own check page
 * (apps/web/app/app-captcha) and receives the token through the same
 * `ReactNativeWebView.postMessage` bridge the Expo app used. PIN and Google
 * sign-in never need it.
 */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptchaSheet(baseUrl: String, onResult: (String?) -> Unit, onDismiss: () -> Unit) {
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    val c = Pt.colors
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = Space.xl).navigationBarsPadding().padding(bottom = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Text("Security check", style = MaterialTheme.typography.titleMedium)
            Text("Tick the box to confirm you're not a robot, then we'll sign you in.", color = c.textSecondary)
            Box(Modifier.fillMaxWidth().height(260.dp).border(1.dp, c.border, RoundedCornerShape(Radius.lg)), contentAlignment = Alignment.Center) {
                AndroidView(factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        setBackgroundColor(0)
                        addJavascriptInterface(object {
                            @JavascriptInterface
                            fun postMessage(message: String) {
                                val msg = runCatching { JSONObject(message) }.getOrNull() ?: return
                                if (msg.optString("type") != "pt-captcha") return
                                val token = msg.optString("token").takeIf { it.isNotEmpty() && it != "null" }
                                post {
                                    when {
                                        token != null -> onResult(token)
                                        msg.optString("reason") == "disabled" -> onResult(null)
                                        // "expired": the widget shows itself again; wait for a new token.
                                    }
                                }
                            }
                        }, "ReactNativeWebView")
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) { loading = false }
                            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                                if (request?.isForMainFrame == true) failed = true
                            }
                        }
                        loadUrl("$baseUrl/app-captcha")
                    }
                }, modifier = Modifier.fillMaxWidth().height(258.dp))
                if (loading && !failed) CircularProgressIndicator(color = c.green600)
            }
            if (failed) Banner("Couldn't load the security check. Check your internet connection, or sign in with Google or your till PIN.", Tone.Danger)
        }
    }
}
