package co.ke.pharmatrack.data.sync

import co.ke.pharmatrack.domain.UserMessages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

/** No answer (offline, DNS, TLS, timeout). */
class NetworkError(message: String, val timeout: Boolean) : Exception(message)

/** The server answered with an error. 401 = phone removed, 402 = subscription inactive. */
class SyncHttpError(val status: Int, val code: String?, message: String) : Exception(message) {
    val revoked get() = status == 401
    val subscriptionInactive get() = status == 402
}

/**
 * Sync calls (/api/sync/…) authenticate with the device key only:
 * `Authorization: Device <token>` — no cookie (ADR-016). 30 s limit.
 */
class DeviceApi(private val baseUrl: String, base: OkHttpClient, private val token: () -> String?) {
    private val http = base.newBuilder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).callTimeout(45, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun get(pathAndQuery: String): JsonObject = call(Request.Builder().url(baseUrl + pathAndQuery).get())
    suspend fun post(path: String, body: JsonElement): JsonObject =
        call(Request.Builder().url(baseUrl + path).post(body.toString().toRequestBody("application/json".toMediaType())))

    private suspend fun call(b: Request.Builder): JsonObject = withContext(Dispatchers.IO) {
        val t = token() ?: throw SyncHttpError(401, "device_token_missing", "This phone isn't registered")
        val req = b.header("Authorization", "Device $t").header("Content-Type", "application/json").build()
        val (code, text) = try {
            http.newCall(req).execute().use { it.code to it.body.string() }
        } catch (e: InterruptedIOException) {
            throw NetworkError(UserMessages.TIMEOUT_ERROR, true)
        } catch (e: IOException) {
            throw NetworkError(UserMessages.NETWORK_ERROR, false)
        }
        val obj = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
        if (code !in 200..299) {
            fun s(k: String) = (obj?.get(k) as? JsonPrimitive)?.contentOrNull
            throw SyncHttpError(code, s("code"), UserMessages.httpMessage(code, s("error")))
        }
        obj ?: throw SyncHttpError(code, "bad_body", "The server sent an unreadable answer")
    }
}
