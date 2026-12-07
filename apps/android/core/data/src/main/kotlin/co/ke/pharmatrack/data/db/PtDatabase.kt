package co.ke.pharmatrack.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

// The till's local data (ADR-022 Phase 2): a mirror of the branch catalogue,
// the staff roster, local shifts, receipt counters and the outbox of writes
// waiting to upload. Money is integer cents (ADR-008); times are epoch ms.

@Entity(tableName = "kv")
data class KvRow(@PrimaryKey val key: String, val value: String)

@Entity(tableName = "products", indices = [Index("gtin"), Index("barcode_raw"), Index("is_active")])
data class ProductEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: String,
    val name: String,
    @ColumnInfo(name = "brand_name") val brandName: String?,
    @ColumnInfo(name = "generic_name") val genericName: String?,
    val strength: String?,
    @ColumnInfo(name = "dosage_form") val dosageForm: String?,
    @ColumnInfo(name = "base_unit") val baseUnit: String,
    @ColumnInfo(name = "pack_label") val packLabel: String?,
    @ColumnInfo(name = "units_per_pack") val unitsPerPack: Int,
    /** Per base unit, cents. */
    @ColumnInfo(name = "price_cents") val priceCents: Long,
    @ColumnInfo(name = "max_discount_percent") val maxDiscountPercent: Double?,
    val gtin: String?,
    @ColumnInfo(name = "barcode_raw") val barcodeRaw: String?,
    @ColumnInfo(name = "category_id") val categoryId: String?,
    @ColumnInfo(name = "image_url") val imageUrl: String?,
    @ColumnInfo(name = "is_controlled") val isControlled: Boolean,
    @ColumnInfo(name = "requires_prescription") val requiresPrescription: Boolean,
    @ColumnInfo(name = "is_active") val isActive: Boolean,
    /** Server branch stock minus this phone's unsynced sales (ADR-023). */
    @ColumnInfo(name = "stock_on_hand") val stockOnHand: Int = 0,
    @ColumnInfo(name = "earliest_expiry") val earliestExpiry: String? = null,
    @ColumnInfo(name = "updated_at") val updatedAt: String? = null,
)

/** Full-text search over names, kept in step with `products` by Room. */
@Fts4(contentEntity = ProductEntity::class)
@Entity(tableName = "products_fts")
data class ProductFts(val name: String, @ColumnInfo(name = "brand_name") val brandName: String?, @ColumnInfo(name = "generic_name") val genericName: String?)

@Entity(tableName = "pack_sizes", indices = [Index("product_id"), Index("barcode")])
data class PackSizeEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "product_id") val productId: String,
    val label: String,
    @ColumnInfo(name = "unit_count") val unitCount: Int,
    @ColumnInfo(name = "price_cents") val priceCents: Long,
    val barcode: String?,
    @ColumnInfo(name = "is_active") val isActive: Boolean,
)

@Entity(tableName = "categories")
data class CategoryEntity(@PrimaryKey val id: String, @ColumnInfo(name = "parent_id") val parentId: String?, val name: String)

@Entity(tableName = "roster")
data class RosterEntity(
    @PrimaryKey val id: String,
    val name: String,
    val role: String,
    val phone: String?,
    @ColumnInfo(name = "branch_id") val branchId: String?,
    @ColumnInfo(name = "is_active") val isActive: Boolean,
    /** Server bcrypt hash; checked on the phone for offline PIN switching. */
    @ColumnInfo(name = "pin_hash") val pinHash: String?,
    /** JSON array of capabilities. */
    val permissions: String,
    @ColumnInfo(name = "failed_attempts") val failedAttempts: Int = 0,
    @ColumnInfo(name = "locked_until") val lockedUntil: Long? = null,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Entity(tableName = "outbox", indices = [Index(value = ["client_id"], unique = true), Index(value = ["status", "seq"])])
data class OutboxEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    @ColumnInfo(name = "client_id") val clientId: String,
    /** sale | shift_open | shift_close | override | legacy_sale */
    val type: String,
    /** The push item JSON, exactly as sent. */
    val payload: String,
    val summary: String,
    /** pending | synced | rejected | dismissed */
    val status: String = "pending",
    @ColumnInfo(name = "error_code") val errorCode: String? = null,
    @ColumnInfo(name = "error_message") val errorMessage: String? = null,
    @ColumnInfo(name = "server_id") val serverId: String? = null,
    val flags: String? = null,
    val attempts: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "synced_at") val syncedAt: Long? = null,
)

@Entity(tableName = "local_shifts", indices = [Index("cashier_id", "closed_at")])
data class LocalShiftEntity(
    @PrimaryKey @ColumnInfo(name = "client_id") val clientId: String,
    @ColumnInfo(name = "cashier_id") val cashierId: String,
    @ColumnInfo(name = "cashier_name") val cashierName: String?,
    @ColumnInfo(name = "opened_at") val openedAt: Long,
    @ColumnInfo(name = "opening_float_cents") val openingFloatCents: Long,
    @ColumnInfo(name = "cash_sales_cents") val cashSalesCents: Long = 0,
    @ColumnInfo(name = "sales_count") val salesCount: Int = 0,
    @ColumnInfo(name = "closed_at") val closedAt: Long? = null,
    @ColumnInfo(name = "closing_cash_cents") val closingCashCents: Long? = null,
    val notes: String? = null,
    @ColumnInfo(name = "closed_by") val closedBy: String? = null,
)

/** Daily receipt sequence per device code; never reset (a reused number is lost as a "duplicate"). */
@Entity(tableName = "receipt_counters", primaryKeys = ["device_code", "date_key"])
data class ReceiptCounterEntity(
    @ColumnInfo(name = "device_code") val deviceCode: String,
    @ColumnInfo(name = "date_key") val dateKey: String,
    @ColumnInfo(name = "last_seq") val lastSeq: Int,
)

@Dao
interface KvDao {
    @Query("SELECT value FROM kv WHERE `key` = :key") suspend fun get(key: String): String?
    @Query("SELECT value FROM kv WHERE `key` = :key") fun observe(key: String): Flow<String?>
    @Upsert suspend fun put(row: KvRow)
    @Query("DELETE FROM kv WHERE `key` = :key") suspend fun delete(key: String)
}

/** A product as the till lists it. */
data class ProductRow(
    val id: String, val name: String, @ColumnInfo(name = "brand_name") val brandName: String?, @ColumnInfo(name = "generic_name") val genericName: String?,
    val strength: String?, @ColumnInfo(name = "dosage_form") val dosageForm: String?, @ColumnInfo(name = "base_unit") val baseUnit: String,
    @ColumnInfo(name = "price_cents") val priceCents: Long, @ColumnInfo(name = "max_discount_percent") val maxDiscountPercent: Double?,
    @ColumnInfo(name = "is_controlled") val isControlled: Boolean, @ColumnInfo(name = "requires_prescription") val requiresPrescription: Boolean,
    @ColumnInfo(name = "stock_on_hand") val stockOnHand: Int, @ColumnInfo(name = "earliest_expiry") val earliestExpiry: String?,
    val gtin: String?, @ColumnInfo(name = "barcode_raw") val barcodeRaw: String?,
)

@Dao
interface CatalogDao {
    @Upsert suspend fun upsertProducts(rows: List<ProductEntity>)
    @Upsert suspend fun upsertPacks(rows: List<PackSizeEntity>)
    @Upsert suspend fun upsertCategories(rows: List<CategoryEntity>)

    @Query("SELECT * FROM products WHERE id IN (:ids)") suspend fun productsByIds(ids: List<String>): List<ProductEntity>
    @Query("SELECT * FROM products WHERE id = :id") suspend fun product(id: String): ProductEntity?
    @Query("DELETE FROM products WHERE id IN (:ids)") suspend fun deleteProducts(ids: List<String>)
    @Query("DELETE FROM pack_sizes WHERE product_id IN (:ids)") suspend fun deletePacksOf(ids: List<String>)
    @Query("DELETE FROM pack_sizes WHERE id IN (:ids)") suspend fun deletePacks(ids: List<String>)
    @Query("DELETE FROM categories WHERE id IN (:ids)") suspend fun deleteCategories(ids: List<String>)
    @Query("SELECT id FROM products") suspend fun productIds(): List<String>
    @Query("SELECT id FROM pack_sizes") suspend fun packIds(): List<String>
    @Query("SELECT id FROM categories") suspend fun categoryIds(): List<String>

    @Query("UPDATE products SET stock_on_hand = :stock, earliest_expiry = :expiry WHERE id = :id AND (stock_on_hand != :stock OR earliest_expiry IS NOT :expiry)")
    suspend fun setStock(id: String, stock: Int, expiry: String?)
    @Query("UPDATE products SET stock_on_hand = 0, earliest_expiry = NULL WHERE id NOT IN (:keep) AND (stock_on_hand != 0 OR earliest_expiry IS NOT NULL)")
    suspend fun zeroStockExcept(keep: List<String>)
    @Query("UPDATE products SET stock_on_hand = 0, earliest_expiry = NULL WHERE stock_on_hand != 0 OR earliest_expiry IS NOT NULL")
    suspend fun zeroAllStock()
    @Query("UPDATE products SET stock_on_hand = stock_on_hand - :qty WHERE id = :id") suspend fun decrementStock(id: String, qty: Int)

    /** Name/brand/generic search (FTS prefix match), active products first by name. */
    @Query("""SELECT p.id, p.name, p.brand_name, p.generic_name, p.strength, p.dosage_form, p.base_unit, p.price_cents, p.max_discount_percent,
        p.is_controlled, p.requires_prescription, p.stock_on_hand, p.earliest_expiry, p.gtin, p.barcode_raw
        FROM products p JOIN products_fts f ON f.rowid = p.rowid
        WHERE products_fts MATCH :match AND p.is_active = 1 ORDER BY (p.stock_on_hand > 0) DESC, p.name LIMIT :limit""")
    suspend fun search(match: String, limit: Int = 40): List<ProductRow>

    @Query("""SELECT id, name, brand_name, generic_name, strength, dosage_form, base_unit, price_cents, max_discount_percent,
        is_controlled, requires_prescription, stock_on_hand, earliest_expiry, gtin, barcode_raw
        FROM products WHERE is_active = 1 AND (gtin IN (:codes) OR barcode_raw IN (:codes)) LIMIT 1""")
    suspend fun byBarcode(codes: List<String>): ProductRow?

    @Query("SELECT * FROM pack_sizes WHERE product_id = :productId AND is_active = 1 ORDER BY unit_count")
    suspend fun packsFor(productId: String): List<PackSizeEntity>
    @Query("SELECT * FROM pack_sizes WHERE barcode IN (:codes) AND is_active = 1 LIMIT 1") suspend fun packByBarcode(codes: List<String>): PackSizeEntity?

    @Query("SELECT COUNT(*) FROM products") suspend fun productCount(): Int

    @androidx.room.RawQuery suspend fun searchRaw(q: androidx.sqlite.db.SupportSQLiteQuery): List<ProductRow>
    @Query("SELECT payload FROM outbox WHERE type = 'sale' ORDER BY seq DESC LIMIT :limit") suspend fun recentSalePayloads(limit: Int): List<String>
}

@Dao
interface RosterDao {
    @Query("SELECT * FROM roster ORDER BY name") suspend fun all(): List<RosterEntity>
    @Query("SELECT * FROM roster ORDER BY name") fun observeAll(): Flow<List<RosterEntity>>
    @Query("SELECT * FROM roster WHERE id = :id") suspend fun get(id: String): RosterEntity?
    @Upsert suspend fun upsert(rows: List<RosterEntity>)
    @Query("DELETE FROM roster WHERE id NOT IN (:keep)") suspend fun deleteExcept(keep: List<String>)
    @Query("DELETE FROM roster") suspend fun deleteAll()
    @Query("DELETE FROM roster WHERE id IN (:ids)") suspend fun delete(ids: List<String>)
    @Query("UPDATE roster SET failed_attempts = :failed, locked_until = :until WHERE id = :id") suspend fun setLockout(id: String, failed: Int, until: Long?)
}

data class OutboxCounts(val pending: Int, @ColumnInfo(name = "pending_sales") val pendingSales: Int, @ColumnInfo(name = "pending_closes") val pendingCloses: Int, val rejected: Int)

@Dao
interface OutboxDao {
    @androidx.room.Insert suspend fun insert(row: OutboxEntity): Long
    @Query("SELECT * FROM outbox WHERE status = 'pending' ORDER BY seq LIMIT :limit") suspend fun pending(limit: Int): List<OutboxEntity>
    @Query("SELECT * FROM outbox WHERE status = 'pending' ORDER BY seq LIMIT :limit") fun observePending(limit: Int): Flow<List<OutboxEntity>>
    @Query("SELECT * FROM outbox WHERE status = 'rejected' ORDER BY seq DESC LIMIT :limit") fun observeRejected(limit: Int): Flow<List<OutboxEntity>>
    @Query("SELECT client_id FROM outbox WHERE type = 'shift_open' AND status IN ('rejected','dismissed')") suspend fun refusedShiftIds(): List<String>
    @Query("SELECT payload FROM outbox WHERE status = 'pending' AND type = 'sale'") suspend fun pendingSalePayloads(): List<String>
    @Query("UPDATE outbox SET attempts = attempts + 1 WHERE seq IN (:seqs)") suspend fun bumpAttempts(seqs: List<Long>)
    @Query("UPDATE outbox SET status = 'synced', server_id = :serverId, flags = :flags, error_code = NULL, error_message = NULL, synced_at = :at WHERE seq = :seq")
    suspend fun markSynced(seq: Long, serverId: String?, flags: String?, at: Long)
    @Query("UPDATE outbox SET status = 'rejected', error_code = :code, error_message = :message WHERE seq = :seq") suspend fun markRejected(seq: Long, code: String, message: String)
    @Query("UPDATE outbox SET error_code = :code, error_message = :message WHERE seq = :seq") suspend fun note(seq: Long, code: String, message: String)
    @Query("UPDATE outbox SET status = 'dismissed' WHERE seq = :seq AND status = 'rejected'") suspend fun dismiss(seq: Long)
    @Query("""SELECT SUM(status = 'pending') AS pending, SUM(status = 'pending' AND type = 'sale') AS pending_sales,
        SUM(status = 'pending' AND type = 'shift_close') AS pending_closes, SUM(status = 'rejected') AS rejected FROM outbox""")
    fun observeCounts(): Flow<OutboxCounts?>
    @Query("""SELECT SUM(status = 'pending') AS pending, SUM(status = 'pending' AND type = 'sale') AS pending_sales,
        SUM(status = 'pending' AND type = 'shift_close') AS pending_closes, SUM(status = 'rejected') AS rejected FROM outbox""")
    suspend fun counts(): OutboxCounts?
    @Query("SELECT * FROM outbox WHERE type = 'sale' AND status != 'dismissed' ORDER BY seq DESC LIMIT :limit") fun observeSales(limit: Int): Flow<List<OutboxEntity>>
    @Query("SELECT * FROM outbox WHERE client_id = :clientId") suspend fun byClientId(clientId: String): OutboxEntity?
}

@Dao
interface ShiftDao {
    @androidx.room.Insert suspend fun insert(s: LocalShiftEntity)
    @Query("SELECT * FROM local_shifts WHERE cashier_id = :cashierId AND closed_at IS NULL ORDER BY opened_at DESC LIMIT 1") suspend fun openFor(cashierId: String): LocalShiftEntity?
    @Query("SELECT * FROM local_shifts WHERE cashier_id = :cashierId AND closed_at IS NULL ORDER BY opened_at DESC LIMIT 1") fun observeOpenFor(cashierId: String): Flow<LocalShiftEntity?>
    @Query("SELECT * FROM local_shifts WHERE closed_at IS NULL ORDER BY opened_at") fun observeOpen(): Flow<List<LocalShiftEntity>>
    @Query("SELECT * FROM local_shifts WHERE client_id = :id") suspend fun get(id: String): LocalShiftEntity?
    @Query("UPDATE local_shifts SET cash_sales_cents = cash_sales_cents + :cash, sales_count = sales_count + 1 WHERE client_id = :id") suspend fun addSale(id: String, cash: Long)
    /** Cash taken outside a sale (a debtor's repayment): it's in this drawer at close. */
    @Query("UPDATE local_shifts SET cash_sales_cents = cash_sales_cents + :cash WHERE client_id = :id") suspend fun addCash(id: String, cash: Long)
    @Query("UPDATE local_shifts SET closed_at = :at, closing_cash_cents = :cash, notes = :notes, closed_by = :by WHERE client_id = :id AND closed_at IS NULL")
    suspend fun close(id: String, at: Long, cash: Long?, notes: String?, by: String?): Int
    @Query("SELECT * FROM local_shifts ORDER BY opened_at DESC LIMIT :limit") fun observeRecent(limit: Int): Flow<List<LocalShiftEntity>>
}

@Dao
interface ReceiptCounterDao {
    @Query("SELECT last_seq FROM receipt_counters WHERE device_code = :code AND date_key = :date") suspend fun last(code: String, date: String): Int?
    @Upsert suspend fun put(row: ReceiptCounterEntity)
}

@Database(
    entities = [KvRow::class, ProductEntity::class, ProductFts::class, PackSizeEntity::class, CategoryEntity::class, RosterEntity::class,
        OutboxEntity::class, LocalShiftEntity::class, ReceiptCounterEntity::class],
    version = 1,
)
abstract class PtDatabase : RoomDatabase() {
    abstract fun kv(): KvDao
    abstract fun catalog(): CatalogDao
    abstract fun roster(): RosterDao
    abstract fun outbox(): OutboxDao
    abstract fun shifts(): ShiftDao
    abstract fun receipts(): ReceiptCounterDao
}
