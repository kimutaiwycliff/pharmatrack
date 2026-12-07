package co.ke.pharmatrack.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class RemindersTest {
    private fun t(iso: String) = Instant.parse(iso).toEpochMilli()
    // Midnight Nairobi on 8 Dec = 21:00 UTC on 7 Dec.
    private val deadline = t("2026-12-07T21:00:00Z")

    @Test fun eveningBeforeTheDeadline() {
        assertEquals(listOf(t("2026-12-07T19:00:00Z"), t("2026-12-07T20:30:00Z")), Reminders.deadlineTimes(3, deadline, t("2026-12-07T10:00:00Z")))
    }

    @Test fun pastTimesAreSkipped() {
        assertEquals(listOf(t("2026-12-07T20:30:00Z")), Reminders.deadlineTimes(1, deadline, t("2026-12-07T19:30:00Z")))
    }

    @Test fun nothingWhenNoSalesWaitOrNoDeadline() {
        assertEquals(emptyList<Long>(), Reminders.deadlineTimes(0, deadline, 0))
        assertEquals(emptyList<Long>(), Reminders.deadlineTimes(2, null, 0))
    }

    @Test fun callPlanBeforeAndAfterHalfPastSeven() {
        // 06:00 Nairobi → 07:30 today with today's to-call rows.
        assertEquals(Reminders.CallPlan(t("2026-12-07T04:30:00Z"), 4), Reminders.callPlan(4, 9, t("2026-12-07T03:00:00Z")))
        // 08:00 Nairobi → 07:30 tomorrow with the server's next-day count.
        assertEquals(Reminders.CallPlan(t("2026-12-08T04:30:00Z"), 9), Reminders.callPlan(4, 9, t("2026-12-07T05:00:00Z")))
        assertNull(Reminders.callPlan(0, 9, t("2026-12-07T03:00:00Z")))
        assertNull(Reminders.callPlan(4, 0, t("2026-12-07T05:00:00Z")))
    }

    @Test fun wording() {
        assertEquals("1 sale waiting to upload. Connect to the internet and open PharmaTrack.", Reminders.deadlineBody(1))
        assertEquals("2 clients to call today about tomorrow's appointments", Reminders.callBody(2))
    }
}
