package co.ke.pharmatrack

import android.app.Application
import androidx.room.Room
import co.ke.pharmatrack.data.db.PtDatabase
import co.ke.pharmatrack.data.net.Api
import co.ke.pharmatrack.data.net.SessionCookies
import co.ke.pharmatrack.data.pos.PosRepository
import co.ke.pharmatrack.data.repo.AuthRepository
import co.ke.pharmatrack.data.repo.DeviceRepository
import co.ke.pharmatrack.data.repo.SessionRepository
import co.ke.pharmatrack.data.secure.KeystoreSecretStore
import co.ke.pharmatrack.data.secure.SecretKeys
import co.ke.pharmatrack.data.store.AppPrefs
import co.ke.pharmatrack.data.sync.DeviceApi
import co.ke.pharmatrack.data.sync.SyncEngine
import co.ke.pharmatrack.data.sync.SyncStore
import co.ke.pharmatrack.data.sync.Till
import co.ke.pharmatrack.hardware.Hardware
import co.ke.pharmatrack.print.PrinterService
import co.ke.pharmatrack.sync.SyncRunner
import co.ke.pharmatrack.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.first

/**
 * The app's objects, made once. Plain constructor wiring instead of Hilt
 * (ADR-022 Phase 1 notes).
 */
class AppGraph(private val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val prefs = AppPrefs(app)
    val secrets = KeystoreSecretStore(app)
    val api = Api(BuildConfig.API_URL, secrets, SessionCookies(secrets), BuildConfig.VERSION_NAME)
    val auth = AuthRepository(api)
    val session = SessionRepository(api, prefs)
    val devices = DeviceRepository(api, prefs)
    val updater = Updater(app, api.http, channel = { prefs.updateChannel.first() })

    val db: PtDatabase = Room.databaseBuilder(app, PtDatabase::class.java, "till.db").build()
    val store = SyncStore(db)
    val engine = SyncEngine(db, store, DeviceApi(BuildConfig.API_URL, api.http) { secrets.get(SecretKeys.DEVICE_TOKEN) }, BuildConfig.VERSION_NAME, scope)
    val till = Till(db, store, engine)
    val pos = PosRepository(db, api)
    val stock = co.ke.pharmatrack.data.stock.StockRepository(api)
    val catalog = co.ke.pharmatrack.data.stock.CatalogRepository(api)
    val purchasing = co.ke.pharmatrack.data.stock.PurchasingRepository(api)
    val debtors = co.ke.pharmatrack.data.manage.DebtorsRepository(api)
    val history = co.ke.pharmatrack.data.manage.HistoryRepository(api)
    val syncIssues = co.ke.pharmatrack.data.manage.SyncIssuesRepository(api)
    val insights = co.ke.pharmatrack.data.manage.InsightsRepository(api)
    val clinical = co.ke.pharmatrack.data.manage.ClinicalRepository(api)
    val staffAdmin = co.ke.pharmatrack.data.manage.StaffRepository(api)
    val settingsAdmin = co.ke.pharmatrack.data.manage.SettingsRepository(api)
    val stockTake = co.ke.pharmatrack.data.stock.StockTakeRepository(api, db)
    val hardware = Hardware(app)
    val printer = PrinterService(db, hardware, scope)
    val notifier = co.ke.pharmatrack.notify.Notifier(app, db)
    val sync = SyncRunner(app, this)
    /** Signs whoever unlocked the till by PIN in online when the server can be reached. */
    val online = co.ke.pharmatrack.sync.OnlineSession(this)
    /** A filter for Inventory to open with (Dashboard's "12 low" → Low stock); taken once. */
    val inventoryFilter = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    init {
        // A request refused for want of a sign-in: sign the seller in, then retry it once.
        api.reauth = { online.ensure() }
    }

    private val legacyLock = kotlinx.coroutines.sync.Mutex()

    /**
     * The one-time import from the 1.x app. Start-up and sync both wait on it,
     * so nothing registers, sells or syncs on top of 1.x sales still on the phone.
     */
    suspend fun importLegacy(): co.ke.pharmatrack.legacy.LegacyImport.Outcome = legacyLock.withLock {
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            try { co.ke.pharmatrack.legacy.LegacyImport.runOnce(app, this@AppGraph) }
            catch (e: Exception) { co.ke.pharmatrack.legacy.LegacyImport.Outcome.Failed(e.message ?: e.javaClass.simpleName) }
        }
    }
}

class PharmaTrackApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
        graph.notifier.createChannels()
        graph.sync.start()
    }
}
