package co.ke.pharmatrack.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.PharmaTrackApp
import co.ke.pharmatrack.legacy.LegacyImport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * When the till syncs (apps/mobile SyncRunner): at start, on returning to the
 * foreground, when the internet comes back, every minute while open (clock
 * check + a quiet-time sync), after each sale (Till), and every 15 minutes in
 * the background through WorkManager so sales upload even with the app closed.
 */
class SyncRunner(private val context: Context, private val graph: AppGraph) {
    private var ticker: Job? = null

    fun start() {
        graph.scope.launch {
            // Never sync over 1.x data that couldn't be imported: the start-up screen asks to retry.
            if (graph.importLegacy() is LegacyImport.Outcome.Failed) return@launch
            graph.engine.tickClock()
            graph.engine.syncNow()
        }
        // "Sync before midnight" follows the pending sales and the deadline as they change.
        graph.scope.launch {
            kotlinx.coroutines.flow.combine(graph.db.outbox().observeCounts(), graph.store.observeMeta()) { c, m -> (c?.pendingSales ?: 0) to m.deadline }
                .distinctUntilChanged()
                .collect { (pending, deadline) -> runCatching { graph.notifier.updateDeadline(pending, deadline) } }
        }
        // Opened while the server couldn't be reached: the saved account details were used. Fetch
        // them again after the next good sync so the "Offline" banner goes and role changes arrive.
        graph.scope.launch {
            graph.engine.state.map { it.lastSyncAt }.distinctUntilChanged().collect { at ->
                if (at != null && graph.session.state.value.stale && graph.api.cookies.hasSession()) graph.session.load()
                // The server answers again: whoever unlocked by PIN offline gets their online sign-in.
                if (at != null) graph.online.onReachable()
            }
        }
        observeLifecycle(ProcessLifecycleOwner.get())
        watchNetwork()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "pt-sync", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build(),
        )
    }

    private fun observeLifecycle(owner: LifecycleOwner) = owner.lifecycle.addObserver(object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
            ticker?.cancel()
            ticker = graph.scope.launch {
                graph.engine.tickClock()
                graph.engine.syncNow()
                var minutes = 0
                while (isActive) {
                    if (minutes % 30 == 0) refreshCallReminder()
                    delay(60_000); minutes++
                    graph.engine.tickClock()
                    graph.engine.scheduleSoon()
                }
            }
        }
        override fun onStop(owner: LifecycleOwner) { ticker?.cancel() }
    })

    /** Re-plans the 07:30 "clients to call" reminder for whoever manages appointments here. */
    private suspend fun refreshCallReminder() {
        val session = graph.session.state.value
        if (!session.can("appointments.manage") || !session.hasFeature("appointments") || !graph.api.cookies.hasSession()) return
        val branch = session.me?.let { if (it.branchLocked) it.branchId else session.branchId }
        (graph.clinical.callList(branch) as? co.ke.pharmatrack.data.net.ApiResult.Ok)?.let { runCatching { graph.notifier.updateCalls(it.value) } }
    }

    private fun watchNetwork() {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        fun online() = cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        graph.engine.setOnline(online())
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val now = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                val was = graph.engine.state.value.online
                graph.engine.setOnline(now)
                if (now && !was) graph.scope.launch { graph.engine.syncNow() }
            }
            override fun onLost(network: Network) { graph.engine.setOnline(false) }
        })
    }
}

/** Background upload: pending sales go up even if nobody opens the app. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val graph = (applicationContext as PharmaTrackApp).graph
        graph.engine.tickClock()
        graph.engine.syncNow()
        return Result.success()
    }
}
