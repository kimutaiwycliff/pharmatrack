package co.ke.pharmatrack.legacy

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * Phase 0 go/no-go check, run after installing this build OVER the Expo app on
 * a test phone. Reports only presence, lengths and counts, never secret values,
 * so the result is safe to screenshot and share.
 */
data class UpgradeReport(
    val firstInstallTime: Long,
    val lastUpdateTime: Long,
    val installedOverOldApp: Boolean,
    val secureStore: List<Pair<String, String>>,
    val database: LegacyDbReport?,
    val databaseError: String?,
)

object UpgradeProbe {
    fun run(context: Context): UpgradeReport {
        val info = if (Build.VERSION.SDK_INT >= 33) {
            context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0)
        }
        val secure = LegacySecureStore.KNOWN_KEYS.map { key ->
            key to when (val r = LegacySecureStore.read(context, key)) {
                LegacySecureStore.Read.Missing -> "not found"
                is LegacySecureStore.Read.Value -> "readable (${r.value.length} chars)"
                is LegacySecureStore.Read.Unreadable -> "UNREADABLE: ${r.reason}"
            }
        }
        var db: LegacyDbReport? = null
        var dbError: String? = null
        try {
            LegacyDatabase.snapshot(context)?.use { db = it.legacyReport() }
                ?: run { dbError = "no old database on this phone" }
        } catch (e: Exception) {
            dbError = "${e.javaClass.simpleName}: ${e.message}"
        }
        return UpgradeReport(
            firstInstallTime = info.firstInstallTime,
            lastUpdateTime = info.lastUpdateTime,
            // An in-place update keeps the original install time.
            installedOverOldApp = info.firstInstallTime < info.lastUpdateTime && LegacyDatabase.exists(context),
            secureStore = secure,
            database = db,
            databaseError = dbError,
        )
    }
}
