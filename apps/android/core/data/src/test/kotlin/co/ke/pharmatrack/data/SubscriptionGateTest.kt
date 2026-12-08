package co.ke.pharmatrack.data

import co.ke.pharmatrack.data.model.Me
import co.ke.pharmatrack.data.repo.SessionState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionGateTest {
    private fun me(status: String?, org: String = "org-1") = Me(organizationId = org, role = "cashier", subStatus = status)

    @Test fun activeAndTrialPass() {
        assertTrue(SessionState(me = me("active")).subscriptionOk)
        assertTrue(SessionState(me = me("trialing")).subscriptionOk)
        assertTrue(SessionState().subscriptionOk)
    }

    @Test fun lapsedOrMissingSubscriptionIsBlocked() {
        assertFalse(SessionState(me = me("suspended")).subscriptionOk)
        assertFalse(SessionState(me = me("past_due")).subscriptionOk)
        // The server said this pharmacy has no subscription.
        assertFalse(SessionState(me = me(null)).subscriptionOk)
    }

    @Test fun pinOnlyTillWithNoKnownPharmacyKeepsSelling() {
        assertTrue(SessionState(me = me(null, org = "")).subscriptionOk)
    }
}
