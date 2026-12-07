package co.ke.pharmatrack.legacy

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

/**
 * Reads values the Expo app (1.x) saved with expo-secure-store 57, so 2.0 can
 * carry the device token, session cookie and offline PIN verifiers across the
 * update (ADR-022 "Cut-over"). Read-only: nothing here writes or deletes.
 *
 * expo-secure-store's Android format (SecureStoreModule.kt / AESEncryptor.kt):
 *  - SharedPreferences "SecureStore", key "<keychainService>-<key>",
 *    keychainService defaults to "key_v1".
 *  - value = JSON { ct, iv, tlen, scheme:"aes", keystoreAlias,
 *    requireAuthentication, usesKeystoreSuffix }.
 *  - AES-256-GCM key in AndroidKeyStore under "AES/GCM/NoPadding:key_v1",
 *    plus ":keystoreUnauthenticated" when usesKeystoreSuffix is true.
 * The "hybrid" scheme (pre-Android 6) is not supported: minSdk was 24.
 */
object LegacySecureStore {
    private const val PREFS = "SecureStore"
    private const val SERVICE = "key_v1"
    private const val CIPHER = "AES/GCM/NoPadding"

    /** Keys the Expo app stores (apps/mobile/src/lib/device-users.ts, sync/device-key.ts). */
    val KNOWN_KEYS = listOf(
        "pharmatrack_device_token",
        "pharmatrack_cookie",
        "pharmatrack_session_data",
        "pharmatrack_device_users",
    )

    sealed interface Read {
        data object Missing : Read
        data class Value(val value: String) : Read
        data class Unreadable(val reason: String) : Read
    }

    fun read(context: Context, key: String): Read {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("$SERVICE-$key", null) ?: return Read.Missing
        return try {
            val item = JSONObject(raw)
            val scheme = item.optString("scheme")
            if (scheme != "aes") return Read.Unreadable("scheme '$scheme'")
            if (item.optBoolean("requireAuthentication")) return Read.Unreadable("needs biometric auth")
            val alias = if (item.optBoolean("usesKeystoreSuffix")) {
                "$CIPHER:$SERVICE:keystoreUnauthenticated"
            } else {
                "$CIPHER:$SERVICE"
            }
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val entry = keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry
                ?: return Read.Unreadable("no Keystore key '$alias'")
            val tlen = item.getInt("tlen")
            val iv = Base64.decode(item.getString("iv"), Base64.DEFAULT)
            val ct = Base64.decode(item.getString("ct"), Base64.DEFAULT)
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, entry.secretKey, GCMParameterSpec(tlen, iv))
            Read.Value(String(cipher.doFinal(ct), Charsets.UTF_8))
        } catch (e: Exception) {
            Read.Unreadable(e.javaClass.simpleName)
        }
    }
}
