package co.ke.pharmatrack.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * PharmaTrack colours: the web `--pt-*` tokens (apps/web/app/globals.css,
 * mirrored in apps/mobile/src/theme/tokens.ts). Dynamic colour stays off so
 * the brand looks the same on every phone (ADR-022).
 */
@Immutable
data class PtColors(
    val green: Color, val green600: Color, val greenCta: Color, val green50: Color, val green100: Color,
    val bg: Color, val surface: Color, val muted: Color, val mutedStrong: Color,
    val border: Color, val borderStrong: Color,
    val text: Color, val textSecondary: Color, val textTertiary: Color,
    val red: Color, val red50: Color, val amber: Color, val amber50: Color, val blue: Color, val blue50: Color,
    val onAccent: Color, val scrim: Color, val dark: Boolean,
)

val LightColors = PtColors(
    green = Color(0xFF16A34A), green600 = Color(0xFF15803D), greenCta = Color(0xFF15803D), green50 = Color(0xFFF0FDF4), green100 = Color(0xFFDCFCE7),
    bg = Color(0xFFF9FAFB), surface = Color.White, muted = Color(0xFFF9FAFB), mutedStrong = Color(0xFFF3F4F6),
    border = Color(0xFFE5E7EB), borderStrong = Color(0xFFD1D5DB),
    text = Color(0xFF111827), textSecondary = Color(0xFF6B7280), textTertiary = Color(0xFF9CA3AF),
    red = Color(0xFFEF4444), red50 = Color(0xFFFEF2F2), amber = Color(0xFFB45309), amber50 = Color(0xFFFFFBEB),
    blue = Color(0xFF1D4ED8), blue50 = Color(0xFFEFF6FF),
    onAccent = Color.White, scrim = Color(0x8C000000), dark = false,
)

val DarkColors = PtColors(
    green = Color(0xFF22C55E), green600 = Color(0xFF16A34A), greenCta = Color(0xFF15803D), green50 = Color(0xFF0F2A1B), green100 = Color(0xFF173A26),
    bg = Color(0xFF0E1116), surface = Color(0xFF171B21), muted = Color(0xFF1C212A), mutedStrong = Color(0xFF232A34),
    border = Color(0xFF2A313B), borderStrong = Color(0xFF3A424D),
    text = Color(0xFFE6E8EB), textSecondary = Color(0xFF9BA3AF), textTertiary = Color(0xFF6B7480),
    red = Color(0xFFF87171), red50 = Color(0xFF2A1517), amber = Color(0xFFFBBF24), amber50 = Color(0xFF2A2210),
    blue = Color(0xFF93C5FD), blue50 = Color(0xFF14213A),
    onAccent = Color.White, scrim = Color(0xA6000000), dark = true,
)

val LocalPtColors = staticCompositionLocalOf { LightColors }

/** 4-pt spacing scale (same as the Expo app). */
object Space {
    val xxs = 2.dp; val xs = 4.dp; val sm = 8.dp; val md = 12.dp; val lg = 16.dp; val xl = 24.dp; val xxl = 32.dp; val xxxl = 48.dp
}

object Radius {
    val sm = 6.dp; val md = 10.dp; val lg = 14.dp; val xl = 20.dp
}

/** Body is 16 sp so till text reads at arm's length. Money uses tabular figures. */
private val PtTypography = Typography(
    displaySmall = TextStyle(fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.ExtraBold),
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold),
)

/** Money and counts: digits all the same width so columns line up. */
val TabularNums = TextStyle(fontFeatureSettings = "tnum")

@Composable
fun PharmaTrackTheme(theme: String = "system", content: @Composable () -> Unit) {
    val dark = when (theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val c = if (dark) DarkColors else LightColors
    val scheme = if (dark) {
        darkColorScheme(
            primary = c.green, onPrimary = Color(0xFF052E16), primaryContainer = c.green100, onPrimaryContainer = Color(0xFFDCFCE7),
            secondary = c.green600, background = c.bg, onBackground = c.text, surface = c.surface, onSurface = c.text,
            surfaceVariant = c.mutedStrong, onSurfaceVariant = c.textSecondary, surfaceContainer = c.muted,
            surfaceContainerHigh = c.mutedStrong, surfaceContainerLow = c.surface, outline = c.borderStrong, outlineVariant = c.border,
            error = c.red, onError = Color.White, errorContainer = c.red50, onErrorContainer = c.red,
        )
    } else {
        lightColorScheme(
            primary = c.green600, onPrimary = Color.White, primaryContainer = c.green100, onPrimaryContainer = Color(0xFF14532D),
            secondary = c.green600, background = c.bg, onBackground = c.text, surface = c.surface, onSurface = c.text,
            surfaceVariant = c.mutedStrong, onSurfaceVariant = c.textSecondary, surfaceContainer = c.mutedStrong,
            surfaceContainerHigh = c.mutedStrong, surfaceContainerLow = c.surface, outline = c.borderStrong, outlineVariant = c.border,
            error = c.red, onError = Color.White, errorContainer = c.red50, onErrorContainer = Color(0xFFB91C1C),
        )
    }
    CompositionLocalProvider(LocalPtColors provides c) {
        MaterialTheme(
            colorScheme = scheme,
            typography = PtTypography,
            shapes = Shapes(small = RoundedCornerShape(Radius.sm), medium = RoundedCornerShape(Radius.md), large = RoundedCornerShape(Radius.lg)),
        ) {
            // Text outside a Scaffold/Surface (e.g. the sign-in title) would otherwise be
            // the default black, invisible in dark theme (found on a device test).
            CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides c.text, content = content)
        }
    }
}

/** `Pt.colors.green` etc. */
object Pt {
    val colors: PtColors @Composable get() = LocalPtColors.current
}

