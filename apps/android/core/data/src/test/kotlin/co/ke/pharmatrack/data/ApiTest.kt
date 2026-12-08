package co.ke.pharmatrack.data

import co.ke.pharmatrack.data.model.Me
import co.ke.pharmatrack.data.net.Api
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.net.SessionCookies
import co.ke.pharmatrack.data.repo.AuthRepository
import co.ke.pharmatrack.data.repo.SignInOutcome
import co.ke.pharmatrack.data.secure.InMemorySecretStore
import co.ke.pharmatrack.data.secure.SecretKeys
import co.ke.pharmatrack.domain.UserMessages
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

class ApiTest {
    private val server = MockWebServer()
    private val secrets = InMemorySecretStore()
    private lateinit var api: Api

    @Before fun setUp() {
        server.start()
        api = Api(server.url("").toString().trimEnd('/'), secrets, SessionCookies(secrets), "2.0.0-test")
    }

    @After fun tearDown() = server.close()

    private fun json(code: Int, body: String, vararg headers: Pair<String, String>) =
        MockResponse.Builder().code(code).body(body).apply { headers.forEach { addHeader(it.first, it.second) } }.build()

    @Test fun sendsAppHeadersAndKeepsSessionCookie() = runTest {
        secrets.put(SecretKeys.DEVICE_TOKEN, "dev-key")
        server.enqueue(json(200, """{"user":{"id":"u1"}}""",
            "Set-Cookie" to "__Secure-better-auth.session_token=abc.def; Max-Age=604800; Path=/; HttpOnly; Secure",
            "Set-Cookie" to "other=1; Path=/"))
        server.enqueue(json(200, """{"organizationId":"o1","role":"cashier","branches":[]}"""))

        val out = AuthRepository(api).signInPin("0712 345 678", "1234")
        assertEquals(SignInOutcome.SignedIn, out)
        val first = server.takeRequest()
        assertEquals("pharmatrack://", first.headers["expo-origin"])
        assertEquals("android", first.headers["x-pt-platform"])
        assertEquals("dev-key", first.headers["x-pt-device"])
        assertTrue(first.body!!.utf8().contains("\"phone\":\"+254712345678\""))

        val me = api.get("/api/mobile/me", Me.serializer())
        assertTrue(me is ApiResult.Ok)
        // Only the Better Auth cookie is kept and replayed.
        assertEquals("__Secure-better-auth.session_token=abc.def", server.takeRequest().headers["Cookie"])
    }

    @Test fun signsInAgainAndRetriesOnceAfter401() = runTest {
        var asked = 0
        api.reauth = { asked++; true }
        server.enqueue(json(401, """{"error":"Your sign-in has expired. Sign in again.","code":"unauthenticated"}"""))
        server.enqueue(json(200, """{"organizationId":"o1","role":"cashier","branches":[]}"""))
        assertTrue(api.get("/api/mobile/me", Me.serializer()) is ApiResult.Ok)
        assertEquals(1, asked)

        // Can't sign in: the refusal is shown, no retry.
        api.reauth = { asked++; false }
        server.enqueue(json(401, """{"error":"Your sign-in has expired. Sign in again."}"""))
        val r = api.get("/api/mobile/me", Me.serializer()) as ApiResult.Http
        assertEquals(401, r.status); assertEquals(2, asked)

        // Never for sign-in requests themselves, and only one retry.
        server.enqueue(json(401, """{"code":"INVALID"}"""))
        AuthRepository(api).signInPin("0712345678", "0000")
        api.reauth = { asked++; true }
        server.enqueue(json(401, "{}")); server.enqueue(json(401, "{}"))
        assertEquals(401, (api.get("/api/mobile/me", Me.serializer()) as ApiResult.Http).status)
        assertEquals(3, asked)
        assertEquals(6, server.requestCount)
    }

    @Test fun readsTheExpoCookieFormat() {
        // Written by @better-auth/expo in 1.x; must keep working after the update.
        secrets.put(SecretKeys.COOKIE, """{"__Secure-better-auth.session_token":{"value":"tok","expires":"2999-01-01T00:00:00.000Z"},"__Secure-better-auth.old":{"value":"x","expires":"2000-01-01T00:00:00.000Z"}}""")
        val cookies = SessionCookies(secrets)
        assertEquals("__Secure-better-auth.session_token=tok", cookies.header())
        assertTrue(cookies.hasSession())
    }

    @Test fun expiredSetCookieRemovesIt() {
        val cookies = SessionCookies(secrets) { Instant.parse("2026-12-04T10:00:00Z") }
        cookies.absorb(listOf("better-auth.session_token=a; Max-Age=3600"))
        assertEquals("better-auth.session_token=a", cookies.header())
        cookies.absorb(listOf("better-auth.session_token=; Max-Age=0"))
        assertNull(cookies.header())
    }

    @Test fun deviceNotApprovedCarriesTheRequest() = runTest {
        server.enqueue(json(403, """{"code":"DEVICE_NOT_APPROVED","message":"This device isn't approved","request":{"id":"r1","code":"123456","secret":"s3cr3t-long-enough","expires_at":"2026-12-04T10:00:00Z"}}"""))
        val out = AuthRepository(api).signInEmail("a@b.co", "pw", null)
        assertTrue(out is SignInOutcome.NeedsApproval)
        assertEquals("123456", (out as SignInOutcome.NeedsApproval).request.code)
    }

    @Test fun wrongPinIsPlainWords() = runTest {
        server.enqueue(json(401, """{"code":"INVALID_PHONE_OR_PIN","message":"Invalid phone or PIN"}"""))
        assertEquals(SignInOutcome.Failed(UserMessages.WRONG_PHONE_PIN), AuthRepository(api).signInPin("0712345678", "0000"))
    }

    @Test fun serverTextIsShownForA400() = runTest {
        server.enqueue(json(400, """{"error":"Not enough stock"}"""))
        val r = api.get("/api/x", Me.serializer())
        assertEquals("Not enough stock", (r as ApiResult.Http).message)
    }

    @Test fun noServerIsANetworkError() = runTest {
        server.close()
        val r = api.get("/api/mobile/me", Me.serializer())
        assertEquals(UserMessages.NETWORK_ERROR, (r as ApiResult.Network).message)
    }
}
