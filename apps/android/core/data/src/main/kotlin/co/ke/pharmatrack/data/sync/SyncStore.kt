package co.ke.pharmatrack.data.sync

import co.ke.pharmatrack.data.db.KvRow
import co.ke.pharmatrack.data.db.PtDatabase
import co.ke.pharmatrack.domain.sync.ClockAnchors
import co.ke.pharmatrack.domain.sync.OverrideRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** This phone as a registered till. */
@Serializable
data class DeviceInfo(val id: String, val name: String, val code: String, val branchId: String, val branchName: String? = null, val organizationName: String? = null)

@Serializable
data class StoredAnchors(val lastServerTime: Long? = null, val lastDeviceTimeAtSync: Long? = null, val lastSeenDeviceTime: Long? = null, val tampered: Boolean = false) {
    fun toDomain() = ClockAnchors(lastServerTime, lastDeviceTimeAtSync, lastSeenDeviceTime, tampered)
    companion object { fun of(a: ClockAnchors) = StoredAnchors(a.lastServerTime, a.lastDeviceTimeAtSync, a.lastSeenDeviceTime, a.tampered) }
}

@Serializable
data class StoredOverride(val clientId: String, val managerId: String, val managerName: String, val at: Long, val until: Long, val deadline: Long) {
    fun toDomain() = OverrideRecord(clientId, managerId, managerName, at, until, deadline)
}

/** sync_meta: written only after a pull completes (cursor, clock) and a push drained (deadline). */
@Serializable
data class SyncMeta(
    val cursor: String? = null,
    val deadline: Long? = null,
    val lastSyncAt: Long? = null,
    val clock: StoredAnchors = StoredAnchors(),
    val override: StoredOverride? = null,
    val revoked: Boolean = false,
    val subscriptionInactive: Boolean = false,
    /** First-launch import from the 1.x app is done (or there was nothing). */
    val legacyImported: Boolean = false,
    /** When that import ran; the old 1.x database is deleted 30 days later. */
    val legacyImportedAt: Long? = null,
)

/** Who is selling on this phone now (independent of the sign-in session). */
@Serializable
data class CurrentStaff(val id: String, val name: String, val role: String, val permissions: List<String>) {
    fun can(cap: String) = cap in permissions
}

@Serializable
data class BranchInfo(val id: String, val name: String? = null, val address: String? = null, val phone: String? = null)

/** Typed kv rows. Writes inside a caller's transaction are part of it. */
class SyncStore(private val db: PtDatabase) {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private suspend fun <T> read(key: String, s: KSerializer<T>): T? = db.kv().get(key)?.let { runCatching { json.decodeFromString(s, it) }.getOrNull() }
    private suspend fun <T> write(key: String, s: KSerializer<T>, v: T?) = if (v == null) db.kv().delete(key) else db.kv().put(KvRow(key, json.encodeToString(s, v)))
    private fun <T> observe(key: String, s: KSerializer<T>): Flow<T?> = db.kv().observe(key).map { v -> v?.let { runCatching { json.decodeFromString(s, it) }.getOrNull() } }

    suspend fun meta() = read(META, SyncMeta.serializer()) ?: SyncMeta()
    fun observeMeta(): Flow<SyncMeta> = observe(META, SyncMeta.serializer()).map { it ?: SyncMeta() }
    suspend fun updateMeta(f: (SyncMeta) -> SyncMeta) = write(META, SyncMeta.serializer(), f(meta()))

    suspend fun device() = read(DEVICE, DeviceInfo.serializer())
    fun observeDevice() = observe(DEVICE, DeviceInfo.serializer())
    suspend fun setDevice(d: DeviceInfo?) = write(DEVICE, DeviceInfo.serializer(), d)

    suspend fun branch() = read(BRANCH, BranchInfo.serializer())
    suspend fun setBranch(b: BranchInfo) = write(BRANCH, BranchInfo.serializer(), b)

    suspend fun staff() = read(STAFF, CurrentStaff.serializer())
    fun observeStaff() = observe(STAFF, CurrentStaff.serializer())
    suspend fun setStaff(s: CurrentStaff?) = write(STAFF, CurrentStaff.serializer(), s)

    companion object {
        const val META = "sync_meta"
        const val DEVICE = "sync_device"
        const val BRANCH = "sync_branch"
        const val STAFF = "current_staff"
    }
}
