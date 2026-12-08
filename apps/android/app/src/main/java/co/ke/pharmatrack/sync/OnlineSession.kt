package co.ke.pharmatrack.sync

import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.repo.SignInOutcome
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps the online session (the server sign-in that online screens use) in step
 * with whoever is selling.
 *
 * A PIN unlock is checked on the phone, so it works offline, but it signs nobody in
 * on the server: when the internet came back the till kept selling (sync uses the
 * phone's device key) while every online screen said "Your sign-in has expired".
 * Now the PIN that unlocked the till is kept in memory (never on disk) and, once the
 * server can be reached, used to sign that same person in online, exactly as the
 * sign-in screen's Till PIN tab does.
 *
 * An online session must never outlive a switch to someone else: when a different
 * person unlocks by PIN and can't be signed in yet, the previous session is ended.
 */
class OnlineSession(private val g: AppGraph) {
    private val mutex = Mutex()
    @Volatile private var pin: Pair<String, String>? = null // staff id → PIN, memory only
    /** Whose online session the cookies hold, when known. */
    @Volatile private var signedInAs: String? = null

    /** The online sign-in screens (email, Till PIN, Google) signed this person in. */
    fun signedIn(userId: String) { signedInAs = userId }

    /** Log out, or nobody selling any more. */
    fun forget() { pin = null; signedInAs = null }

    /** [memberId] unlocked the till with [pinCode] (checked on the phone). */
    fun unlocked(memberId: String, pinCode: String) {
        pin = memberId to pinCode
        if (signedInAs == memberId && g.api.cookies.hasSession()) return
        g.scope.launch {
            if (ensure()) return@launch
            // Still someone else's session on this phone: it must not serve this person.
            if (g.api.cookies.hasSession() && signedInAs != memberId) {
                runCatching { g.auth.signOut() }
                signedInAs = null
                g.session.load()
            }
        }
    }

    /** The internet is back (a sync just worked): sign the seller in if nobody is. */
    fun onReachable() {
        if (g.api.cookies.hasSession() || pin == null) return
        g.scope.launch { ensure() }
    }

    /**
     * Makes sure the person selling is signed in online. True when they are (already,
     * or now): the caller may retry what was refused. False when it can't be done
     * here: their PIN isn't known (e.g. the app restarted offline), no phone number
     * on file, offline, or the server said no.
     */
    suspend fun ensure(): Boolean = mutex.withLock {
        val staff = g.store.staff() ?: return false
        val (id, code) = pin?.takeIf { it.first == staff.id } ?: return false
        val phone = g.db.roster().get(id)?.phone ?: return false
        when (g.auth.signInPin(phone, code)) {
            SignInOutcome.SignedIn -> {
                signedInAs = id
                g.scope.launch { g.session.load() }
                true
            }
            else -> false
        }
    }

    /** A screen asked the seller for their PIN (it was checked on the phone): sign in with it now. */
    suspend fun signInWith(memberId: String, pinCode: String): Boolean { pin = memberId to pinCode; return ensure() }

    /** Whether a PIN for the person selling is in memory (else the screen must ask for it). */
    suspend fun canSignInQuietly(): Boolean = g.store.staff()?.id?.let { it == pin?.first } == true
}
