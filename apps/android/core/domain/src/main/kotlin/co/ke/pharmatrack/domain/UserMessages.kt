package co.ke.pharmatrack.domain

/**
 * One place that turns a failure into a sentence a cashier can act on
 * (port of apps/mobile/src/lib/errors.ts and auth-errors.ts). The server's own
 * `{ error }` text is shown for 4xx answers when it reads like a sentence;
 * codes, stack traces and developer text become plain messages.
 */
object UserMessages {
    const val NETWORK_ERROR = "Could not reach the server. Check your internet connection and try again."
    const val TIMEOUT_ERROR = "The server is taking too long to answer. Check your connection and try again."
    const val SESSION_EXPIRED = "Your session has expired. Please sign in again."
    const val NO_PERMISSION = "You don't have permission to do this. Ask the owner or a manager."
    const val SERVER_ERROR = "The server ran into a problem. Please try again in a moment."
    const val GENERIC_ERROR = "Something went wrong. Please try again."
    const val LOCAL_ERROR = "Something went wrong on this phone. Please try again — if it keeps happening, restart the app."

    const val WRONG_EMAIL_PASSWORD = "Wrong email or password. Check them and try again."
    const val WRONG_PHONE_PIN = "Wrong phone number or PIN. Check them and try again."
    const val TOO_MANY_ATTEMPTS = "Too many sign-in attempts. Wait a minute and try again."

    private val GENERIC_HTTP = Regex("^(unauthori[sz]ed|forbidden|not found|bad request|internal server error)\\.?$", RegexOption.IGNORE_CASE)
    private val LOCAL = Regex("sqlite|constraint failed|no such (table|column)|database is locked", RegexOption.IGNORE_CASE)

    /** Message for a non-OK HTTP answer, preferring the server's own text where it's meant for people. */
    fun httpMessage(status: Int, serverText: String?): String {
        val text = serverText?.trim().orEmpty()
        val human = text.isNotEmpty() && looksHuman(text) && !GENERIC_HTTP.matches(text)
        return when {
            status == 401 -> if (human) text else SESSION_EXPIRED
            status == 403 -> if (human) text else NO_PERMISSION
            status == 404 -> if (human) text else "That item no longer exists. Go back and refresh."
            status == 408 || status == 504 -> TIMEOUT_ERROR
            status == 429 -> if (human) text else "Too many attempts. Wait a minute and try again."
            status >= 500 -> SERVER_ERROR
            else -> if (human) text else GENERIC_ERROR
        }
    }

    enum class SignInKind { EMAIL, PIN }

    /** Message for a refused sign-in (the server answered with an error). */
    fun signInError(status: Int?, code: String?, message: String?, kind: SignInKind): String {
        val wrong = if (kind == SignInKind.EMAIL) WRONG_EMAIL_PASSWORD else WRONG_PHONE_PIN
        val c = code.orEmpty().uppercase()
        val s = status ?: 0
        val m = message.orEmpty()
        return when {
            s == 429 -> TOO_MANY_ATTEMPTS
            c == "EMAIL_NOT_VERIFIED" -> "This email isn't verified yet. Open the link we emailed you, then sign in."
            c == "BANNED_USER" || Regex("banned", RegexOption.IGNORE_CASE).containsMatchIn(m) ->
                "This account has been switched off. Ask the owner or a manager."
            s == 401 || c in setOf("INVALID_EMAIL_OR_PASSWORD", "INVALID_PASSWORD", "INVALID_EMAIL", "USER_NOT_FOUND", "CREDENTIAL_ACCOUNT_NOT_FOUND") ||
                Regex("invalid (email|phone|password|pin)", RegexOption.IGNORE_CASE).containsMatchIn(m) -> wrong
            s >= 500 -> SERVER_ERROR
            s == 400 && c.isEmpty() -> wrong
            else -> httpMessage(if (s == 0) 400 else s, message)
        }
    }

    /** Developer-ish text: bare HTTP codes, JSON, exception names, API paths. */
    fun looksHuman(text: String): Boolean {
        if (text.length > 240) return false
        if (Regex("^HTTP \\d{3}$", RegexOption.IGNORE_CASE).matches(text)) return false
        if (Regex("^\\W*[\\[{]").containsMatchIn(text)) return false
        if (Regex("\\b(TypeError|ReferenceError|SyntaxError|undefined is not|null is not|Cannot read propert|SQLITE_|ECONN|ENOTFOUND|Exception)", RegexOption.IGNORE_CASE).containsMatchIn(text)) return false
        if (Regex("/api/").containsMatchIn(text)) return false
        if (LOCAL.containsMatchIn(text)) return false
        return true
    }
}
