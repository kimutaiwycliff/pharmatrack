package co.ke.pharmatrack.data.net

import co.ke.pharmatrack.data.secure.SecretKeys
import co.ke.pharmatrack.data.secure.SecretStore
import co.ke.pharmatrack.domain.UserMessages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/** The outcome of one API call. Screens show [message] as is. */
sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T>

    /** The server answered with an error status. [body] is its JSON, if any. */
    data class Http(val status: Int, override val message: String, val code: String?, val body: JsonObject?) : ApiResult<Nothing>

    /** No answer: offline, DNS, TLS or a timeout. */
    data class Network(override val message: String, val timeout: Boolean) : ApiResult<Nothing>

    val message: String get() = when (this) { is Ok -> ""; is Http -> message; is Network -> message }
}

inline fun <T, R> ApiResult<T>.map(f: (T) -> R): ApiResult<R> = when (this) {
    is ApiResult.Ok -> ApiResult.Ok(f(value))
    is ApiResult.Http -> this
    is ApiResult.Network -> this
}

fun <T> ApiResult<T>.getOrNull(): T? = (this as? ApiResult.Ok)?.value

/**
 * The PharmaTrack API, spoken the way the Expo app speaks it so the server
 * needs no changes (ADR-022):
 *  - the Better Auth session cookie in a Cookie header ([SessionCookies]);
 *  - `expo-origin: pharmatrack://` so Better Auth trusts the app's origin;
 *  - `x-pt-platform: android` and this phone's device key in `x-pt-device` (ADR-018).
 * Requests time out after 20 s (60 s for uploads), like the Expo app.
 */
class Api(
    val baseUrl: String,
    private val secrets: SecretStore,
    val cookies: SessionCookies,
    appVersion: String,
    client: OkHttpClient? = null,
) {
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

    val http: OkHttpClient = (client ?: OkHttpClient()).newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .addInterceptor(Interceptor { chain ->
            val b = chain.request().newBuilder()
                .header("x-pt-platform", "android")
                .header("x-pt-app-version", appVersion)
                .header("expo-origin", ORIGIN)
            secrets.get(SecretKeys.DEVICE_TOKEN)?.let { b.header("x-pt-device", it) }
            cookies.header()?.let { b.header("Cookie", it) }
            val res = chain.proceed(b.build())
            res.headers("Set-Cookie").takeIf { it.isNotEmpty() }?.let(cookies::absorb)
            res
        })
        .build()

    /**
     * Called when a request is refused with 401 (nobody signed in online, or the session
     * ended): signs whoever is selling in again if it can, and says whether to retry.
     * Never called for /api/auth/ requests, and at most once per request.
     */
    @Volatile var reauth: (suspend () -> Boolean)? = null

    fun deviceToken(): String? = secrets.get(SecretKeys.DEVICE_TOKEN)
    fun setDeviceToken(token: String?) = if (token == null) secrets.remove(SecretKeys.DEVICE_TOKEN) else secrets.put(SecretKeys.DEVICE_TOKEN, token)

    suspend fun <T> get(path: String, serializer: KSerializer<T>): ApiResult<T> = call(Request.Builder().url(baseUrl + path).get().build(), serializer)

    suspend fun <T> send(method: String, path: String, body: JsonElement?, serializer: KSerializer<T>, headers: Map<String, String> = emptyMap()): ApiResult<T> {
        val rb = (body?.toString() ?: "{}").toRequestBody(JSON)
        val req = Request.Builder().url(baseUrl + path).method(method, rb)
        headers.forEach { (k, v) -> req.header(k, v) }
        return call(req.build(), serializer)
    }

    suspend fun <T> call(request: Request, serializer: KSerializer<T>): ApiResult<T> {
        val first = attempt(request, serializer)
        if (first !is ApiResult.Http || first.status != 401 || request.url.encodedPath.startsWith("/api/auth/")) return first
        val again = runCatching { reauth?.invoke() == true }.getOrDefault(false)
        return if (again) attempt(request, serializer) else first
    }

    private suspend fun <T> attempt(request: Request, serializer: KSerializer<T>): ApiResult<T> = withContext(Dispatchers.IO) {
        try {
            http.newCall(request).await().use { res ->
                val text = res.body.string()
                if (res.isSuccessful) {
                    val value = if (text.isBlank()) json.decodeFromString(serializer, "{}") else json.decodeFromString(serializer, text)
                    ApiResult.Ok(value)
                } else {
                    val obj = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
                    errorOf(res.code, obj)
                }
            }
        } catch (e: InterruptedIOException) {
            ApiResult.Network(UserMessages.TIMEOUT_ERROR, timeout = true)
        } catch (e: IOException) {
            ApiResult.Network(UserMessages.NETWORK_ERROR, timeout = false)
        } catch (e: kotlinx.serialization.SerializationException) {
            ApiResult.Http(200, UserMessages.SERVER_ERROR, "BAD_RESPONSE", null)
        }
    }

    companion object {
        const val ORIGIN = "pharmatrack://"
        val JSON = "application/json".toMediaType()

        /** Better Auth puts { code, message }; our routes put { error }. */
        fun errorOf(status: Int, body: JsonObject?): ApiResult.Http {
            fun s(k: String) = (body?.get(k) as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
            val text = s("error") ?: s("message")
            return ApiResult.Http(status, UserMessages.httpMessage(status, text), s("code"), body)
        }
    }
}

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) = cont.resume(response) { _, r, _ -> r.close() }
        override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}

/** A string field of an error body, e.g. `code` or `error`. */
fun JsonObject?.str(key: String): String? = (this?.get(key) as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
@Suppress("unused") private fun JsonElement.text() = jsonPrimitive.contentOrNull
