package dev.pawllpaper.feature.library

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.RandomAccessFile
import java.io.IOException
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.app.Activity
import android.content.ContextWrapper
import android.os.Build
import android.view.WindowInsets as AndroidWindowInsets
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import dev.pawllpaper.ui.designsystem.ExpandableSection
import dev.pawllpaper.ui.designsystem.destinationEnter
import dev.pawllpaper.ui.designsystem.SectionCard
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import dev.pawllpaper.core.model.*
import dev.pawllpaper.ui.designsystem.BrandMark
import dev.pawllpaper.ui.designsystem.EmptyState
import java.io.File
import dev.pawllpaper.core.engine.readVideoMetadata
import dev.pawllpaper.core.engine.VideoMetadata
import dev.pawllpaper.feature.preview.PlacementFrame
import dev.pawllpaper.feature.preview.VideoPreview
import dev.pawllpaper.feature.preview.VideoPreviewState
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.ui.platform.LocalContext

private val MediaExtension = Regex("\\.(png|jpe?g|webp|gif|mp4|webm|mkv|mov|heic|avif)$", RegexOption.IGNORE_CASE)

data class LibraryCopy(val search: String, val filters: List<String>, val emptyTitle: String, val emptyBody: String, val searchTitle: String, val searchBody: String, val clear: String, val previewTitle: String, val previewBody: String, val propertiesTitle: String, val propertiesBody: String)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(widthDp: Int, copy: LibraryCopy, state: LibraryState, progress: ImportProgress, onImport: () -> Unit, onRetry: () -> Unit, onSetWallpaper: ((Wallpaper, WallpaperScale, Float) -> Unit)? = null, applying: Boolean = false, applyError: String? = null,
    controls: Map<String, WallpaperControls> = emptyMap(), controlsReady: Boolean = true,
    onSaveControls: ((Wallpaper, WallpaperControls) -> Unit)? = null,
    libraryPreferences: Map<String, WallpaperPreferences> = emptyMap(),
    onLibraryPreferences: ((Wallpaper, WallpaperPreferences) -> Unit)? = null,
    onApplyControls: ((Wallpaper, WallpaperControls) -> Unit)? = null, onExport: ((Wallpaper) -> Unit)? = null, onDelete: ((Wallpaper) -> Unit)? = null) {
    var importDismissed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(progress.busy) { if (progress.busy) importDismissed = false }
    var favoriteOnly by rememberSaveable { mutableStateOf(false) }
    var archived by rememberSaveable { mutableStateOf(false) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameTitle by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var sortByName by rememberSaveable { mutableStateOf(false) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var detailTab by rememberSaveable(selectedId) { mutableIntStateOf(0) }
    val editorHeight = availableEditorHeight()
    var filterMenu by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val videoState = rememberSaveable(selectedId, controlsReady, saver = VideoPreviewState.Saver) {
        VideoPreviewState().apply { controls[selectedId]?.let { speed = it.speed; muted = it.previewMuted; loop = it.previewLoop } }
    }
    var zoom by rememberSaveable(selectedId, controlsReady) { mutableFloatStateOf(controls[selectedId]?.placement?.zoom ?: 1f) }
    var horizontal by rememberSaveable(selectedId, controlsReady) { mutableFloatStateOf(controls[selectedId]?.placement?.horizontal ?: .5f) }
    var vertical by rememberSaveable(selectedId, controlsReady) { mutableFloatStateOf(controls[selectedId]?.placement?.vertical ?: .5f) }
    val placement = WallpaperPlacement(zoom,horizontal,vertical)
    var dim by rememberSaveable(selectedId, controlsReady) { mutableFloatStateOf(controls[selectedId]?.dim ?: 0f) }
    var scale by rememberSaveable(selectedId, controlsReady) { mutableStateOf(controls[selectedId]?.scale?.name ?: WallpaperScale.Fill.name) }
    LaunchedEffect(applying, applyError) { if (!applying) videoState.suspended = false }
    val selectedWallpaper = state.wallpapers.find { it.id.value == selectedId }
    val showDetailPane = widthDp >= 840 || (widthDp >= 600 && selectedWallpaper != null)
    val filtered = query.isNotBlank() || filter != 0 || favoriteOnly || archived
    val visible = remember(state.wallpapers, query, filter, sortByName, favoriteOnly, archived, libraryPreferences) {
        state.wallpapers.filter {
            (libraryPreferences[it.id.value]?.archived == true) == archived && (!favoriteOnly || libraryPreferences[it.id.value]?.favorite == true) && it.title.contains(query, ignoreCase = true) && when (filter) {
                1 -> it.kind == WallpaperKind.Image || it.kind == WallpaperKind.Gif
                2 -> it.kind == WallpaperKind.Video
                3 -> it.kind == WallpaperKind.Scene
                else -> true
            }
        }.let { if (sortByName) it.sortedWith(compareBy<Wallpaper> { it.title.lowercase() }.thenBy { it.id.value }) else it }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val warmVideos = remember(visible) {
        visible.asSequence().filter { it.kind == WallpaperKind.Video }
            .map { it.filePath }.filter { it.isNotBlank() }.distinct().take(4).toList()
    }
    LaunchedEffect(lifecycle, warmVideos, selectedId) {
        if (selectedId != null || warmVideos.isEmpty()) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(180)
            withContext(Dispatchers.IO) {
                val buffer = ByteArray(64 * 1024)
                for (path in warmVideos) {
                    ensureActive()
                    try {
                        RandomAccessFile(path, "r").use { file ->
                            repeat(16) {
                                ensureActive()
                                file.read(buffer)
                            }
                            if (file.length() > 1024 * 1024) {
                                file.seek(maxOf(file.filePointer, file.length() - 256 * 1024))
                                repeat(4) {
                                    ensureActive()
                                    file.read(buffer)
                                }
                            }
                        }
                    } catch (_: IOException) {
                    }
                }
            }
        }
    }
    deleteId?.let { id -> state.wallpapers.find { it.id.value == id }?.let { wallpaper ->
        AlertDialog(onDismissRequest = { deleteId = null }, title = { Text(stringResource(R.string.library_delete_title,wallpaper.title)) },
            text = { Text(stringResource(R.string.library_delete_help)) },
            confirmButton = { TextButton(onClick = { videoState.suspended = true; selectedId = null; deleteId = null; onDelete?.invoke(wallpaper) }) { Text(stringResource(R.string.library_delete)) } },
            dismissButton = { TextButton(onClick = { deleteId = null }) { Text(stringResource(R.string.library_cancel)) } })
    } }
    renameId?.let { id ->
        val wallpaper = state.wallpapers.find { it.id.value == id }
        if (wallpaper != null) AlertDialog(onDismissRequest = { renameId = null }, title = { Text(stringResource(R.string.library_rename)) },
            text = { OutlinedTextField(renameTitle, { renameTitle = it.take(120) }, label = { Text(stringResource(R.string.library_name)) }, singleLine = true) },
            confirmButton = { TextButton(onClick = { onLibraryPreferences?.invoke(wallpaper, (libraryPreferences[id] ?: WallpaperPreferences()).copy(title = renameTitle.trim())); renameId = null }, enabled = renameTitle.isNotBlank()) { Text(stringResource(R.string.library_save)) } },
            dismissButton = { TextButton(onClick = { renameId = null }) { Text(stringResource(R.string.library_cancel)) } })
    }
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.weight(if (showDetailPane) 1.5f else 1f).fillMaxHeight()) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(if (largeText) 220.dp else 156.dp),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = if (state.wallpapers.isEmpty()) 24.dp else 112.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize().testTag("wallpaper-grid"),
            ) {
                item(key = "heading", span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.collection_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                        Text(pluralStringResource(R.plurals.collection_count, state.wallpapers.count { libraryPreferences[it.id.value]?.archived != true }, state.wallpapers.count { libraryPreferences[it.id.value]?.archived != true }), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item(key = "search", span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it }, label = { Text(copy.search) }, singleLine = true,
                        leadingIcon = { Glyph(R.drawable.ic_search) },
                        trailingIcon = if (query.isNotEmpty()) ({ IconButton(onClick = { query = "" }) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.library_clear_search)) } }) else null,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                        shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth(),
                    )
                }
                item(key = "filters", span = { GridItemSpan(maxLineSpan) }) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (onLibraryPreferences != null) FilterChip(selected = favoriteOnly, onClick = { favoriteOnly = !favoriteOnly }, label = { Text(stringResource(R.string.library_favorites)) })
                        Box {
                            FilterChip(
                                selected = filter != 0,
                                onClick = { filterMenu = true },
                                label = { Text(if (filter == 0) stringResource(R.string.library_media_filter) else copy.filters[filter]) },
                            )
                            DropdownMenu(expanded = filterMenu, onDismissRequest = { filterMenu = false }) {
                                copy.filters.forEachIndexed { index, label ->
                                    DropdownMenuItem(
                                        modifier = Modifier.testTag("media-filter-$index"),
                                        text = { Text(label) },
                                        onClick = { filter = index; filterMenu = false },
                                        trailingIcon = if (index == filter) ({ Glyph(R.drawable.ic_check) }) else null,
                                    )
                                }
                            }
                        }
                        if (onLibraryPreferences != null) FilterChip(selected = archived, onClick = { archived = !archived }, label = { Text(stringResource(R.string.library_archived)) })
                    }
                }
                if (progress.total > 0 && !importDismissed) item(key = "progress", span = { GridItemSpan(maxLineSpan) }) {
                    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Column(Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (progress.busy) LinearProgressIndicator(progress = { progress.completed.toFloat() / progress.total }, modifier = Modifier.fillMaxWidth())
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.import_summary, progress.completed, progress.total, progress.added, progress.duplicates, progress.failed), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                if (!progress.busy) IconButton(onClick = { importDismissed = true }) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.library_dismiss_import)) }
                            }
                            if (progress.failed > 0) Text(stringResource(R.string.import_recovery), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                when {
                    state.loading -> item(span = { GridItemSpan(maxLineSpan) }) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    state.loadFailed -> item(span = { GridItemSpan(maxLineSpan) }) {
                        Column {
                            EmptyState(stringResource(R.string.load_error), stringResource(R.string.load_recovery))
                            Button(onClick = onRetry) { Text(stringResource(R.string.retry)) }
                        }
                    }
                    visible.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                        if (filtered || state.wallpapers.isNotEmpty()) Column {
                            EmptyState(copy.searchTitle, copy.searchBody)
                            if (filtered) TextButton(onClick = { query = ""; filter = 0; favoriteOnly = false; archived = false }) { Text(copy.clear) }
                            else TextButton(onClick = { archived = true }) { Text(stringResource(R.string.library_show_archived)) }
                        } else WelcomePanel(copy.emptyBody, !progress.busy, onImport)
                    }
                    else -> {
                        item(key = "sort", span = { GridItemSpan(maxLineSpan) }) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(if (filtered) pluralStringResource(R.plurals.result_count, visible.size, visible.size) else stringResource(R.string.browse_wallpapers), style = MaterialTheme.typography.titleSmall)
                                SortMenu(sortByName) { sortByName = it }
                            }
                        }
                        items(visible, key = { it.id.value }, span = { GridItemSpan(if (visible.size == 1) maxLineSpan else 1) }) { wallpaper ->
                            WallpaperTile(wallpaper, selectedId == wallpaper.id.value, featured = visible.size == 1, favorite = libraryPreferences[wallpaper.id.value]?.favorite == true, modifier = Modifier.animateItem()) {
                                focus.clearFocus()
                                selectedId = wallpaper.id.value
                            }
                        }
                    }
                }
            }
            if (state.wallpapers.isNotEmpty()) ExtendedFloatingActionButton(
                onClick = { if (!progress.busy) { focus.clearFocus(); onImport() } },
                modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp).semantics { if (progress.busy) disabled() },
                containerColor = if (progress.busy) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.primaryContainer,
                contentColor = if (progress.busy) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimaryContainer,
                icon = { Glyph(R.drawable.ic_add) },
                text = { Text(stringResource(if (progress.busy) R.string.importing else R.string.add_wallpaper)) },
            )
        }
        if (showDetailPane) {
            Surface(Modifier.weight(1f).fillMaxHeight().padding(end = 16.dp, top = 12.dp, bottom = 16.dp), shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column {
                    if (selectedWallpaper != null && onLibraryPreferences != null) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.End) {
                        LibraryActions(selectedWallpaper, libraryPreferences[selectedWallpaper.id.value] ?: WallpaperPreferences(),
                            onFavorite = { onLibraryPreferences(selectedWallpaper, (libraryPreferences[selectedWallpaper.id.value] ?: WallpaperPreferences()).let { it.copy(favorite = !it.favorite) }) },
                            onRename = { renameId = selectedWallpaper.id.value; renameTitle = selectedWallpaper.title.take(120) },
                            onExport = onExport?.let { export -> { export(selectedWallpaper) } },
                        onDelete = onDelete?.let { { deleteId = selectedWallpaper.id.value } },
                        onArchive = { onLibraryPreferences(selectedWallpaper, (libraryPreferences[selectedWallpaper.id.value] ?: WallpaperPreferences()).let { it.copy(archived = !it.archived) }); selectedId = null })
                    }
                    if (selectedWallpaper != null) DetailsTabs(detailTab) { detailTab = it }
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        if (selectedWallpaper == null) {
                            LogoArtwork(Modifier.padding(top = 40.dp))
                            EmptyState(copy.previewTitle, copy.previewBody)
                        } else WallpaperDetails(selectedWallpaper, videoState, WallpaperScale.valueOf(scale), { scale = it.name },
                            applyError, dim, { dim = it }, placement, { zoom = it.zoom; horizontal = it.horizontal; vertical = it.vertical },
                            onSaveControls?.let { save -> { save(selectedWallpaper, WallpaperControls(WallpaperScale.valueOf(scale), videoState.speed, videoState.muted, videoState.loop, dim, placement)) } },
                        tab = detailTab, onReset = { zoom = 1f; horizontal = .5f; vertical = .5f; dim = 0f; scale = WallpaperScale.Fill.name; videoState.speed = 1f; videoState.muted = true; videoState.loop = true })
                    }
                    if ((onSetWallpaper != null || onApplyControls != null) && selectedWallpaper != null && selectedWallpaper.kind in setOf(WallpaperKind.Image, WallpaperKind.Video, WallpaperKind.Gif)) {
                        HorizontalDivider()
                        ApplyFooter(applying) { videoState.suspended = true; if (onApplyControls != null) onApplyControls(selectedWallpaper, WallpaperControls(WallpaperScale.valueOf(scale), videoState.speed, videoState.muted, videoState.loop, dim, placement)) else onSetWallpaper?.invoke(selectedWallpaper, WallpaperScale.valueOf(scale), videoState.speed) }
                    }
                }
            }
        }
    }
    if (!showDetailPane && selectedWallpaper != null) {
        Dialog(onDismissRequest = { selectedId = null }, properties = DialogProperties(usePlatformDefaultWidth = false,decorFitsSystemWindows = true)) {
            Surface(Modifier.fillMaxWidth().height(editorHeight),color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.wallpaper_details), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    if (onLibraryPreferences != null) LibraryActions(selectedWallpaper, libraryPreferences[selectedWallpaper.id.value] ?: WallpaperPreferences(),
                        onFavorite = { onLibraryPreferences(selectedWallpaper, (libraryPreferences[selectedWallpaper.id.value] ?: WallpaperPreferences()).let { it.copy(favorite = !it.favorite) }) },
                        onRename = { renameId = selectedWallpaper.id.value; renameTitle = selectedWallpaper.title.take(120) },
                        onExport = onExport?.let { export -> { export(selectedWallpaper) } },
                        onDelete = onDelete?.let { { deleteId = selectedWallpaper.id.value } },
                        onArchive = { onLibraryPreferences(selectedWallpaper, (libraryPreferences[selectedWallpaper.id.value] ?: WallpaperPreferences()).let { it.copy(archived = !it.archived) }); selectedId = null })
                    IconButton(onClick = { selectedId = null }) { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.close)) }
                }
                DetailsTabs(detailTab) { detailTab = it }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    WallpaperDetails(selectedWallpaper, videoState, WallpaperScale.valueOf(scale), { scale = it.name },
                        applyError, dim, { dim = it }, placement, { zoom = it.zoom; horizontal = it.horizontal; vertical = it.vertical },
                        onSaveControls?.let { save -> { save(selectedWallpaper, WallpaperControls(WallpaperScale.valueOf(scale), videoState.speed, videoState.muted, videoState.loop, dim, placement)) } },
                        tab = detailTab, onReset = { zoom = 1f; horizontal = .5f; vertical = .5f; dim = 0f; scale = WallpaperScale.Fill.name; videoState.speed = 1f; videoState.muted = true; videoState.loop = true })
                }
                if ((onSetWallpaper != null || onApplyControls != null) && selectedWallpaper.kind in setOf(WallpaperKind.Image, WallpaperKind.Video, WallpaperKind.Gif)) {
                    HorizontalDivider()
                    ApplyFooter(applying) { videoState.suspended = true; if (onApplyControls != null) onApplyControls(selectedWallpaper, WallpaperControls(WallpaperScale.valueOf(scale), videoState.speed, videoState.muted, videoState.loop, dim, placement)) else onSetWallpaper?.invoke(selectedWallpaper, WallpaperScale.valueOf(scale), videoState.speed) }
                }
            }
            }
        }
    }
}

@Composable
private fun availableEditorHeight(): Dp {
    var context = LocalContext.current
    while (context is ContextWrapper && context !is Activity) context = context.baseContext
    val activity = context as? Activity
    val density = LocalDensity.current
    val fallback = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp
    if (activity == null) return fallback
    val pixels = if (Build.VERSION.SDK_INT >= 30) {
        val metrics = activity.windowManager.currentWindowMetrics
        val bars = metrics.windowInsets.getInsetsIgnoringVisibility(AndroidWindowInsets.Type.systemBars())
        metrics.bounds.height() - bars.top - bars.bottom
    } else android.graphics.Rect().also { activity.window.decorView.getWindowVisibleDisplayFrame(it) }.height()
    return if (pixels > 0) with(density) { pixels.toDp() } else fallback
}

@Composable
private fun DetailsTabs(selected: Int, onSelected: (Int) -> Unit) {
    TabRow(selectedTabIndex = selected, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        listOf(R.string.library_tab_preview,R.string.library_tab_adjust,R.string.library_tab_info).forEachIndexed { index, label ->
            Tab(selected = selected == index,onClick = { onSelected(index) },text = { Text(stringResource(label)) })
        }
    }
}

@Composable
private fun LibraryActions(wallpaper: Wallpaper, preferences: WallpaperPreferences, onFavorite: () -> Unit, onRename: () -> Unit, onArchive: () -> Unit, onExport: (() -> Unit)? = null, onDelete: (() -> Unit)? = null) {
    var menu by remember { mutableStateOf(false) }
    IconToggleButton(checked = preferences.favorite, onCheckedChange = { onFavorite() }) {
        Icon(painterResource(if (preferences.favorite) R.drawable.ic_favorite_filled else R.drawable.ic_favorite), stringResource(if (preferences.favorite) R.string.library_unfavorite else R.string.library_favorite))
    }
    Box {
        IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.library_more, wallpaper.title)) }
        DropdownMenu(menu, { menu = false }) {
            if (onExport != null) DropdownMenuItem(text = { Text(stringResource(R.string.library_export)) }, onClick = { menu = false; onExport() })
            DropdownMenuItem(text = { Text(stringResource(R.string.library_rename)) }, onClick = { menu = false; onRename() })
            if (onDelete != null) DropdownMenuItem(text = { Text(stringResource(R.string.library_delete),color = MaterialTheme.colorScheme.error) }, onClick = { menu = false; onDelete() })
            DropdownMenuItem(text = { Text(stringResource(if (preferences.archived) R.string.library_unarchive else R.string.library_archive)) }, onClick = { menu = false; onArchive() })
        }
    }
}

@Composable
private fun ApplyFooter(applying: Boolean, onApply: () -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Button(onClick = onApply, enabled = !applying, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text(stringResource(if (applying) R.string.preparing_wallpaper else R.string.set_wallpaper))
        }
    }
}

@Composable
private fun WelcomePanel(description: String, enabled: Boolean, onImport: () -> Unit) {
    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            LogoArtwork()
            Text(stringResource(R.string.welcome_title), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
            Text(description, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onImport, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Glyph(R.drawable.ic_add)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.add_wallpaper))
            }
        }
    }
}

@Composable
private fun LogoArtwork(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(148.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Box(Modifier.offset(x = (-46).dp, y = 8.dp).size(88.dp, 120.dp).graphicsLayer { rotationZ = -16f }.background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(20.dp)))
        Box(Modifier.offset(x = 46.dp, y = 8.dp).size(88.dp, 120.dp).graphicsLayer { rotationZ = 16f }.background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(20.dp)))
        Box(Modifier.size(100.dp, 136.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(24.dp)), contentAlignment = Alignment.Center) {
            BrandMark(Modifier.size(72.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

@Composable
private fun SortMenu(byName: Boolean, onChange: (Boolean) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }, modifier = Modifier.heightIn(min = 48.dp)) {
            Glyph(R.drawable.ic_sort, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(if (byName) R.string.sort_name else R.string.sort_newest))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            listOf(false to R.string.sort_newest, true to R.string.sort_name).forEach { (value, label) ->
                DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = { onChange(value); expanded = false },
                    trailingIcon = if (byName == value) ({ Glyph(R.drawable.ic_check) }) else null)
            }
        }
    }
}

@Composable
private fun WallpaperTile(wallpaper: Wallpaper, isSelected: Boolean, featured: Boolean, favorite: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(24.dp),
        color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = modifier.fillMaxWidth().semantics { selected = isSelected }) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(if (featured) 1.3f else 0.86f).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                var failed by remember(wallpaper.thumbnailPath) { mutableStateOf(false) }
                AsyncImage(File(wallpaper.thumbnailPath), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onError = { failed = true })
                if (failed) Column(Modifier.align(Alignment.Center).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    BrandMark(Modifier.size(40.dp))
                    Text(stringResource(R.string.preview_unavailable), style = MaterialTheme.typography.labelMedium)
                }
                Surface(Modifier.align(Alignment.TopStart).padding(12.dp), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Glyph(if (wallpaper.kind == WallpaperKind.Video) R.drawable.ic_video else R.drawable.ic_image, Modifier.size(14.dp))
                        Text(kindLabel(wallpaper.kind), style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (favorite) Surface(Modifier.align(Alignment.TopEnd).padding(12.dp), shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primaryContainer) {
                    Icon(painterResource(R.drawable.ic_favorite_filled), stringResource(R.string.library_favorite_badge), Modifier.padding(8.dp).size(16.dp))
                }
                if (isSelected) Surface(Modifier.align(Alignment.BottomEnd).padding(12.dp), shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primary) {
                    Glyph(R.drawable.ic_check, Modifier.padding(6.dp).size(18.dp))
                }
            }
            Text(wallpaper.title.replace(MediaExtension, ""), Modifier.padding(12.dp), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun WallpaperAdjustDialog(
    wallpaper: Wallpaper,
    initial: WallpaperControls,
    saving: Boolean,
    onDismiss: () -> Unit,
    onSave: (WallpaperControls) -> Unit,
) {
    var tab by rememberSaveable(wallpaper.id.value) { mutableIntStateOf(1) }
    var scale by rememberSaveable(wallpaper.id.value) { mutableStateOf(initial.scale) }
    var dim by rememberSaveable(wallpaper.id.value) { mutableFloatStateOf(initial.dim) }
    var zoom by rememberSaveable(wallpaper.id.value) { mutableFloatStateOf(initial.placement.zoom) }
    var horizontal by rememberSaveable(wallpaper.id.value) { mutableFloatStateOf(initial.placement.horizontal) }
    var vertical by rememberSaveable(wallpaper.id.value) { mutableFloatStateOf(initial.placement.vertical) }
    val video = rememberSaveable(wallpaper.id.value, saver = VideoPreviewState.Saver) {
        VideoPreviewState().apply {
            speed = initial.speed
            muted = initial.previewMuted
            loop = initial.previewLoop
        }
    }

    fun move(placement: WallpaperPlacement) {
        zoom = placement.zoom
        horizontal = placement.horizontal
        vertical = placement.vertical
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 720.dp).fillMaxWidth().height(availableEditorHeight())) {
            Column {
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(wallpaper.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = onDismiss) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.close))
                    }
                }
                DetailsTabs(tab) { tab = it }
                val placement = WallpaperPlacement(zoom, horizontal, vertical)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    WallpaperDetails(
                        wallpaper, video, scale, { scale = it }, null, dim, { dim = it }, placement, ::move,
                        tab = tab,
                        onReset = {
                            scale = WallpaperScale.Fill
                            dim = 0f
                            move(WallpaperPlacement())
                            video.speed = 1f
                            video.muted = true
                            video.loop = true
                        },
                    )
                }
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
                    Button(enabled = !saving, onClick = {
                        onSave(WallpaperControls(scale, video.speed, video.muted, video.loop, dim, placement))
                    }) { Text(stringResource(R.string.library_save)) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WallpaperDetails(wallpaper: Wallpaper, videoState: VideoPreviewState, scale: WallpaperScale, onScale: (WallpaperScale) -> Unit,
    applyError: String?, dim: Float = 0f, onDim: (Float) -> Unit = {}, placement: WallpaperPlacement = WallpaperPlacement(), onPlacement: (WallpaperPlacement) -> Unit = {}, onSaveControls: (() -> Unit)? = null, tab: Int = 0, onReset: () -> Unit = {}) {
    val context = LocalContext.current
    val metadata by produceState<VideoMetadata?>(null, wallpaper.id, wallpaper.filePath) {
        if (wallpaper.kind == WallpaperKind.Video) value = readVideoMetadata(wallpaper.filePath)
    }
    Column(Modifier.destinationEnter(tab).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        var screenPreview by rememberSaveable(wallpaper.id.value) { mutableStateOf(true) }
        var fullscreen by rememberSaveable(wallpaper.id.value) { mutableStateOf(false) }
        val playable = wallpaper.kind in setOf(WallpaperKind.Image, WallpaperKind.Video, WallpaperKind.Gif)
        if (tab == 0 || tab == 2) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(wallpaper.title.replace(MediaExtension, ""), style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() })
                Text(kindLabel(wallpaper.kind), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (tab == 0 && playable) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(screenPreview, { screenPreview = true }, label = { Text(stringResource(R.string.library_screen_preview)) })
                FilterChip(!screenPreview, { screenPreview = false }, label = { Text(stringResource(R.string.library_original_preview)) })
                TextButton(onClick = { fullscreen = true }) { Text(stringResource(R.string.library_fullscreen)) }
            }
        }
        if (tab != 2 && !fullscreen) {
            WallpaperPreview(
                wallpaper, videoState, metadata, tab == 1 || screenPreview,
                scale, dim, placement, onPlacement, compact = tab == 1,
            )
        }
        val fullPreviewHeight = availableEditorHeight()
        if (fullscreen) Dialog(onDismissRequest = { fullscreen = false }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = true)) {
            Surface(Modifier.fillMaxWidth().height(fullPreviewHeight), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(wallpaper.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        IconButton(onClick = { fullscreen = false }) { Icon(painterResource(R.drawable.ic_close),stringResource(R.string.library_close_preview)) }
                    }
                    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(20.dp)) {
                        WallpaperPreview(wallpaper,videoState,metadata,screenPreview,scale,dim,placement,onPlacement,fullscreen = true)
                    }
                }
            }
        }
        if (tab == 1 && playable) {
            SectionCard(stringResource(R.string.wallpaper_framing)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WallpaperScale.entries.forEach { option ->
                        FilterChip(
                            selected = scale == option,
                            onClick = { onScale(option) },
                            label = { Text(stringResource(if (option == WallpaperScale.Fill) R.string.fill_screen else R.string.fit_screen)) },
                        )
                    }
                }
                Text(stringResource(R.string.library_placement_help), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                AdjustmentSlider(
                    stringResource(R.string.library_zoom_label),
                    stringResource(R.string.library_percent, (placement.zoom * 100).toInt()),
                    placement.zoom, 1f..4f,
                ) { onPlacement(placement.copy(zoom = it)) }
                AdjustmentSlider(
                    stringResource(R.string.library_horizontal),
                    stringResource(R.string.library_percent, (placement.horizontal * 100).toInt()),
                    placement.horizontal,
                ) { onPlacement(placement.copy(horizontal = it)) }
                AdjustmentSlider(
                    stringResource(R.string.library_vertical),
                    stringResource(R.string.library_percent, (placement.vertical * 100).toInt()),
                    placement.vertical,
                ) { onPlacement(placement.copy(vertical = it)) }
            }
            SectionCard(stringResource(R.string.library_appearance)) {
                AdjustmentSlider(
                    stringResource(R.string.library_dim_label),
                    stringResource(R.string.library_percent, (dim * 100).toInt()),
                    dim, 0f..0.6f, onDim,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onSaveControls != null) OutlinedButton(onClick = onSaveControls) {
                    Text(stringResource(R.string.remember_controls))
                }
                TextButton(onClick = onReset) { Text(stringResource(R.string.library_reset_controls)) }
            }
        }
        if (applyError != null && tab != 2) {
            Text(applyError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        if (wallpaper.kind in setOf(WallpaperKind.Scene, WallpaperKind.Web, WallpaperKind.Application)) {
            Text(stringResource(R.string.project_preserved), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (tab == 2) {
        Text(stringResource(R.string.offline_file, Formatter.formatFileSize(context, wallpaper.sizeBytes)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (wallpaper.kind == WallpaperKind.Video) ExpandableSection(stringResource(R.string.library_file_info)) {
        metadata?.let { info ->
            InfoRow(stringResource(R.string.duration), DateUtils.formatElapsedTime(info.durationMs / 1000))
            InfoRow(stringResource(R.string.resolution), "${info.width} × ${info.height}")
            info.frameRate?.let { InfoRow(stringResource(R.string.frame_rate), stringResource(R.string.fps_value, it)) }
            info.codec?.let { InfoRow(stringResource(R.string.codec), when (it) { "video/avc" -> "H.264"; "video/hevc" -> "H.265"; "video/x-vnd.on2.vp9" -> "VP9"; "video/av01" -> "AV1"; else -> it.substringAfter('/') }) }
            info.bitrate?.let { InfoRow(stringResource(R.string.bitrate), stringResource(R.string.kbps_value, it / 1000)) }
        }
        }
        }
    }
}

@Composable
private fun AdjustmentSlider(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    onValueChange: (Float) -> Unit,
) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Text(valueLabel, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value, onValueChange, valueRange = range,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
        )
    }
}

@Composable
private fun WallpaperPreview(wallpaper: Wallpaper, state: VideoPreviewState, metadata: VideoMetadata?, screen: Boolean, scale: WallpaperScale, dim: Float, placement: WallpaperPlacement, onPlacement: (WallpaperPlacement) -> Unit, fullscreen: Boolean = false, compact: Boolean = false) {
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    var imageAspect by remember(wallpaper.id.value) { mutableFloatStateOf(1f) }
    val maximumHeight = if (fullscreen) (configuration.screenHeightDp - if (wallpaper.kind == WallpaperKind.Video) 240 else 120).coerceIn(200,1000).dp else if (compact) 224.dp else (configuration.screenHeightDp * .35f).toInt().coerceIn(180, 400).dp
    val aspect = if (screen) configuration.screenWidthDp.toFloat() / configuration.screenHeightDp.coerceAtLeast(1)
        else metadata?.let { it.width.toFloat() / it.height.coerceAtLeast(1) } ?: imageAspect
    if (wallpaper.kind == WallpaperKind.Video) {
        VideoPreview(
            path = wallpaper.filePath,
            state = state,
            hasAudio = metadata?.hasAudio,
            posterPath = wallpaper.thumbnailPath,
            aspectRatio = aspect,
            dim = dim,
            scale = if (screen) scale else WallpaperScale.Fit,
            maxFrameHeight = maximumHeight,
            showPlaybackControls = !compact,
            sourceAspect = metadata?.let { it.width.toFloat() / it.height.coerceAtLeast(1) } ?: (16f / 9f),
            placement = if (screen) placement else WallpaperPlacement(),
            onPlacement = if (screen) onPlacement else null,
        )
        return
    }

    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val frameHeight = (maxWidth / aspect.coerceIn(0.25f,4f)).coerceIn(160.dp,maximumHeight)
        val image = if (wallpaper.kind in setOf(WallpaperKind.Image, WallpaperKind.Gif)) wallpaper.filePath else wallpaper.thumbnailPath
        PlacementFrame(imageAspect,if (screen) scale else WallpaperScale.Fit,if (screen) placement else WallpaperPlacement(),if (screen) onPlacement else null,
            Modifier.width(minOf(maxWidth,frameHeight * aspect.coerceIn(0.25f,4f))).height(frameHeight).clip(MaterialTheme.shapes.large)) { mediaModifier ->
        AsyncImage(File(image),contentDescription = wallpaper.title, onSuccess = { result ->
                val drawable = result.result.drawable
                if (drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0) imageAspect = drawable.intrinsicWidth.toFloat() / drawable.intrinsicHeight
            },
            modifier = mediaModifier.drawWithContent { drawContent(); if (dim > 0) drawRect(Color.Black.copy(alpha = dim)) },
            contentScale = ContentScale.FillBounds)
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Glyph(resource: Int, modifier: Modifier = Modifier.size(24.dp)) {
    Icon(painterResource(resource), contentDescription = null, modifier = modifier)
}

@Composable
private fun kindLabel(kind: WallpaperKind): String = stringResource(when (kind) {
    WallpaperKind.Image -> R.string.type_image
    WallpaperKind.Gif -> R.string.type_gif
    WallpaperKind.Video -> R.string.type_video
    WallpaperKind.Scene -> R.string.type_scene
    WallpaperKind.Web -> R.string.type_web
    WallpaperKind.Application -> R.string.type_application
})
