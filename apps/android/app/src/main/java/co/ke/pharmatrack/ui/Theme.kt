package co.ke.pharmatrack.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Brand tokens. Web: --primary oklch(0.528 0.154 150.7) light /
// oklch(0.62 0.16 150.7) dark; bg matches the splash (#f9fafb / #0e1116).
// Phase 1 maps the full --pt-* token set; dynamic color stays off (ADR-022).
private val Green = Color(0xFF15803D)
private val GreenDark = Color(0xFF22A355)

private val Light = lightColorScheme(
    primary = Green,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCFCE7),
    onPrimaryContainer = Color(0xFF14532D),
    background = Color(0xFFF9FAFB),
    surface = Color.White,
    surfaceContainer = Color(0xFFF3F4F6),
)

private val Dark = darkColorScheme(
    primary = GreenDark,
    onPrimary = Color(0xFF052E16),
    primaryContainer = Color(0xFF14532D),
    onPrimaryContainer = Color(0xFFDCFCE7),
    background = Color(0xFF0E1116),
    surface = Color(0xFF151A21),
    surfaceContainer = Color(0xFF1C222B),
)

@Composable
fun PharmaTrackTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}
