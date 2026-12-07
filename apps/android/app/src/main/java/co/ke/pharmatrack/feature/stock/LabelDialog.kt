package co.ke.pharmatrack.feature.stock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import co.ke.pharmatrack.AppGraph
import co.ke.pharmatrack.data.net.getOrNull
import co.ke.pharmatrack.data.stock.ProductDetail
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.Segmented
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.domain.Money
import co.ke.pharmatrack.domain.barcode.Code128
import co.ke.pharmatrack.share.Labels

/** The product's printable codes: its own barcode and each pack size's. */
fun labelItems(p: ProductDetail): List<Labels.Item> = buildList {
    (p.gtin ?: p.barcodeRaw)?.takeIf(Code128::canEncode)?.let { add(Labels.Item(it, p.name, p.priceCents.takeIf { c -> c > 0 })) }
    p.packs.filter { it.isActive && Code128.canEncode(it.barcode) }.forEach { add(Labels.Item(it.barcode!!, "${p.name} — ${it.label}", it.priceCents)) }
}

@Composable
fun LabelDialog(g: AppGraph, items: List<Labels.Item>, onDismiss: () -> Unit, toast: (String) -> Unit) {
    val context = LocalContext.current
    val copies = remember { mutableStateListOf(*items.map { 1 }.toTypedArray()) }
    var layout by remember { mutableIntStateOf(0) }
    // The pharmacy's label stock (Settings → Pharmacy details); 40×30 mm when offline.
    val labelSize by produceState("40x30mm") { g.settingsAdmin.load().getOrNull()?.org?.labelSize?.let { value = it } }
    fun make() = Labels.pdf(context, items.mapIndexed { i, it -> it.copy(copies = copies[i]) }, sheet = layout == 1, labelSize = labelSize)
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Print barcode labels") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Segmented(listOf("Label printer", "A4 sheet"), layout, { layout = it }, Modifier.fillMaxWidth())
            Text(if (layout == 0) "One label per page, $labelSize." else "A grid of labels on A4 for any printer.", color = Pt.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            items.forEachIndexed { i, it -> Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(it.name, style = MaterialTheme.typography.bodyMedium)
                    Text(it.code + (it.priceCents?.let { c -> " · KES " + Money.fromCents(c) } ?: ""), color = Pt.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                }
                IconButton({ if (copies[i] > 1) copies[i]-- }) { Icon(Icons.Outlined.Remove, "Fewer copies") }
                Text("${copies[i]}")
                IconButton({ if (copies[i] < 200) copies[i]++ }) { Icon(Icons.Outlined.Add, "More copies") }
            } }
        }
    }, confirmButton = { TextButton({
        runCatching { Labels.print(context, make(), layout == 1, labelSize) }.onFailure { toast("Couldn't open printing: ${it.message}") }
    }) { Text("Print") } }, dismissButton = { Row {
        TextButton({ runCatching { Labels.share(context, make()) }.onFailure { toast("Couldn't make the PDF") } }) { Text("Share PDF") }
        TextButton(onDismiss) { Text("Close") }
    } })
}
