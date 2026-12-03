package co.ke.pharmatrack.net

import co.ke.pharmatrack.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Phase 0: proves the network + serialization stack against the live server. */
object HealthCheck {
    private val client = OkHttpClient.Builder()
        .callTimeout(15, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun run(): String = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url("${BuildConfig.API_URL}/api/health")
                .header("x-pt-platform", "android")
                .build()
            client.newCall(request).execute().use { res ->
                val body = res.body.string()
                val parts = runCatching { json.parseToJsonElement(body).jsonObject }
                    .getOrNull()
                    ?.let(::describe)
                    ?: body.take(200)
                "HTTP ${res.code} · $parts"
            }
        } catch (e: Exception) {
            "Failed: ${e.javaClass.simpleName} ${e.message.orEmpty()}"
        }
    }

    private fun describe(obj: JsonObject) = obj.entries.joinToString { (k, v) -> "$k=$v" }
}
