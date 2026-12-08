package co.ke.pharmatrack.feature.stock

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import co.ke.pharmatrack.designsystem.PtTextField
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** A YYYY-MM-DD date with a calendar picker; [min]/[max] limit the choice. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, min: LocalDate? = null, max: LocalDate? = null, error: String? = null) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        // Shown as "Tue, 8 Dec 2026"; the value itself stays YYYY-MM-DD.
        PtTextField(co.ke.pharmatrack.domain.Words.day(value), {}, label, placeholder = "Choose a date", error = error, enabled = true)
        Box(Modifier.matchParentSize().clickable(onClickLabel = "Choose a date") { open = true }
            .semantics { role = androidx.compose.ui.semantics.Role.Button; contentDescription = "$label: ${co.ke.pharmatrack.domain.Words.day(value).ifEmpty { "not set" }}" })
    }
    if (open) {
        val initial = runCatching { LocalDate.parse(value) }.getOrNull()?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
        val state = rememberDatePickerState(initialSelectedDateMillis = initial, selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                val d = Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate()
                return (min == null || !d.isBefore(min)) && (max == null || !d.isAfter(max))
            }
        })
        DatePickerDialog(onDismissRequest = { open = false }, confirmButton = {
            TextButton({ state.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) }; open = false }) { Text("OK") }
        }, dismissButton = { TextButton({ open = false }) { Text("Cancel") } }) { DatePicker(state) }
    }
}
