package co.ke.pharmatrack.domain

/**
 * Who may do what (packages/core/src/permissions.ts) and what a plan includes
 * (packages/core/src/entitlements.ts). The server sends each person's
 * capability list; these tables are the fallback (cached sessions without a
 * list, offline roster members) and drive screen and menu visibility.
 * Checked against packages/core/fixtures/access.json.
 */
object Access {
    private val ALL = setOf("owner", "manager", "pharmacist", "cashier")
    private val OMP = setOf("owner", "manager", "pharmacist")
    private val OM = setOf("owner", "manager")
    private val O = setOf("owner")

    val STAFF_ROLES = listOf("owner", "manager", "pharmacist", "cashier")

    /** Capability → default roles, in the same order as core's CAPABILITIES. */
    private val DEFAULTS: List<Pair<String, Set<String>>> = listOf(
        "pos.sell" to ALL,
        "pos.discount" to ALL,
        "pos.credit" to OMP,
        "sales.view_all" to OMP,
        "shifts.view_all" to OM,
        "shifts.close_others" to OM,
        "products.view" to OMP,
        "products.create" to OMP,
        "products.edit" to OMP,
        "products.delete" to OM,
        "products.delete_permanent" to O,
        "cost.view" to OM,
        "categories.manage" to OM,
        "catalog.seed" to OM,
        "stock.receive" to OMP,
        "stock.adjust" to OM,
        "stock.count" to OMP,
        "suppliers.manage" to OM,
        "purchasing.manage" to OM,
        "purchasing.receive" to OMP,
        "customers.manage" to OMP,
        "credit.manage" to OMP,
        "credit.write_off" to O,
        "appointments.manage" to OMP,
        "appointment_services.manage" to OM,
        "prescriptions.manage" to OMP,
        "dashboard.view" to OMP,
        "reports.view" to OM,
        "devices.manage" to OM,
        "sync.override" to OM,
        "branches.all" to OM,
        "staff.manage" to OM,
        "branches.manage" to OM,
        "settings.organization" to O,
        "billing.manage" to O,
        "orders.send" to ALL,
        "orders.collect" to setOf("owner", "manager", "cashier"),
    )

    val CAPABILITIES: List<String> = DEFAULTS.map { it.first }

    /** Default capabilities for a role (no org overrides). Owner gets everything. */
    fun resolvePermissions(role: String?): List<String> = when (role) {
        "owner" -> CAPABILITIES
        in ALL -> DEFAULTS.filter { role in it.second }.map { it.first }
        else -> emptyList()
    }

    private val BACK_OFFICE = listOf(
        "dashboard.view", "products.view", "reports.view", "shifts.view_all",
        "staff.manage", "appointments.manage", "prescriptions.manage",
        "settings.organization", "purchasing.manage", "sales.view_all", "credit.manage",
    )

    fun hasBackOfficeAccess(permissions: Collection<String>): Boolean = BACK_OFFICE.any { it in permissions }

    /** Where a person lands after sign-in: "/dashboard", "/inventory", "/sales" or "/pos". */
    fun homeRouteFor(permissions: Collection<String>): String = when {
        "dashboard.view" in permissions -> "/dashboard"
        "products.view" in permissions -> "/inventory"
        "pos.sell" !in permissions && hasBackOfficeAccess(permissions) -> "/sales"
        else -> "/pos"
    }

    /**
     * Capabilities for whoever is using the device now: the selected staff
     * member's list, else the signed-in session's, else the role defaults.
     */
    fun effectivePermissions(staff: List<String>?, session: List<String>?, role: String?): List<String> = when {
        !staff.isNullOrEmpty() -> staff
        !session.isNullOrEmpty() -> session
        else -> resolvePermissions(role)
    }

    // ── Plans ────────────────────────────────────────────────────────────────
    private val STARTER = listOf("pos", "inventory", "offline_pos", "mpesa", "dashboard", "appointments", "reminders", "reports")
    private val GROWTH = STARTER + listOf("mpesa_stk", "prescriptions", "multi_branch")
    private val PLAN_FEATURES = mapOf(
        "starter" to STARTER.toSet(),
        "growth" to GROWTH.toSet(),
        "enterprise" to (GROWTH + listOf("central_reporting", "etims", "sha")).toSet(),
    )

    fun planOf(code: String?): String = if (code != null && code in PLAN_FEATURES) code else "starter"

    /** A trial gets Growth; otherwise the billed plan (unknown → Starter). */
    fun effectivePlanCode(status: String?, code: String?): String = if (status == "trialing") "growth" else planOf(code)

    fun hasFeature(planCode: String?, feature: String): Boolean = feature in PLAN_FEATURES.getValue(planOf(planCode))
}
