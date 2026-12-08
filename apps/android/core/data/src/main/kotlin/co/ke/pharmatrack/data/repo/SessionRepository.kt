package co.ke.pharmatrack.data.repo

import co.ke.pharmatrack.data.model.Me
import co.ke.pharmatrack.data.net.Api
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.store.AppPrefs
import co.ke.pharmatrack.domain.Access
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The signed-in pharmacy context every screen reads. */
data class SessionState(
    val me: Me? = null,
    /** Branch this phone works on (the person's own, or the one they picked). */
    val branchId: String? = null,
    val loading: Boolean = false,
    /** Showing the last saved copy because the server couldn't be reached. */
    val stale: Boolean = false,
    val error: String? = null,
    /** The server said the session is gone (401): sign in again. */
    val signedOut: Boolean = false,
    /**
     * The pharmacy as last seen online (subscription, plan, contact, receipt), kept after
     * "Log out" so a till unlocked by PIN alone knows them. Null before any sign-in.
     */
    val pharmacy: Me? = null,
) {
    val permissions: List<String> get() = Access.effectivePermissions(null, me?.permissions, me?.role)
    val planCode: String? get() = me?.planCode
    fun can(capability: String) = capability in permissions
    fun hasFeature(feature: String) = Access.hasFeature(planCode, feature)
    val branchName: String? get() = me?.branches?.firstOrNull { it.id == branchId }?.name

    /**
     * trialing/active may use the app; anything else is blocked (SubscriptionGate). A till
     * unlocked by PIN on a phone that never saw the pharmacy online (organizationId "") has
     * no status to go by: it keeps selling, like 1.x offline, until someone signs in.
     */
    val subscriptionOk: Boolean get() = me == null || me.subStatus == "trialing" || me.subStatus == "active" ||
        (me.subStatus == null && me.organizationId.isEmpty())
}

/**
 * Loads GET /api/mobile/me and keeps the last good copy on the phone, so the
 * till still opens with no connection (CLAUDE.md "offline POS must work
 * indefinitely"); a stale copy is marked as such. Concurrent loads share one request.
 */
class SessionRepository(private val api: Api, private val prefs: AppPrefs) {
    private val _state = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = _state.asStateFlow()
    private val mutex = Mutex()

    suspend fun load(): SessionState = mutex.withLock {
        _state.value = _state.value.copy(loading = true, error = null)
        val next = when (val r = api.get("/api/mobile/me", Me.serializer())) {
            is ApiResult.Ok -> {
                val json = api.json.encodeToString(Me.serializer(), r.value)
                prefs.saveMe(json); prefs.savePharmacy(json)
                SessionState(me = r.value, branchId = pickBranch(r.value))
            }
            is ApiResult.Http -> if (r.status == 401) {
                SessionState(signedOut = true, error = r.message)
            } else {
                cached()?.let { SessionState(me = it, branchId = pickBranch(it), stale = true, error = r.message) } ?: SessionState(error = r.message)
            }
            is ApiResult.Network -> cached()?.let { SessionState(me = it, branchId = pickBranch(it), stale = true, error = r.message) } ?: SessionState(error = r.message)
        }
        val out = next.copy(pharmacy = next.me?.takeIf { !next.stale } ?: cachedPharmacy())
        _state.value = out
        out
    }

    suspend fun setBranch(id: String) {
        prefs.setBranchId(id)
        _state.value = _state.value.copy(branchId = id)
    }

    suspend fun clear() {
        prefs.saveMe(null)
        _state.value = SessionState(pharmacy = _state.value.pharmacy ?: cachedPharmacy())
    }

    private suspend fun cachedPharmacy(): Me? = prefs.pharmacy()?.let { runCatching { api.json.decodeFromString(Me.serializer(), it) }.getOrNull() } ?: cached()

    private suspend fun cached(): Me? = prefs.me()?.let { runCatching { api.json.decodeFromString(Me.serializer(), it) }.getOrNull() }

    private suspend fun pickBranch(me: Me): String? {
        if (me.branchLocked) return me.branchId
        val saved = prefs.branchId()
        return saved?.takeIf { id -> me.branches.any { it.id == id } } ?: me.branchId ?: me.branches.firstOrNull()?.id
    }
}
