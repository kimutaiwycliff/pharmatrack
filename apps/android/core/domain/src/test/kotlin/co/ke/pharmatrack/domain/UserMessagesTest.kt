package co.ke.pharmatrack.domain

import co.ke.pharmatrack.domain.UserMessages.SignInKind
import org.junit.Assert.assertEquals
import org.junit.Test

// Mirrors apps/mobile/src/lib/__tests__ for errors.ts / auth-errors.ts.
class UserMessagesTest {
    @Test fun prefersHumanServerText() {
        assertEquals("Not enough stock", UserMessages.httpMessage(400, "Not enough stock"))
        assertEquals(UserMessages.NO_PERMISSION, UserMessages.httpMessage(403, "Forbidden"))
        assertEquals(UserMessages.SESSION_EXPIRED, UserMessages.httpMessage(401, null))
        assertEquals(UserMessages.SERVER_ERROR, UserMessages.httpMessage(500, "Not enough stock"))
        assertEquals(UserMessages.GENERIC_ERROR, UserMessages.httpMessage(400, "{\"error\":1}"))
        assertEquals(UserMessages.GENERIC_ERROR, UserMessages.httpMessage(400, "TypeError: x is undefined"))
        assertEquals(UserMessages.TIMEOUT_ERROR, UserMessages.httpMessage(504, "Gateway"))
    }

    @Test fun signInMessages() {
        assertEquals(UserMessages.WRONG_PHONE_PIN, UserMessages.signInError(401, null, null, SignInKind.PIN))
        assertEquals(UserMessages.WRONG_EMAIL_PASSWORD, UserMessages.signInError(400, "INVALID_EMAIL_OR_PASSWORD", "Invalid email or password", SignInKind.EMAIL))
        assertEquals(UserMessages.TOO_MANY_ATTEMPTS, UserMessages.signInError(429, null, "slow down", SignInKind.EMAIL))
        assertEquals(UserMessages.SERVER_ERROR, UserMessages.signInError(503, null, null, SignInKind.EMAIL))
        assertEquals("This account has been switched off. Ask the owner or a manager.", UserMessages.signInError(403, "BANNED_USER", null, SignInKind.PIN))
    }
}
