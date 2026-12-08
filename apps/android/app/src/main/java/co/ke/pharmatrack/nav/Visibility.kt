package co.ke.pharmatrack.nav

import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Assignment
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Business
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.LocalPharmacy
import androidx.compose.material.icons.outlined.MedicalServices
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.MedicalInformation
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.SyncProblem
import androidx.compose.ui.graphics.vector.ImageVector
import co.ke.pharmatrack.domain.Access

// Which tabs and More-menu entries a person sees (port of
// apps/mobile/src/lib/nav/visibility.ts): an item shows when the person holds
// ANY of its capabilities AND the plan includes its feature. Unavailable items
// are hidden, never shown disabled.

enum class Tab { Pos, Dashboard, Inventory, Products, Shifts, Appointments, More }

data class Gate(val anyOf: List<String>? = null, val feature: String? = null)

data class TabDef(val tab: Tab, val title: String, val icon: ImageVector, val gate: Gate, val inBar: Boolean = true)

enum class Section(val title: String) { Selling("Selling"), Stock("Stock"), Clinical("Clinical"), Insights("Insights"), Admin("Admin") }

data class MenuItem(val id: String, val label: String, val icon: ImageVector, val section: Section, val gate: Gate = Gate())

val TABS = listOf(
    TabDef(Tab.Pos, "POS", Icons.Outlined.Storefront, Gate(listOf("pos.sell"), "pos")),
    TabDef(Tab.Dashboard, "Dashboard", Icons.Outlined.ShowChart, Gate(listOf("dashboard.view"), "dashboard")),
    TabDef(Tab.Inventory, "Inventory", Icons.Outlined.Inventory2, Gate(listOf("products.view"), "inventory")),
    // In More (Stock) since 2.0.3: five tabs at most (Material guidance); Inventory covers daily stock lookups.
    TabDef(Tab.Products, "Products", Icons.Outlined.MedicalServices, Gate(listOf("products.view"), "inventory"), inBar = false),
    TabDef(Tab.Shifts, "Shift", Icons.Outlined.Schedule, Gate(listOf("pos.sell", "shifts.view_all")), inBar = false),
    TabDef(Tab.Appointments, "Appointments", Icons.Outlined.CalendarMonth, Gate(listOf("appointments.manage"), "appointments")),
    TabDef(Tab.More, "More", Icons.Outlined.MoreHoriz, Gate()),
)

val MENU = listOf(
    MenuItem("shifts", "Shift", Icons.Outlined.Schedule, Section.Selling, Gate(listOf("pos.sell", "shifts.view_all"))),
    MenuItem("sales", "Sales history", Icons.AutoMirrored.Outlined.ReceiptLong, Section.Selling),
    MenuItem("debtors", "Debtors", Icons.Outlined.People, Section.Selling, Gate(listOf("credit.manage"))),
    MenuItem("shift-history", "Shift history", Icons.Outlined.History, Section.Selling, Gate(listOf("shifts.view_all"))),
    MenuItem("products", "Products", Icons.Outlined.MedicalServices, Section.Stock, Gate(listOf("products.view"), "inventory")),
    MenuItem("purchase-orders", "Purchases", Icons.Outlined.Assignment, Section.Stock, Gate(listOf("purchasing.manage", "purchasing.receive"), "inventory")),
    MenuItem("categories", "Categories", Icons.Outlined.Folder, Section.Stock, Gate(listOf("products.view"))),
    MenuItem("suppliers", "Suppliers", Icons.Outlined.Business, Section.Stock, Gate(listOf("products.view", "suppliers.manage"), "inventory")),
    MenuItem("catalog-seed", "Drug catalog", Icons.Outlined.LocalPharmacy, Section.Stock, Gate(listOf("catalog.seed"), "inventory")),
    MenuItem("inventory-import", "Bulk import", Icons.Outlined.CloudUpload, Section.Stock, Gate(listOf("stock.receive"), "inventory")),
    MenuItem("call-list", "Clients to call", Icons.Outlined.Phone, Section.Clinical, Gate(listOf("appointments.manage"), "appointments")),
    MenuItem("patients", "Patients", Icons.Outlined.Person, Section.Clinical, Gate(listOf("appointments.manage", "prescriptions.manage"))),
    MenuItem("services", "Services", Icons.Outlined.MedicalInformation, Section.Clinical, Gate(listOf("appointment_services.manage"), "appointments")),
    MenuItem("prescriptions", "Prescriptions", Icons.Outlined.Description, Section.Clinical, Gate(listOf("prescriptions.manage"), "prescriptions")),
    MenuItem("reports", "Reports", Icons.Outlined.BarChart, Section.Insights, Gate(listOf("reports.view"), "reports")),
    MenuItem("staff", "Staff", Icons.Outlined.Group, Section.Admin, Gate(listOf("staff.manage"))),
    MenuItem("sync-issues", "Sync issues", Icons.Outlined.SyncProblem, Section.Admin, Gate(listOf("devices.manage"))),
    MenuItem("sync", "Sync & this device", Icons.Outlined.Sync, Section.Admin),
    MenuItem("billing", "Billing", Icons.Outlined.CreditCard, Section.Admin, Gate(listOf("billing.manage"))),
    MenuItem("settings", "Settings", Icons.Outlined.Settings, Section.Admin),
)


fun passes(gate: Gate, permissions: Collection<String>, planCode: String?): Boolean {
    if (gate.anyOf != null && gate.anyOf.none { it in permissions }) return false
    if (gate.feature != null && !Access.hasFeature(planCode, gate.feature)) return false
    return true
}

fun barTabs(permissions: Collection<String>, planCode: String?) = TABS.filter { it.inBar && passes(it.gate, permissions, planCode) }

fun visibleMenu(permissions: Collection<String>, planCode: String?) = MENU.filter { passes(it.gate, permissions, planCode) }

/** First tab a person lands on (mirrors core's homeRouteFor for the tabs we have). */
fun homeTab(permissions: Collection<String>, planCode: String?): Tab {
    val visible = TABS.filter { passes(it.gate, permissions, planCode) }.map { it.tab }
    return listOf(Tab.Pos, Tab.Dashboard, Tab.Inventory, Tab.Products, Tab.Shifts, Tab.Appointments).firstOrNull { it in visible } ?: Tab.More
}
