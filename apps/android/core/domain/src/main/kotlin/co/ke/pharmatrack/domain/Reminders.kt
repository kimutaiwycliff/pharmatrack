package co.ke.pharmatrack.domain

import java.time.Instant
import java.time.LocalTime

/**
 * When the till's local notifications fire (apps/mobile src/lib/sync/notifications.ts
 * and src/features/call-list/logic/callList.ts). Nairobi time throughout.
 */
object Reminders {
    /** Epoch ms of [hour]:[minute] Nairobi on the Nairobi day that [ms] falls on. */
    fun nairobiAt(ms: Long, hour: Int, minute: Int): Long =
        Instant.ofEpochMilli(ms).atOffset(Nairobi.OFFSET).toLocalDate().atTime(LocalTime.of(hour, minute)).toInstant(Nairobi.OFFSET).toEpochMilli()

    /** "Sync before midnight" at 22:00 and 23:30 the evening before [deadline], while sales wait; past times are skipped. */
    fun deadlineTimes(pendingSales: Int, deadline: Long?, now: Long): List<Long> {
        if (pendingSales <= 0 || deadline == null) return emptyList()
        return listOf(22 to 0, 23 to 30).map { (h, m) -> nairobiAt(deadline - 1, h, m) }.filter { it > now }
    }

    fun deadlineBody(pendingSales: Int) =
        "$pendingSales sale${if (pendingSales == 1) "" else "s"} waiting to upload. Connect to the internet and open PharmaTrack."

    data class CallPlan(val at: Long, val count: Int)

    /**
     * 07:30 "clients to call". The call list's tomorrow rows are the calls for
     * today: before 07:30, fire today with those still to call; from 07:30, fire
     * tomorrow with the server's count for the day after. Zero → nothing.
     */
    fun callPlan(tomorrowToCall: Int, nextDayToCall: Int, now: Long): CallPlan? {
        val today = nairobiAt(now, 7, 30)
        return if (now < today) CallPlan(today, tomorrowToCall).takeIf { it.count > 0 }
        else CallPlan(today + 86_400_000, nextDayToCall).takeIf { it.count > 0 }
    }

    fun callBody(n: Int) = "$n client${if (n == 1) "" else "s"} to call today about tomorrow's appointments"
}
