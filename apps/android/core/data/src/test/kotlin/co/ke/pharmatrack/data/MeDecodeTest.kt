package co.ke.pharmatrack.data

import co.ke.pharmatrack.data.model.Me
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** /api/mobile/me as a server without support links configured sends it (found on a device test, 2026-12-07). */
class MeDecodeTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

    @Test fun missingSupportLinksDontBreakSignIn() {
        val me = json.decodeFromString(Me.serializer(), """
            {"organizationId":"org-1","role":"owner","permissions":["pos.sell"],"branchLocked":false,"branchId":"b-1",
             "branches":[{"id":"b-1","name":"Main","address":null,"phone":null}],"subStatus":"trialing","planCode":"growth",
             "contact":{"whatsappLink":null,"mailtoLink":null},"receipt":{"org":{"name":"QA"},"settings":{}}}""")
        assertEquals("owner", me.role)
        assertNull(me.contact?.whatsappLink)
        assertEquals("Main", me.branches.single().name)
    }
}
