package co.ke.pharmatrack.feature.auth

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * Google sign-in returns to the app at pharmatrack://…?cookie=… (the server's
 * Expo authorization proxy). MainActivity stores the cookie and reports here;
 * the login screen is listening.
 */
object GoogleCallback {
    private val _results = MutableSharedFlow<Boolean>(extraBufferCapacity = 1)
    val results: SharedFlow<Boolean> = _results
    fun report(ok: Boolean) { _results.tryEmit(ok) }
}
