package co.ke.pharmatrack.legacy

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import co.ke.pharmatrack.data.db.PtDatabase
import co.ke.pharmatrack.data.sync.SyncStore
import co.ke.pharmatrack.print.PrinterSettings
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The cut-over promise (ADR-022): updating from 1.x loses no sale. Builds the
 * Expo app's database exactly as apps/mobile/src/db/database.ts creates it
 * (BASE_SCHEMA tables used here + SYNC_SCHEMA), in WAL mode with the newest
 * rows still in the -wal file, and checks what arrives in the new app.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LegacyImportTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private lateinit var db: PtDatabase
    private lateinit var store: SyncStore
    private val printers = mutableListOf<PrinterSettings>()

    // Copied from apps/mobile/src/db/database.ts (never edited there once shipped).
    private val oldSchema = listOf(
        """CREATE TABLE products (product_id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, brand_name TEXT, generic_name TEXT, strength TEXT, dosage_form TEXT,
           base_unit TEXT NOT NULL, pack_label TEXT, units_per_pack INTEGER NOT NULL, selling_price REAL NOT NULL, cost_price REAL, reorder_level INTEGER NOT NULL,
           is_controlled INTEGER NOT NULL, requires_prescription INTEGER NOT NULL, gtin TEXT, barcode_raw TEXT, category_id TEXT, is_active INTEGER NOT NULL,
           image_url TEXT, max_discount_percent REAL, catalog_id TEXT, stock_on_hand INTEGER NOT NULL, earliest_expiry TEXT, batch_count INTEGER NOT NULL,
           supplier_id TEXT, manufacturer TEXT)""",
        """CREATE TABLE queued_sales (id INTEGER PRIMARY KEY AUTOINCREMENT, offline_reference TEXT NOT NULL UNIQUE, branch_id TEXT NOT NULL, payload TEXT NOT NULL,
           status TEXT NOT NULL, server_response TEXT, error_message TEXT, created_at INTEGER NOT NULL)""",
        "CREATE TABLE kv_store (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)",
        """CREATE TABLE product_pack_sizes (id TEXT PRIMARY KEY NOT NULL, product_id TEXT NOT NULL, label TEXT NOT NULL, unit_count INTEGER NOT NULL DEFAULT 1,
           selling_price_cents INTEGER NOT NULL, cost_price_cents INTEGER, barcode TEXT, is_active INTEGER NOT NULL DEFAULT 1)""",
        "CREATE TABLE receipt_counters (branch_id TEXT NOT NULL, date_key TEXT NOT NULL, last_seq INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (branch_id, date_key))",
        """CREATE TABLE outbox (seq INTEGER PRIMARY KEY AUTOINCREMENT, client_id TEXT NOT NULL UNIQUE, type TEXT NOT NULL, payload TEXT NOT NULL, summary TEXT,
           status TEXT NOT NULL DEFAULT 'pending', error_code TEXT, error_message TEXT, server_id TEXT, flags TEXT, attempts INTEGER NOT NULL DEFAULT 0,
           created_at INTEGER NOT NULL, synced_at INTEGER)""",
        "CREATE TABLE allowances (product_id TEXT PRIMARY KEY NOT NULL, quantity INTEGER NOT NULL DEFAULT 0, reserved_until TEXT, updated_at INTEGER NOT NULL)",
        """CREATE TABLE roster (id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, role TEXT NOT NULL, phone TEXT, branch_id TEXT, is_active INTEGER NOT NULL DEFAULT 1,
           pin_hash TEXT, permissions TEXT NOT NULL DEFAULT '[]', failed_attempts INTEGER NOT NULL DEFAULT 0, locked_until INTEGER, updated_at INTEGER NOT NULL)""",
        """CREATE TABLE local_shifts (client_id TEXT PRIMARY KEY NOT NULL, cashier_id TEXT NOT NULL, cashier_name TEXT, opened_at INTEGER NOT NULL,
           opening_float_cents INTEGER NOT NULL DEFAULT 0, cash_sales_cents INTEGER NOT NULL DEFAULT 0, sales_count INTEGER NOT NULL DEFAULT 0, closed_at INTEGER,
           closing_cash_cents INTEGER, notes TEXT, closed_by TEXT)""",
    )

    private val oldFile get() = LegacyDatabase.file(context)

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, PtDatabase::class.java).allowMainThreadQueries().build()
        store = SyncStore(db)
        oldFile.parentFile!!.mkdirs()
    }

    @After fun tearDown() {
        db.close()
        LegacyDatabase.delete(context)
    }

    /** A 1.x till mid-day: an open shift, two sales not uploaded, one refused, one already synced. */
    private fun writeOldDatabase(extra: (SQLiteDatabase) -> Unit = {}) {
        val o = SQLiteDatabase.openOrCreateDatabase(oldFile, null)
        o.enableWriteAheadLogging()
        oldSchema.forEach(o::execSQL)
        o.execSQL("PRAGMA user_version = 3")
        fun kv(k: String, v: String) = o.execSQL("INSERT INTO kv_store (key, value) VALUES (?, ?)", arrayOf(k, v))
        kv("sync_device", """{"id":"dev-1","name":"Front till","code":"D01","branchId":"br-1","branchName":"Main","organizationName":"Afya Chemist"}""")
        kv("sync_meta", """{"cursor":"c-42","deadline":1765141200000,"lastSyncAt":1765090000000,"clock":{"lastServerTime":1765090000000,"lastDeviceTimeAtSync":1765090000500,"lastSeenDeviceTime":1765095000000,"tampered":false},"override":null,"revoked":false,"subscriptionInactive":false}""")
        kv("current_staff", """{"id":"u-cashier","name":"Mary","role":"cashier","permissions":["pos.sell"]}""")
        kv("payment_methods", """{"cash":true,"mpesa":true,"card":false,"split":true,"credit":false}""")
        kv("printer_settings", """{"target":{"kind":"bluetooth","address":"00:11:22:33:44:55","label":"MTP-II"},"paper":"58mm","autoPrint":true,"openDrawer":false,"copies":1}""")
        fun outbox(id: String, type: String, status: String, at: Long) = o.execSQL(
            "INSERT INTO outbox (client_id, type, payload, summary, status, error_code, error_message, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
            arrayOf<Any?>(id, type, """{"client_id":"$id","type":"$type"}""", "summary $id", status, if (status == "rejected") "stock_short" else null, null, at))
        outbox("shift-a", "shift_open", "synced", 1)
        outbox("sale-1", "sale", "synced", 2)
        outbox("sale-2", "sale", "pending", 3)
        outbox("sale-3", "sale", "rejected", 4)
        outbox("sale-4", "sale", "pending", 5)
        o.execSQL("INSERT INTO local_shifts (client_id, cashier_id, cashier_name, opened_at, opening_float_cents, cash_sales_cents, sales_count) VALUES ('shift-a', 'u-cashier', 'Mary', 1, 200000, 45000, 4)")
        o.execSQL("INSERT INTO receipt_counters (branch_id, date_key, last_seq) VALUES ('device:d01', '261207', 7)")
        o.execSQL("INSERT INTO roster (id, name, role, phone, pin_hash, permissions, failed_attempts, updated_at) VALUES ('u-cashier', 'Mary', 'cashier', '+254712345678', '\$2a\$04\$abc', '[\"pos.sell\"]', 2, 9)")
        o.execSQL("""INSERT INTO products (product_id, name, base_unit, units_per_pack, selling_price, reorder_level, is_controlled, requires_prescription, is_active, stock_on_hand, batch_count)
                     VALUES ('p-1', 'Panadol 500mg', 'tablet', 1, 12.5, 10, 0, 0, 1, 80, 1)""")
        o.execSQL("INSERT INTO product_pack_sizes (id, product_id, label, unit_count, selling_price_cents) VALUES ('pk-1', 'p-1', 'Strip of 10', 10, 12000)")
        extra(o)
        // No checkpoint: like expo-sqlite, the last writes may still be only in pharmatrack.db-wal.
        o.close()
    }

    private fun outboxRows(): List<Triple<String, String, String>> = db.openHelper.readableDatabase.query("SELECT client_id, type, status FROM outbox ORDER BY seq").use { c ->
        buildList { while (c.moveToNext()) add(Triple(c.getString(0), c.getString(1), c.getString(2))) }
    }

    @Test fun everyUnsyncedSaleArrivesInOrder() = runTest {
        writeOldDatabase()
        val r = LegacyImport.runOnce(context, db, store) { printers += it }

        assertEquals(LegacyImport.Outcome.Imported(outbox = 3, olderSales = 0, shifts = 1, products = 1), r)
        // Synced rows stay behind; pending and refused ones keep their order.
        assertEquals(listOf(Triple("sale-2", "sale", "pending"), Triple("sale-3", "sale", "rejected"), Triple("sale-4", "sale", "pending")), outboxRows())

        assertEquals("dev-1", store.device()!!.id)
        assertEquals("D01", store.device()!!.code)
        assertEquals("u-cashier", store.staff()!!.id)
        val meta = store.meta()
        assertEquals("c-42", meta.cursor)
        assertEquals(1765141200000, meta.deadline)
        assertTrue(meta.legacyImported)
        assertNotNull(meta.legacyImportedAt)

        val shift = db.shifts().openFor("u-cashier")!!
        assertEquals(200000L, shift.openingFloatCents)
        assertEquals(45000L, shift.cashSalesCents)
        // The next receipt number continues the 1.x sequence: a reused number would be refused as a duplicate.
        assertEquals(7, db.openHelper.readableDatabase.query("SELECT last_seq FROM receipt_counters WHERE device_code = 'D01' AND date_key = '261207'").use { it.moveToFirst(); it.getInt(0) })
        assertEquals(2, db.openHelper.readableDatabase.query("SELECT failed_attempts FROM roster WHERE id = 'u-cashier'").use { it.moveToFirst(); it.getInt(0) })
        assertEquals(1250L, db.openHelper.readableDatabase.query("SELECT price_cents FROM products WHERE id = 'p-1'").use { it.moveToFirst(); it.getLong(0) })
        assertEquals("58mm", printers.single().paper)
        assertTrue(db.kv().get("payment_methods")!!.contains("\"split\":true"))
    }

    @Test fun runsOnceAndNeverTouchesTheOriginal() = runTest {
        writeOldDatabase()
        val before = oldFile.length() + File(oldFile.path + "-wal").length()
        LegacyImport.runOnce(context, db, store) { }
        assertEquals(LegacyImport.Outcome.Nothing, LegacyImport.runOnce(context, db, store) { })
        assertEquals(3, outboxRows().size)
        assertTrue(oldFile.isFile)
        assertEquals(before, oldFile.length() + File(oldFile.path + "-wal").length())
    }

    @Test fun preSyncQueuedSalesGoToNeedsAttention() = runTest {
        writeOldDatabase { o ->
            o.execSQL("""INSERT INTO queued_sales (offline_reference, branch_id, payload, status, created_at) VALUES ('ref-9', 'br-1', '{"items":[{"product_name":"Amoxil","quantity":2}]}', 'pending', 6)""")
            o.execSQL("""INSERT INTO queued_sales (offline_reference, branch_id, payload, status, created_at) VALUES ('ref-8', 'br-1', '{}', 'synced', 5)""")
        }
        val r = LegacyImport.runOnce(context, db, store) { } as LegacyImport.Outcome.Imported
        assertEquals(1, r.olderSales)
        val row = db.outbox().byClientId("legacy-ref-9")!!
        assertEquals("legacy_sale", row.type)
        assertEquals("rejected", row.status)
        assertEquals("Older sale · 2× Amoxil", row.summary)
    }

    @Test fun queuedSalesAlreadyMovedBy1xAreNotDoubled() = runTest {
        writeOldDatabase { o ->
            o.execSQL("""INSERT INTO queued_sales (offline_reference, branch_id, payload, status, created_at) VALUES ('ref-9', 'br-1', '{}', 'pending', 6)""")
            o.execSQL("INSERT INTO kv_store (key, value) VALUES ('legacy_queue_migrated', 'true')")
        }
        assertEquals(0, (LegacyImport.runOnce(context, db, store) { } as LegacyImport.Outcome.Imported).olderSales)
    }

    @Test fun unreadableDatabaseBlocksInsteadOfStartingFresh() = runTest {
        oldFile.writeText("not a database")
        val r = LegacyImport.runOnce(context, db, store) { }
        assertTrue(r is LegacyImport.Outcome.Failed)
        assertFalse(store.meta().legacyImported)
        assertTrue(oldFile.isFile)
        assertEquals(emptyList<Any>(), outboxRows())
    }

    @Test fun noOldAppMeansNothingToDo() = runTest {
        assertEquals(LegacyImport.Outcome.Nothing, LegacyImport.runOnce(context, db, store) { })
        assertTrue(store.meta().legacyImported)
    }

    @Test fun oldDatabaseIsRemovedAfterThirtyDays() = runTest {
        writeOldDatabase()
        LegacyImport.runOnce(context, db, store) { }
        store.updateMeta { it.copy(legacyImportedAt = System.currentTimeMillis() - 29L * 86_400_000) }
        LegacyImport.runOnce(context, db, store) { }
        assertTrue(oldFile.isFile)
        store.updateMeta { it.copy(legacyImportedAt = System.currentTimeMillis() - 31L * 86_400_000) }
        LegacyImport.runOnce(context, db, store) { }
        assertFalse(oldFile.isFile)
        assertFalse(File(oldFile.path + "-wal").isFile)
    }
}
