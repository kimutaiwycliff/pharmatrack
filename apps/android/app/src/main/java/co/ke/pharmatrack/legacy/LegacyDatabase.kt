package co.ke.pharmatrack.legacy

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * The Expo app's SQLite database: expo-sqlite opens "pharmatrack.db" in
 * `filesDir/SQLite/` (SQLiteModule.defaultDatabaseDirectory), in WAL mode.
 *
 * To never touch the original, [snapshot] copies the db + -wal + -shm into
 * the cache and opens the copy (opening a WAL database replays the log, which
 * is a write). The real Phase 5 migration will import from the same snapshot.
 */
object LegacyDatabase {
    fun file(context: Context) = File(context.filesDir, "SQLite/pharmatrack.db")

    fun exists(context: Context) = file(context).isFile

    /** Removes the 1.x database (and its WAL files) — only once its data is long imported. */
    fun delete(context: Context) {
        val f = file(context)
        for (suffix in listOf("", "-wal", "-shm", "-journal")) File(f.path + suffix).delete()
    }

    fun snapshot(context: Context): SQLiteDatabase? {
        val src = file(context)
        if (!src.isFile) return null
        val dir = File(context.cacheDir, "legacy-snapshot").apply { deleteRecursively(); mkdirs() }
        for (suffix in listOf("", "-wal", "-shm")) {
            val f = File(src.path + suffix)
            if (f.isFile) f.copyTo(File(dir, f.name), overwrite = true)
        }
        return SQLiteDatabase.openDatabase(File(dir, src.name).path, null, SQLiteDatabase.OPEN_READWRITE)
    }
}

/** Counts that matter for a safe upgrade: anything not yet on the server. */
data class LegacyDbReport(
    val userVersion: Int,
    val tables: Int,
    val outboxPendingByType: Map<String, Int>,
    val outboxRejected: Int,
    val queuedSalesPending: Int,
    val openLocalShifts: Int,
    val rosterStaff: Int,
    val products: Int,
) {
    val unsyncedTotal get() = outboxPendingByType.values.sum() + queuedSalesPending
}

fun SQLiteDatabase.legacyReport(): LegacyDbReport {
    fun scalar(sql: String): Int = try {
        rawQuery(sql, null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
    } catch (_: Exception) {
        0 // table not there on this install's schema version
    }
    val byType = try {
        rawQuery("SELECT type, COUNT(*) FROM outbox WHERE status = 'pending' GROUP BY type", null).use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0), c.getInt(1)) }
        }
    } catch (_: Exception) {
        emptyMap()
    }
    return LegacyDbReport(
        userVersion = scalar("PRAGMA user_version"),
        tables = scalar("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table'"),
        outboxPendingByType = byType,
        outboxRejected = scalar("SELECT COUNT(*) FROM outbox WHERE status = 'rejected'"),
        queuedSalesPending = scalar("SELECT COUNT(*) FROM queued_sales WHERE status = 'pending'"),
        openLocalShifts = scalar("SELECT COUNT(*) FROM local_shifts WHERE closed_at IS NULL"),
        rosterStaff = scalar("SELECT COUNT(*) FROM roster"),
        products = scalar("SELECT COUNT(*) FROM products"),
    )
}
