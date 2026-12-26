package dev.pawllpaper.feature.settings

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.pawllpaper.ui.designsystem.R as Design

enum class SettingsPage(val title: Int, val icon: Int) {
    Playback(R.string.playback, R.drawable.ic_settings_playback),
    Gallery(R.string.gallery, R.drawable.ic_settings_gallery),
    Tiles(R.string.quick_tiles, R.drawable.ic_settings_tiles),
    Storage(R.string.storage, R.drawable.ic_settings_storage),
    Backups(R.string.backups, R.drawable.ic_settings_backup),
    Updates(R.string.updates, Design.drawable.ic_system_update),
    Help(R.string.support, R.drawable.ic_settings_help),
}

@Composable
fun SettingsScreen(
    system: Boolean, dark: Boolean, dynamic: Boolean,
    onSystem: (Boolean) -> Unit, onDark: (Boolean) -> Unit, onDynamic: (Boolean) -> Unit,
    page: SettingsPage?, open: (SettingsPage) -> Unit, version: String,
    appearance: String, wallpaperColors: String, setupLabel: String, setup: () -> Unit,
    supportsDynamic: Boolean, detail: @Composable (SettingsPage) -> Unit,
) {
    val homeScroll = rememberScrollState()
    AnimatedContent(page, modifier = Modifier.fillMaxSize(), transitionSpec = {
        val direction = if (targetState == null) -1 else 1
        (fadeIn(tween(190)) + slideInHorizontally(tween(220)) { direction * it / 9 })
            .togetherWith(fadeOut(tween(100)) + slideOutHorizontally(tween(150)) { -direction * it / 12 })
    }, label = "Settings navigation") { current ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 680.dp).fillMaxWidth()
                    .verticalScroll(if (current == null) homeScroll else rememberScrollState())
                    .padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                if (current != null) {
                    detail(current)
                } else {
                    val colors = MaterialTheme.colorScheme
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Heading(appearance)
                        Surface(shape = RoundedCornerShape(26.dp), color = colors.surfaceContainerLow) {
                            Column(Modifier.padding(12.dp)) {
                                val choice = if (system) 0 else if (dark) 2 else 1
                                val choices = listOf(R.string.theme_system, R.string.theme_light, R.string.theme_dark)
                                fun select(index: Int) {
                                    if (index != 0) onDark(index == 2)
                                    onSystem(index == 0)
                                }
                                if (LocalDensity.current.fontScale > 1.25f) {
                                    Column(Modifier.fillMaxWidth().selectableGroup()) {
                                        choices.forEachIndexed { index, label ->
                                            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                                .selectable(choice == index, role = Role.RadioButton, onClick = { select(index) }),
                                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                RadioButton(choice == index, onClick = null)
                                                Text(stringResource(label))
                                            }
                                        }
                                    }
                                } else {
                                    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        choices.forEachIndexed { index, label ->
                                            ThemeChoice(index, stringResource(label), choice == index, Modifier.weight(1f)) { select(index) }
                                        }
                                    }
                                }
                                if (supportsDynamic) {
                                    Spacer(Modifier.height(8.dp))
                                    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                                        .toggleable(dynamic, role = Role.Switch, onValueChange = onDynamic)
                                        .heightIn(min = 52.dp).padding(horizontal = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        Text(wallpaperColors, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                        Switch(dynamic, null)
                                    }
                                }
                            }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Heading(stringResource(R.string.customize))
                        SettingsTiles(open)
                    }
                    Column {
                        LinkRow(SettingsPage.Updates.icon, stringResource(R.string.updates), version) { open(SettingsPage.Updates) }
                        LinkRow(SettingsPage.Help.icon, stringResource(R.string.support)) { open(SettingsPage.Help) }
                        LinkRow(R.drawable.ic_settings_guide, setupLabel, click = setup)
                    }
                }
            }
        }
    }
}

@Composable
private fun Heading(label: String) {
    Text(label, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun ThemeChoice(index: Int, label: String, selected: Boolean, modifier: Modifier, select: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val background = if (selected) colors.primaryContainer else colors.surfaceContainerHigh
    Surface(modifier.clip(MaterialTheme.shapes.large).selectable(selected, role = Role.RadioButton, onClick = select),
        color = background, shape = MaterialTheme.shapes.large) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Canvas(Modifier.size(48.dp, 32.dp)) {
                val w = size.width
                val h = size.height
                val corner = CornerRadius(7.dp.toPx())
                for (night in listOf(false, true)) {
                    if ((index == 1 && night) || (index == 2 && !night)) continue
                    val ink = if (night) Color.White else Color.Black
                    clipRect(left = if (index == 0 && night) w / 2 else 0f, right = if (index == 0 && !night) w / 2 else w) {
                        drawRoundRect(if (night) Color(0xff24232a) else Color(0xfffffbff), cornerRadius = corner)
                        drawCircle(if (night) colors.primaryFixed else colors.primaryFixedDim, h * .12f, Offset(w * .2f, h * .3f))
                        drawRoundRect(ink.copy(alpha = .44f), Offset(w * .38f, h * .24f), Size(w * .47f, h * .12f), corner)
                        drawRoundRect(ink.copy(alpha = .17f), Offset(w * .12f, h * .58f), Size(w * .76f, h * .24f), corner)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (selected) Icon(painterResource(R.drawable.ic_settings_check), null, Modifier.size(16.dp))
                Text(label, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun SettingsTiles(open: (SettingsPage) -> Unit) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < 320.dp || LocalDensity.current.fontScale > 1.25f
        val gap = Arrangement.spacedBy(10.dp)
        Column(verticalArrangement = gap) {
            if (stacked) {
                PageTile(SettingsPage.Playback, colors.primaryContainer, Modifier.fillMaxWidth(), open)
                PageTile(SettingsPage.Gallery, colors.tertiaryContainer, Modifier.fillMaxWidth(), open)
                PageTile(SettingsPage.Tiles, colors.secondaryContainer, Modifier.fillMaxWidth(), open)
                PageTile(SettingsPage.Storage, colors.tertiaryContainer, Modifier.fillMaxWidth(), open)
                PageTile(SettingsPage.Backups, colors.secondaryContainer, Modifier.fillMaxWidth(), open)
            } else {
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = gap) {
                    PageTile(SettingsPage.Playback, colors.primaryContainer, Modifier.weight(1f).fillMaxHeight(), open)
                    Column(Modifier.weight(1f), verticalArrangement = gap) {
                        PageTile(SettingsPage.Gallery, colors.tertiaryContainer, Modifier.fillMaxWidth(), open)
                        PageTile(SettingsPage.Tiles, colors.secondaryContainer, Modifier.fillMaxWidth(), open)
                    }
                }
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = gap) {
                    PageTile(SettingsPage.Storage, colors.tertiaryContainer, Modifier.weight(1f).fillMaxHeight(), open)
                    PageTile(SettingsPage.Backups, colors.secondaryContainer, Modifier.weight(1f).fillMaxHeight(), open)
                }
            }
        }
    }
}

@Composable
private fun PageTile(page: SettingsPage, color: Color, modifier: Modifier, open: (SettingsPage) -> Unit) {
    val featured = page == SettingsPage.Playback
    Surface(onClick = { open(page) }, modifier = modifier, shape = RoundedCornerShape(24.dp), color = color) {
        Box(Modifier.heightIn(min = 104.dp)) {
            Icon(painterResource(if (featured) Design.drawable.ic_pawllpaper_mark else page.icon), null,
                Modifier.align(Alignment.TopEnd).offset(14.dp, (-14).dp).size(if (featured) 136.dp else 82.dp).rotate(14f),
                tint = LocalContentColor.current.copy(alpha = .10f))
            Column(Modifier.padding(16.dp).align(Alignment.BottomStart), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(painterResource(page.icon), null, Modifier.size(if (featured) 32.dp else 23.dp))
                Text(stringResource(page.title), style = if (featured) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium)
                if (featured) Text(
                    stringResource(R.string.playback_summary),
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun LinkRow(icon: Int, label: String, info: String? = null, click: () -> Unit) {
    Surface(onClick = click, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(painterResource(icon), null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            if (info != null) Text(info, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(painterResource(R.drawable.ic_settings_next), null, Modifier.size(20.dp))
        }
    }
}
