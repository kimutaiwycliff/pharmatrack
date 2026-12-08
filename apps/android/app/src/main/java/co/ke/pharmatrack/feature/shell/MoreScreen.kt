package co.ke.pharmatrack.feature.shell

import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import co.ke.pharmatrack.data.repo.SessionState
import co.ke.pharmatrack.designsystem.Pt
import co.ke.pharmatrack.designsystem.PtCard
import co.ke.pharmatrack.designsystem.Space
import co.ke.pharmatrack.designsystem.StatusBadge
import co.ke.pharmatrack.nav.Section
import co.ke.pharmatrack.nav.visibleMenu
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton

private val ROLE = mapOf("owner" to "Owner", "manager" to "Manager", "pharmacist" to "Pharmacist", "cashier" to "Cashier")

@Composable
fun MoreScreen(session: SessionState, onOpen: (String) -> Unit, onSignOut: () -> Unit) {
    val items = visibleMenu(session.permissions, session.planCode)
    var confirmOut by remember { mutableStateOf(false) }
    val c = Pt.colors
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        item {
            PtCard(Modifier.fillMaxWidth()) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Text(session.branchName ?: "No branch", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    session.me?.role?.let { StatusBadge(ROLE[it] ?: it) }
                }
                Text("Plan: ${session.planCode?.replaceFirstChar(Char::uppercase) ?: "—"}${if (session.me?.subStatus == "trialing") " (trial)" else ""}", color = c.textSecondary)
            }
        }
        Section.entries.forEach { section ->
            val list = items.filter { it.section == section }
            if (list.isEmpty()) return@forEach
            item {
                Text(section.title.uppercase(), style = MaterialTheme.typography.labelMedium, color = c.textTertiary,
                    modifier = Modifier.padding(top = Space.lg, bottom = Space.xs, start = Space.xs).semantics { heading() })
            }
            // One card per section, compact rows: less scrolling than a card per entry.
            item(key = "section-${section.name}") {
                androidx.compose.material3.Surface(Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp), color = c.surface) {
                    Column {
                        list.forEachIndexed { i, m ->
                            if (i > 0) HorizontalDivider(Modifier.padding(start = 56.dp), color = c.border)
                            Row(Modifier.fillMaxWidth().clickableRow { onOpen(m.id) }.heightIn(min = 48.dp).padding(horizontal = Space.lg, vertical = Space.sm),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.lg)) {
                                Icon(m.icon, null, tint = c.textSecondary)
                                Text(m.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = c.textTertiary)
                            }
                        }
                    }
                }
            }
        }
        item { HorizontalDivider(Modifier.padding(vertical = Space.lg), color = c.border) }
        item {
            ListItem(
                headlineContent = { Text("Log out", color = c.red) },
                leadingContent = { Icon(Icons.AutoMirrored.Outlined.Logout, null, tint = c.red) },
                colors = ListItemDefaults.colors(containerColor = c.surface),
                modifier = Modifier.clickableRow { confirmOut = true },
            )
        }
    }
    if (confirmOut) {
        co.ke.pharmatrack.ui.Confirm("Log out?", "Sales on this phone stay saved and keep syncing. Staff can still sell with their PIN.", "Log out",
            danger = true, onConfirm = onSignOut, onDismiss = { confirmOut = false })
    }
}


private fun Modifier.clickableRow(onClick: () -> Unit) = this.then(
    Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(co.ke.pharmatrack.designsystem.Radius.md))
        .clickable(onClick = onClick),
)
