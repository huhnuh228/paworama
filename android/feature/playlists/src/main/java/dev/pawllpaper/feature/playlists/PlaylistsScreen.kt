package dev.pawllpaper.feature.playlists

import dev.pawllpaper.ui.designsystem.destinationEnter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import dev.pawllpaper.ui.designsystem.SectionCard
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import dev.pawllpaper.core.model.*
import dev.pawllpaper.ui.designsystem.R as DesignResources
import dev.pawllpaper.ui.designsystem.BrandMark
import dev.pawllpaper.ui.designsystem.EmptyState
import java.io.File
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PlaylistsScreen(viewModel: PlaylistsViewModel, wallpapers: List<Wallpaper>, applying: Boolean, applyError: String?,
    onApply: (WallpaperPlaylist) -> Unit, onNext: () -> Unit, onLibrary: () -> Unit,
    activeRotations: List<ActiveRotation> = emptyList(), onPrevious: () -> Unit = {}, onPause: (Boolean) -> Unit = {}, backup: (@Composable () -> Unit)? = null, onAdjustWallpaper: ((Wallpaper) -> Unit)? = null) {
    val config by viewModel.configuration.collectAsStateWithLifecycle()
    val loaded by viewModel.loaded.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf(false) }
    var id by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    var selection by rememberSaveable { mutableStateOf(listOf<String>()) }
    var interval by rememberSaveable { mutableIntStateOf(300) }
    var shuffle by rememberSaveable { mutableStateOf(false) }
    var fade by rememberSaveable { mutableStateOf(false) }
    var trigger by rememberSaveable { mutableStateOf(RotationTrigger.Interval) }
    var custom by rememberSaveable { mutableStateOf(false) }
    var customSeconds by rememberSaveable { mutableStateOf("") }
    var discard by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf<WallpaperPlaylist?>(null) }
    var playlistQuery by rememberSaveable { mutableStateOf("") }
    val shownPlaylists = config.playlists.filter { it.title.contains(playlistQuery.trim(), ignoreCase = true) }
    val byId = remember(wallpapers) { wallpapers.associateBy { it.id.value } }
    fun edit(playlist: WallpaperPlaylist?) {
        id = playlist?.id ?: UUID.randomUUID().toString()
        title = playlist?.title.orEmpty()
        selection = playlist?.wallpaperIds.orEmpty()
        interval = playlist?.intervalSeconds ?: 300
        shuffle = playlist?.shuffle ?: false
        fade = playlist?.fade ?: false
        trigger = playlist?.trigger ?: RotationTrigger.Interval
        search = ""
        custom = false
        customSeconds = interval.toString()
        editing = true
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(Modifier.widthIn(max = 800.dp).fillMaxSize().testTag("playlists-list"), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (activeRotations.isNotEmpty()) item {
            SectionCard(stringResource(R.string.playlists_now_rotating)) {
                activeRotations.forEach { rotation ->
                    Text(rotation.title, modifier = Modifier.destinationEnter(rotation.title), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val status = when {
                        rotation.paused -> R.string.playlists_paused_status
                        rotation.batteryHold -> R.string.playlists_battery_status
                        rotation.trigger == RotationTrigger.ScreenWake -> R.string.playlists_status_wake
                        rotation.trigger == RotationTrigger.Manual -> R.string.playlists_status_manual
                        else -> R.string.playlists_active_status
                    }
                    Text(stringResource(status, rotation.index + 1, rotation.count),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (activeRotations.any { it.trigger != RotationTrigger.Manual }) FilledTonalButton(onClick = { onPause(activeRotations.any { !it.paused }) },
                        enabled = activeRotations.none { it.batteryHold }) { Text(stringResource(if (activeRotations.all { it.paused }) R.string.playlists_resume else R.string.playlists_pause)) }
                    OutlinedButton(onClick = onPrevious) { Text(stringResource(R.string.playlists_previous)) }
                    OutlinedButton(onClick = onNext) { Text(stringResource(R.string.playlists_next_wallpaper)) }
                }
                if (activeRotations.any { it.trigger != RotationTrigger.Manual }) Text(stringResource(R.string.playlists_pause_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Button(onClick = { edit(null) }, enabled = loaded && !busy, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(painterResource(DesignResources.drawable.ic_add_playlist), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.playlists_create_playlist))
                }
                if (config.playlists.isNotEmpty() && activeRotations.isEmpty()) OutlinedButton(onClick = onNext, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.playlists_next_wallpaper)) }
            }
        }
        if (!loaded || applying) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (error || applyError != null) item {
            Column {
                Text(applyError ?: stringResource(R.string.playlists_save_error), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = viewModel::load) { Text(stringResource(R.string.playlists_retry)) }
            }
        }
        if (loaded && config.playlists.isEmpty()) item {
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    BrandMark(Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(stringResource(R.string.playlists_empty_title), style = MaterialTheme.typography.titleLarge)
                    Text(stringResource(R.string.playlists_empty_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (wallpapers.isEmpty()) TextButton(onClick = onLibrary) { Text(stringResource(R.string.playlists_open_library)) }
        }
        if (config.playlists.size >= 4 || playlistQuery.isNotBlank()) item {
            OutlinedTextField(
                value = playlistQuery, onValueChange = { playlistQuery = it }, singleLine = true,
                label = { Text(stringResource(R.string.playlists_search_list)) },
                modifier = Modifier.fillMaxWidth(),
            )
            if (shownPlaylists.isEmpty()) Text(stringResource(R.string.playlists_no_results))
        }
        items(shownPlaylists, key = { it.id }) { playlist ->
            val available = playlist.wallpaperIds.mapNotNull(byId::get)
            val playable = available.size == playlist.wallpaperIds.size && available.all { it.kind in setOf(WallpaperKind.Image, WallpaperKind.Video, WallpaperKind.Gif) }
            Card(Modifier.fillMaxWidth().animateItem(), shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        val cover = available.firstOrNull()
                        if (cover == null) BrandMark(Modifier.size(64.dp))
                        else AsyncImage(
                            File(cover.thumbnailPath), null,
                            Modifier.size(64.dp).clip(MaterialTheme.shapes.medium)
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                            contentScale = ContentScale.Crop,
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(playlist.title, style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(
                                if (playlist.trigger == RotationTrigger.Interval) R.string.playlists_playlist_summary else R.string.playlists_non_timer_summary,
                                playlist.wallpaperIds.size, if (playlist.trigger == RotationTrigger.Interval) intervalLabel(playlist.intervalSeconds)
                                else stringResource(playlist.trigger.label())),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (playlist.fade) Text(stringResource(R.string.playlists_fade), style = MaterialTheme.typography.labelMedium)
                            if (playlist.shuffle) Text(stringResource(R.string.playlists_shuffle_applied), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    if (!playable) Text(stringResource(R.string.playlists_missing_media), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    FilledTonalButton(onClick = { onApply(playlist) }, enabled = playable && !applying, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.playlists_preview_rotation)) }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val copiedTitle = stringResource(R.string.playlists_copy_title, playlist.title)
                        TextButton(onClick = { edit(playlist) }, enabled = !busy) { Text(stringResource(R.string.playlists_edit)) }
                        TextButton(onClick = {
                            edit(playlist.copy(id = UUID.randomUUID().toString(), title = copiedTitle.take(120)))
                        }, enabled = !busy) { Text(stringResource(R.string.playlists_duplicate)) }
                        TextButton(onClick = { deleting = playlist }, enabled = !busy) { Text(stringResource(R.string.playlists_delete)) }
                    }
                }
            }
        }
        if (backup != null) item { backup() }
        if (config.playlists.isNotEmpty()) item { Text(stringResource(R.string.playlists_rotation_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    }
    deleting?.let { playlist -> AlertDialog(onDismissRequest = { deleting = null }, title = { Text(stringResource(R.string.playlists_delete_title, playlist.title)) },
        text = { Text(stringResource(R.string.playlists_delete_body)) }, confirmButton = { TextButton(onClick = { viewModel.delete(playlist.id); deleting = null }) { Text(stringResource(R.string.playlists_delete)) } },
        dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.playlists_cancel)) } }) }
    val original = config.playlists.find { it.id == id }
    val dirty = title != original?.title.orEmpty() || selection != original?.wallpaperIds.orEmpty() || interval != (original?.intervalSeconds ?: 300) || shuffle != (original?.shuffle ?: false) ||
        fade != (original?.fade ?: false) || trigger != (original?.trigger ?: RotationTrigger.Interval)
    fun dismissEditor() { if (!busy) { if (dirty) discard = true else editing = false } }
    if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text(stringResource(R.string.playlists_discard_title)) },
        text = { Text(stringResource(R.string.playlists_discard_body)) },
        confirmButton = { TextButton(onClick = { discard = false; editing = false }) { Text(stringResource(R.string.playlists_discard)) } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text(stringResource(R.string.playlists_keep_editing)) } })
    if (editing) ModalBottomSheet(onDismissRequest = ::dismissEditor, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.94f).navigationBarsPadding().imePadding()) {
            LazyColumn(Modifier.weight(1f, fill = false).testTag("playlist-editor"), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { Text(stringResource(R.string.playlists_edit_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() }) }
                item { OutlinedTextField(title, { title = it.take(120) }, label = { Text(stringResource(R.string.playlists_playlist_name)) }, modifier = Modifier.fillMaxWidth(), singleLine = true) }
                item {
                    Text(stringResource(R.string.playlists_trigger), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RotationTrigger.entries.forEach { option ->
                            FilterChip(
                                selected = trigger == option,
                                onClick = {
                                    if (option != RotationTrigger.Interval && interval !in 10..86400) {
                                        interval = 300
                                        customSeconds = interval.toString()
                                        custom = false
                                    }
                                    trigger = option
                                },
                                label = { Text(stringResource(option.label())) },
                            )
                        }
                    }
                    if (trigger == RotationTrigger.ScreenWake) {
                        Text(stringResource(R.string.playlists_wake_help), style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (trigger == RotationTrigger.Interval) item {
                    Text(stringResource(R.string.playlists_change_every), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (listOf(10,60,300,900,1800,3600) + if (interval in 10..86400) listOf(interval) else emptyList()).distinct().sorted().forEach { seconds -> FilterChip(selected = interval == seconds && !custom, onClick = { interval = seconds; custom = false; customSeconds = seconds.toString() }, label = { Text(intervalLabel(seconds)) }) }
                        FilterChip(selected = custom, onClick = { custom = true }, label = { Text(stringResource(R.string.playlists_custom)) })
                    }
                }
                if (trigger == RotationTrigger.Interval && custom) item {
                    OutlinedTextField(customSeconds, { customSeconds = it.filter(Char::isDigit).take(5); interval = customSeconds.toIntOrNull() ?: 0 },
                        label = { Text(stringResource(R.string.playlists_seconds_label)) }, supportingText = { Text(stringResource(R.string.playlists_seconds_help)) },
                        isError = interval !in 10..86400, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(), singleLine = true)
                }
                item {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.playlists_fade)) },
                        supportingContent = { Text(stringResource(R.string.playlists_fade_help)) },
                        trailingContent = { Switch(fade, onCheckedChange = null) },
                        modifier = Modifier.toggleable(fade, role = Role.Switch, onValueChange = { fade = it }),
                    )
                }
                item { Row(Modifier.fillMaxWidth().toggleable(shuffle, role = Role.Switch, onValueChange = { shuffle = it }).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.playlists_shuffle), Modifier.weight(1f)); Switch(shuffle, null)
                } }
                item { Text(stringResource(R.string.playlists_choose_media, selection.size), style = MaterialTheme.typography.titleSmall) }
                item { OutlinedTextField(search, { search = it }, label = { Text(stringResource(R.string.playlists_search)) }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
                val ordered = selection.mapNotNull(byId::get) + wallpapers.filter { it.id.value !in selection && it.title.contains(search, ignoreCase = true) }
                if (ordered.isEmpty()) item { Text(stringResource(R.string.playlists_no_matches), style = MaterialTheme.typography.bodyMedium) }
                items(ordered, key = { it.id.value }) { wallpaper ->
                    val selected = wallpaper.id.value in selection
                    val enabled = wallpaper.kind in setOf(WallpaperKind.Image, WallpaperKind.Video, WallpaperKind.Gif) && (selected || selection.size < 200)
                    Column {
                        Row(Modifier.fillMaxWidth().toggleable(selected, enabled = enabled, role = Role.Checkbox, onValueChange = {
                            selection = if (selected) selection - wallpaper.id.value else selection + wallpaper.id.value
                        }).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Checkbox(selected, null, enabled = enabled)
                            AsyncImage(File(wallpaper.thumbnailPath), null, Modifier.size(40.dp, 52.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentScale = ContentScale.Crop)
                            Column(Modifier.weight(1f)) {
                                Text(wallpaper.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (wallpaper.kind !in setOf(WallpaperKind.Image, WallpaperKind.Video, WallpaperKind.Gif)) Text(stringResource(R.string.playlists_unplayable), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (selected) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val index = selection.indexOf(wallpaper.id.value)
                            val moveUpLabel = stringResource(R.string.playlists_move_up, wallpaper.title)
                            val moveDownLabel = stringResource(R.string.playlists_move_down, wallpaper.title)
                            Text(stringResource(R.string.playlists_position, index + 1), Modifier.padding(vertical = 12.dp))
                            if (enabled && onAdjustWallpaper != null) {
                                val adjustLabel = stringResource(R.string.playlists_adjust_wallpaper_description, wallpaper.title)
                                TextButton(
                                    onClick = { onAdjustWallpaper(wallpaper) },
                                    modifier = Modifier.semantics { contentDescription = adjustLabel },
                                ) { Text(stringResource(R.string.playlists_adjust_wallpaper)) }
                            }
                            TextButton(onClick = { selection = selection.toMutableList().apply { java.util.Collections.swap(this, index, index - 1) } }, enabled = index > 0,
                                modifier = Modifier.semantics { contentDescription = moveUpLabel }) { Text(stringResource(R.string.playlists_up)) }
                            TextButton(onClick = { selection = selection.toMutableList().apply { java.util.Collections.swap(this, index, index + 1) } }, enabled = index < selection.lastIndex,
                                modifier = Modifier.semantics { contentDescription = moveDownLabel }) { Text(stringResource(R.string.playlists_down)) }
                        }
                    }
                }
                items(selection.filterNot(byId::containsKey), key = { "missing-$it" }) { missing ->
                    TextButton(onClick = { selection = selection - missing }) { Text(stringResource(R.string.playlists_remove_missing)) }
                }
                if (error) item { Text(stringResource(R.string.playlists_save_error), color = MaterialTheme.colorScheme.error) }
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = ::dismissEditor, enabled = !busy, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.playlists_cancel)) }
                Button(onClick = { viewModel.save(WallpaperPlaylist(id, title.trim(), selection, interval, shuffle, fade, trigger)) { editing = false } },
                    enabled = title.isNotBlank() && selection.isNotEmpty() && interval in 10..86400 && !busy, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.playlists_save_playlist)) }
            }
        }
    }
}

private fun RotationTrigger.label(): Int = when (this) {
    RotationTrigger.Interval -> R.string.playlists_trigger_interval
    RotationTrigger.ScreenWake -> R.string.playlists_trigger_wake
    RotationTrigger.Manual -> R.string.playlists_trigger_manual
}

@Composable
private fun intervalLabel(seconds: Int): String = if (seconds % 3600 == 0) stringResource(R.string.playlists_hours, seconds / 3600)
    else if (seconds % 60 == 0) stringResource(R.string.playlists_minutes, seconds / 60) else stringResource(R.string.playlists_seconds, seconds)
