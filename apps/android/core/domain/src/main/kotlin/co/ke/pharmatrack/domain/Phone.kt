package co.ke.pharmatrack.domain

/**
 * Kenyan phone → E.164 (+2547XXXXXXXX), ported from packages/core/src/phone.ts.
 * The offline PIN cache keys staff by this, so it must match the server's
 * normalisation byte for byte (packages/core/fixtures/phone.json).
 */
object Phone {
    private val STRIP = Regex("[\\s\\-()]")
    private val LOCAL = Regex("^0\\d{9}$")
    private val BARE = Regex("^[17]\\d{8}$")

    fun normalizeKe(raw: String?): String {
        var s = (raw ?: "").replace(STRIP, "")
        if (s.isEmpty()) return ""
        s = s.removePrefix("+")
        if (LOCAL.matches(s)) {
            s = "254" + s.substring(1)
        } else if (BARE.matches(s)) {
            s = "254$s"
        }
        return "+$s"
    }
}
