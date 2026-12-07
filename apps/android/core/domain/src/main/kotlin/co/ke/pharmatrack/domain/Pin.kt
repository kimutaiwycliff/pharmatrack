package co.ke.pharmatrack.domain

/** Till PIN rules (apps/web/lib/auth/pin.ts validatePin): 4 digits, not a trivial run. */
object Pin {
    private val WEAK = setOf(
        "0000", "1111", "2222", "3333", "4444", "5555", "6666", "7777", "8888", "9999",
        "1234", "2345", "3456", "4567", "5678", "6789", "0123",
        "9876", "8765", "7654", "6543", "5432", "4321", "3210",
    )

    fun error(pin: String): String? = when {
        !Regex("^\\d{4}$").matches(pin) -> "PIN must be exactly 4 digits"
        pin in WEAK -> "Choose a less predictable PIN"
        else -> null
    }
}
