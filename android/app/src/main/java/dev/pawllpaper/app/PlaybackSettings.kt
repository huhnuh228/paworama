package dev.pawllpaper.app

import android.app.StatusBarManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.pawllpaper.core.model.AppearancePreferences
import dev.pawllpaper.core.model.ActiveRotation
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.pawllpaper.feature.livewallpaper.*
import dev.pawllpaper.feature.livewallpaper.R as Live
import dev.pawllpaper.ui.designsystem.SectionCard
import kotlinx.coroutines.*

@Composable
internal fun Option(title: Int, checked: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(title), Modifier.weight(1f))
        Switch(checked, null, enabled = enabled)
    }
}

@Composable
internal fun StartupSettings(options: AppearancePreferences, save: (AppearancePreferences) -> Unit, restore: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(BootWallpaper.enabled(context)) }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var status by remember { mutableIntStateOf(0) }
    fun setBoot(value: Boolean) {
        busy = true
        status = 0
        scope.launch {
            try {
                BootWallpaper.configure(context, value)
                if (value) status = if (BootWallpaper.ready(context)) R.string.boot_ready else R.string.boot_waiting
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status = R.string.boot_failure }
            finally {
                enabled = BootWallpaper.enabled(context)
                busy = false
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.boot_option)) },
        text = { Text(stringResource(R.string.boot_privacy)) },
        confirmButton = { TextButton(onClick = { confirm = false; setBoot(true) }) { Text(stringResource(R.string.boot_allow)) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(android.R.string.cancel)) } },
    )
    SectionCard(stringResource(R.string.restart_title)) {
        Option(R.string.boot_option, enabled, !busy) { if (it) confirm = true else setBoot(false) }
        Text(stringResource(R.string.boot_explain), style = MaterialTheme.typography.bodyMedium)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (status != 0) Text(stringResource(status), color = if (status == R.string.boot_failure)
            MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        Option(R.string.start_fade, options.startFade) { save(options.copy(startFade = it)) }
        OutlinedButton(onClick = restore) { Text(stringResource(R.string.restore_live)) }
    }
}

@Composable
internal fun GallerySettings(options: AppearancePreferences, save: (AppearancePreferences) -> Unit) {
    SectionCard(stringResource(R.string.gallery_options)) {
        Option(R.string.gallery_compact, options.compact) { save(options.copy(compact = it)) }
        Option(R.string.gallery_inline, options.inlinePreviews) { save(options.copy(inlinePreviews = it)) }
        Option(R.string.gallery_autoplay, options.autoplay) { save(options.copy(autoplay = it)) }
        Option(R.string.gallery_preload, options.preload) { save(options.copy(preload = it)) }
    }
    SectionCard("Smarty") {
        Option(R.string.enable_smarty, options.smarty) { save(options.copy(smarty = it)) }
        Text(stringResource(R.string.smarty_help), style = MaterialTheme.typography.bodyMedium)
    }
    if (options.smarty) SectionCard(stringResource(R.string.scan_limit)) {
        Text(stringResource(R.string.scan_help), style = MaterialTheme.typography.bodyMedium)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf(12, 24, 48, 96).forEachIndexed { index, count ->
                SegmentedButton(options.scanLimit == count, { save(options.copy(scanLimit = count)) },
                    shape = SegmentedButtonDefaults.itemShape(index, 4), icon = {}) { Text(count.toString()) }
            }
        }
    }
}

@Composable
internal fun TileSettings(
    options: AppearancePreferences,
    save: (AppearancePreferences) -> Unit,
    rotations: List<ActiveRotation>,
    openPlaylists: () -> Unit,
) {
    val context = LocalContext.current
    val current = rotations.forTarget(options.tileTarget)
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.primaryContainer, shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.tile_target), style = MaterialTheme.typography.titleMedium)
            if (Build.VERSION.SDK_INT >= 34) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf("Both", "Home", "Lock").forEachIndexed { index, screen ->
                        SegmentedButton(options.tileTarget == screen, { save(options.copy(tileTarget = screen)) },
                            shape = SegmentedButtonDefaults.itemShape(index, 3),
                            colors = SegmentedButtonDefaults.colors(
                                activeContainerColor = colors.inverseSurface,
                                activeContentColor = colors.inverseOnSurface,
                                inactiveContainerColor = colors.surface,
                                inactiveContentColor = colors.onSurface,
                            ),
                        ) { Text(screen) }
                    }
                }
            }
            if (current.isEmpty()) Text(stringResource(R.string.tile_empty))
            current.forEach { item ->
                val screen = if (item.shared || item.screen == null) stringResource(Live.string.both_screens) else item.screen!!.name
                val status = when {
                    item.batteryHold -> stringResource(Live.string.tile_saving)
                    item.paused -> stringResource(Live.string.tile_paused)
                    else -> stringResource(Live.string.tile_position, item.index + 1, item.count)
                }
                Text("$screen · $status", style = MaterialTheme.typography.labelLarge)
                Text(item.title, style = MaterialTheme.typography.titleMedium)
            }
            Button(onClick = openPlaylists) { Text(stringResource(Live.string.tile_choose)) }
        }
    }
    SectionCard(stringResource(R.string.tile_shortcuts)) {
        Text(stringResource(R.string.tile_intro), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        var pending by remember { mutableStateOf<TileAction?>(null) }
        val added = remember { mutableStateMapOf<TileAction, Boolean>() }
        var message by remember { mutableIntStateOf(0) }
        TileAction.entries.forEach { action ->
            val title = stringResource(action.text)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(color = colors.secondaryContainer, shape = MaterialTheme.shapes.medium) {
                    Icon(painterResource(action.image), null, Modifier.padding(12.dp).size(22.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(action.hint), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                if (Build.VERSION.SDK_INT >= 33) {
                    val installed = added[action] == true
                    val addLabel = stringResource(if (installed) R.string.tile_done else R.string.tile_add)
                    FilledTonalButton(enabled = pending == null && !installed,
                        modifier = Modifier.semantics { contentDescription = "$addLabel $title" },
                        contentPadding = PaddingValues(horizontal = 14.dp),
                        onClick = {
                            pending = action
                            message = 0
                            try {
                                context.getSystemService(StatusBarManager::class.java).requestAddTileService(
                                    ComponentName(context, action.service), title, Icon.createWithResource(context, action.image), context.mainExecutor,
                                ) { result ->
                                    pending = null
                                    if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                                        result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) added[action] = true
                                    else message = R.string.tile_manual
                                }
                            } catch (_: RuntimeException) {
                                pending = null
                                message = R.string.tile_manual
                            }
                        }) { Text(addLabel) }
                }
            }
        }
        if (Build.VERSION.SDK_INT < 33 || message != 0) Text(stringResource(R.string.tile_manual))
    }
}
