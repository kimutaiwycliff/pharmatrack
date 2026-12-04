package co.ke.pharmatrack.data.net

import co.ke.pharmatrack.data.secure.SecretKeys
import co.ke.pharmatrack.data.secure.SecretStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * The Better Auth session cookies, kept like @better-auth/expo keeps them so
 * a 1.x sign-in survives the update: SecretStore "pharmatrack_cookie" holds
 * JSON { "<name>": { value, expires: ISO|null } }. Every request sends them
 * as one Cookie header; any Set-Cookie for a Better Auth cookie updates them.
 */
class SessionCookies(private val secrets: SecretStore, private val now: () -> Instant = Instant::now) {
    @Serializable
    data class Stored(val value: String, val expires: String? = null)

    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    fun header(): String? {
        val live = read().filter { (_, c) -> !expired(c) }
        return live.entries.joinToString("; ") { "${it.key}=${it.value.value}" }.ifEmpty { null }
    }

    /** The value of the stored Better Auth cookie whose name ends with ".<suffix>". */
    fun value(suffix: String): String? = read().entries.firstOrNull { it.key.endsWith(".$suffix") && !expired(it.value) }?.value?.value

    /** True when a session token is stored (it may still be rejected by the server). */
    fun hasSession(): Boolean = read().keys.any { it.endsWith("session_token") }

    /** Apply Set-Cookie headers (one per element, or several joined by ", "). */
    @Synchronized
    fun absorb(setCookieHeaders: List<String>) {
        val parsed = setCookieHeaders.flatMap(::splitSetCookie).mapNotNull(::parse).filter { isBetterAuth(it.name) }
        if (parsed.isEmpty()) return
        val map = read().toMutableMap()
        for (c in parsed) {
            val expires = c.maxAge?.let { now().plusSeconds(it) } ?: c.expires
            if ((c.maxAge != null && c.maxAge <= 0) || (expires != null && !expires.isAfter(now()))) {
                map.remove(c.name)
            } else {
                map[c.name] = Stored(c.value, expires?.toString())
            }
        }
        write(map)
    }

    @Synchronized
    fun clear() {
        secrets.remove(SecretKeys.COOKIE)
        secrets.remove(SecretKeys.SESSION_DATA)
    }

    private fun expired(c: Stored): Boolean =
        c.expires?.let { runCatching { Instant.parse(it) }.getOrNull() }?.let { !it.isAfter(now()) } ?: false

    private fun read(): Map<String, Stored> =
        secrets.get(SecretKeys.COOKIE)?.let { runCatching { json.decodeFromString<Map<String, Stored>>(it) }.getOrNull() } ?: emptyMap()

    private fun write(map: Map<String, Stored>) = secrets.put(SecretKeys.COOKIE, json.encodeToString(map))

    private data class Parsed(val name: String, val value: String, val maxAge: Long?, val expires: Instant?)

    private fun parse(header: String): Parsed? {
        val parts = header.split(';').map { it.trim() }
        val nv = parts.firstOrNull()?.split('=', limit = 2) ?: return null
        if (nv.size != 2 || nv[0].isBlank()) return null
        var maxAge: Long? = null
        var expires: Instant? = null
        for (attr in parts.drop(1)) {
            val (k, v) = attr.split('=', limit = 2).let { it[0].trim().lowercase() to it.getOrNull(1)?.trim() }
            when (k) {
                "max-age" -> maxAge = v?.toLongOrNull()
                "expires" -> expires = v?.let { runCatching { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }.getOrNull() }
            }
        }
        return Parsed(nv[0].trim(), nv[1].trim(), maxAge, expires)
    }

    companion object {
        private const val PREFIX = "better-auth"

        fun isBetterAuth(name: String): Boolean = name.removePrefix("__Secure-").removePrefix("__Host-").startsWith("$PREFIX.")

        /** Splits a combined Set-Cookie value on commas that start a new cookie (not the one inside Expires). */
        fun splitSetCookie(header: String): List<String> =
            header.split(Regex(",(?=\\s*[^;,=\\s]+=)")).map { it.trim() }.filter { it.isNotEmpty() }
    }
}
