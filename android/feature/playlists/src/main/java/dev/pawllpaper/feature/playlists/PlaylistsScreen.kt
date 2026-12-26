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
import androidx.compose.runtime.saveable.listSaver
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
    activeRotations: List<ActiveRotation> = emptyList(), onPrevious: () -> Unit = {}, onPause: (Boolean) -> Unit = {}, backup: (@Composable () -> Unit)? = null, onAdjustWallpaper: ((Wallpaper) -> Unit)? = null,
    entryEditor: (@Composable (Wallpaper, WallpaperControls, (() -> Unit)?, () -> Unit, (WallpaperControls) -> Unit) -> Unit)? = null,
    onPlaylistSaved: (WallpaperPlaylist, WallpaperPlaylist?) -> Unit = { _, _ -> },
    scheduleTargets: Map<ScheduleScreen, String> = emptyMap(),
    onApplySchedule: ((ScheduleScreen, DayNightSchedule) -> Unit)? = null,
    onStepScreen: ((Int, Int) -> Unit)? = null,
    scanLimit: Int = 0,
    onDeleted: (dev.pawllpaper.core.storage.ConfigurationRepository.DeletedPlaylist) -> Unit = {},
    onPauseScreen: ((Int, Boolean) -> Unit)? = null,
) {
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
    var smart by rememberSaveable { mutableStateOf(false) }
    var favorites by rememberSaveable { mutableStateOf(false) }
    var tag by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf<WallpaperKind?>(null) }
    var orientation by rememberSaveable { mutableStateOf(MediaOrientation.Any) }
    var recent by rememberSaveable { mutableStateOf(false) }
    val rules = if (smart) SmartPlaylistRules(favorites, tag, kind, orientation, recent) else null
    val needsOrientation = orientation != MediaOrientation.Any ||
        config.playlists.any { it.smart?.orientation?.let { value -> value != MediaOrientation.Any } == true }
    val smartOrientations by produceState(emptyMap<String, MediaOrientation>(), wallpapers, needsOrientation) {
        value = if (needsOrientation) dev.pawllpaper.core.storage.smartOrientations(wallpapers) else emptyMap()
    }
    fun matches(rule: SmartPlaylistRules): List<Wallpaper> {
        val now = System.currentTimeMillis()
        return wallpapers.filter { rule.matches(it, config.library[it.id.value] ?: WallpaperPreferences(),
            smartOrientations[it.id.value], now) }.take(200)
    }
    var scheduleDraft by rememberSaveable(stateSaver = scheduleDraftSaver) {
        mutableStateOf<Map<ScheduleScreen, DayNightSchedule>>(emptyMap())
    }
    var overrideJson by rememberSaveable { mutableStateOf("{}") }
    val overrides = remember(overrideJson) {
        dev.pawllpaper.core.storage.ConfigurationRepository.decodeWallpaperControls(org.json.JSONObject(overrideJson))
    }
    fun setOverrides(values: Map<String, WallpaperControls>) {
        overrideJson = dev.pawllpaper.core.storage.ConfigurationRepository.encodeWallpaperControls(values).toString()
    }
    var adjusting by rememberSaveable { mutableStateOf<String?>(null) }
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
        setOverrides(playlist?.entryControls.orEmpty())
        scheduleDraft = emptyMap()
        val rule = playlist?.smart
        smart = rule != null
        favorites = rule?.favorites ?: false
        tag = rule?.tag.orEmpty()
        kind = rule?.kind
        orientation = rule?.orientation ?: MediaOrientation.Any
        recent = rule?.recent ?: false
        adjusting = null
        trigger = playlist?.trigger ?: RotationTrigger.Interval
        search = ""
        custom = false
        customSeconds = interval.toString()
        editing = true
    }
    var grouping by rememberSaveable { mutableStateOf(false) }
    val eligible = remember(wallpapers, config.library, scanLimit) {
        if (scanLimit == 0) return@remember emptyList()
        wallpapers.filter { canSuggestGroup(it) && config.library[it.id.value]?.archived != true }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(Modifier.widthIn(max = 800.dp).fillMaxSize().testTag("playlists-list"), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (activeRotations.isNotEmpty()) item {
            NowPlayingPanel(
                activeRotations,
                onStep = { slot, direction -> onStepScreen?.invoke(slot, direction)
                    ?: if (direction < 0) onPrevious() else onNext() },
                onPause = { slot, paused -> onPauseScreen?.invoke(slot, paused) ?: onPause(paused) },
            )
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Surface(onClick = { edit(null) }, enabled = loaded && !busy, shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(DesignResources.drawable.ic_add_playlist), contentDescription = null, modifier = Modifier.size(32.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.playlists_create_playlist), style = MaterialTheme.typography.titleMedium)
                    }
                }
                if (config.playlists.isNotEmpty() && activeRotations.isEmpty()) OutlinedButton(onClick = onNext, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.playlists_next_wallpaper)) }
            }
        }
        if (!loaded || applying) item { dev.pawllpaper.ui.designsystem.PawLoading(Modifier.fillMaxWidth(), compact = applying) }
        if (error || applyError != null) item {
            Column {
                Text(applyError ?: stringResource(R.string.playlists_save_error), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = viewModel::load) { Text(stringResource(R.string.playlists_retry)) }
            }
        }
        if (loaded && config.playlists.isEmpty()) item {
            Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.secondaryContainer) {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    BrandMark(Modifier.size(72.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                    Text(stringResource(R.string.playlists_empty_title), style = MaterialTheme.typography.titleLarge)
                    Text(stringResource(R.string.playlists_empty_body), style = MaterialTheme.typography.bodyMedium)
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
            val available = playlist.smart?.let(::matches) ?: playlist.wallpaperIds.mapNotNull(byId::get)
            val playable = available.isNotEmpty() && (playlist.smart != null || available.size == playlist.wallpaperIds.size) && available.all { it.kind in setOf(WallpaperKind.Image, WallpaperKind.Video, WallpaperKind.Gif) }
            Card(Modifier.fillMaxWidth().animateItem(), shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        val cover = available.firstOrNull()
                        if (cover == null) BrandMark(Modifier.size(64.dp))
                        else AsyncImage(
                            File(cover.thumbnailPath), null,
                            Modifier.size(78.dp, 96.dp).clip(MaterialTheme.shapes.large)
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                            contentScale = ContentScale.Crop,
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(playlist.title, style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(
                                if (playlist.trigger == RotationTrigger.Interval) R.string.playlists_playlist_summary else R.string.playlists_non_timer_summary,
                                available.size, if (playlist.trigger == RotationTrigger.Interval) intervalLabel(playlist.intervalSeconds)
                                else stringResource(playlist.trigger.label())),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (playlist.smart != null) Text(stringResource(R.string.smart_title), style = MaterialTheme.typography.labelMedium)
                            if (playlist.fade) Text(stringResource(R.string.playlists_fade), style = MaterialTheme.typography.labelMedium)
                            if (playlist.shuffle) Text(stringResource(R.string.playlists_shuffle_applied), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    if (!playable) Text(stringResource(if (playlist.smart != null) R.string.smart_empty else R.string.playlists_missing_media), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    FilledTonalButton(onClick = { onApply(playlist) }, enabled = playable && !applying, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.playlists_preview_rotation)) }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val copiedTitle = stringResource(R.string.playlists_copy_title, playlist.title)
                        TextButton(onClick = { edit(playlist) }, enabled = !busy) { Text(stringResource(R.string.playlists_edit)) }
                        TextButton(onClick = {
                            edit(playlist.copy(id = UUID.randomUUID().toString(), title = copiedTitle.take(120)))
                        }, enabled = !busy) { Text(stringResource(R.string.playlists_duplicate)) }
                        if (playlist.smart != null && playlist.shuffle && available.size > 1) {
                            TextButton(onClick = { viewModel.save(playlist.copy(shuffleSeed = playlist.shuffleSeed + 1)) {} },
                                enabled = !busy) { Text(stringResource(R.string.smart_reshuffle)) }
                        }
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
        text = { Text(stringResource(R.string.playlists_delete_body)) }, confirmButton = { TextButton(onClick = { viewModel.delete(playlist.id, onDeleted); deleting = null }) { Text(stringResource(R.string.playlists_delete)) } },
        dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.playlists_cancel)) } }) }
    val original = config.playlists.find { it.id == id }
    val dirty = title != original?.title.orEmpty() || selection != original?.wallpaperIds.orEmpty() || interval != (original?.intervalSeconds ?: 300) || shuffle != (original?.shuffle ?: false) ||
        fade != (original?.fade ?: false) || trigger != (original?.trigger ?: RotationTrigger.Interval) || overrides != original?.entryControls.orEmpty() || rules != original?.smart || scheduleDraft.isNotEmpty()
    fun dismissEditor() { if (!busy) { if (dirty) discard = true else editing = false } }
    if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text(stringResource(R.string.playlists_discard_title)) },
        text = { Text(stringResource(R.string.playlists_discard_body)) },
        confirmButton = { TextButton(onClick = { discard = false; editing = false }) { Text(stringResource(R.string.playlists_discard)) } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text(stringResource(R.string.playlists_keep_editing)) } })
    if (editing) ModalBottomSheet(onDismissRequest = ::dismissEditor, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.94f).navigationBarsPadding().imePadding()) {
            LazyColumn(Modifier.weight(1f, fill = false).testTag("playlist-editor"), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { Text(stringResource(if (original == null) R.string.playlists_create_playlist else R.string.playlists_edit_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() }) }
                item { OutlinedTextField(title, { title = it.take(120) }, label = { Text(stringResource(R.string.playlists_playlist_name)) }, modifier = Modifier.fillMaxWidth(), singleLine = true) }
                item {
                    Text(stringResource(R.string.playlists_source), style = MaterialTheme.typography.titleSmall)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SegmentedButton(!smart, {
                            if (smart && selection.isEmpty() && original?.smart != null) {
                                selection = rules?.let(::matches).orEmpty().map { it.id.value }
                            }
                            smart = false
                        }, shape = SegmentedButtonDefaults.itemShape(0, 2)) {
                            Text(stringResource(R.string.playlists_source_manual))
                        }
                        SegmentedButton(smart, { smart = true }, shape = SegmentedButtonDefaults.itemShape(1, 2)) {
                            Text(stringResource(R.string.playlists_source_smart))
                        }
                    }
                    Text(stringResource(if (smart) R.string.playlists_source_smart_help else R.string.playlists_source_manual_help),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (onApplySchedule != null) item(key = "playlist-schedules") {
                    PlaylistScheduleSettings(
                        playlistId = id,
                        title = title.trim(),
                        schedules = config.schedules + scheduleDraft,
                        pending = scheduleDraft.keys,
                        saved = original != null,
                        targets = scheduleTargets,
                        busy = busy,
                        applying = applying,
                        onChange = { screen, schedule ->
                            scheduleDraft = if (schedule == (config.schedules[screen] ?: DayNightSchedule())) scheduleDraft - screen
                                else scheduleDraft + (screen to schedule)
                        },
                        onApply = onApplySchedule,
                    )
                }
                item {
                    Text(stringResource(R.string.playlists_trigger), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RotationTrigger.entries.forEach { option ->
                            FilterChip(
                                selected = trigger == option,
                                onClick = {
                                    if (interval !in 10..86400) {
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
                    if (trigger == RotationTrigger.VideoEnd) {
                        Text(stringResource(R.string.playlists_video_end_help), style = MaterialTheme.typography.bodySmall)
                    }
                    if (trigger == RotationTrigger.ScreenWake) {
                        Text(stringResource(R.string.playlists_wake_help), style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (trigger == RotationTrigger.Interval || trigger == RotationTrigger.VideoEnd) item {
                    Text(stringResource(if (trigger == RotationTrigger.VideoEnd) R.string.playlists_still_interval else R.string.playlists_change_every), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (listOf(10,60,300,900,1800,3600) + if (interval in 10..86400) listOf(interval) else emptyList()).distinct().sorted().forEach { seconds -> FilterChip(selected = interval == seconds && !custom, onClick = { interval = seconds; custom = false; customSeconds = seconds.toString() }, label = { Text(intervalLabel(seconds)) }) }
                        FilterChip(selected = custom, onClick = { custom = true }, label = { Text(stringResource(R.string.playlists_custom)) })
                    }
                }
                if ((trigger == RotationTrigger.Interval || trigger == RotationTrigger.VideoEnd) && custom) item {
                    OutlinedTextField(customSeconds, { customSeconds = it.filter(Char::isDigit).take(5); interval = customSeconds.toIntOrNull() ?: 0 },
                        label = { Text(stringResource(R.string.playlists_seconds_label)) }, supportingText = { Text(stringResource(R.string.playlists_seconds_help)) },
                        isError = interval !in 10..86400, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(), singleLine = true)
                }
                item {
                    ListItem(
                        supportingContent = { Text(stringResource(R.string.playlists_fade_help)) },
                        trailingContent = { Switch(fade, onCheckedChange = null) },
                        modifier = Modifier.toggleable(fade, role = Role.Switch, onValueChange = { fade = it }),
                    ) { Text(stringResource(R.string.playlists_fade)) }
                }
                item { Row(Modifier.fillMaxWidth().toggleable(shuffle, role = Role.Switch, onValueChange = { shuffle = it }).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.playlists_shuffle), Modifier.weight(1f)); Switch(shuffle, null)
                } }
                if (rules != null) {
                    item {
                        SmartRuleEditor(rules, onFavorites = { favorites = it }, onTag = { tag = it },
                            onKind = { kind = it }, onOrientation = { orientation = it }, onRecent = { recent = it })
                    }
                    val matching = matches(rules)
                    item {
                        Text(stringResource(R.string.smart_matches, matching.size), style = MaterialTheme.typography.titleSmall)
                        if (matching.isEmpty()) Text(stringResource(R.string.smart_empty))
                    }
                    items(matching.take(8), key = { "smart-${it.id.value}" }) { wallpaper ->
                        ListItem(
                            leadingContent = { AsyncImage(File(wallpaper.thumbnailPath), null,
                                Modifier.size(36.dp).clip(MaterialTheme.shapes.small), contentScale = ContentScale.Crop) },
                            trailingContent = {
                                if (entryEditor != null) TextButton(onClick = { adjusting = wallpaper.id.value }) {
                                    Text(stringResource(R.string.playlists_adjust_wallpaper))
                                }
                            },
                        ) {
                            Text(wallpaper.title)
                            Text(stringResource(if (wallpaper.id.value in overrides) R.string.playlists_custom_entry else R.string.playlists_inherited_entry),
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                } else {
                item {
                    Text(stringResource(R.string.playlists_choose_media, selection.size), style = MaterialTheme.typography.titleSmall)
                    if (scanLimit > 0 && eligible.size >= 2 && selection.size < 200) {
                        TextButton(onClick = { grouping = true }, enabled = !busy) {
                            Text(stringResource(R.string.find_similar))
                        }
                    }
                }
                item { OutlinedTextField(search, { search = it }, label = { Text(stringResource(R.string.playlists_search)) }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
                val ordered = selection.mapNotNull(byId::get) + wallpapers.filter { it.id.value !in selection && it.title.contains(search, ignoreCase = true) }
                if (ordered.isEmpty()) item { Text(stringResource(R.string.playlists_no_matches), style = MaterialTheme.typography.bodyMedium) }
                items(ordered, key = { it.id.value }) { wallpaper ->
                    val selected = wallpaper.id.value in selection
                    val index = selection.indexOf(wallpaper.id.value)
                    val enabled = wallpaper.kind in setOf(WallpaperKind.Image, WallpaperKind.Video, WallpaperKind.Gif) && (selected || selection.size < 200)
                    Column(Modifier.fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(if (selected) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 8.dp)) {
                        Row(Modifier.fillMaxWidth().toggleable(selected, enabled = enabled, role = Role.Checkbox, onValueChange = {
                            selection = if (selected) selection - wallpaper.id.value else selection + wallpaper.id.value
                        }).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Checkbox(selected, null, enabled = enabled)
                            AsyncImage(File(wallpaper.thumbnailPath), null, Modifier.size(40.dp, 52.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentScale = ContentScale.Crop)
                            Column(Modifier.weight(1f)) {
                                Text(wallpaper.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (selected) Text(stringResource(if (wallpaper.id.value in overrides) R.string.playlists_custom_entry else R.string.playlists_inherited_entry),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (wallpaper.kind !in setOf(WallpaperKind.Image, WallpaperKind.Video, WallpaperKind.Gif)) Text(stringResource(R.string.playlists_unplayable), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (selected) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            val moveUpLabel = stringResource(R.string.playlists_move_up, wallpaper.title)
                            val moveDownLabel = stringResource(R.string.playlists_move_down, wallpaper.title)
                            Text(stringResource(R.string.playlists_position, index + 1), Modifier.weight(1f).padding(start = 12.dp),
                                style = MaterialTheme.typography.labelMedium)
                            if (enabled && (entryEditor != null || onAdjustWallpaper != null)) {
                                val adjustLabel = stringResource(R.string.playlists_adjust_wallpaper_description, wallpaper.title)
                                TextButton(
                                    onClick = { if (entryEditor != null) adjusting = wallpaper.id.value else onAdjustWallpaper?.invoke(wallpaper) },
                                    modifier = Modifier.semantics { contentDescription = adjustLabel },
                                ) { Text(stringResource(R.string.playlists_adjust_wallpaper)) }
                            }
                            IconButton(onClick = { selection = selection.toMutableList().apply { java.util.Collections.swap(this, index, index - 1) } }, enabled = index > 0) {
                                Icon(painterResource(dev.pawllpaper.ui.designsystem.R.drawable.ic_expand_less), moveUpLabel)
                            }
                            IconButton(onClick = { selection = selection.toMutableList().apply { java.util.Collections.swap(this, index, index + 1) } }, enabled = index < selection.lastIndex) {
                                Icon(painterResource(dev.pawllpaper.ui.designsystem.R.drawable.ic_expand_more), moveDownLabel)
                            }
                        }
                    }
                }
                items(selection.filterNot(byId::containsKey), key = { "missing-$it" }) { missing ->
                    TextButton(onClick = { selection = selection - missing }) { Text(stringResource(R.string.playlists_remove_missing)) }
                }
                }
                if (error) item { Text(stringResource(R.string.playlists_save_error), color = MaterialTheme.colorScheme.error) }
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = ::dismissEditor, enabled = !busy, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.playlists_cancel)) }
                Button(onClick = {
                    val updated = WallpaperPlaylist(id, title.trim(), if (smart) emptyList() else selection, interval, shuffle, fade, trigger,
                        if (smart) overrides else overrides.filterKeys { it in selection }, rules?.copy(tag = tag.trim()), original?.shuffleSeed ?: 0)
                    val changes = scheduleDraft
                    viewModel.save(updated, changes) {
                        scheduleDraft = emptyMap()
                        if (changes.isEmpty()) editing = false
                        onPlaylistSaved(updated, original)
                    }
                },
                    enabled = title.isNotBlank() && (smart || selection.isNotEmpty()) && interval in 10..86400 && !busy, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.playlists_save_playlist)) }
            }
        }
    }
    if (scanLimit > 0 && editing && grouping && !smart) GroupPicker(eligible, scanLimit, { grouping = false }) { group ->
        grouping = false
        selection = (selection + group).distinct().take(200)
        if (title.isBlank()) title = byId[group.firstOrNull()]?.title.orEmpty().substringBeforeLast('.').take(120)
    }
    if (editing && entryEditor != null) byId[adjusting]?.let { wallpaper ->
        val entry = wallpaper.id.value
        entryEditor(wallpaper, overrides[entry] ?: config.controls[entry] ?: WallpaperControls(),
            if (entry in overrides) ({ setOverrides(overrides - entry); adjusting = null }) else null,
            { adjusting = null },
            { value -> setOverrides(overrides + (entry to value)); adjusting = null })
    }
}

private val scheduleDraftSaver = listSaver<Map<ScheduleScreen, DayNightSchedule>, String>(
    save = { schedules ->
        schedules.flatMap { (screen, schedule) ->
            listOf(screen.name, schedule.dayMinute.toString(), schedule.nightMinute.toString(),
                schedule.dayPlaylist.orEmpty(), schedule.nightPlaylist.orEmpty(), schedule.fallbackPlaylist.orEmpty())
        }
    },
    restore = { fields ->
        fields.chunked(6).associate { values ->
            ScheduleScreen.valueOf(values[0]) to DayNightSchedule(values[1].toInt(), values[2].toInt(),
                values[3].ifEmpty { null }, values[4].ifEmpty { null }, values[5].ifEmpty { null })
        }
    },
)

private fun RotationTrigger.label(): Int = when (this) {
    RotationTrigger.Interval -> R.string.playlists_trigger_interval
    RotationTrigger.ScreenWake -> R.string.playlists_trigger_wake
    RotationTrigger.VideoEnd -> R.string.playlists_trigger_video_end
    RotationTrigger.Manual -> R.string.playlists_trigger_manual
}

@Composable
private fun intervalLabel(seconds: Int): String = if (seconds % 3600 == 0) stringResource(R.string.playlists_hours, seconds / 3600)
    else if (seconds % 60 == 0) stringResource(R.string.playlists_minutes, seconds / 60) else stringResource(R.string.playlists_seconds, seconds)
