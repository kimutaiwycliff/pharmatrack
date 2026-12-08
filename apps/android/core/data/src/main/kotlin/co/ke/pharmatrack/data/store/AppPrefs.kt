package co.ke.pharmatrack.data.store

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore("pharmatrack")

/** Non-secret settings (DataStore): cached session, chosen branch, theme, device. */
class AppPrefs(private val context: Context) {
    private object K {
        val ME = stringPreferencesKey("me")
        val BRANCH = stringPreferencesKey("branch_id")
        val THEME = stringPreferencesKey("theme")
        val UPDATE_CHANNEL = stringPreferencesKey("update_channel")
        val DEVICE = stringPreferencesKey("device")
        val PHARMACY = stringPreferencesKey("pharmacy")
    }

    private suspend fun get(key: Preferences.Key<String>) = context.dataStore.data.first()[key]
    private suspend fun set(key: Preferences.Key<String>, value: String?) {
        context.dataStore.edit { if (value == null) it.remove(key) else it[key] = value }
    }

    suspend fun me() = get(K.ME)
    suspend fun saveMe(json: String?) = set(K.ME, json)

    /** The last /me this phone saw, kept through "Log out": the pharmacy's plan and subscription for PIN-only selling. */
    suspend fun pharmacy() = get(K.PHARMACY)
    suspend fun savePharmacy(json: String) = set(K.PHARMACY, json)
    suspend fun branchId() = get(K.BRANCH)
    suspend fun setBranchId(id: String?) = set(K.BRANCH, id)

    /** "light", "dark" or "system". */
    val theme: Flow<String> = context.dataStore.data.map { it[K.THEME] ?: "system" }
    suspend fun setTheme(value: String) = set(K.THEME, value)

    /** "stable" or "beta": beta phones also get test releases (android/native/beta.json) first. */
    val updateChannel: Flow<String> = context.dataStore.data.map { it[K.UPDATE_CHANNEL] ?: "stable" }
    suspend fun setUpdateChannel(value: String) = set(K.UPDATE_CHANNEL, value)

    /** This phone as a registered till (ApprovedDevice JSON), until sync owns it. */
    suspend fun device() = get(K.DEVICE)
    suspend fun saveDevice(json: String?) = set(K.DEVICE, json)
}
