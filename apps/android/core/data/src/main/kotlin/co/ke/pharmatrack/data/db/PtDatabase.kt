package co.ke.pharmatrack.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert

/** Small key/value rows (sync cursor, meta) that must change in the same transaction as data. */
@Entity(tableName = "kv")
data class KvRow(@PrimaryKey val key: String, val value: String)

@Dao
interface KvDao {
    @Query("SELECT value FROM kv WHERE `key` = :key")
    suspend fun get(key: String): String?

    @Upsert
    suspend fun put(row: KvRow)
}

@Database(entities = [KvRow::class], version = 1)
abstract class PtDatabase : RoomDatabase() {
    abstract fun kv(): KvDao
}
