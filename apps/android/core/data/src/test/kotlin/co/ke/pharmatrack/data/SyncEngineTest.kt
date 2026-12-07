package co.ke.pharmatrack.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import at.favre.lib.crypto.bcrypt.BCrypt
import co.ke.pharmatrack.data.db.PtDatabase
import co.ke.pharmatrack.data.secure.InMemorySecretStore
import co.ke.pharmatrack.data.secure.SecretKeys
import co.ke.pharmatrack.data.sync.CurrentStaff
import co.ke.pharmatrack.data.sync.DeviceApi
import co.ke.pharmatrack.data.sync.DeviceInfo
import co.ke.pharmatrack.data.sync.StockShortError
import co.ke.pharmatrack.data.sync.SyncEngine
import co.ke.pharmatrack.data.sync.SyncOutcome
import co.ke.pharmatrack.data.sync.SyncStore
import co.ke.pharmatrack.data.sync.Till
import co.ke.pharmatrack.data.sync.TillError
import co.ke.pharmatrack.domain.sync.CartLineInput
import co.ke.pharmatrack.domain.sync.LockReason
import co.ke.pharmatrack.domain.sync.PaymentInput
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

private const val P1 = "11111111-1111-4111-8111-111111111111"
private const val P2 = "22222222-2222-4222-8222-222222222222"

/** The sync engine against a fake server: pull, local stock, commit, push, lock. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SyncEngineTest {
    private val server = MockWebServer()
    private lateinit var db: PtDatabase
    private lateinit var store: SyncStore
    private lateinit var engine: SyncEngine
    private lateinit var till: Till
    private var clock = Instant.parse("2026-12-04T07:00:00Z").toEpochMilli() // 10:00 Nairobi
    private val pushes = mutableListOf<String>()
    private var serverStock = 10
    private var pushStatus = "synced"
    private val pinHash = BCrypt.withDefaults().hashToString(4, "1234".toCharArray())

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PtDatabase::class.java).allowMainThreadQueries().build()
        store = SyncStore(db)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                assertEquals("Device ptd_test", request.headers["Authorization"])
                return when (path) {
                    "/api/sync/pull" -> json(pullBody(request.url.queryParameter("since") != null))
                    "/api/sync/push" -> {
                        val body = request.body!!.utf8(); pushes += body
                        val items = Json.parseToJsonElement(body).jsonObject["items"]!!.jsonArray
                        json("""{"results":[${items.joinToString(",") { """{"client_id":${it.jsonObject["client_id"]},"status":"$pushStatus","server_id":"s1","code":"shift_unknown","message":"Shift not synced yet"}""" }}],"server_time":"2026-12-04T07:00:00.000Z"}""")
                    }
                    "/api/sync/stock" -> json("""{"items":[{"product_id":"$P1","stock":$serverStock,"earliest_expiry":"2027-01-01"}]}""")
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        server.start()
        val secrets = InMemorySecretStore().apply { put(SecretKeys.DEVICE_TOKEN, "ptd_test") }
        engine = SyncEngine(db, store, DeviceApi(server.url("").toString().trimEnd('/'), OkHttpClient()) { secrets.get(SecretKeys.DEVICE_TOKEN) }, "2.0.0-test", TestScope()) { clock }
        till = Till(db, store, engine) { clock }
    }

    @After fun tearDown() { server.close(); db.close() }

    private fun json(s: String) = MockResponse.Builder().code(200).body(s).build()

    private fun pullBody(incremental: Boolean) = """{
      "server_time":"2026-12-04T07:00:00.000Z","deadline":"2026-12-04T21:00:00.000Z","cursor":"2026-12-04T07:00:00.000Z",
      "has_more":false,"next":null,"full":${!incremental},"stock_mode":"${if (incremental) "changes" else "full"}",
      "device":{"id":"d1","name":"Counter","code":"d01","branch_id":"b1"},"organization":{"id":"o1","name":"Afya"},
      "branch":{"id":"b1","name":"Westlands","address":"Waiyaki Way","phone":null},
      "products":[{"id":"$P1","name":"Paracetamol","brand_name":"Panadol","generic_name":"paracetamol","strength":"500mg","dosage_form":"tablet",
        "base_unit":"tablet","pack_label":null,"units_per_pack":10,"selling_price":5.5,"max_discount_percent":10,"gtin":"6001234567890","barcode_raw":null,
        "category_id":null,"image_url":null,"is_controlled":false,"requires_prescription":false,"is_active":true,"updated_at":"2026-12-01T00:00:00Z"},
        {"id":"$P2","name":"Amoxicillin","brand_name":null,"generic_name":null,"strength":"250mg","dosage_form":null,"base_unit":"capsule","pack_label":null,
        "units_per_pack":null,"selling_price":null,"max_discount_percent":null,"gtin":null,"barcode_raw":null,"category_id":null,"image_url":null,
        "is_controlled":true,"requires_prescription":true,"is_active":true,"updated_at":"2026-12-01T00:00:00Z"}],
      "pack_sizes":[{"id":"pk1","product_id":"$P1","label":"Strip of 10","unit_count":10,"selling_price":50,"barcode":"PT12345678","is_active":true}],
      "categories":[],"tombstones":[],
      "staff":[{"id":"u1","name":"Jane","role":"cashier","phone":"+254712345678","branch_id":"b1","is_active":true,"pin_hash":"$pinHash","permissions":["pos.sell"]},
        {"id":"m1","name":"Ann","role":"manager","phone":null,"branch_id":null,"is_active":true,"pin_hash":"$pinHash","permissions":["pos.sell","sync.override"]}],
      "stock":[{"product_id":"$P1","stock_on_hand":$serverStock,"earliest_expiry":"2027-01-01"}],"allocation":null}"""

    private suspend fun registerAndSync() {
        store.setDevice(DeviceInfo("d1", "Counter", "D01", "b1"))
        assertEquals(SyncOutcome.Synced, engine.syncNow().outcome)
    }

    private val jane = CurrentStaff("u1", "Jane", "cashier", listOf("pos.sell"))
    private fun line(qty: Int) = CartLineInput(P1, "Paracetamol", "500mg", "tablet", qty, 550, 0.0, false)

    @Test fun unregisteredPhoneIsLocked() = runTest {
        engine.refresh()
        assertEquals(LockReason.Unregistered, engine.state.value.lock.reason)
        assertEquals(SyncOutcome.Unregistered, engine.syncNow().outcome)
    }

    @Test fun firstSyncDownloadsCatalogueRosterAndUnlocks() = runTest {
        registerAndSync()
        val p = db.catalog().product(P1)!!
        assertEquals(550L, p.priceCents)
        assertEquals(10, p.stockOnHand)
        assertEquals(0L, db.catalog().product(P2)!!.priceCents)
        assertEquals(5000L, db.catalog().packsFor(P1).single().priceCents)
        assertEquals(2, db.roster().all().size)
        assertEquals("D01", store.device()!!.code.uppercase())
        assertEquals("Westlands", store.device()!!.branchName)
        assertFalse(engine.state.value.lock.locked)
        assertEquals("Paracetamol", db.catalog().search("parac*").single().name)
        assertEquals(P1, db.catalog().byBarcode(listOf("6001234567890"))!!.id)
    }

    @Test fun saleCommitsOfflineAndUploads() = runTest {
        registerAndSync()
        val shift = till.openShift(jane, 100_000)
        val sale = till.commitSale(listOf(line(3)), PaymentInput.Cash(2000), jane, shift.clientId)
        assertEquals("D01-261204-0001", sale.receiptNumber)
        assertEquals(1650L, sale.totalCents)
        assertEquals(7, db.catalog().product(P1)!!.stockOnHand)
        assertEquals(1650L, db.shifts().get(shift.clientId)!!.cashSalesCents)
        assertEquals(2, db.outbox().counts()!!.pending)
        // Selling more than is left on this phone is refused.
        try { till.commitSale(listOf(line(8)), PaymentInput.Cash(10_000), jane, shift.clientId); fail() } catch (e: StockShortError) { assertEquals(7, e.available) }

        // Upload: shift_open first, then the sale; the pull subtracts nothing once synced.
        val r = engine.syncNow()
        assertEquals(SyncOutcome.Synced, r.outcome)
        assertEquals(2, r.pushed)
        val items = Json.parseToJsonElement(pushes.single()).jsonObject["items"]!!.jsonArray
        assertEquals(listOf("shift_open", "sale"), items.map { it.jsonObject["type"]!!.jsonPrimitive.content })
        assertEquals(0, db.outbox().counts()!!.pending)
        serverStock = 7
        engine.syncNow()
        assertEquals(7, db.catalog().product(P1)!!.stockOnHand)
    }

    @Test fun unsyncedSalesAreSubtractedFromFreshServerStock() = runTest {
        registerAndSync()
        pushStatus = "retry"
        till.commitSale(listOf(line(4)), PaymentInput.Cash(5000), jane, null)
        val r = engine.syncNow()
        assertEquals(SyncOutcome.Partial, r.outcome)
        // Server still says 10; 4 are waiting here → 6 sellable.
        assertEquals(6, db.catalog().product(P1)!!.stockOnHand)
        assertEquals(1, db.outbox().counts()!!.pendingSales)
    }

    @Test fun missedMidnightLocksAndAManagerCanUnlock() = runTest {
        registerAndSync()
        pushStatus = "retry"
        till.commitSale(listOf(line(1)), PaymentInput.Cash(550), jane, null)
        clock = Instant.parse("2026-12-04T22:00:00Z").toEpochMilli() // 01:00 Nairobi next day, sale unsynced
        engine.refresh()
        val lock = engine.state.value.lock
        assertTrue(lock.locked); assertEquals(LockReason.Deadline, lock.reason); assertTrue(lock.overrideAvailable)
        try { till.managerOverride("u1", "1234"); fail() } catch (e: TillError) { assertTrue(e.message!!.contains("can't unlock")) }
        try { till.managerOverride("m1", "0000"); fail() } catch (e: TillError) { assertEquals("Incorrect PIN", e.message) }
        till.managerOverride("m1", "1234")
        assertTrue(engine.state.value.lock.underOverride)
        val sale = till.commitSale(listOf(line(1)), PaymentInput.Cash(550), jane, null)
        assertNotNull(sale.payload["override_client_id"]?.jsonPrimitive?.content)
    }

    @Test fun pinLockoutAfterFiveTries() = runTest {
        registerAndSync()
        repeat(4) { try { till.verifyPin("u1", "9999"); fail() } catch (e: TillError) { assertEquals("Incorrect PIN", e.message) } }
        try { till.verifyPin("u1", "9999"); fail() } catch (e: TillError) { assertTrue(e.message!!.startsWith("Too many failed attempts (5)")) }
        try { till.verifyPin("u1", "1234"); fail() } catch (e: TillError) { assertTrue(e.message!!.contains("Try again in 15 min")) }
        clock += 16 * 60_000
        assertEquals("Jane", till.verifyPin("u1", "1234").name)
    }

    @Test fun clockMovedBackLocksSelling() = runTest {
        registerAndSync()
        engine.tickClock()
        clock -= 10 * 60_000
        engine.tickClock()
        assertEquals(LockReason.ClockChanged, engine.state.value.lock.reason)
    }

    @Test fun liveStockCheckRaisesTheLimit() = runTest {
        registerAndSync()
        serverStock = 25
        assertEquals(15, engine.checkStock(P1))
        assertEquals(25, db.catalog().product(P1)!!.stockOnHand)
    }
}
