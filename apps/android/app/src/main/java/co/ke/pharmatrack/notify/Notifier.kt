package co.ke.pharmatrack.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import co.ke.pharmatrack.R
import co.ke.pharmatrack.data.db.KvRow
import co.ke.pharmatrack.data.db.PtDatabase
import co.ke.pharmatrack.data.manage.CallList
import co.ke.pharmatrack.domain.Reminders
import java.util.concurrent.TimeUnit

/**
 * The till's local reminders (as 1.x): "Sync before midnight" at 22:00 and
 * 23:30 while sales wait to upload, and 07:30 "clients to call". Scheduled
 * with WorkManager (survives restarts, no exact-alarm permission); each is
 * only re-planned when what it says changes. Best effort: with notifications
 * off, the in-app banner and call list still show everything.
 */
class Notifier(private val context: Context, private val db: PtDatabase) {
    companion object {
        const val SYNC_CHANNEL = "sync-deadline"
        const val CALLS_CHANNEL = "appointment-calls"
        private const val DEADLINE_KEY = "notify.deadline"
        private const val CALLS_KEY = "notify.calls"
        private const val CALLS_WORK = "notify-calls"
        private fun deadlineWork(i: Int) = "notify-deadline-$i"
    }

    fun createChannels() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(SYNC_CHANNEL, "Sync reminders", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CALLS_CHANNEL, "Clients to call", NotificationManager.IMPORTANCE_HIGH))
    }

    private val work get() = WorkManager.getInstance(context)

    private fun schedule(name: String, at: Long, channel: String, id: Int, title: String, body: String) {
        val delay = (at - System.currentTimeMillis()).coerceAtLeast(0)
        work.enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<ReminderWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf("channel" to channel, "id" to id, "title" to title, "body" to body)).build())
    }

    /** Called after every sync and clock tick. */
    suspend fun updateDeadline(pendingSales: Int, deadline: Long?) {
        val times = Reminders.deadlineTimes(pendingSales, deadline, System.currentTimeMillis())
        val key = if (times.isEmpty()) "none" else "$deadline:$pendingSales"
        if (db.kv().get(DEADLINE_KEY) == key) return
        repeat(2) { work.cancelUniqueWork(deadlineWork(it)) }
        // Nothing waiting any more: take down a reminder already shown, it's no longer true.
        if (times.isEmpty()) repeat(2) { NotificationManagerCompat.from(context).cancel(2201 + it) }
        times.forEachIndexed { i, at -> schedule(deadlineWork(i), at, SYNC_CHANNEL, 2201 + i, "Sync before midnight", Reminders.deadlineBody(pendingSales)) }
        db.kv().put(KvRow(DEADLINE_KEY, key))
    }

    /** Called whenever the call list is fetched. */
    suspend fun updateCalls(list: CallList) {
        val plan = Reminders.callPlan(list.tomorrow.count { it.status == "scheduled" && it.outcome == null }, list.nextDayToCall, System.currentTimeMillis())
        val key = plan?.let { "${it.at}:${it.count}" } ?: "none"
        if (db.kv().get(CALLS_KEY) == key) return
        work.cancelUniqueWork(CALLS_WORK)
        plan?.let { schedule(CALLS_WORK, it.at, CALLS_CHANNEL, 730, "Clients to call", Reminders.callBody(it.count)) }
        db.kv().put(KvRow(CALLS_KEY, key))
    }

    /** Signing out of the pharmacy: nothing should fire for the next person. */
    suspend fun clearCalls() {
        work.cancelUniqueWork(CALLS_WORK); db.kv().put(KvRow(CALLS_KEY, "none"))
    }
}

class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return Result.success()
        val open = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.let {
            PendingIntent.getActivity(ctx, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val n = NotificationCompat.Builder(ctx, inputData.getString("channel") ?: Notifier.SYNC_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(inputData.getString("title"))
            .setContentText(inputData.getString("body"))
            .setStyle(NotificationCompat.BigTextStyle().bigText(inputData.getString("body")))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(inputData.getInt("id", 1), n) }
        return Result.success()
    }
}
