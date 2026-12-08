package co.ke.pharmatrack.feature.shell

import androidx.compose.foundation.layout.systemBarsPadding
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Construction
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.ui.NavDisplay
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.LocalGraph
import co.ke.pharmatrack.data.repo.SessionState
import co.ke.pharmatrack.designsystem.Banner
import co.ke.pharmatrack.designsystem.ButtonKind
import co.ke.pharmatrack.designsystem.EmptyState
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.PtButton
import co.ke.pharmatrack.designsystem.PtTopBar
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.designsystem.Tone
import co.ke.pharmatrack.nav.MENU
import co.ke.pharmatrack.nav.Tab
import co.ke.pharmatrack.nav.barTabs
import co.ke.pharmatrack.nav.homeTab
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map

/** Screens pushed over the tabs (More-menu items, settings, diagnostics). */
sealed interface ShellRoute {
    data object Tabs : ShellRoute
    data class Menu(val id: String) : ShellRoute
    data object UpgradeCheck : ShellRoute
    data object Shifts : ShellRoute
    data object SwitchUser : ShellRoute
    data object Camera : ShellRoute
    data object Sync : ShellRoute
    data object Printer : ShellRoute
    data object Sales : ShellRoute
    data class ProductStock(val product: co.ke.pharmatrack.data.stock.StockProduct) : ShellRoute
    data class StockCard(val product: co.ke.pharmatrack.data.stock.StockProduct) : ShellRoute
    data class Receive(val productId: String? = null) : ShellRoute
    data class PurchaseOrder(val id: String, val receive: Boolean = false) : ShellRoute
    /** [v] makes a reopened product a new entry, so it reloads (Navigation 3 reuses an entry with the same key). */
    data class ProductEdit(val id: String?, val v: Long = 0) : ShellRoute
    data class StockTake(val id: String) : ShellRoute
    data object Planner : ShellRoute
    data class Invoice(val id: String) : ShellRoute
    data class Debtor(val customerId: String) : ShellRoute
    data class Sale(val id: String) : ShellRoute
    data class Shift(val id: String) : ShellRoute
    data object PhoneSales : ShellRoute
    data class Book(val prefill: co.ke.pharmatrack.feature.manage.BookPrefill?) : ShellRoute
    data object CallList : ShellRoute
    data class StaffMember(val member: co.ke.pharmatrack.data.manage.StaffMember) : ShellRoute
    data object Permissions : ShellRoute
    data class Patient(val id: String) : ShellRoute
    data class NewRx(val patient: co.ke.pharmatrack.data.manage.CustomerLite?) : ShellRoute
}

@Composable
fun MainShell(graph: AppGraph, onSignOut: () -> Unit, onSignIn: () -> Unit) {
    val sessionRaw by graph.session.state.collectAsState()
    // null = not read yet; [x] = read (x may be null: nobody selling).
    val staffRead by remember { graph.store.observeStaff().map { listOf(it) } }.collectAsState(null)
    val staff = staffRead?.firstOrNull()
    // Whoever is selling now (PIN switch) decides what shows; the session's list is the fallback.
    // Unlocked by PIN with nobody signed in: the pharmacy as last seen online (plan, subscription), this person's role.
    val session = sessionRaw.copy(me = sessionRaw.me?.let { m -> staff?.let { st -> m.copy(permissions = st.permissions, role = st.role) } ?: m }
        ?: staff?.let { st ->
            sessionRaw.pharmacy?.copy(role = st.role, permissions = st.permissions, branchLocked = false, branchId = null, branches = emptyList())
                ?: co.ke.pharmatrack.data.model.Me(organizationId = "", role = st.role, permissions = st.permissions)
        })
    if (!session.subscriptionOk) { SubscriptionGate(session, onSignOut); return }
    // Navigation 3 keeps each entry's content from when it was first built, so screens
    // must read the session when they draw — not capture it — or a PIN switch to
    // another person (or new permissions after a sync) never reaches them.
    val sessionState = androidx.compose.runtime.rememberUpdatedState(session)
    val snack = remember { androidx.compose.material3.SnackbarHostState() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val toast: (String) -> Unit = { m -> scope.launch { snack.showSnackbar(m) } }
    // A registered till after "Log out": nobody signed in and nobody selling. Ask who
    // is selling (PIN, offline) or offer online sign-in, instead of an empty menu.
    if (staffRead != null && staff == null && sessionRaw.me == null) {
        CompositionLocalProvider(LocalGraph provides graph) {
            Box(Modifier.fillMaxSize().statusBarsPadding()) {
                co.ke.pharmatrack.feature.till.SwitchUserScreen(graph, onBack = null, onSignInOnline = onSignIn, onDone = {}, toast = toast)
                androidx.compose.material3.SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = 32.dp))
            }
        }
        return
    }
    val stack = remember { mutableStateListOf<ShellRoute>(ShellRoute.Tabs) }
    // Sync-deadline and call reminders need this on Android 13+. Asked once; 1.x's grant carries over.
    val askNotify = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
    val ctx = LocalContext.current
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
            graph.db.kv().get("notify.asked") == null) {
            graph.db.kv().put(co.ke.pharmatrack.data.db.KvRow("notify.asked", "1"))
            askNotify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    CompositionLocalProvider(LocalGraph provides graph) {
        NavDisplay(
            backStack = stack,
            onBack = { if (stack.size > 1) stack.removeAt(stack.lastIndex) },
            transitionSpec = { slideInHorizontally { it / 4 } + fadeIn() togetherWith slideOutHorizontally { -it / 8 } + fadeOut() },
            popTransitionSpec = { slideInHorizontally { -it / 8 } + fadeIn() togetherWith slideOutHorizontally { it / 4 } + fadeOut() },
            entryProvider = { route ->
                val back = { stack.removeAt(stack.lastIndex); Unit }
                when (route) {
                    ShellRoute.Tabs -> NavEntry(route) { val session = sessionState.value; Tabs(graph, session, open = { stack.add(it) }, onSignOut = onSignOut, onSignIn = onSignIn, toast = toast) }
                    is ShellRoute.Menu -> NavEntry(route) { val session = sessionState.value;
                        when (route.id) {
                            "purchase-orders" -> co.ke.pharmatrack.feature.purchasing.PurchasesScreen(graph, session, back,
                                openOrder = { id, rcv -> stack.add(ShellRoute.PurchaseOrder(id, rcv)) }, newOrder = { stack.add(ShellRoute.Planner) }, openInvoice = { stack.add(ShellRoute.Invoice(it)) })
                            "stock-take" -> co.ke.pharmatrack.feature.stock.StockTakeIndexScreen(graph, session, back, openSession = { stack.add(ShellRoute.StockTake(it)) }, toast = toast)
                            "categories" -> co.ke.pharmatrack.feature.stock.CategoriesScreen(graph, session, back, toast)
                            // A tab screen opened from More: keep it clear of the status bar (its Back arrow was under it).
                            "products" -> androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().systemBarsPadding()) {
                                co.ke.pharmatrack.feature.stock.ProductsScreen(graph, session, open = { stack.add(ShellRoute.ProductEdit(it)) }, onBack = back)
                            }
                            "suppliers" -> co.ke.pharmatrack.feature.stock.SuppliersScreen(graph, session, back, toast)
                            "catalog-seed" -> co.ke.pharmatrack.feature.stock.CatalogSeedScreen(graph, session, back, toast)
                            "inventory-import" -> co.ke.pharmatrack.feature.stock.BulkImportScreen(graph, session, back, toast)
                            "debtors" -> co.ke.pharmatrack.feature.manage.DebtorsScreen(graph, session, back, open = { stack.add(ShellRoute.Debtor(it)) })
                            "shift-history" -> co.ke.pharmatrack.feature.manage.ShiftHistoryScreen(graph, session, back, open = { stack.add(ShellRoute.Shift(it)) })
                            "sync-issues" -> co.ke.pharmatrack.feature.manage.SyncIssuesScreen(graph, session, back, openSale = { stack.add(ShellRoute.Sale(it)) }, toast = toast)
                            "reports" -> co.ke.pharmatrack.feature.manage.ReportsScreen(graph, session, back, openSale = { stack.add(ShellRoute.Sale(it)) })
                            "appointments" -> co.ke.pharmatrack.feature.manage.AppointmentsScreen(graph, session, back, book = { stack.add(ShellRoute.Book(it)) },
                                openCallList = { stack.add(ShellRoute.CallList) }, openCustomer = { stack.add(ShellRoute.Patient(it)) }, toast = toast)
                            "call-list" -> co.ke.pharmatrack.feature.manage.CallListScreen(graph, session, back, toast)
                            "services" -> co.ke.pharmatrack.feature.manage.ServicesScreen(graph, session, back, toast)
                            "patients" -> co.ke.pharmatrack.feature.manage.PatientsScreen(graph, back, open = { stack.add(ShellRoute.Patient(it)) })
                            "prescriptions" -> co.ke.pharmatrack.feature.manage.PrescriptionsScreen(graph, session, back, newRx = { stack.add(ShellRoute.NewRx(null)) },
                                openPatient = { stack.add(ShellRoute.Patient(it)) }, toast = toast)
                            "staff" -> co.ke.pharmatrack.feature.manage.StaffScreen(graph, session, back, open = { stack.add(ShellRoute.StaffMember(it)) },
                                openPermissions = { stack.add(ShellRoute.Permissions) }, toast = toast)
                            "profile" -> co.ke.pharmatrack.feature.manage.ProfileScreen(graph, back, toast)
                            "organization" -> co.ke.pharmatrack.feature.manage.OrganizationScreen(graph, session, back, toast)
                            "branches" -> co.ke.pharmatrack.feature.manage.BranchesScreen(graph, session, back, toast)
                            "payment-methods" -> co.ke.pharmatrack.feature.manage.PayMethodsScreen(graph, back, toast)
                            "devices" -> co.ke.pharmatrack.feature.manage.DevicesScreen(graph, session, back, openIssues = { stack.add(ShellRoute.Menu("sync-issues")) }, toast = toast)
                            "billing" -> co.ke.pharmatrack.feature.manage.BillingScreen(graph, session, back, toast)
                            "receipt" -> co.ke.pharmatrack.feature.manage.ReceiptBrandingScreen(graph, session, back, toast)
                            "settings" -> SettingsScreen(graph, session, onBack = back, onSignOut = onSignOut, onUpgradeCheck = { stack.add(ShellRoute.UpgradeCheck) }, onPrinter = { stack.add(ShellRoute.Printer) },
                                open = { id -> stack.add(if (id == "permissions") ShellRoute.Permissions else ShellRoute.Menu(id)) })
                            else -> ComingSoon(MENU.firstOrNull { it.id == route.id }?.label ?: "This screen", onBack = back)
                        }
                    }
                    ShellRoute.UpgradeCheck -> NavEntry(route) { val session = sessionState.value; UpgradeCheckScreen(onBack = back) }
                    ShellRoute.Shifts -> NavEntry(route) { val session = sessionState.value; co.ke.pharmatrack.feature.till.ShiftsScreen(graph, back, { stack.add(ShellRoute.SwitchUser) }, toast) }
                    ShellRoute.SwitchUser -> NavEntry(route) { val session = sessionState.value; co.ke.pharmatrack.feature.till.SwitchUserScreen(graph, back, onSignIn, back, toast) }
                    ShellRoute.Camera -> NavEntry(route) { val session = sessionState.value; co.ke.pharmatrack.scan.CameraScanScreen(back, null) }
                    ShellRoute.Sync -> NavEntry(route) { val session = sessionState.value; co.ke.pharmatrack.feature.till.SyncScreen(graph, back, toast) }
                    ShellRoute.Printer -> NavEntry(route) { val session = sessionState.value; co.ke.pharmatrack.feature.till.PrinterSettingsScreen(graph, back, toast) }
                    ShellRoute.Sales -> NavEntry(route) { val session = sessionState.value;
                        co.ke.pharmatrack.feature.manage.SalesHistoryScreen(graph, session, back, onThisPhone = { stack.add(ShellRoute.PhoneSales) }, open = { stack.add(ShellRoute.Sale(it)) })
                    }
                    ShellRoute.PhoneSales -> NavEntry(route) { val session = sessionState.value; co.ke.pharmatrack.feature.till.LocalSalesScreen(graph, back, toast) }
                    is ShellRoute.Book -> NavEntry(route) { val session = sessionState.value; co.ke.pharmatrack.feature.manage.BookScreen(graph, session, route.prefill, back, onSaved = back, toast = toast) }
                    is ShellRoute.StaffMember -> NavEntry(route) { val session = sessionState.value; co.ke.pharmatrack.feature.manage.StaffMemberScreen(graph, session, route.member, back, toast) }
                    ShellRoute.Permissions -> NavEntry(route) { val session = sessionState.value; co.ke.pharmatrack.feature.manage.PermissionsScreen(graph, session, back, toast) }
                    ShellRoute.CallList -> NavEntry(route) { val session = sessionState.value; co.ke.pharmatrack.feature.manage.CallListScreen(graph, session, back, toast) }
                    is ShellRoute.Patient -> NavEntry(route) { val session = sessionState.value;
                        co.ke.pharmatrack.feature.manage.PatientScreen(graph, session, route.id, back, book = { stack.add(ShellRoute.Book(co.ke.pharmatrack.feature.manage.BookPrefill(customer = it))) },
                            prescribe = { stack.add(ShellRoute.NewRx(it)) }, toast = toast)
                    }
                    is ShellRoute.NewRx -> NavEntry(route) { val session = sessionState.value;
                        co.ke.pharmatrack.feature.manage.NewPrescriptionScreen(graph, route.patient, back, onSaved = { id -> stack.removeAt(stack.lastIndex); if (route.patient == null && id.isNotEmpty()) stack.add(ShellRoute.Patient(id)) }, toast = toast)
                    }
                    is ShellRoute.Sale -> NavEntry(route) { val session = sessionState.value; co.ke.pharmatrack.feature.manage.SaleDetailScreen(graph, route.id, back, toast) }
                    is ShellRoute.Shift -> NavEntry(route) { val session = sessionState.value; co.ke.pharmatrack.feature.manage.ShiftDetailScreen(graph, session, route.id, back, toast) }
                    is ShellRoute.Debtor -> NavEntry(route) { val session = sessionState.value;
                        co.ke.pharmatrack.feature.manage.StatementScreen(graph, session, route.customerId, back, openSale = { stack.add(ShellRoute.Sale(it)) }, toast = toast)
                    }
                    is ShellRoute.ProductStock -> NavEntry(route) { val session = sessionState.value;
                        co.ke.pharmatrack.feature.stock.ProductStockScreen(graph, session, route.product, back,
                            receive = { stack.add(ShellRoute.Receive(route.product.id)) }, stockCard = { stack.add(ShellRoute.StockCard(route.product)) }, toast = toast)
                    }
                    is ShellRoute.StockCard -> NavEntry(route) { val session = sessionState.value; co.ke.pharmatrack.feature.stock.StockCardScreen(graph, session, route.product, back) }
                    is ShellRoute.Receive -> NavEntry(route) { val session = sessionState.value;
                        co.ke.pharmatrack.feature.stock.ReceiveStockScreen(graph, session, route.productId, back,
                            openOrder = { stack.add(ShellRoute.PurchaseOrder(it, receive = true)) }, camera = { stack.add(ShellRoute.Camera) }, toast = toast)
                    }
                    is ShellRoute.PurchaseOrder -> NavEntry(route) { val session = sessionState.value;
                        co.ke.pharmatrack.feature.purchasing.OrderScreen(graph, session, route.id, route.receive, back, openInvoice = { stack.add(ShellRoute.Invoice(it)) }, camera = { stack.add(ShellRoute.Camera) }, toast = toast)
                    }
                    ShellRoute.Planner -> NavEntry(route) { val session = sessionState.value;
                        co.ke.pharmatrack.feature.purchasing.RestockPlannerScreen(graph, session, back, openOrder = { stack.removeAt(stack.lastIndex); stack.add(ShellRoute.PurchaseOrder(it)) }, toast = toast)
                    }
                    is ShellRoute.Invoice -> NavEntry(route) { val session = sessionState.value;
                        co.ke.pharmatrack.feature.purchasing.InvoiceScreen(graph, session, route.id, back, openOrder = { stack.add(ShellRoute.PurchaseOrder(it)) }, toast = toast)
                    }
                    is ShellRoute.StockTake -> NavEntry(route) { val session = sessionState.value; co.ke.pharmatrack.feature.stock.StockTakeSessionScreen(graph, session, route.id, back, toast) }
                    is ShellRoute.ProductEdit -> NavEntry(route) { val session = sessionState.value;
                        co.ke.pharmatrack.feature.stock.ProductEditScreen(graph, session, route.id, back, openOther = { stack.removeAt(stack.lastIndex); stack.add(ShellRoute.ProductEdit(it, System.nanoTime())) }, toast = toast)
                    }
                }
            },
        )
        androidx.compose.material3.SnackbarHost(snack, Modifier.fillMaxWidth().padding(bottom = 96.dp))
    }
}

@Composable
private fun Tabs(graph: AppGraph, session: SessionState, open: (ShellRoute) -> Unit, onSignOut: () -> Unit, onSignIn: () -> Unit, toast: (String) -> Unit) {
    val tabs = barTabs(session.permissions, session.planCode)
    var current by rememberSaveable { mutableStateOf(homeTab(session.permissions, session.planCode)) }
    if (tabs.none { it.tab == current }) current = tabs.first().tab
    NavigationSuiteScaffold(
        navigationSuiteItems = {
            tabs.forEach { t ->
                item(selected = current == t.tab, onClick = { current = t.tab }, icon = { Icon(t.icon, null) }, label = { Text(t.title) })
            }
        },
        containerColor = Pt.colors.bg,
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            co.ke.pharmatrack.update.UpdateBanner(LocalGraph.current.updater)
            if (session.stale) {
                Banner("Offline — showing the last saved details. ${session.error ?: ""}".trim(), Tone.Warning, Modifier.padding(Space.md), Icons.Outlined.CloudOff)
            }
            when (current) {
                Tab.More -> MoreScreen(session, onOpen = { id ->
                    open(when (id) { "shifts" -> ShellRoute.Shifts; "sync" -> ShellRoute.Sync; "sales" -> ShellRoute.Sales; else -> ShellRoute.Menu(id) })
                }, onSignOut = onSignOut)
                Tab.Pos -> co.ke.pharmatrack.feature.pos.PosScreen(graph, session, object : co.ke.pharmatrack.feature.pos.PosNav {
                    override fun sync() = open(ShellRoute.Sync)
                    override fun shifts() = open(ShellRoute.Shifts)
                    override fun switchUser() = open(ShellRoute.SwitchUser)
                    override fun signIn() = onSignIn()
                    override fun camera() = open(ShellRoute.Camera)
                    override fun printerSettings() = open(ShellRoute.Printer)
                })
                Tab.Shifts -> co.ke.pharmatrack.feature.till.ShiftsScreen(graph, null, { open(ShellRoute.SwitchUser) }, { })
                Tab.Products -> co.ke.pharmatrack.feature.stock.ProductsScreen(graph, session, open = { open(ShellRoute.ProductEdit(it)) })
                Tab.Dashboard -> co.ke.pharmatrack.feature.manage.DashboardScreen(graph, session, openSale = { open(ShellRoute.Sale(it)) },
                    openInventory = { if (tabs.any { it.tab == Tab.Inventory }) current = Tab.Inventory },
                    openReports = if (session.can("reports.view") && session.hasFeature("reports")) ({ open(ShellRoute.Menu("reports")) }) else null,
                    go = { where -> when (where) {
                        "products" -> open(ShellRoute.Menu("products"))
                        "pos" -> if (tabs.any { it.tab == Tab.Pos }) current = Tab.Pos
                        "receive" -> open(ShellRoute.Receive())
                        "call-list" -> open(ShellRoute.CallList)
                        else -> open(ShellRoute.Menu(where))
                    } })
                Tab.Appointments -> co.ke.pharmatrack.feature.manage.AppointmentsScreen(graph, session, null, book = { open(ShellRoute.Book(it)) },
                    openCallList = { open(ShellRoute.CallList) }, openCustomer = { open(ShellRoute.Patient(it)) }, toast = toast)
                Tab.Inventory -> co.ke.pharmatrack.feature.stock.InventoryScreen(graph, session, open = { open(ShellRoute.ProductStock(it)) },
                    receive = { open(ShellRoute.Receive()) }, stockTake = { open(ShellRoute.Menu("stock-take")) })
                else -> ComingSoon(tabs.first { it.tab == current }.title, onBack = null)
            }
        }
    }
}

/** Screens not ported yet in this build (ADR-022 phases 2–4). */
@Composable
fun ComingSoon(title: String, onBack: (() -> Unit)?) {
    Column(Modifier.fillMaxSize()) {
        if (onBack != null) PtTopBar(title, onBack)
        EmptyState(
            if (onBack == null) title else "Coming soon",
            "$title is being rebuilt for the new app. Use pharmatrack.co.ke for it until then.",
            Icons.Outlined.Construction,
        )
    }
}

/** web/mobile SubscriptionGate: block the app unless the plan is trialing or active. */
@Composable
private fun SubscriptionGate(session: SessionState, onSignOut: () -> Unit) {
    val messages = mapOf(
        "past_due" to "Your subscription payment is overdue.",
        "suspended" to "This pharmacy's subscription is suspended.",
        "cancelled" to "This pharmacy's subscription was cancelled.",
    )
    val owner = session.me?.role == "owner"
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.lg, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Outlined.Lock, null, tint = Pt.colors.amber)
        Text("Subscription needed", style = MaterialTheme.typography.titleLarge)
        Text(messages[session.me?.subStatus] ?: "No active subscription was found for this pharmacy.", color = Pt.colors.textSecondary, textAlign = TextAlign.Center)
        Text(
            if (owner) "Renew on pharmatrack.co.ke (Settings → Billing), or contact us and we'll help." else "Ask the pharmacy owner to renew the subscription.",
            color = Pt.colors.textSecondary, textAlign = TextAlign.Center,
        )
        Column(Modifier.widthIn(max = 360.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            session.me?.contact?.let { c ->
                c.whatsappLink?.let { l -> PtButton("WhatsApp us", { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(l))) }, Modifier.fillMaxWidth()) }
                c.mailtoLink?.let { l -> PtButton("Email us", { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(l))) }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary) }
            }
            PtButton("Log out", onSignOut, Modifier.fillMaxWidth(), kind = ButtonKind.Ghost)
        }
    }
}

