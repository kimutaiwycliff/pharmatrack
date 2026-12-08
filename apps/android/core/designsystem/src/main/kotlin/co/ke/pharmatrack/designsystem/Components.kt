package co.ke.pharmatrack.designsystem

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import co.ke.pharmatrack.domain.Money

enum class ButtonKind { Primary, Secondary, Danger, Ghost }

/** 48 dp minimum touch target; shows a spinner and blocks taps while [loading]. */
@Composable
fun PtButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.Primary,
    loading: Boolean = false,
    enabled: Boolean = true,
    large: Boolean = false,
    icon: ImageVector? = null,
) {
    val c = Pt.colors
    val height = if (large) 56.dp else 48.dp
    val content: @Composable () -> Unit = {
        if (loading) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = if (kind == ButtonKind.Primary || kind == ButtonKind.Danger) c.onAccent else c.green600)
        } else {
            if (icon != null) { Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(Space.sm)) }
            Text(text, style = MaterialTheme.typography.titleSmall)
        }
    }
    val m = modifier.heightIn(min = height)
    when (kind) {
        ButtonKind.Primary, ButtonKind.Danger -> Button(
            onClick = { if (!loading) onClick() }, enabled = enabled, modifier = m, shape = RoundedCornerShape(Radius.md),
            colors = ButtonDefaults.buttonColors(containerColor = if (kind == ButtonKind.Danger) c.red else c.greenCta, contentColor = c.onAccent),
        ) { content() }
        ButtonKind.Secondary -> OutlinedButton(
            onClick = { if (!loading) onClick() }, enabled = enabled, modifier = m, shape = RoundedCornerShape(Radius.md),
            border = BorderStroke(1.dp, c.borderStrong), colors = ButtonDefaults.outlinedButtonColors(contentColor = c.text),
        ) { content() }
        ButtonKind.Ghost -> TextButton(onClick = { if (!loading) onClick() }, enabled = enabled, modifier = m,
            colors = ButtonDefaults.textButtonColors(contentColor = c.green600)) { content() }
    }
}

@Composable
fun PtTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    error: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    onDone: (() -> Unit)? = null,
    password: Boolean = false,
    enabled: Boolean = true,
    singleLine: Boolean = true,
) {
    var visible by rememberSaveable { mutableStateOf(false) }
    val c = Pt.colors
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it, color = c.textTertiary) } },
        isError = error != null,
        supportingText = error?.let { { Text(it, color = c.red, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) } },
        singleLine = singleLine,
        enabled = enabled,
        shape = RoundedCornerShape(Radius.md),
        visualTransformation = if (password && !visible) PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon = if (password) {
            {
                IconButton(onClick = { visible = !visible }) {
                    Icon(if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (visible) "Hide" else "Show")
                }
            }
        } else null,
        keyboardOptions = KeyboardOptions(keyboardType = if (password && keyboardType == KeyboardType.Text) KeyboardType.Password else keyboardType, imeAction = imeAction),
        // The Search key on a live search field just closes the keyboard: results are already showing.
        keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }, onGo = { onDone?.invoke() }, onSearch = { if (onDone != null) onDone() else keyboard?.hide() }),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.green600, focusedLabelColor = c.green600, cursorColor = c.green600),
    )
}

/** KES amount from integer cents, tabular digits (ADR-008). */
@Composable
fun MoneyText(cents: Long, modifier: Modifier = Modifier, style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyLarge, color: Color = Color.Unspecified, short: Boolean = false) {
    Text(if (short) Money.formatKESShort(cents) else Money.formatKES(cents), modifier, style = style.merge(TabularNums), color = color)
}

enum class Tone { Neutral, Success, Warning, Danger, Info }

@Composable
fun StatusBadge(text: String, tone: Tone = Tone.Neutral, modifier: Modifier = Modifier) {
    val c = Pt.colors
    val (bg, fg) = when (tone) {
        Tone.Success -> c.green50 to c.green600
        Tone.Warning -> c.amber50 to c.amber
        Tone.Danger -> c.red50 to c.red
        Tone.Info -> c.blue50 to c.blue
        Tone.Neutral -> c.mutedStrong to c.textSecondary
    }
    Text(
        text, modifier.clip(RoundedCornerShape(Radius.sm)).background(bg).padding(horizontal = 6.dp, vertical = 2.dp),
        color = fg, style = MaterialTheme.typography.labelMedium,
    )
}

/** A rounded surface with the standard border. */
@Composable
fun PtCard(modifier: Modifier = Modifier, padding: PaddingValues = PaddingValues(Space.lg), content: @Composable ColumnScope.() -> Unit) {
    val c = Pt.colors
    Surface(modifier, shape = RoundedCornerShape(Radius.lg), color = c.surface, border = BorderStroke(1.dp, c.border)) {
        Column(Modifier.padding(padding), verticalArrangement = Arrangement.spacedBy(Space.sm), content = content)
    }
}

/** A coloured note: offline, warnings, errors. Announced to TalkBack. */
@Composable
fun Banner(text: String, tone: Tone = Tone.Info, modifier: Modifier = Modifier, icon: ImageVector? = null, action: (@Composable () -> Unit)? = null) {
    val c = Pt.colors
    val (bg, fg) = when (tone) {
        Tone.Success -> c.green50 to c.green600
        Tone.Warning -> c.amber50 to c.amber
        Tone.Danger -> c.red50 to c.red
        else -> c.blue50 to c.blue
    }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.md)).background(bg).padding(Space.md)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        if (icon != null) Icon(icon, null, tint = fg, modifier = Modifier.size(18.dp))
        Text(text, color = fg, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

@Composable
fun EmptyState(title: String, message: String? = null, icon: ImageVector? = null, action: (@Composable () -> Unit)? = null, modifier: Modifier = Modifier) {
    val c = Pt.colors
    Column(modifier.fillMaxWidth().padding(Space.xxl), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        if (icon != null) {
            Box(Modifier.size(56.dp).clip(CircleShape).background(c.mutedStrong), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = c.textSecondary, modifier = Modifier.size(28.dp))
            }
        }
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (message != null) Text(message, color = c.textSecondary, textAlign = TextAlign.Center)
        if (action != null) { Spacer(Modifier.height(Space.sm)); action() }
    }
}

@Composable
fun ErrorState(message: String, onRetry: (() -> Unit)?, modifier: Modifier = Modifier) =
    EmptyState("Couldn't load this", message, Icons.Outlined.ErrorOutline,
        onRetry?.let { { PtButton("Try again", it, kind = ButtonKind.Secondary) } }, modifier)

/** Online-only screens say so plainly instead of failing. */
@Composable
fun NeedsInternet(what: String = "This screen", onRetry: (() -> Unit)? = null, modifier: Modifier = Modifier) =
    EmptyState("No internet connection", "$what needs the internet. Selling keeps working offline.", Icons.Outlined.CloudOff,
        onRetry?.let { { PtButton("Try again", it, kind = ButtonKind.Secondary) } }, modifier)

/** Grey placeholder that gently pulses while content loads. */
@Composable
fun Skeleton(modifier: Modifier = Modifier, height: Dp = 16.dp) {
    val t = rememberInfiniteTransition(label = "skeleton")
    val a by t.animateFloat(0.45f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "alpha")
    Box(modifier.height(height).alpha(a).clip(RoundedCornerShape(Radius.sm)).background(Pt.colors.mutedStrong))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PtTopBar(title: String, onBack: (() -> Unit)? = null, actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {}) {
    TopAppBar(
        title = { Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() }) },
        navigationIcon = { if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Pt.colors.bg),
    )
}

/** Single choice among a few options (e.g. Till PIN / Email). */
@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val c = Pt.colors
    Row(modifier.clip(RoundedCornerShape(Radius.md)).background(c.mutedStrong).border(1.dp, c.border, RoundedCornerShape(Radius.md)).padding(3.dp)) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            Surface(
                onClick = { onSelect(i) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                shape = RoundedCornerShape(Radius.sm), color = if (on) c.surface else Color.Transparent,
                shadowElevation = if (on) 1.dp else 0.dp,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) c.text else c.textSecondary, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
fun FadeVisible(visible: Boolean, content: @Composable () -> Unit) =
    AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) { content() }

@Composable
fun FullScreenLoading() = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Pt.colors.green600) }


/**
 * A switch TalkBack announces by name ("Early updates, switch, off"). A bare Material
 * Switch next to a Text is read as just "switch, off": always use this one.
 */
@Composable
fun PtSwitch(label: String, checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    // The toggle lives on this Box (with the name); the Material switch only draws, so
    // TalkBack gets one node: name + role + on/off.
    val toggle = if (onCheckedChange == null) Modifier else Modifier.toggleable(checked, enabled = enabled, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onCheckedChange)
    Box(modifier.minimumInteractiveComponentSize().then(toggle).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        androidx.compose.material3.Switch(checked, null, enabled = enabled)
    }
}

/**
 * The title row of a tab (Products, Inventory…): a heading for TalkBack, an optional
 * line under it, an optional back arrow (when opened from More), and actions on the right.
 */
@Composable
fun PtTabHeader(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null, actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {}) {
    androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(start = if (onBack != null) Space.xs else Space.lg, end = Space.sm, top = Space.sm),
        verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) androidx.compose.material3.IconButton(onBack) { Icon(androidx.compose.material.icons.Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            subtitle?.let { Text(it, color = Pt.colors.textSecondary, style = MaterialTheme.typography.bodySmall) }
        }
        actions()
    }
}
