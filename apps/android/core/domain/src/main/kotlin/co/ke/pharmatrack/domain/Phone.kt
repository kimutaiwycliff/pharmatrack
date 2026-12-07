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

    private val MOBILE = Regex("^\\+254[17]\\d{8}$")
    private val DIGITS = Regex("^\\+?\\d+$")

    /** A real Kenyan mobile: +254, then 7 or 1, then eight digits (isValidKeMobile). */
    fun isValidKeMobile(raw: String?): Boolean = MOBILE.matches(normalizeKe(raw))

    /** Why a number isn't a usable Kenyan mobile, or null when it is (keMobileError). */
    fun keMobileError(raw: String?): String? {
        val s = (raw ?: "").replace(STRIP, "")
        if (s.isEmpty()) return "Enter the customer's phone number"
        if (!DIGITS.matches(s)) return "Use digits only, e.g. 0712 345 678"
        if (isValidKeMobile(s)) return null
        val bare = s.removePrefix("+")
        if (bare.startsWith("0") && bare.length != 10) {
            return "A number starting with 0 has 10 digits; this has ${bare.length}"
        }
        val digits = normalizeKe(s).substring(1)
        if (digits.startsWith("254") && digits.length != 12) {
            return "That number has ${digits.length - 3} digits after 254; a Kenyan mobile has 9 (e.g. 0712 345 678)"
        }
        return "Enter a Kenyan mobile number: 07… or 01… with 10 digits, or +254…"
    }
}
