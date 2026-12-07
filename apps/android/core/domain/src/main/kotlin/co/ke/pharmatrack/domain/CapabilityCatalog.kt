package co.ke.pharmatrack.domain

// Generated from packages/core/src/permissions.ts via fixtures/access.json (capabilityCatalog).
// CapabilityCatalogFixtureTest fails when they drift: re-run `pnpm --filter @pharmatrack/core fixtures` and regenerate.

/** One row of the Roles & permissions matrix. */
data class CapabilityDef(val key: String, val group: String, val label: String, val description: String, val requires: List<String>, val addon: String?)

object CapabilityCatalog {
    val GROUPS = listOf("Sales & POS", "Shifts", "Products & catalogue", "Inventory & purchasing", "Customers & clinical", "Reports & insights", "Staff & administration", "Cashier station")

    val ALL = listOf(
        CapabilityDef("pos.sell", "Sales & POS", "Sell at the till",
            "Open the POS, ring up sales and take payment.", emptyList(), null),
        CapabilityDef("pos.discount", "Sales & POS", "Give discounts",
            "Apply discounts at the till, up to each product's maximum discount.", listOf("pos.sell"), null),
        CapabilityDef("pos.credit", "Sales & POS", "Sell on credit",
            "Let a customer take goods now and pay later, when the owner has turned credit sales on. Needs the customer's name and phone.", listOf("pos.sell"), null),
        CapabilityDef("sales.view_all", "Sales & POS", "See everyone's sales",
            "View sales made by other staff. Without this, staff only see their own sales.", emptyList(), null),
        CapabilityDef("shifts.view_all", "Shifts", "View shift history",
            "Open the Shifts page with every staff member's shifts, floats and variances.", emptyList(), null),
        CapabilityDef("shifts.close_others", "Shifts", "Force-close other people's shifts",
            "End a shift someone else left open (e.g. they forgot to clock out).", listOf("shifts.view_all"), null),
        CapabilityDef("products.view", "Products & catalogue", "Browse products & inventory",
            "Open the back-office Products and Inventory pages.", emptyList(), null),
        CapabilityDef("products.create", "Products & catalogue", "Add products",
            "Create new products, pack sizes and categories, and upload product images.", listOf("products.view"), null),
        CapabilityDef("products.edit", "Products & catalogue", "Edit & deactivate products",
            "Change product details and selling prices, or deactivate/reactivate a product.", listOf("products.view"), null),
        CapabilityDef("products.delete", "Products & catalogue", "Delete unused products",
            "Delete a product that has never had stock or sales.", listOf("products.view"), null),
        CapabilityDef("products.delete_permanent", "Products & catalogue", "Permanently delete products with history",
            "Erase a product along with its batches and stock adjustments. Past receipts keep the product name.", listOf("products.delete"), null),
        CapabilityDef("cost.view", "Products & catalogue", "See & edit cost prices",
            "View cost prices, margins and profit, and change product/batch costs.", emptyList(), null),
        CapabilityDef("categories.manage", "Products & catalogue", "Rename & delete categories",
            "Rename and delete categories (anyone who can add products can create new ones).", listOf("products.view"), null),
        CapabilityDef("catalog.seed", "Products & catalogue", "Load the drug catalog",
            "Seed/unseed the Kenyan essential medicines catalog and review seeded items.", listOf("products.view"), null),
        CapabilityDef("stock.receive", "Inventory & purchasing", "Receive stock",
            "Add new batches (batch number, expiry, quantity) and bulk-import stock.", listOf("products.view"), null),
        CapabilityDef("stock.adjust", "Inventory & purchasing", "Adjust & write off stock",
            "Correct counts, record damage, expiry write-offs and losses.", listOf("products.view"), null),
        CapabilityDef("stock.count", "Inventory & purchasing", "Do stock takes",
            "Count shelves in Stock take and post small differences. Bigger differences and controlled drugs wait for someone who can adjust stock.", listOf("products.view"), null),
        CapabilityDef("suppliers.manage", "Inventory & purchasing", "Edit suppliers",
            "Edit supplier contact details (anyone who can receive stock can add a new supplier).", listOf("products.view"), null),
        CapabilityDef("purchasing.manage", "Inventory & purchasing", "Create & send purchase orders",
            "Build restock orders, see the budget and send them to suppliers.", listOf("products.view"), null),
        CapabilityDef("purchasing.receive", "Inventory & purchasing", "Receive purchase orders",
            "Check in deliveries against a purchase order and record their batches.", listOf("stock.receive"), null),
        CapabilityDef("customers.manage", "Customers & clinical", "Edit customers",
            "Update customer details, allergies and reminder preferences.", emptyList(), null),
        CapabilityDef("credit.manage", "Customers & clinical", "Manage debtors",
            "Open Debtors, see what customers owe and record their repayments.", emptyList(), null),
        CapabilityDef("credit.write_off", "Customers & clinical", "Write off debts",
            "Clear some or all of a customer's balance that won't be paid.", listOf("credit.manage"), null),
        CapabilityDef("appointments.manage", "Customers & clinical", "Book & manage appointments",
            "Open Appointments, book, reschedule and cancel.", emptyList(), null),
        CapabilityDef("appointment_services.manage", "Customers & clinical", "Manage appointment services",
            "Edit the list of services and their recurrence intervals.", emptyList(), null),
        CapabilityDef("prescriptions.manage", "Customers & clinical", "Manage prescriptions",
            "Open Prescriptions, record and update prescriptions (with interaction checks).", emptyList(), null),
        CapabilityDef("dashboard.view", "Reports & insights", "View dashboard",
            "See the dashboard KPIs, charts and alerts.", emptyList(), null),
        CapabilityDef("reports.view", "Reports & insights", "View reports",
            "Open sales, inventory, financial and controlled-substance reports and export CSVs.", emptyList(), null),
        CapabilityDef("devices.manage", "Staff & administration", "Manage selling devices",
            "Register phones/tablets for offline selling, revoke them, adjust their stock share, and resolve sync issues.", emptyList(), null),
        CapabilityDef("sync.override", "Shifts", "Unlock a device after a missed sync",
            "Use your PIN to let a device keep selling until noon when it couldn't sync before midnight.", emptyList(), null),
        CapabilityDef("branches.all", "Staff & administration", "Work across all branches",
            "Switch between branches and see every branch's data. Without this, staff are locked to their assigned branch.", emptyList(), null),
        CapabilityDef("staff.manage", "Staff & administration", "Manage staff",
            "View staff, invite, change roles and branches, set PINs, suspend.", emptyList(), null),
        CapabilityDef("branches.manage", "Staff & administration", "Edit branches",
            "Rename branches and change their details.", emptyList(), null),
        CapabilityDef("settings.organization", "Staff & administration", "Organisation settings",
            "Edit the pharmacy's name, registration and contact details; add branches; M-Pesa setup.", emptyList(), null),
        CapabilityDef("billing.manage", "Staff & administration", "Billing & subscription",
            "View and pay for the PharmaTrack subscription.", emptyList(), null),
        CapabilityDef("orders.send", "Cashier station", "Send orders to the cashier",
            "At an order desk, send the customer's order to the cashier to pay.", listOf("pos.sell"), "cashier_station"),
        CapabilityDef("orders.collect", "Cashier station", "Run the cashier station",
            "Take payment for orders, hand the goods over, remove lines and cancel orders.", listOf("pos.sell"), "cashier_station"),
    )

    private val BY_KEY = ALL.associateBy { it.key }
    fun of(key: String): CapabilityDef? = BY_KEY[key]

    /** Roles the owner may edit; the owner always has everything. */
    val CONFIGURABLE_ROLES = listOf("manager", "pharmacist", "cashier")
}
