package co.ke.pharmatrack.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import co.ke.pharmatrack.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

/**
 * The native app's own updater (ADR-022: no more Expo OTA). CI publishes
 * android/native/latest.json next to the APK on dl.pharmatrack.co.ke:
 *   { "version": "2.0.1", "versionCode": 104, "apkKey": "android/native/v2.0.1/pharmatrack.apk",
 *     "sha256": "…", "minVersionCode": 100, "notes": "…" }
 * A newer versionCode is offered; below minVersionCode the update is required.
 * The download is checked against sha256 before Android's installer sees it,
 * and Android itself refuses an APK not signed with the same key.
 */
class Updater(private val context: Context, private val http: OkHttpClient, private val baseUrl: String = RELEASES, private val channel: suspend () -> String = { "stable" }) {
    @Serializable
    data class Manifest(
        val version: String,
        val versionCode: Int,
        val apkKey: String,
        val sha256: String,
        val minVersionCode: Int? = null,
        val notes: String? = null,
    )

    sealed interface State {
        data object Idle : State
        data class Available(val manifest: Manifest, val required: Boolean) : State
        data class Downloading(val manifest: Manifest, val progress: Float) : State
        data class Installing(val manifest: Manifest) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state = _state.asStateFlow()
    private val json = Json { ignoreUnknownKeys = true }

    private fun fetch(path: String): Manifest? = runCatching {
        http.newCall(Request.Builder().url("$baseUrl/$path").header("Cache-Control", "no-cache").build()).execute().use { r ->
            if (!r.isSuccessful) null else json.decodeFromString(Manifest.serializer(), r.body.string())
        }
    }.getOrNull()

    suspend fun check(): State = withContext(Dispatchers.IO) {
        // Beta phones take whichever is newer, so they never fall behind stable.
        val stable = fetch(MANIFEST)
        val m = if (channel() == "beta") listOfNotNull(stable, fetch(BETA_MANIFEST)).maxByOrNull { it.versionCode } else stable
        val next = if (m != null && m.versionCode > BuildConfig.VERSION_CODE) {
            State.Available(m, required = (m.minVersionCode ?: 0) > BuildConfig.VERSION_CODE)
        } else State.Idle
        if (_state.value !is State.Downloading && _state.value !is State.Installing) _state.value = next
        next
    }

    suspend fun downloadAndInstall(m: Manifest) = withContext(Dispatchers.IO) {
        _state.value = State.Downloading(m, 0f)
        val file = File(context.cacheDir, "update.apk")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            http.newCall(Request.Builder().url("$baseUrl/${m.apkKey}").build()).execute().use { r ->
                if (!r.isSuccessful) error("download failed (${r.code})")
                val total = r.body.contentLength().takeIf { it > 0 } ?: -1L
                r.body.byteStream().use { input ->
                    file.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n); digest.update(buf, 0, n); done += n
                            if (total > 0) _state.value = State.Downloading(m, done.toFloat() / total)
                        }
                    }
                }
            }
            val hex = digest.digest().joinToString("") { "%02x".format(it) }
            if (!hex.equals(m.sha256, ignoreCase = true)) error("the download was damaged")
            _state.value = State.Installing(m)
            install(file)
        } catch (e: Exception) {
            file.delete()
            _state.value = State.Failed("Couldn't update: ${e.message ?: "try again"}. Check your connection and try again.")
        }
    }

    private fun install(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("pharmatrack.apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; session.fsync(out) }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(context, id, Intent(context, InstallResultReceiver::class.java), flags)
            session.commit(pi.intentSender)
        }
    }

    companion object {
        const val RELEASES = "https://dl.pharmatrack.co.ke"
        const val MANIFEST = "android/native/latest.json"
        const val BETA_MANIFEST = "android/native/beta.json"
    }
}

/** Android asks the person to confirm the install (or reports an error). */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else intent.getParcelableExtra(Intent.EXTRA_INTENT))
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let(context::startActivity)
            }
            else -> Unit // success restarts the app; a failure leaves the old version running
        }
    }
}
