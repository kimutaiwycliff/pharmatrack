package co.ke.pharmatrack.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Four dots that fill as the PIN is typed. */
@Composable
fun PinDots(length: Int, filled: Int, error: Boolean = false, modifier: Modifier = Modifier) {
    val c = Pt.colors
    Row(modifier.semantics { contentDescription = "$filled of $length digits entered" }, horizontalArrangement = Arrangement.spacedBy(Space.lg)) {
        repeat(length) { i ->
            val on = i < filled
            Box(
                Modifier.size(16.dp).background(if (on) (if (error) c.red else c.green600) else c.surface, CircleShape)
                    .border(2.dp, if (error) c.red else if (on) c.green600 else c.borderStrong, CircleShape),
            )
        }
    }
}

/** A large number pad for PINs and amounts; works with gloves on a till phone. */
@Composable
fun NumberPad(onDigit: (Char) -> Unit, onBackspace: () -> Unit, modifier: Modifier = Modifier, extraKey: String? = null, onExtra: (() -> Unit)? = null) {
    val haptics = LocalHapticFeedback.current
    val rows = listOf("123", "456", "789")
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        rows.forEach { r -> Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) { r.forEach { d -> Key(d.toString(), Modifier.weight(1f)) { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onDigit(d) } } } }
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            if (extraKey != null && onExtra != null) Key(extraKey, Modifier.weight(1f)) { onExtra() } else Box(Modifier.weight(1f))
            Key("0", Modifier.weight(1f)) { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onDigit('0') }
            Surface(onClick = onBackspace, modifier = Modifier.weight(1f).height(60.dp), shape = RoundedCornerShape(Radius.lg), color = Pt.colors.surface) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.AutoMirrored.Outlined.Backspace, "Delete") }
            }
        }
    }
}

@Composable
private fun Key(label: String, modifier: Modifier, onClick: () -> Unit) {
    val c = Pt.colors
    Surface(onClick = onClick, modifier = modifier.height(60.dp), shape = RoundedCornerShape(Radius.lg), color = c.mutedStrong) {
        Box(contentAlignment = Alignment.Center) { Text(label, style = MaterialTheme.typography.headlineSmall.merge(TabularNums)) }
    }
}
