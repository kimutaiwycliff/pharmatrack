package co.ke.pharmatrack

import android.app.Application
import co.ke.pharmatrack.data.net.Api
import co.ke.pharmatrack.data.net.SessionCookies
import co.ke.pharmatrack.data.repo.AuthRepository
import co.ke.pharmatrack.data.repo.DeviceRepository
import co.ke.pharmatrack.data.repo.SessionRepository
import co.ke.pharmatrack.data.secure.KeystoreSecretStore
import co.ke.pharmatrack.data.store.AppPrefs

/**
 * The app's objects, made once. Plain constructor wiring instead of Hilt
 * (ADR-022 named Hilt): a handful of singletons don't need a DI framework,
 * and it keeps the build lighter. Revisit if the graph grows.
 */
class AppGraph(app: Application) {
    val prefs = AppPrefs(app)
    val secrets = KeystoreSecretStore(app)
    val api = Api(BuildConfig.API_URL, secrets, SessionCookies(secrets), BuildConfig.VERSION_NAME)
    val auth = AuthRepository(api)
    val session = SessionRepository(api, prefs)
    val devices = DeviceRepository(api, prefs)
    val updater = co.ke.pharmatrack.update.Updater(app, api.http)
}

class PharmaTrackApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
    }
}
