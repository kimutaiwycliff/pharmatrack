package co.ke.pharmatrack.data.repo

import co.ke.pharmatrack.data.model.DeviceRequest
import co.ke.pharmatrack.data.model.Empty
import co.ke.pharmatrack.data.model.GetSession
import co.ke.pharmatrack.data.model.SignInResponse
import co.ke.pharmatrack.data.net.Api
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.net.str
import co.ke.pharmatrack.domain.Phone
import co.ke.pharmatrack.domain.UserMessages
import co.ke.pharmatrack.domain.UserMessages.SignInKind
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.net.URLEncoder

/** What a sign-in attempt led to. */
sealed interface SignInOutcome {
    data object SignedIn : SignInOutcome
    /** The pharmacy only allows approved devices: show the approval code. */
    data class NeedsApproval(val request: DeviceRequest) : SignInOutcome
    /** Email sign-in needs the Turnstile check (or the token failed). */
    data object NeedsCaptcha : SignInOutcome
    data class Failed(val message: String) : SignInOutcome
}

/**
 * Better Auth sign-in, as the Expo app does it (apps/mobile/src/lib/auth-client.ts):
 * email + password (+ Turnstile token), phone + till PIN, Google through a
 * browser tab, sign-out and password reset. The session cookie is stored by
 * [Api] from the answers' Set-Cookie headers.
 */
class AuthRepository(private val api: Api) {
    suspend fun signInEmail(email: String, password: String, captchaToken: String?): SignInOutcome {
        val body = buildJsonObject { put("email", email.trim()); put("password", password) }
        val headers = captchaToken?.let { mapOf("x-captcha-response" to it) } ?: emptyMap()
        return outcome(api.send("POST", "/api/auth/sign-in/email", body, SignInResponse.serializer(), headers), SignInKind.EMAIL)
    }

    suspend fun signInPin(phone: String, pin: String): SignInOutcome {
        val body = buildJsonObject { put("phone", Phone.normalizeKe(phone)); put("pin", pin) }
        return outcome(api.send("POST", "/api/auth/sign-in/pin", body, SignInResponse.serializer()), SignInKind.PIN)
    }

    /** Step 1 of Google sign-in: the URL to open in a browser tab (the server's Expo proxy). */
    suspend fun googleSignInUrl(callbackPath: String = "/checking"): ApiResult<String> {
        val body = buildJsonObject {
            put("provider", "google")
            put("callbackURL", "pharmatrack://$callbackPath")
        }
        return when (val r = api.send("POST", "/api/auth/sign-in/social", body, SignInResponse.serializer())) {
            is ApiResult.Ok -> {
                val url = r.value.url ?: return ApiResult.Http(200, UserMessages.SERVER_ERROR, null, null)
                var q = "authorizationURL=" + URLEncoder.encode(url, "UTF-8")
                // The proxy checks the OAuth state cookie the sign-in answer just set.
                api.cookies.value("oauth_state")?.let { q += "&oauthState=" + URLEncoder.encode(it, "UTF-8") }
                ApiResult.Ok("${api.baseUrl}/api/auth/expo-authorization-proxy?$q")
            }
            is ApiResult.Http -> r
            is ApiResult.Network -> r
        }
    }

    /** Step 2: the app was reopened at pharmatrack://…?cookie=… — keep that session. */
    fun completeGoogleSignIn(cookieParam: String) = api.cookies.absorb(listOf(cookieParam))

    suspend fun session(): ApiResult<GetSession> = api.get("/api/auth/get-session", GetSession.serializer())

    suspend fun signOut() {
        // Offline sign-out still clears this phone's session.
        runCatching { api.send("POST", "/api/auth/sign-out", buildJsonObject { }, Empty.serializer()) }
        api.cookies.clear()
    }

    suspend fun requestPasswordReset(email: String): ApiResult<Empty> {
        val body = buildJsonObject {
            put("email", email.trim())
            put("redirectTo", "${api.baseUrl}/auth/set-password")
        }
        return api.send("POST", "/api/auth/request-password-reset", body, Empty.serializer())
    }

    private fun outcome(r: ApiResult<SignInResponse>, kind: SignInKind): SignInOutcome = when (r) {
        is ApiResult.Ok -> SignInOutcome.SignedIn
        is ApiResult.Network -> SignInOutcome.Failed(r.message)
        is ApiResult.Http -> {
            val code = r.code.orEmpty()
            val request = r.body?.get("request")?.let { runCatching { api.json.decodeFromJsonElement<DeviceRequest>(it.jsonObject) }.getOrNull() }
            when {
                code == "DEVICE_NOT_APPROVED" && request != null -> SignInOutcome.NeedsApproval(request)
                kind == SignInKind.EMAIL && isCaptchaFailure(code, r.body.str("message")) -> SignInOutcome.NeedsCaptcha
                else -> SignInOutcome.Failed(UserMessages.signInError(r.status, code, r.body.str("message"), kind))
            }
        }
    }

    private fun isCaptchaFailure(code: String, message: String?) = Regex("captcha", RegexOption.IGNORE_CASE).containsMatchIn("$code ${message.orEmpty()}")
}
