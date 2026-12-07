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
                while (isActive) {
                    delay(60_000)
                    graph.engine.tickClock()
                    graph.engine.scheduleSoon()
                }
            }
        }
        override fun onStop(owner: LifecycleOwner) { ticker?.cancel() }
    })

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
