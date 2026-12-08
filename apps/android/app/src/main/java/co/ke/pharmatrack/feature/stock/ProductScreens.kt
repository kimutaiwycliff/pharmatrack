package co.ke.pharmatrack.feature.stock

import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import co.ke.pharmatrack.domain.Words
import co.ke.pharmatrack.designsystem.PtSwitch

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.net.ApiResult
import co.ke.pharmatrack.data.net.getOrNull
import co.ke.pharmatrack.data.net.str
import co.ke.pharmatrack.data.repo.SessionState
import co.ke.pharmatrack.data.stock.CatalogItem
import co.ke.pharmatrack.data.stock.DeleteImpact
import co.ke.pharmatrack.data.stock.PackSize
import co.ke.pharmatrack.data.stock.ProductDetail
import co.ke.pharmatrack.designsystem.Banner
import co.ke.pharmatrack.designsystem.ButtonKind
import co.ke.pharmatrack.designsystem.EmptyState
import co.ke.pharmatrack.designsystem.MoneyText
import co.ke.pharmatrack.designsystem.NeedsInternet
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.PtButton
import co.ke.pharmatrack.designsystem.PtCard
import co.ke.pharmatrack.ui.PickOption
import co.ke.pharmatrack.ui.PickerField
import co.ke.pharmatrack.ui.categoryOptions
import co.ke.pharmatrack.designsystem.PtTextField
import co.ke.pharmatrack.designsystem.PtTopBar
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.designsystem.StatusBadge
import co.ke.pharmatrack.designsystem.Tone
import co.ke.pharmatrack.domain.Barcode
import co.ke.pharmatrack.domain.Money
import co.ke.pharmatrack.scan.ScanEvents
import co.ke.pharmatrack.ui.Confirm
import co.ke.pharmatrack.ui.Loaded
import co.ke.pharmatrack.ui.rememberLoader
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val DOSAGE_FORMS = listOf("Tablet", "Capsule", "Syrup", "Suspension", "Cream", "Gel", "Ointment", "Lotion", "Injection", "Drops", "Inhaler", "Sachet")
/** A short fixed list, plus the product's current value when it is something else (e.g. "Powder"). */
private fun fixedOptions(list: List<String>, current: String): List<PickOption> =
    (if (current.isNotBlank() && list.none { it.equals(current, true) }) list + current else list).map { PickOption(it, it) }

private val BASE_UNITS = listOf("tablet", "capsule", "ml", "g", "unit", "bottle", "tube", "sachet", "pack", "vial", "inhaler", "piece")
private fun unitFor(form: String) = when (form.lowercase()) {
    "tablet" -> "tablet"; "capsule" -> "capsule"; "syrup", "suspension", "drops", "lotion" -> "ml"; "cream", "gel", "ointment" -> "g"
    "injection" -> "vial"; "sachet" -> "sachet"; else -> "unit"
}

/** Products (back office): every product incl. inactive, search, "needs a price". */
@Composable
fun ProductsScreen(g: AppGraph, session: SessionState, open: (String?) -> Unit, onBack: (() -> Unit)? = null) {
    var q by remember { mutableStateOf("") }
    var debounced by remember { mutableStateOf("") }
    var needsPrice by remember { mutableStateOf(false) }
    var page by remember { mutableIntStateOf(1) }
    val items = remember { mutableStateListOf<ProductDetail>() }
    var total by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    val c = Pt.colors
    LaunchedEffect(q) { delay(300); debounced = q }
    LaunchedEffect(debounced, needsPrice, page) {
        loading = true
        when (val r = g.catalog.products(debounced.trim(), page, needsPrice, null)) {
            is ApiResult.Ok -> { if (page == 1) items.clear(); items += r.value.items; total = r.value.total; failed = null }
            else -> failed = r.message
        }
        loading = false
    }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val nearEnd by remember { androidx.compose.runtime.derivedStateOf { (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= items.size - 3 } }
    LaunchedEffect(nearEnd, total) { if (nearEnd && !loading && items.isNotEmpty() && items.size < total) page++ }
    Column(Modifier.fillMaxSize()) {
        co.ke.pharmatrack.designsystem.PtTabHeader("Products", if (loading && items.isEmpty()) "Loading…" else co.ke.pharmatrack.domain.Words.count(total, "product"), onBack = onBack) {
            if (session.can("products.create")) IconButton({ open(null) }) { Icon(Icons.Outlined.Add, "Add a product") }
        }
        OutlinedTextField(q, { q = it; page = 1 }, Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.sm), singleLine = true,
            placeholder = { Text("Search name, brand, strength or barcode") }, leadingIcon = { Icon(Icons.Outlined.Search, null) }, shape = RoundedCornerShape(12.dp))
        Row(Modifier.padding(horizontal = Space.lg)) { FilterChip(needsPrice, { needsPrice = !needsPrice; page = 1 }, { Text("Needs a price") }) }
        when {
            failed != null && items.isEmpty() -> NeedsInternet("Products", { page = 1; failed = null })
            loading && items.isEmpty() -> androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().padding(top = Space.xxl), contentAlignment = Alignment.Center) {
                androidx.compose.material3.CircularProgressIndicator(color = c.green600)
            }
            !loading && items.isEmpty() -> EmptyState(if (debounced.isBlank() && !needsPrice) "No products yet" else "Nothing matches", if (debounced.isBlank()) null else "No products match \"$debounced\".")
            else -> LazyColumn(state = listState, contentPadding = PaddingValues(bottom = Space.xxl)) {
                items(items, key = { it.id!! }) { p ->
                    Row(Modifier.fillMaxWidth().clickable { open(p.id) }.padding(horizontal = Space.lg, vertical = Space.md), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                        co.ke.pharmatrack.ui.ProductThumb(g.api.http, g.api.baseUrl, p.imageUrl)
                        Column(Modifier.weight(1f)) {
                            Text(Words.withStrength(p.name, p.strength), style = MaterialTheme.typography.titleSmall)
                            Text(listOfNotNull(p.brandName, p.dosageForm).joinToString(" · "), color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                                if (!p.isActive) StatusBadge("Inactive"); if (p.priceCents <= 0) StatusBadge("Needs a price", Tone.Warning)
                                if (p.isControlled) StatusBadge("Controlled", Tone.Danger) else if (p.requiresPrescription) StatusBadge("Rx", Tone.Info)
                            }
                        }
                        MoneyText(p.priceCents, style = MaterialTheme.typography.titleSmall)
                    }
                }
                // More arrive as you scroll, like Inventory.
                if (items.size < total) item { Box(Modifier.fillMaxWidth().padding(Space.lg), contentAlignment = Alignment.Center) { androidx.compose.material3.CircularProgressIndicator(Modifier.size(24.dp), color = c.green600) } }
            }
        }
    }
}

/** Add or edit a product: catalogue autofill, scan for the GTIN, pack/unit prices, pack sizes, deactivate/delete. */
@Composable
fun ProductEditScreen(g: AppGraph, session: SessionState, productId: String?, onBack: () -> Unit, openOther: (String) -> Unit, toast: (String) -> Unit) {
    if (productId == null) { ProductForm(g, session, null, onBack, openOther, toast); return }
    val loader = rememberLoader(productId) { g.catalog.product(productId) }
    Scaffold(topBar = { PtTopBar("Product", onBack) }) { pad -> Loaded(loader, "This product", Modifier.padding(pad)) { ProductForm(g, session, it, onBack, openOther, toast) } }
}

private fun money(c: Long?) = c?.let { Money.fromCents(it) } ?: ""
private fun round2(x: Double) = Math.round(x * 100) / 100.0

@Composable
private fun ProductForm(g: AppGraph, session: SessionState, initial: ProductDetail?, onBack: () -> Unit, openOther: (String) -> Unit, toast: (String) -> Unit) {
    val c = Pt.colors
    val create = initial == null
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var brand by remember { mutableStateOf(initial?.brandName ?: "") }
    var generic by remember { mutableStateOf(initial?.genericName ?: "") }
    var maker by remember { mutableStateOf(initial?.manufacturer ?: "") }
    var strength by remember { mutableStateOf(initial?.strength ?: "") }
    var form by remember { mutableStateOf(initial?.dosageForm ?: "") }
    var gtin by remember { mutableStateOf(initial?.gtin ?: "") }
    var other by remember { mutableStateOf(initial?.barcodeRaw ?: "") }
    var category by remember { mutableStateOf(initial?.categoryId) }
    var supplier by remember { mutableStateOf(initial?.supplierId) }
    var unit by remember { mutableStateOf(initial?.baseUnit ?: "tablet") }
    var packLabel by remember { mutableStateOf(initial?.packLabel ?: "") }
    var upp by remember { mutableStateOf((initial?.unitsPerPack ?: 1).toString()) }
    var reorder by remember { mutableStateOf((initial?.reorderLevel ?: 10).toString()) }
    var price by remember { mutableStateOf(money(initial?.priceCents?.takeIf { it > 0 })) }
    var packPrice by remember { mutableStateOf("") }
    var cost by remember { mutableStateOf(money(initial?.costCents)) }
    var maxDisc by remember { mutableStateOf(initial?.maxDiscount?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: "") }
    var rx by remember { mutableStateOf(initial?.requiresPrescription ?: false) }
    var controlled by remember { mutableStateOf(initial?.isControlled ?: false) }
    var active by remember { mutableStateOf(initial?.isActive ?: true) }
    var errors by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var dup by remember { mutableStateOf<Pair<String, String?>?>(null) }
    var catalogQ by remember { mutableStateOf("") }
    var matches by remember { mutableStateOf<List<CatalogItem>>(emptyList()) }
    var packs by remember { mutableStateOf(initial?.packs.orEmpty()) }
    var editPack by remember { mutableStateOf<PackSize?>(null) }
    var newPack by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<DeleteImpact?>(null) }
    val scope = rememberCoroutineScope()
    var labels by remember { mutableStateOf<List<co.ke.pharmatrack.share.Labels.Item>?>(null) }
    var imageUrl by remember { mutableStateOf(initial?.imageUrl) }
    var splitting by remember { mutableStateOf(false) }
    var uploading by remember { mutableStateOf(false) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    fun upload(uri: android.net.Uri?) {
        if (uri == null) return
        scope.launch {
            uploading = true
            try {
                when (val r = g.catalog.uploadImage(co.ke.pharmatrack.ui.ProductImages.prepare(ctx, uri), "image/jpeg")) {
                    is ApiResult.Ok -> { imageUrl = r.value; toast(if (create) "Photo added" else "Photo added — tap Save to keep it") }
                    else -> toast(r.message)
                }
            } catch (e: Exception) { toast("Couldn't use that photo: ${e.message ?: "try another"}") }
            uploading = false
        }
    }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { upload(it) }
    var cameraUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val shoot = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.TakePicture()) { ok -> if (ok) upload(cameraUri) }
    val canCost = session.can("cost.view") && (create || initial?.costVisible == true)
    val canEdit = if (create) session.can("products.create") else session.can("products.edit")
    val cats by produceState(emptyList<co.ke.pharmatrack.data.stock.Category>()) { value = g.catalog.categories().getOrNull().orEmpty() }
    val sups by produceState(emptyList<co.ke.pharmatrack.data.stock.StockRepository.Supplier>()) { value = g.stock.suppliers().getOrNull().orEmpty() }
    val nUpp = upp.toIntOrNull() ?: 1

    LaunchedEffect(Unit) { ScanEvents.scans.collect { raw ->
        val e = Barcode.parse(raw)
        if (e.gtin != null) { gtin = e.gtin!!; toast("GTIN ${e.gtin} filled from the pack") } else { other = raw.trim(); toast("Barcode filled from the pack") }
    } }
    LaunchedEffect(catalogQ) { if (catalogQ.trim().length < 2) { matches = emptyList(); return@LaunchedEffect }; delay(250); matches = g.catalog.catalog(catalogQ.trim()).getOrNull().orEmpty() }
    fun apply(it: CatalogItem) {
        name = it.name; brand = it.brandName ?: ""; generic = it.genericName ?: ""; maker = it.manufacturer ?: ""; strength = it.strength ?: ""
        form = it.dosageForm ?: form; unit = it.baseUnit ?: unitFor(form); it.packLabel?.let { l -> packLabel = l }; it.unitsPerPack?.takeIf { u -> u > 1 }?.let { u -> upp = u.toString() }
        if (gtin.isBlank()) gtin = it.gtin ?: ""; rx = it.requiresPrescription; controlled = it.isControlled
        if (price.isBlank()) it.referencePriceCents?.let { p -> price = Money.fromCents(p) }
        catalogQ = ""; matches = emptyList()
    }
    val priceCents = runCatching { Money.toCents(price) }.getOrNull()
    val costCents = cost.takeIf { it.isNotBlank() }?.let { runCatching { Money.toCents(it) }.getOrNull() }
    val problems = buildMap {
        if (name.isBlank()) put("name", "Generic name is required")
        if (create && form.isBlank()) put("form", "Dosage form is required")
        if (unit.isBlank()) put("unit", "Base unit is required")
        if (priceCents == null || priceCents <= 0) put("price", "Enter a selling price above 0")
        if (cost.isNotBlank() && (costCents == null || costCents < 0)) put("cost", "Enter a valid cost (0 or more), or leave it blank")
        if ((upp.toIntOrNull() ?: 0) < 1) put("upp", "Use a whole number, 1 or more")
        if ((reorder.toIntOrNull() ?: -1) < 0) put("reorder", "Use a whole number, 0 or more")
        if (maxDisc.isNotBlank() && (maxDisc.toDoubleOrNull()?.let { it in 0.0..100.0 } != true)) put("disc", "Between 0 and 100, or leave blank for no limit")
    }
    fun err(k: String) = if (errors) problems[k] else null

    fun save(next: Boolean) = scope.launch {
        if (problems.isNotEmpty()) { errors = true; toast("Check the highlighted fields"); return@launch }
        saving = true
        val p = ProductDetail(initial?.id, name, brand, generic, maker, gtin, other, strength, form, category?.takeUnless { it.startsWith("default:") }, supplier, unit, packLabel, nUpp,
            costCents, canCost, priceCents!!, reorder.toInt(), maxDisc.toDoubleOrNull(), controlled, rx, imageUrl, active)
        when (val r = g.catalog.save(p, category?.takeIf { it.startsWith("default:") }?.removePrefix("default:"), canCost)) {
            is ApiResult.Ok -> { toast(if (create) "${p.name} added" else "Product saved"); if (next) { name = ""; brand = ""; generic = ""; strength = ""; gtin = ""; other = ""; price = ""; cost = ""; errors = false } else onBack() }
            is ApiResult.Http -> if (r.status == 409 && r.body.str("existing_product_id") != null) dup = r.message to r.body.str("existing_product_id") else toast(r.message)
            is ApiResult.Network -> toast(r.message)
        }
        saving = false
    }

    Scaffold(topBar = { if (create) PtTopBar("Add a product", onBack) }, containerColor = c.bg) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(Space.lg).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            if (!canEdit) Banner("You can view this product but not change it.", Tone.Info)
            if (create) PtCard(Modifier.fillMaxWidth()) {
                PtTextField(catalogQ, { catalogQ = it }, "Find in the drug catalogue", placeholder = "e.g. amoxicillin 500")
                matches.forEach { m -> Text("${Words.withStrength(m.name, m.strength)}${m.dosageForm?.let { " · $it" } ?: ""}${m.brandName?.let { " · $it" } ?: ""}", Modifier.fillMaxWidth().heightIn(min = 48.dp).wrapContentHeight(androidx.compose.ui.Alignment.CenterVertically).clickable { apply(m) }.padding(vertical = Space.sm)) }
            }
            Section("What it is") {
                PtTextField(name, { name = it }, "Generic name", placeholder = "e.g. Amoxicillin", error = err("name"))
                PtTextField(brand, { brand = it }, "Brand name (optional)", placeholder = "e.g. Amoxil")
                if (create) PtTextField(generic, { generic = it }, "International generic name (optional)")
                PtTextField(maker, { maker = it }, "Manufacturer (optional)")
                PtTextField(strength, { strength = it }, "Strength", placeholder = "e.g. 500mg")
                val forms = remember(form) { fixedOptions(DOSAGE_FORMS, form) }
                PickerField("Dosage form", forms, forms.firstOrNull { it.id.equals(form, true) }?.id, { f -> if (f != null) { form = f; if (create) unit = unitFor(f) } },
                    enabled = canEdit, error = err("form"))
                PickerField("Category", remember(cats) { categoryOptions(cats) }, category, { category = it }, enabled = canEdit, placeholder = "None")
                PickerField("Default supplier", remember(sups) { listOf(PickOption(null, "None")) + sups.sortedBy { it.name.lowercase() }.map { PickOption(it.id, it.name, detail = it.phone) } },
                    supplier, { supplier = it }, enabled = canEdit, placeholder = "None")
            }
            Section("Photo") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                    co.ke.pharmatrack.ui.ProductThumb(g.api.http, g.api.baseUrl, imageUrl, 72.dp)
                    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        if (canEdit) {
                            PtButton(if (imageUrl == null) "Choose photo" else "Change photo", {
                                pick.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }, kind = ButtonKind.Secondary, loading = uploading)
                            Row {
                                TextButton({
                                    val f = java.io.File(co.ke.pharmatrack.share.Share.dir(ctx), "camera-${System.currentTimeMillis()}.jpg")
                                    cameraUri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                                    shoot.launch(cameraUri!!)
                                }, enabled = !uploading) { Text("Take photo") }
                                if (imageUrl != null) TextButton({ imageUrl = null }, enabled = !uploading) { Text("Remove", color = c.red) }
                            }
                        } else if (imageUrl == null) Text("No photo", color = c.textSecondary)
                    }
                }
            }
            Section("Barcode") {
                PtTextField(gtin, { gtin = it.trim() }, "Barcode number (GTIN)", keyboardType = KeyboardType.Number)
                Text("The number under the pack's barcode — or scan the pack.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                PtTextField(other, { other = it.trim() }, "Other barcode (optional)")
            }
            Section("How it's sold") {
                Text("Base unit — the smallest unit you sell; prices and stock count in this.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                val units = remember(unit) { fixedOptions(BASE_UNITS, unit) }
                PickerField("Base unit", units, units.firstOrNull { it.id.equals(unit, true) }?.id, { u -> if (u != null) unit = u }, enabled = canEdit, error = err("unit"))
                PtTextField(packLabel, { packLabel = it }, "Pack name (optional)", placeholder = "e.g. Box")
                PtTextField(upp, { upp = it.filter(Char::isDigit).take(5) }, "${unit}s per pack", keyboardType = KeyboardType.Number, error = err("upp"))
                PtTextField(reorder, { reorder = it.filter(Char::isDigit).take(6) }, "Low-stock alert at", keyboardType = KeyboardType.Number, error = err("reorder"))
                if (!create && canEdit && !initial!!.isControlled && session.me?.branchLocked != true)
                    TextButton({ splitting = true }) { Text("Sell in smaller units…") }
            }
            Section("Price") {
                if (nUpp > 1) PtTextField(packPrice, { packPrice = it.filter { ch -> ch.isDigit() || ch == '.' }; it.toDoubleOrNull()?.let { v -> price = round2(v / nUpp).toString() } },
                    "Price per ${packLabel.ifBlank { "pack" }} of $nUpp (KES)", keyboardType = KeyboardType.Decimal)
                PtTextField(price, { price = it.filter { ch -> ch.isDigit() || ch == '.' }; it.toDoubleOrNull()?.let { v -> if (nUpp > 1) packPrice = round2(v * nUpp).toString() } },
                    "Selling price per $unit (KES)", keyboardType = KeyboardType.Decimal, error = err("price"))
                if (canCost) {
                    PtTextField(cost, { cost = it.filter { ch -> ch.isDigit() || ch == '.' } }, "Cost per $unit (KES, optional)", keyboardType = KeyboardType.Decimal, error = err("cost"))
                    if (priceCents != null && priceCents > 0 && costCents != null) Text("Margin ${Math.round((priceCents - costCents) * 1000.0 / priceCents) / 10.0}%", color = c.textSecondary)
                }
                PtTextField(maxDisc, { maxDisc = it.filter { ch -> ch.isDigit() || ch == '.' }.take(5) }, "Max discount % (optional)", keyboardType = KeyboardType.Decimal, error = err("disc"))
                Text("Cap on the discount a cashier can give. Blank = no limit.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            Section("Rules") {
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Prescription only", Modifier.weight(1f)); PtSwitch("Prescription only", rx, { rx = it }) }
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Controlled substance", Modifier.weight(1f)); PtSwitch("Controlled substance", controlled, { controlled = it }) }
                if (!create) Row(verticalAlignment = Alignment.CenterVertically) { Text("Active", Modifier.weight(1f)); PtSwitch("Active", active, { active = it }) }
            }
            if (!create) Section("Pack sizes") {
                if (packs.isEmpty()) Text("Sold only per $unit. Add a pack size (e.g. Strip of 10) to sell it by the pack too.", color = c.textSecondary)
                packs.forEach { pk -> Row(Modifier.fillMaxWidth().clickable(enabled = canEdit) { editPack = pk }.padding(vertical = Space.sm), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(pk.label, style = MaterialTheme.typography.titleSmall); Text("${pk.units} ${unit}s${pk.barcode?.let { " · $it" } ?: ""}", color = c.textSecondary, style = MaterialTheme.typography.bodySmall) }
                    if (!pk.isActive) StatusBadge("Not sold"); MoneyText(pk.priceCents)
                } }
                if (canEdit) PtButton("Add pack size", { newPack = true }, kind = ButtonKind.Secondary)
            }
            if (!create) {
                val printable = labelItems(initial!!.copy(name = name.ifBlank { initial.name }, gtin = gtin.ifBlank { null }, barcodeRaw = other.ifBlank { null },
                    priceCents = runCatching { Money.toCents(price) }.getOrNull() ?: initial.priceCents, packs = packs))
                PtButton("Print barcode labels", { if (printable.isEmpty()) toast("Add a barcode (or save to get one) before printing labels") else labels = printable },
                    Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
            }
            labels?.let { LabelDialog(g, it, onDismiss = { labels = null }, toast = toast) }
            if (splitting) SplitUnitDialog(g, initial!!, onDismiss = { splitting = false }, onDone = { newUnit ->
                splitting = false; toast("${initial.name} now sells per $newUnit — the ${initial.baseUnit} is kept as a pack size"); openOther(initial.id!!)
            }, toast = toast)
            if (canEdit) {
                PtButton("Save", { save(false) }, Modifier.fillMaxWidth(), loading = saving, large = true)
                if (create) PtButton("Save & add next", { save(true) }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
            }
            if (!create && session.can("products.delete")) PtButton("Remove this product", {
                scope.launch { when (val r = g.catalog.deleteImpact(initial!!.id!!)) { is ApiResult.Ok -> deleting = r.value; else -> toast(r.message) } }
            }, Modifier.fillMaxWidth(), kind = ButtonKind.Ghost)
        }
    }
    dup?.let { (msg, id) -> co.ke.pharmatrack.ui.Confirm("Already in your catalogue", msg, "Open it", onConfirm = { id?.let(openOther) },
        onDismiss = { dup = null }, cancel = "Stay here") }
    if (newPack || editPack != null) PackSizeDialog(editPack, unit, { newPack = false; editPack = null }) { label, units, cents, code, on ->
        scope.launch {
            when (val r = g.catalog.savePack(initial!!.id!!, editPack, label, units, cents, code, on)) {
                is ApiResult.Ok -> { toast(if (editPack == null) "Pack size added" else "Pack size updated"); packs = g.catalog.product(initial.id!!).getOrNull()?.packs ?: packs; newPack = false; editPack = null }
                else -> toast(r.message)
            }
        }
    }
    deleting?.let { impact -> DeleteSheet(g, initial!!, impact, session, onDone = { deleting = null; onBack() }, onDismiss = { deleting = null }, toast = toast) }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) = PtCard(Modifier.fillMaxWidth()) {
    Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() }); content()
}

@Composable
private fun PackSizeDialog(pack: PackSize?, unit: String, onDismiss: () -> Unit, onSave: (String, Int, Long, String?, Boolean) -> Unit) {
    var label by remember { mutableStateOf(pack?.label ?: "") }
    var units by remember { mutableStateOf(pack?.units?.toString() ?: "") }
    var price by remember { mutableStateOf(pack?.priceCents?.let { Money.fromCents(it) } ?: "") }
    var code by remember { mutableStateOf(pack?.barcode ?: "") }
    var on by remember { mutableStateOf(pack?.isActive ?: true) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (pack == null) "Add pack size" else "Edit pack size") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            PtTextField(label, { label = it }, "Pack name", placeholder = "e.g. Strip of 10")
            PtTextField(units, { units = it.filter(Char::isDigit).take(5) }, "${unit.replaceFirstChar(Char::uppercase)}s per pack", keyboardType = KeyboardType.Number)
            PtTextField(price, { price = it.filter { ch -> ch.isDigit() || ch == '.' } }, "Selling price (KES)", keyboardType = KeyboardType.Decimal)
            PtTextField(code, { code = it.trim() }, "Barcode", placeholder = "Scan or type — optional")
            if (pack != null) Row(verticalAlignment = Alignment.CenterVertically) { Text("Sold at the till", Modifier.weight(1f)); PtSwitch("Sold at the till", on, { on = it }) }
            error?.let { Text(it, color = Pt.colors.red) }
        }
    }, confirmButton = { TextButton({
        val n = units.toIntOrNull() ?: 0; val cents = runCatching { Money.toCents(price) }.getOrNull() ?: 0
        error = when { label.isBlank() -> "Give the pack a name, e.g. Strip of 10"; n < 1 -> "How many ${unit}s are in this pack (1 or more)"; cents <= 0 -> "Enter a selling price above 0"; else -> null }
        if (error == null) onSave(label, n, cents, code, on)
    }) { Text("Save") } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

@Composable
private fun DeleteSheet(g: AppGraph, p: ProductDetail, impact: DeleteImpact, session: SessionState, onDone: () -> Unit, onDismiss: () -> Unit, toast: (String) -> Unit) {
    var permanent by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val c = Pt.colors
    fun run(block: suspend () -> ApiResult<*>, ok: String) = scope.launch { when (val r = block()) { is ApiResult.Ok -> { toast(ok); onDone() }; else -> toast(r.message) } }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Remove “${p.name}”?") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            when {
                impact.clean -> Text("This product has never been stocked or sold, so it can be deleted cleanly. This can't be undone.")
                permanent -> {
                    Text("This permanently erases the product, its pack sizes and barcode, ${Words.count(impact.batches, "batch")} — including ${Words.count(impact.unitsOnHand, "unit")} still on hand — and ${impact.adjustments} stock adjustments.")
                    Text("Kept: ${impact.saleLines} past sales lines (receipts, revenue and profit stay correct), controlled-substance register entries and a full record in the audit log.", color = c.textSecondary)
                    PtTextField(typed, { typed = it }, "Type ${p.name} to confirm", error = if (typed.isNotBlank() && !typed.trim().equals(p.name.trim(), true)) "That doesn't match the product name yet" else null)
                }
                else -> {
                    Text("This product has history attached: ${Words.count(impact.batches, "batch")} · ${Words.count(impact.unitsOnHand, "unit")} on hand, ${Words.count(impact.saleLines, "sale")} lines, ${impact.adjustments} stock adjustments, ${impact.prescriptionLines} prescription lines.")
                    if (session.can("products.edit") && p.isActive) Text("Deactivate (recommended): hidden from POS and inventory. All history is kept and you can reactivate it any time.", color = c.textSecondary)
                    if (!impact.canDeletePermanently && !session.can("products.edit")) Text("Ask an owner or manager to deactivate or permanently delete it.")
                }
            }
        }
    }, confirmButton = {
        when {
            impact.clean -> TextButton({ run({ g.catalog.delete(p.id!!, null) }, "${p.name} deleted") }) { Text("Delete", color = c.red) }
            permanent -> TextButton({ run({ g.catalog.delete(p.id!!, typed.trim()) }, "${p.name} permanently deleted") }, enabled = typed.trim().equals(p.name.trim(), true)) { Text("Delete permanently", color = c.red) }
            else -> Row {
                if (impact.canDeletePermanently) TextButton({ permanent = true }) { Text("Delete permanently…", color = c.red) }
                if (session.can("products.edit") && p.isActive) TextButton({ run({ g.catalog.setActive(p.id!!, false) }, "${p.name} deactivated — hidden from POS and inventory") }) { Text("Deactivate") }
            }
        }
    }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

/**
 * "Sell in smaller units" (web SplitUnitPanel): re-base the product onto a
 * smaller unit, e.g. a strip into 10 capsules. Stock, batches and history are
 * converted on the server; the old unit stays as a pack size at its price.
 */
@Composable
private fun SplitUnitDialog(g: AppGraph, p: ProductDetail, onDismiss: () -> Unit, onDone: (String) -> Unit, toast: (String) -> Unit) {
    var unit by remember { mutableStateOf("") }
    var factor by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val units by produceState(emptyList<String>()) { value = g.catalog.units().getOrNull()?.baseUnits.orEmpty() }
    val n = factor.toIntOrNull()
    val valid = unit.isNotBlank() && n != null && n in 2..1000 && !unit.trim().equals(p.baseUnit, true)
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Sell in smaller units") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text("Split each ${p.baseUnit} into smaller units so you can sell loose (e.g. a strip into capsules). Stock, batches and history are converted; the ${p.baseUnit} stays available as a pack size at its current price.",
                color = Pt.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            Text("Save any other changes on this product first.", color = Pt.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            PtTextField(factor, { factor = it.filter(Char::isDigit).take(4) }, "Units per ${p.baseUnit}", placeholder = "e.g. 10", keyboardType = KeyboardType.Number)
            PtTextField(unit, { unit = it.take(40) }, "New unit name", placeholder = "e.g. capsule")
            if (units.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                units.filter { !it.equals(p.baseUnit, true) }.take(12).forEach { u -> FilterChip(unit == u, { unit = u }, { Text(u) }) }
            }
            if (valid) {
                val exact = p.priceCents / n!!.toDouble()
                val rounded = Math.round(exact)
                Text("1 ${p.baseUnit} = $n ${unit.trim()}s · new price KES ${Money.fromCents(rounded)} per ${unit.trim()}${if (exact != rounded.toDouble()) " (rounded)" else ""}",
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
    }, confirmButton = { TextButton({
        if (!valid || busy) return@TextButton
        scope.launch {
            busy = true
            when (val r = g.catalog.splitUnit(p.id!!, unit, n!!)) { is ApiResult.Ok -> onDone(unit.trim()); else -> toast(r.message) }
            busy = false
        }
    }, enabled = valid && !busy) { Text("Convert") } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}
