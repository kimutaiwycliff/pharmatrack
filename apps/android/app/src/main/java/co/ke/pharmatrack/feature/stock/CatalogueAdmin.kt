package co.ke.pharmatrack.feature.stock

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.repo.SessionState
import co.ke.pharmatrack.data.stock.Category
import co.ke.pharmatrack.data.stock.StockRepository
import co.ke.pharmatrack.designsystem.Banner
import co.ke.pharmatrack.designsystem.ButtonKind
import co.ke.pharmatrack.designsystem.EmptyState
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.PtButton
import co.ke.pharmatrack.designsystem.PtCard
import co.ke.pharmatrack.designsystem.PtTextField
import co.ke.pharmatrack.designsystem.PtTopBar
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.designsystem.StatusBadge
import co.ke.pharmatrack.designsystem.Tone
import co.ke.pharmatrack.ui.Confirm
import co.ke.pharmatrack.ui.Loaded
import co.ke.pharmatrack.ui.rememberLoader
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@Composable
private fun Screen(title: String, onBack: () -> Unit, action: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) =
    Scaffold(topBar = { PtTopBar(title, onBack) { action?.invoke() } }, containerColor = Pt.colors.bg) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(Space.lg).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(Space.sm)) { content() }
    }

/** Two-level categories: top-level, and one level of subcategories. */
@Composable
fun CategoriesScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, toast: (String) -> Unit) {
    val loader = rememberLoader(Unit) { g.catalog.categories() }
    var editing by remember { mutableStateOf<Category?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Category?>(null) }
    val scope = rememberCoroutineScope()
    val manage = session.can("categories.manage")
    Screen("Categories", onBack, { if (manage || session.can("products.create")) IconButton({ adding = true }) { Icon(Icons.Outlined.Add, "Add category") } }) {
        if (!session.can("products.view")) { EmptyState("No access", "You don't have access to categories. Ask the owner to turn on “Browse products & inventory” for your role."); return@Screen }
        Loaded(loader, "Categories") { cats ->
            if (cats.isEmpty()) EmptyState("No categories yet", "Group products into categories (and one level of subcategories) to find them faster.")
            cats.filter { it.parentId == null }.forEach { top ->
                CatRow(top, 0, manage, { editing = top }, { deleting = top })
                cats.filter { it.parentId == top.id }.forEach { CatRow(it, 1, manage, { editing = it }, { deleting = it }) }
            }
            if (adding || editing != null) CategoryDialog(editing, cats.filter { it.parentId == null && it.id != editing?.id }, { adding = false; editing = null }) { name, parent ->
                scope.launch {
                    when (val r = g.catalog.saveCategory(editing?.id, name, parent)) {
                        is ApiResult.Ok -> { toast(if (editing == null) "Added “$name”" else "Category renamed"); adding = false; editing = null; loader.reload() }
                        else -> toast(r.message)
                    }
                }
            }
            deleting?.let { d -> val kids = cats.any { it.parentId == d.id }
                Confirm("Delete category", "Delete “${d.name}”? This cannot be undone." + if (kids) " Move or delete its subcategories first." else " Products in it become uncategorised.", "Delete", danger = true,
                    onConfirm = { scope.launch { when (val r = g.catalog.deleteCategory(d.id)) { is ApiResult.Ok -> { toast("Deleted “${d.name}”"); loader.reload() }; else -> toast(r.message) } } },
                    onDismiss = { deleting = null }) }
        }
    }
}

@Composable
private fun CatRow(c: Category, depth: Int, manage: Boolean, edit: () -> Unit, delete: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(enabled = manage, onClick = edit).padding(start = (depth * 24).dp, top = Space.sm, bottom = Space.sm), verticalAlignment = Alignment.CenterVertically) {
        Text(c.name, Modifier.weight(1f), style = if (depth == 0) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyLarge)
        if (manage) TextButton(delete) { Text("Delete", color = Pt.colors.red) }
    }

@Composable
private fun CategoryDialog(c: Category?, parents: List<Category>, onDismiss: () -> Unit, onSave: (String, String?) -> Unit) {
    var name by remember { mutableStateOf(c?.name ?: "") }
    var parent by remember { mutableStateOf(c?.parentId) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (c == null) "Add category" else "Edit category") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            PtTextField(name, { name = it }, "Name", placeholder = "e.g. Analgesics", error = error)
            Text("Inside", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                FilterChip(parent == null, { parent = null }, { Text("Top-level") }); parents.forEach { p -> FilterChip(parent == p.id, { parent = p.id }, { Text(p.name) }) }
            }
        }
    }, confirmButton = { TextButton({
        error = when { name.isBlank() -> "Category name is required"; name.trim().length > 60 -> "Keep the name under 60 characters"; else -> null }
        if (error == null) onSave(name.trim(), parent)
    }) { Text("Save") } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

/** The wholesalers you buy from. */
@Composable
fun SuppliersScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, toast: (String) -> Unit) {
    val loader = rememberLoader(Unit) { g.stock.suppliers() }
    var editing by remember { mutableStateOf<StockRepository.Supplier?>(null) }
    var adding by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val canAdd = session.can("suppliers.manage") || session.can("stock.receive") || session.can("products.create")
    Screen("Suppliers", onBack, { if (canAdd) IconButton({ adding = true }) { Icon(Icons.Outlined.Add, "Add supplier") } }) {
        Loaded(loader, "Suppliers") { list ->
            if (list.isEmpty()) EmptyState("No suppliers yet", "Add the wholesalers you buy from so you can pick them when receiving stock.")
            list.forEach { s -> PtCard(Modifier.fillMaxWidth().clickable(enabled = session.can("suppliers.manage")) { editing = s }) {
                Text(s.name, style = MaterialTheme.typography.titleSmall); listOfNotNull(s.phone, s.email).joinToString(" · ").takeIf { it.isNotEmpty() }?.let { Text(it, color = Pt.colors.textSecondary) }
            } }
        }
    }
    if (adding || editing != null) {
        var name by remember(editing) { mutableStateOf(editing?.name ?: "") }
        var phone by remember(editing) { mutableStateOf(editing?.phone ?: "") }
        var email by remember(editing) { mutableStateOf(editing?.email ?: "") }
        AlertDialog(onDismissRequest = { adding = false; editing = null }, title = { Text(if (editing == null) "Add supplier" else "Edit supplier") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                PtTextField(name, { name = it.take(120) }, "Supplier name", placeholder = "e.g. Harleys Ltd")
                PtTextField(phone, { phone = it.take(40) }, "Phone (optional)", placeholder = "07…", keyboardType = KeyboardType.Phone)
                PtTextField(email, { email = it }, "Email (optional)", placeholder = "orders@supplier.co.ke", keyboardType = KeyboardType.Email)
            }
        }, confirmButton = { TextButton({
            if (name.isBlank()) { toast("Supplier name is required"); return@TextButton }
            scope.launch { when (val r = g.catalog.saveSupplier(editing?.id, name, phone, email)) {
                is ApiResult.Ok -> { toast(if (editing == null) "Added “${name.trim()}”" else "Supplier saved"); adding = false; editing = null; loader.reload() }
                else -> toast(r.message) } }
        }) { Text("Save") } }, dismissButton = { TextButton({ adding = false; editing = null }) { Text("Cancel") } })
    }
}

/** Load the Kenya Essential Medicines List into this pharmacy, by department. */
@Composable
fun CatalogSeedScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, toast: (String) -> Unit) {
    val loader = rememberLoader(Unit) { g.catalog.seedStatus() }
    var busy by remember { mutableStateOf<String?>(null) }
    var unseed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun seed(cats: List<String>, key: String) = scope.launch {
        busy = key
        when (val r = g.catalog.seed(cats)) {
            is ApiResult.Ok -> { val n = (r.value["seeded"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0; val u = (r.value["updated"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
                toast("Added $n product${if (n == 1) "" else "s"}${if (u > 0) ", updated $u" else ""}"); loader.reload() }
            else -> toast("Couldn't load the catalogue products. Please try again.")
        }
        busy = null
    }
    Screen("Drug catalog", onBack) {
        if (!session.can("catalog.seed")) { EmptyState("Not available", "Loading the drug catalog is for owners and managers. Ask the owner to turn on “Load the drug catalog” for your role."); return@Screen }
        Text("Kenya Essential Medicines List", color = Pt.colors.textSecondary)
        Loaded(loader, "The drug catalog") { st ->
            if (st.departments.isEmpty()) { EmptyState("Catalog not available", "The drug catalog has no departments to load right now."); return@Loaded }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                PtButton("Seed all", { seed(emptyList(), "all") }, loading = busy == "all")
                PtButton("Remove unused", { unseed = true }, kind = ButtonKind.Secondary, loading = busy == "un")
            }
            st.departments.forEach { d -> PtCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(d.category, style = MaterialTheme.typography.titleSmall); Text("${d.seeded} of ${d.total} loaded", color = Pt.colors.textSecondary) }
                    if (d.seeded >= d.total) StatusBadge("Done", Tone.Success) else PtButton("Seed", { seed(listOf(d.category), d.category) }, kind = ButtonKind.Secondary, loading = busy == d.category)
                }
            } }
        }
    }
    if (unseed) Confirm("Remove unused catalogue products?", "Removes catalogue products that were never stocked or sold. Anything already in use is kept.", "Remove", danger = true, onConfirm = {
        scope.launch { busy = "un"
            when (val r = g.catalog.unseed()) { is ApiResult.Ok -> { val n = (r.value["removed"] as? JsonPrimitive)?.contentOrNull ?: "0"; val k = (r.value["kept"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
                toast("Removed $n product(s)${if (k > 0) " (kept $k already in use)" else ""}"); loader.reload() }; else -> toast("Couldn't remove the catalogue products. Please try again.") }
            busy = null }
    }, onDismiss = { unseed = false })
}

private val HEADERS = listOf("name", "brand_name", "manufacturer", "gtin", "strength", "dosage_form", "base_unit", "category", "subcategory", "units_per_pack",
    "cost_price", "selling_price", "reorder_level", "is_controlled", "requires_prescription", "opening_qty", "batch_number", "expiry_date")

/** Minimal RFC-4180 CSV: quotes, doubled quotes, commas and newlines inside quotes. */
fun parseCsv(text: String): List<List<String>> {
    val rows = mutableListOf<List<String>>(); var row = mutableListOf<String>(); val cell = StringBuilder(); var q = false; var i = 0
    val t = text.removePrefix("﻿")
    while (i < t.length) { val ch = t[i]
        if (q) { if (ch == '"') { if (i + 1 < t.length && t[i + 1] == '"') { cell.append('"'); i++ } else q = false } else cell.append(ch) }
        else when (ch) { '"' -> q = true; ',' -> { row += cell.toString(); cell.clear() }; '\r' -> {}; '\n' -> { row += cell.toString(); cell.clear(); rows += row; row = mutableListOf() }; else -> cell.append(ch) }
        i++ }
    if (cell.isNotEmpty() || row.isNotEmpty()) { row += cell.toString(); rows += row }
    return rows.filter { r -> r.any { it.isNotBlank() } }
}

/** Bulk import from a CSV in the template's columns: server preview first, then 200-row chunks. */
@Composable
fun BulkImportScreen(g: AppGraph, session: SessionState, onBack: () -> Unit, toast: (String) -> Unit) {
    val context = LocalContext.current
    var rows by remember { mutableStateOf<List<Map<String, String>>>(emptyList()) }
    var preview by remember { mutableStateOf<JsonObject?>(null) }
    var onDup by remember { mutableStateOf("add_stock") }
    var busy by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun num(o: JsonObject?, k: String) = (o?.get(k) as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } ?: return@rememberLauncherForActivityResult
        val table = parseCsv(text)
        val head = table.firstOrNull()?.map { it.trim().lowercase() }.orEmpty()
        val missing = listOf("name", "selling_price").filter { it !in head }
        error = null; preview = null; result = null
        when {
            missing.isNotEmpty() -> { error = "That file needs these columns: ${missing.joinToString()}. Use the template's headings: ${HEADERS.joinToString(", ")}."; rows = emptyList() }
            table.size < 2 -> { error = "That file has no data rows"; rows = emptyList() }
            table.size - 1 > 2000 -> { error = "That file has ${table.size - 1} rows — import up to 2000 at a time"; rows = emptyList() }
            else -> {
                rows = table.drop(1).map { r -> head.mapIndexed { i, h -> h to (r.getOrNull(i) ?: "") }.toMap() }
                scope.launch { busy = "preview"
                    preview = (g.catalog.importRows(session.branchId, rows, true, onDup, 0) as? ApiResult.Ok)?.value
                    if (preview == null) error = "Couldn't check the file. Check your connection and try again."
                    busy = null }
            }
        }
    }
    Screen("Bulk import", onBack) {
        if (!session.can("stock.receive")) { EmptyState("Not available", "Bulk import needs the “Receive stock” permission. Ask the owner to turn it on for your role."); return@Screen }
        Text("Import up to 2000 products from a CSV with these columns (the website's template): ${HEADERS.joinToString(", ")}. Opening stock needs a batch number and expiry.", color = Pt.colors.textSecondary)
        PtButton(if (rows.isEmpty()) "Pick CSV file" else "Pick another", { pick.launch("text/*") }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, loading = busy == "preview")
        error?.let { Banner(it, Tone.Danger) }
        preview?.let { p ->
            PtCard(Modifier.fillMaxWidth()) {
                Text("${num(p, "total")} rows", style = MaterialTheme.typography.titleSmall)
                Text("${num(p, "new")} new · ${num(p, "duplicates")} already yours · ${num(p, "invalid")} won't import · ${num(p, "filled_from_catalog")} filled from the catalogue", color = Pt.colors.textSecondary)
                ((p["rows"] as? JsonArray)?.mapNotNull { it as? JsonObject }?.filter { (it["status"] as? JsonPrimitive)?.contentOrNull == "invalid" } ?: emptyList()).take(20).forEach {
                    Text("Row ${(it["row"] as? JsonPrimitive)?.contentOrNull}: ${(it["name"] as? JsonPrimitive)?.contentOrNull ?: ""} — ${(it["error"] as? JsonPrimitive)?.contentOrNull ?: ""}", color = Pt.colors.red)
                }
                Text("If a product is already yours", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    FilterChip(onDup == "add_stock", { onDup = "add_stock" }, { Text("Add its stock") }); FilterChip(onDup == "skip", { onDup = "skip" }, { Text("Skip it") })
                }
            }
            PtButton("Import ${rows.size} products", {
                scope.launch {
                    busy = "import"; var created = 0; var failed = 0; var added = 0
                    for ((i, chunk) in rows.chunked(200).withIndex()) {
                        when (val r = g.catalog.importRows(session.branchId, chunk, false, onDup, i * 200)) {
                            is ApiResult.Ok -> { created += num(r.value, "created"); failed += num(r.value, "failed"); added += num(r.value, "stockBatches") }
                            else -> { error = "Stopped at row ${i * 200 + 1}: ${r.message}. Rows before it were saved."; break }
                        }
                    }
                    result = "Import complete: $created created, $added stock batches added${if (failed > 0) ", $failed failed" else ""}."; toast("Imported $created products"); busy = null
                }
            }, Modifier.fillMaxWidth(), loading = busy == "import", large = true)
        }
        result?.let { Banner(it, Tone.Success) }
    }
}
