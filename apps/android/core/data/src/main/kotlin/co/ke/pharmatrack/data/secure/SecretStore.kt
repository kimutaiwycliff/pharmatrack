package co.ke.pharmatrack.data.secure

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Small secrets: the session cookie, this phone's device key, PIN verifiers. */
interface SecretStore {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun remove(key: String)
}

/**
 * Secrets in the same format the Expo app (1.x) used with expo-secure-store
 * 57, so after the update to 2.0 the phone keeps its sign-in and device key
 * with no migration step (ADR-022 "Cut-over"):
 *  - SharedPreferences "SecureStore", key "key_v1-<name>";
 *  - value JSON { ct, iv, tlen, scheme:"aes", keystoreAlias:"key_v1",
 *    requireAuthentication:false, usesKeystoreSuffix:true };
 *  - AES-256-GCM key in AndroidKeyStore "AES/GCM/NoPadding:key_v1:keystoreUnauthenticated"
 *    (older items without the suffix use "AES/GCM/NoPadding:key_v1").
 * Unreadable values (e.g. the key was wiped by a restore) read as missing.
 */
class KeystoreSecretStore(context: Context) : SecretStore {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val keyStore: KeyStore by lazy { KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) } }

    @Synchronized
    override fun get(key: String): String? {
        val raw = prefs.getString("$SERVICE-$key", null) ?: return null
        return try {
            val item = JSONObject(raw)
            if (item.optString("scheme", "aes") != "aes" || item.optBoolean("requireAuthentication")) return null
            val alias = if (item.optBoolean("usesKeystoreSuffix")) ALIAS else BASE_ALIAS
            val entry = keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry ?: return null
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, entry.secretKey, GCMParameterSpec(item.getInt("tlen"), Base64.decode(item.getString("iv"), Base64.DEFAULT)))
            String(cipher.doFinal(Base64.decode(item.getString("ct"), Base64.DEFAULT)), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    override fun put(key: String, value: String) {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val spec = cipher.parameters.getParameterSpec(GCMParameterSpec::class.java)
        val ct = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val item = JSONObject()
            .put("ct", Base64.encodeToString(ct, Base64.NO_WRAP))
            .put("iv", Base64.encodeToString(spec.iv, Base64.NO_WRAP))
            .put("tlen", spec.tLen)
            .put("scheme", "aes")
            .put("usesKeystoreSuffix", true)
            .put("keystoreAlias", SERVICE)
            .put("requireAuthentication", false)
        prefs.edit().putString("$SERVICE-$key", item.toString()).commit()
    }

    @Synchronized
    override fun remove(key: String) {
        prefs.edit().remove("$SERVICE-$key").commit()
    }

    private fun secretKey(): SecretKey {
        (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setUserAuthenticationRequired(false)
                .build(),
        )
        return gen.generateKey()
    }

    private companion object {
        const val PREFS = "SecureStore"
        const val SERVICE = "key_v1"
        const val CIPHER = "AES/GCM/NoPadding"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val BASE_ALIAS = "$CIPHER:$SERVICE"
        const val ALIAS = "$BASE_ALIAS:keystoreUnauthenticated"
    }
}

/** For tests. */
class InMemorySecretStore : SecretStore {
    private val map = mutableMapOf<String, String>()
    override fun get(key: String) = synchronized(map) { map[key] }
    override fun put(key: String, value: String) { synchronized(map) { map[key] = value } }
    override fun remove(key: String) { synchronized(map) { map.remove(key) } }
}

/** Secret names shared with the Expo app (apps/mobile). */
object SecretKeys {
    const val COOKIE = "pharmatrack_cookie"
    const val SESSION_DATA = "pharmatrack_session_data"
    const val DEVICE_TOKEN = "pharmatrack_device_token"
    const val DEVICE_USERS = "pharmatrack_device_users"
}
