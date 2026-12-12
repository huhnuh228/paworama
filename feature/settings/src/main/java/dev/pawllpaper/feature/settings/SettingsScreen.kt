package dev.pawllpaper.feature.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.pawllpaper.ui.designsystem.SectionCard

@Composable
fun SettingsScreen(system: Boolean, dark: Boolean, dynamic: Boolean, onSystem: (Boolean) -> Unit, onDark: (Boolean) -> Unit, onDynamic: (Boolean) -> Unit, labels: List<String>, supportsDynamic: Boolean, extra: @Composable () -> Unit = {}) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            SectionCard(labels[0]) {
                Column(Modifier.selectableGroup()) {
                    listOf(labels[1], stringResource(R.string.settings_light_theme), labels[2]).forEachIndexed { index, label ->
                        val selected = when(index) { 0 -> system; 1 -> !system && !dark; else -> !system && dark }
                        val rowColor by animateColorAsState(
                            if (selected) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.surfaceContainerLow,
                            label = "theme selection",
                        )
                        ListItem(
                            headlineContent = { Text(label) },
                            leadingContent = { RadioButton(selected, onClick = null) },
                            colors = ListItemDefaults.colors(containerColor = rowColor),
                            modifier = Modifier.clip(MaterialTheme.shapes.medium).selectable(selected, role = Role.RadioButton, onClick = {
                                if (index == 0) onSystem(true) else {
                                    onDark(index == 2)
                                    onSystem(false)
                                }
                            }),
                        )
                    }
                }
                if (supportsDynamic) {
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth().toggleable(dynamic, role = Role.Switch, onValueChange = onDynamic).heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(labels[3], style = MaterialTheme.typography.bodyLarge)
                            Text(labels[4], style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(dynamic, null)
                    }
                }
            }
            extra()
        }
    }
}
