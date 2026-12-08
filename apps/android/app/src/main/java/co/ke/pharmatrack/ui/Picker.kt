package co.ke.pharmatrack.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.Space

/** One choice in a [PickerField]. [path] is what the field shows once chosen (e.g. "Parent › Child"). */
data class PickOption(val id: String?, val label: String, val path: String = label, val indent: Boolean = false, val detail: String? = null)

/** Main categories A–Z, each followed by its subcategories; "None" first. */
fun categoryOptions(cats: List<co.ke.pharmatrack.data.stock.Category>): List<PickOption> {
    val ids = cats.map { it.id }.toSet()
    val children = cats.filter { it.parentId != null && it.parentId in ids }.groupBy { it.parentId }
    val tops = cats.filter { it.parentId == null || it.parentId !in ids }.sortedBy { it.name.lowercase() }
    return listOf(PickOption(null, "None")) + tops.flatMap { t ->
        listOf(PickOption(t.id, t.name)) + children[t.id].orEmpty().sortedBy { it.name.lowercase() }
            .map { ch -> PickOption(ch.id, ch.name, "${t.name} › ${ch.name}", indent = true) }
    }
}

/**
 * A form field that opens a list to choose from (a bottom sheet, with search when
 * the list is long) — instead of a wall of chips the person has to scroll past.
 */
@Composable
fun PickerField(
    label: String,
    options: List<PickOption>,
    selectedId: String?,
    onPick: (String?) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    error: String? = null,
    placeholder: String = "Choose",
    searchAt: Int = 9,
) {
    var open by remember { mutableStateOf(false) }
    val chosen = options.firstOrNull { it.id == selectedId }
    val c = Pt.colors
    Box(modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = chosen?.path ?: "", onValueChange = {}, readOnly = true, enabled = enabled, singleLine = true,
            label = { Text(label) }, placeholder = { Text(placeholder, color = c.textTertiary) },
            trailingIcon = { Icon(Icons.Outlined.ArrowDropDown, null) },
            isError = error != null, supportingText = error?.let { { Text(it, color = c.red) } },
            shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.green600, focusedLabelColor = c.green600),
        )
        // The whole field opens the list (a read-only text field swallows taps otherwise).
        Spacer(
            Modifier.matchParentSize().clickable(enabled = enabled) { open = true }
                .semantics { role = Role.DropdownList; contentDescription = "$label: ${chosen?.path ?: placeholder}" },
        )
    }
    if (open) PickerSheet(label, options, selectedId, options.size >= searchAt, { open = false; onPick(it) }) { open = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickerSheet(title: String, options: List<PickOption>, selectedId: String?, searchable: Boolean, pick: (String?) -> Unit, dismiss: () -> Unit) {
    var q by remember { mutableStateOf("") }
    val c = Pt.colors
    val shown = if (q.isBlank()) options else {
        val needle = q.trim().lowercase()
        options.filter { it.id != null && (it.path.lowercase().contains(needle) || it.detail?.lowercase()?.contains(needle) == true) }
    }
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = searchable)) {
        Column(Modifier.padding(horizontal = Space.lg).navigationBarsPadding()) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = Space.sm))
            if (searchable) OutlinedTextField(
                q, { q = it }, Modifier.fillMaxWidth().padding(bottom = Space.sm), singleLine = true,
                placeholder = { Text("Search", color = c.textTertiary) }, leadingIcon = { Icon(Icons.Outlined.Search, null) },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.green600, cursorColor = c.green600),
            )
            if (shown.isEmpty()) Text("Nothing matches \"${q.trim()}\"", color = c.textSecondary, modifier = Modifier.padding(vertical = Space.lg))
            LazyColumn(Modifier.heightIn(max = 520.dp)) {
                items(shown, key = { it.id ?: "\u0000none" }) { o ->
                    val selected = o.id == selectedId
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { pick(o.id) }
                            .padding(start = if (o.indent && q.isBlank()) Space.xl else 0.dp, top = Space.sm, bottom = Space.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (q.isBlank()) o.label else o.path,
                                style = if (o.indent || o.id == null) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.titleSmall,
                                color = if (selected) c.green600 else if (o.id == null) c.textSecondary else c.text,
                            )
                            o.detail?.let { Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall) }
                        }
                        if (selected) { Spacer(Modifier.width(Space.sm)); Icon(Icons.Outlined.Check, "Selected", tint = c.green600) }
                    }
                }
            }
        }
    }
}
