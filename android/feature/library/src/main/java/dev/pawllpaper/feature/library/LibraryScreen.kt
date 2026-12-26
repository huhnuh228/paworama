package dev.pawllpaper.feature.library

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import dev.pawllpaper.ui.designsystem.PawLoading
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import dev.pawllpaper.ui.designsystem.ExpandableSection
import dev.pawllpaper.ui.designsystem.destinationEnter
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
    onApplyControls: ((Wallpaper, WallpaperControls) -> Unit)? = null, onExport: ((Wallpaper) -> Unit)? = null, onDelete: ((Wallpaper) -> Unit)? = null, onShare: ((Wallpaper) -> Unit)? = null,
    playlists: List<WallpaperPlaylist> = emptyList(),
    appearance: AppearancePreferences = AppearancePreferences(),
    openWallpaperId: String? = null,
    onOpened: () -> Unit = {},
    bulkBusy: Boolean = false,
    onToolbarHeight: (Dp) -> Unit = {},
    onBulkAction: ((List<Wallpaper>, LibraryBatchAction, () -> Unit) -> Unit)? = null,
) {
    var importDismissed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(progress.busy) { if (progress.busy) importDismissed = false }
    var favoriteOnly by rememberSaveable { mutableStateOf(false) }
    var archived by rememberSaveable { mutableStateOf(false) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }
    var tagId by rememberSaveable { mutableStateOf<String?>(null) }
    var tagText by rememberSaveable { mutableStateOf("") }
    var renameTitle by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var sort by rememberSaveable { mutableStateOf(LibrarySort.Newest) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var batchIds by rememberSaveable { mutableStateOf(listOf<String>()) }
    var choosePlaylist by rememberSaveable { mutableStateOf(false) }

    fun exitSelection() {
        selecting = false
        batchIds = emptyList()
    }

    BackHandler(enabled = selecting && !choosePlaylist) { if (!bulkBusy) exitSelection() }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(openWallpaperId) {
        if (openWallpaperId != null) {
            exitSelection()
            selectedId = openWallpaperId
            onOpened()
        }
    }
    var detailTab by rememberSaveable(selectedId) { mutableIntStateOf(0) }
    var filterMenu by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val videoState = rememberSaveable(selectedId, controlsReady, saver = VideoPreviewState.Saver) {
        VideoPreviewState().apply { wantsPlayback = appearance.autoplay; controls[selectedId]?.let { speed = it.speed; muted = it.previewMuted; loop = it.previewLoop } }
    }
    var placement by rememberSaveable(selectedId, controlsReady) { mutableStateOf(controls[selectedId]?.placement ?: WallpaperPlacement()) }
    var dim by rememberSaveable(selectedId, controlsReady) { mutableFloatStateOf(controls[selectedId]?.dim ?: 0f) }
    var scale by rememberSaveable(selectedId, controlsReady) { mutableStateOf(controls[selectedId]?.scale?.name ?: WallpaperScale.Fill.name) }
    LaunchedEffect(applying, applyError) { if (!applying) videoState.suspended = false }
    val byId = remember(state.wallpapers) { state.wallpapers.associateBy { it.id.value } }
    val selectedWallpaper = byId[selectedId]
    val collectionCount = remember(state.wallpapers, libraryPreferences) {
        state.wallpapers.count { libraryPreferences[it.id.value]?.archived != true }
    }
    val countLabel = pluralStringResource(R.plurals.collection_count, collectionCount, collectionCount)
    val showDetailPane = !selecting && (widthDp >= 840 || (widthDp >= 600 && selectedWallpaper != null))
    val filtered = query.isNotBlank() || filter != 0 || favoriteOnly || archived
    val visible = remember(state.wallpapers, query, filter, sort, favoriteOnly, archived, libraryPreferences) {
        filterLibrary(state.wallpapers, libraryPreferences, query, filter, favoriteOnly, archived, sort)
    }
    val selectedBatch = remember(batchIds, byId) { batchIds.mapNotNull(byId::get) }
    val selectedIds = remember(batchIds) { batchIds.toHashSet() }

    fun runBatch(batch: List<Wallpaper>, action: LibraryBatchAction) {
        if (batch.isNotEmpty() && !bulkBusy) onBulkAction?.invoke(batch, action, ::exitSelection)
    }

    if (choosePlaylist) ChooseBulkPlaylist(playlists, selectedBatch, onDismiss = { choosePlaylist = false }) {
        choosePlaylist = false
        runBatch(selectedBatch, it)
    }
    deleteId?.let { id -> state.wallpapers.find { it.id.value == id }?.let { wallpaper ->
        AlertDialog(onDismissRequest = { deleteId = null }, title = { Text(stringResource(R.string.library_delete_title,wallpaper.title)) },
            text = { Text(stringResource(R.string.library_delete_help)) },
            confirmButton = { TextButton(onClick = { videoState.suspended = true; selectedId = null; deleteId = null; onDelete?.invoke(wallpaper) }) { Text(stringResource(R.string.library_delete)) } },
            dismissButton = { TextButton(onClick = { deleteId = null }) { Text(stringResource(R.string.library_cancel)) } })
    } }
    tagId?.let { id ->
        state.wallpapers.find { it.id.value == id }?.let { wallpaper ->
            AlertDialog(onDismissRequest = { tagId = null }, title = { Text(stringResource(R.string.library_tags)) },
                text = { OutlinedTextField(tagText, { tagText = it.take(680) },
                    label = { Text(stringResource(R.string.library_tags)) },
                    supportingText = { Text(stringResource(R.string.library_tags_help)) }) },
                confirmButton = { TextButton(onClick = {
                    val tags = tagText.split(',').map { it.trim().take(32) }.filter(String::isNotBlank)
                        .distinctBy(String::lowercase).take(20).toSet()
                    onLibraryPreferences?.invoke(wallpaper, (libraryPreferences[id] ?: WallpaperPreferences()).copy(tags = tags))
                    tagId = null
                }) { Text(stringResource(R.string.library_save)) } },
                dismissButton = { TextButton(onClick = { tagId = null }) { Text(stringResource(android.R.string.cancel)) } })
        }
    }

    renameId?.let { id ->
        val wallpaper = state.wallpapers.find { it.id.value == id }
        if (wallpaper != null) AlertDialog(onDismissRequest = { renameId = null }, title = { Text(stringResource(R.string.library_rename)) },
            text = { OutlinedTextField(renameTitle, { renameTitle = it.take(120) }, label = { Text(stringResource(R.string.library_name)) }, singleLine = true) },
            confirmButton = { TextButton(onClick = { onLibraryPreferences?.invoke(wallpaper, (libraryPreferences[id] ?: WallpaperPreferences()).copy(title = renameTitle.trim())); renameId = null }, enabled = renameTitle.isNotBlank()) { Text(stringResource(R.string.library_save)) } },
            dismissButton = { TextButton(onClick = { renameId = null }) { Text(stringResource(R.string.library_cancel)) } })
    }
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.weight(if (showDetailPane) 1.5f else 1f).fillMaxHeight()) {
            Column(Modifier.fillMaxSize()) {
                if (selecting) LibrarySelectionBar(
                    selectedBatch.size, visible.count { it.id.value in selectedIds }, visible.size, bulkBusy,
                    onClose = ::exitSelection,
                    onToggleShown = {
                        val ids = visible.mapTo(mutableSetOf()) { it.id.value }
                        batchIds = if (selectedIds.containsAll(ids)) batchIds - ids else (batchIds + ids).distinct()
                    },
                )
            val grid = rememberLazyGridState()
            val preview = rememberInlinePreview(grid, byId,
                appearance.inlinePreviews && !selecting && selectedWallpaper == null && !state.loading)
            LazyVerticalGrid(
                state = grid,
                columns = GridCells.Adaptive(if (largeText) 220.dp else if (appearance.compact) 112.dp else 156.dp),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = if (selecting || state.wallpapers.isEmpty()) 24.dp else 112.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.weight(1f).fillMaxWidth().testTag("wallpaper-grid"),
            ) {
                item(key = "heading", span = { GridItemSpan(maxLineSpan) }) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.collection_title), style = MaterialTheme.typography.headlineSmall,
                            modifier = Modifier.weight(1f).semantics { heading() })
                        if (!state.loading) Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.primaryContainer) {
                            Text(collectionCount.toString(), Modifier.padding(horizontal = 16.dp, vertical = 7.dp).clearAndSetSemantics {
                                contentDescription = countLabel
                            }, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
                item(key = "search", span = { GridItemSpan(maxLineSpan) }) {
                    TextField(
                        colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                        value = query, onValueChange = { query = it }, label = { Text(if (onBulkAction != null) stringResource(R.string.search_titles_tags) else copy.search) }, singleLine = true,
                        leadingIcon = { Glyph(R.drawable.ic_search) },
                        trailingIcon = if (query.isNotEmpty()) ({ IconButton(onClick = { query = "" }) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.library_clear_search)) } }) else null,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                        shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth(),
                    )
                }
                item(key = "filters", span = { GridItemSpan(maxLineSpan) }) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.height(IntrinsicSize.Min)) {
                        val colors = MaterialTheme.colorScheme
                        if (onLibraryPreferences != null) CollectionFilter(
                            stringResource(R.string.library_favorites), R.drawable.ic_favorite_filled,
                            favoriteOnly, colors.primaryContainer, Modifier.weight(1f).fillMaxHeight(),
                        ) { favoriteOnly = !favoriteOnly }
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            CollectionFilter(if (filter == 0) stringResource(R.string.library_media_filter) else copy.filters[filter],
                                R.drawable.ic_image, filter != 0, colors.secondaryContainer, Modifier.fillMaxSize()) { filterMenu = true }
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
                        if (onLibraryPreferences != null) CollectionFilter(
                            stringResource(R.string.library_archived), R.drawable.ic_archive, archived,
                            colors.tertiaryContainer, Modifier.weight(1f).fillMaxHeight(),
                        ) { archived = !archived }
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
                    state.loading -> item(span = { GridItemSpan(maxLineSpan) }) { PawLoading(Modifier.fillMaxWidth().padding(24.dp)) }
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
                                Text(if (filtered) pluralStringResource(R.plurals.result_count, visible.size, visible.size) else stringResource(R.string.browse_wallpapers), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                FlowRow(Modifier.weight(1.25f), horizontalArrangement = Arrangement.End) {
                                    if (!selecting && onBulkAction != null) TextButton(onClick = {
                                        focus.clearFocus()
                                        selectedId = null
                                        selecting = true
                                    }) { Text(stringResource(R.string.bulk_select)) }
                                    SortMenu(sort) { sort = it }
                                }
                            }
                        }
                        items(visible, key = { it.id.value }, contentType = { "wallpaper" }, span = { GridItemSpan(if (visible.size == 1) maxLineSpan else 1) }) { wallpaper ->
                            val id = wallpaper.id.value
                            val matchedTag = if (query.isBlank()) null else libraryPreferences[id]?.tags?.firstOrNull {
                                it.contains(query.trim().removePrefix("#").trim(), ignoreCase = true)
                            }
                            WallpaperTile(
                                wallpaper, if (selecting) id in selectedIds else selectedId == id,
                                featured = visible.size == 1, favorite = libraryPreferences[id]?.favorite == true,
                                modifier = Modifier.animateItem(), selecting = selecting,
                                showSize = sort == LibrarySort.Largest || sort == LibrarySort.Smallest,
                                matchedTag = matchedTag, preview = preview?.value?.takeIf { it.id == id },
                                onLongClick = if (onBulkAction != null && !selecting) ({
                                    focus.clearFocus()
                                    selectedId = null
                                    selecting = true
                                    batchIds = listOf(id)
                                }) else null,
                            ) {
                                focus.clearFocus()
                                if (selecting) {
                                    if (!bulkBusy) batchIds = if (id in selectedIds) batchIds - id else batchIds + id
                                } else {
                                    preview?.value?.session?.player?.stop()
                                    selectedId = id
                                }
                            }
                        }
                    }
                }
            }
                if (selecting) {
                    val density = LocalDensity.current
                    DisposableEffect(Unit) { onDispose { onToolbarHeight(0.dp) } }
                    Box(Modifier.fillMaxWidth().onSizeChanged { onToolbarHeight(with(density) { it.height.toDp() }) },
                        contentAlignment = Alignment.Center) {
                        LibrarySelectionActions(selectedBatch, libraryPreferences, bulkBusy,
                            onAction = { action -> runBatch(selectedBatch, action) },
                            onPlaylist = { choosePlaylist = true })
                    }
                }
            }
            if (state.wallpapers.isNotEmpty() && !selecting) ExtendedFloatingActionButton(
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
                            onTags = {
                                tagId = selectedWallpaper.id.value
                                tagText = libraryPreferences[selectedWallpaper.id.value]?.tags.orEmpty().joinToString(", ")
                            },
                            onExport = onExport?.let { export -> { export(selectedWallpaper) } },
                            onShare = onShare?.let { share -> { share(selectedWallpaper) } },
                        onDelete = onDelete?.let { { deleteId = selectedWallpaper.id.value } },
                        onArchive = { onLibraryPreferences(selectedWallpaper, (libraryPreferences[selectedWallpaper.id.value] ?: WallpaperPreferences()).let { it.copy(archived = !it.archived) }); selectedId = null })
                    }
                    if (selectedWallpaper != null) DetailsTabs(detailTab, selectedWallpaper.canJoinManualPlaylist()) { detailTab = it }
                    Column(Modifier.weight(1f)) {
                        if (selectedWallpaper == null) {
                            LogoArtwork(Modifier.padding(top = 40.dp))
                            EmptyState(copy.previewTitle, copy.previewBody)
                        } else WallpaperDetails(selectedWallpaper, videoState, WallpaperScale.valueOf(scale), { scale = it.name },
                            applyError, dim, { dim = it }, placement, { placement = it },
                            onSaveControls?.let { save -> { save(selectedWallpaper, WallpaperControls(WallpaperScale.valueOf(scale), videoState.speed, videoState.muted, videoState.loop, dim, placement)) } },
                        tab = detailTab, savedStill = libraryPreferences[selectedWallpaper.id.value]?.stillMs,
                        onStill = onLibraryPreferences?.let { change -> { time ->
                            change(selectedWallpaper, (libraryPreferences[selectedWallpaper.id.value] ?: WallpaperPreferences()).copy(stillMs = time))
                        } }, onReset = { placement = WallpaperPlacement(); dim = 0f; scale = WallpaperScale.Fill.name; videoState.speed = 1f; videoState.muted = true; videoState.loop = true })
                    }
                    if ((onSetWallpaper != null || onApplyControls != null) && selectedWallpaper != null && selectedWallpaper.canJoinManualPlaylist()) {
                        HorizontalDivider()
                        ApplyFooter(applying) { videoState.suspended = true; if (onApplyControls != null) onApplyControls(selectedWallpaper, WallpaperControls(WallpaperScale.valueOf(scale), videoState.speed, videoState.muted, videoState.loop, dim, placement)) else onSetWallpaper?.invoke(selectedWallpaper, WallpaperScale.valueOf(scale), videoState.speed) }
                    }
                }
            }
        }
    }
    if (!showDetailPane && selectedWallpaper != null) {
        val editorHeight = availableEditorHeight()
        val closeDetails = {
            selectedId = null
        }
        Dialog(onDismissRequest = closeDetails, properties = DialogProperties(usePlatformDefaultWidth = false,decorFitsSystemWindows = true)) {
            Surface(Modifier.fillMaxWidth().height(editorHeight),color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.wallpaper_details), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    if (onLibraryPreferences != null) LibraryActions(selectedWallpaper, libraryPreferences[selectedWallpaper.id.value] ?: WallpaperPreferences(),
                        onFavorite = { onLibraryPreferences(selectedWallpaper, (libraryPreferences[selectedWallpaper.id.value] ?: WallpaperPreferences()).let { it.copy(favorite = !it.favorite) }) },
                        onRename = { renameId = selectedWallpaper.id.value; renameTitle = selectedWallpaper.title.take(120) },
                            onTags = {
                                tagId = selectedWallpaper.id.value
                                tagText = libraryPreferences[selectedWallpaper.id.value]?.tags.orEmpty().joinToString(", ")
                            },
                        onExport = onExport?.let { export -> { export(selectedWallpaper) } },
                            onShare = onShare?.let { share -> { share(selectedWallpaper) } },
                        onDelete = onDelete?.let { { deleteId = selectedWallpaper.id.value } },
                        onArchive = { onLibraryPreferences(selectedWallpaper, (libraryPreferences[selectedWallpaper.id.value] ?: WallpaperPreferences()).let { it.copy(archived = !it.archived) }); selectedId = null })
                    IconButton(onClick = closeDetails) { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.close)) }
                }
                DetailsTabs(detailTab, selectedWallpaper.canJoinManualPlaylist()) { detailTab = it }
                Column(Modifier.weight(1f)) {
                    WallpaperDetails(selectedWallpaper, videoState, WallpaperScale.valueOf(scale), { scale = it.name },
                        applyError, dim, { dim = it }, placement, { placement = it },
                        onSaveControls?.let { save -> { save(selectedWallpaper, WallpaperControls(WallpaperScale.valueOf(scale), videoState.speed, videoState.muted, videoState.loop, dim, placement)) } },
                        tab = detailTab, savedStill = libraryPreferences[selectedWallpaper.id.value]?.stillMs,
                        onStill = onLibraryPreferences?.let { change -> { time ->
                            change(selectedWallpaper, (libraryPreferences[selectedWallpaper.id.value] ?: WallpaperPreferences()).copy(stillMs = time))
                        } }, onReset = { placement = WallpaperPlacement(); dim = 0f; scale = WallpaperScale.Fill.name; videoState.speed = 1f; videoState.muted = true; videoState.loop = true })
                }
                if ((onSetWallpaper != null || onApplyControls != null) && selectedWallpaper.canJoinManualPlaylist()) {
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
    val pixels = remember(activity, fallback, density, androidx.compose.ui.platform.LocalWindowInfo.current.containerSize) { if (Build.VERSION.SDK_INT >= 30) {
        val metrics = activity.windowManager.currentWindowMetrics
        val bars = metrics.windowInsets.getInsetsIgnoringVisibility(AndroidWindowInsets.Type.systemBars())
        metrics.bounds.height() - bars.top - bars.bottom
    } else android.graphics.Rect().also { activity.window.decorView.getWindowVisibleDisplayFrame(it) }.height() }
    return if (pixels > 0) with(density) { pixels.toDp() } else fallback
}

@Composable
private fun DetailsTabs(selected: Int, playable: Boolean = true, onSelected: (Int) -> Unit) {
    val tabs = if (playable) listOf(0, 1, 2) else listOf(0, 2)
    val labels = listOf(R.string.library_tab_preview, R.string.library_tab_adjust, R.string.library_tab_info)
    Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().selectableGroup()
        .clip(MaterialTheme.shapes.extraLarge).background(MaterialTheme.colorScheme.surfaceContainerLow).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        tabs.forEach { index ->
            val active = selected == index
            val tone by androidx.compose.animation.animateColorAsState(
                if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, label = "Details tab")
            Box(Modifier.weight(1f).clip(MaterialTheme.shapes.extraLarge).background(tone)
                .selectable(active, role = Role.Tab) { onSelected(index) }.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(labels[index]), style = MaterialTheme.typography.labelLarge,
                    color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun LibraryActions(wallpaper: Wallpaper, preferences: WallpaperPreferences, onFavorite: () -> Unit, onRename: () -> Unit, onArchive: () -> Unit, onExport: (() -> Unit)? = null, onDelete: (() -> Unit)? = null, onShare: (() -> Unit)? = null, onTags: (() -> Unit)? = null) {
    var menu by remember { mutableStateOf(false) }
    IconToggleButton(checked = preferences.favorite, onCheckedChange = { onFavorite() }) {
        Icon(painterResource(if (preferences.favorite) R.drawable.ic_favorite_filled else R.drawable.ic_favorite), stringResource(if (preferences.favorite) R.string.library_unfavorite else R.string.library_favorite))
    }
    Box {
        IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.library_more, wallpaper.title)) }
        DropdownMenu(menu, { menu = false }) {
            if (onShare != null) DropdownMenuItem(text = { Text(stringResource(R.string.library_share)) }, onClick = { menu = false; onShare() })
            if (onExport != null) DropdownMenuItem(text = { Text(stringResource(R.string.library_export)) }, onClick = { menu = false; onExport() })
            if (onTags != null) DropdownMenuItem(text = { Text(stringResource(R.string.library_tags)) }, onClick = { menu = false; onTags() })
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
private fun CollectionFilter(label: String, icon: Int, active: Boolean, tone: Color, modifier: Modifier, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = click, modifier = modifier.semantics { selected = active },
        color = if (active) colors.primary else tone, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Glyph(icon, Modifier.size(21.dp))
                if (active) Glyph(R.drawable.ic_check, Modifier.size(18.dp))
            }
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun SortMenu(sort: LibrarySort, onChange: (LibrarySort) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }, modifier = Modifier.heightIn(min = 48.dp)) {
            Glyph(R.drawable.ic_sort, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(sort.label))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            LibrarySort.entries.forEach { option ->
                DropdownMenuItem(text = { Text(stringResource(option.label)) }, onClick = { onChange(option); expanded = false },
                    trailingIcon = if (sort == option) ({ Glyph(R.drawable.ic_check) }) else null)
            }
        }
    }
}

internal enum class LibrarySort(val label: Int) {
    Newest(R.string.sort_newest), Name(R.string.sort_name), Largest(R.string.sort_largest),
    Smallest(R.string.sort_smallest), Type(R.string.sort_type),
}

internal fun filterLibrary(
    wallpapers: List<Wallpaper>,
    preferences: Map<String, WallpaperPreferences>,
    query: String,
    filter: Int,
    favoriteOnly: Boolean,
    archived: Boolean,
    sort: LibrarySort,
): List<Wallpaper> {
    val term = query.trim()
    val tagTerm = term.removePrefix("#").trim()
    val result = wallpapers.filter { wallpaper ->
        val prefs = preferences[wallpaper.id.value]
        val matches = term.isBlank() || (!term.startsWith("#") && wallpaper.title.contains(term, ignoreCase = true)) ||
            (tagTerm.isNotBlank() && prefs?.tags?.any { it.contains(tagTerm, ignoreCase = true) } == true)
        (prefs?.archived == true) == archived && (!favoriteOnly || prefs?.favorite == true) && matches &&
            when (filter) {
                1 -> wallpaper.kind == WallpaperKind.Image || wallpaper.kind == WallpaperKind.Gif
                2 -> wallpaper.kind == WallpaperKind.Video
                3 -> wallpaper.kind == WallpaperKind.Scene
                else -> true
            }
    }
    val byName = compareBy<Wallpaper> { it.title.lowercase() }.thenBy { it.id.value }
    return when (sort) {
        LibrarySort.Newest -> result
        LibrarySort.Name -> result.sortedWith(byName)
        LibrarySort.Largest -> result.sortedWith(compareByDescending<Wallpaper> { it.sizeBytes }.then(byName))
        LibrarySort.Smallest -> result.sortedWith(compareBy<Wallpaper> { it.sizeBytes }.then(byName))
        LibrarySort.Type -> result.sortedWith(compareBy<Wallpaper> { it.kind.name }.then(byName))
    }
}

@Composable
private fun WallpaperTile(
    wallpaper: Wallpaper, isSelected: Boolean, featured: Boolean, favorite: Boolean = false,
    modifier: Modifier = Modifier, selecting: Boolean = false, showSize: Boolean = false, matchedTag: String? = null,
    preview: InlinePreview? = null, onLongClick: (() -> Unit)? = null, onClick: () -> Unit,
) {
    val longClickLabel = if (onLongClick == null) null else stringResource(R.string.bulk_select)
    Surface(shape = RoundedCornerShape(24.dp),
        color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .combinedClickable(role = if (selecting) Role.Checkbox else Role.Button, onClick = onClick,
                onLongClick = onLongClick, onLongClickLabel = longClickLabel)
            .semantics {
                if (selecting) toggleableState = androidx.compose.ui.state.ToggleableState(isSelected)
                else selected = isSelected
            }) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(if (featured) 1.3f else 0.86f).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                var failed by remember(wallpaper.thumbnailPath) { mutableStateOf(false) }
                AsyncImage(File(wallpaper.thumbnailPath), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onError = { failed = true })
                if (failed) Column(Modifier.align(Alignment.Center).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    BrandMark(Modifier.size(40.dp))
                    Text(stringResource(R.string.preview_unavailable), style = MaterialTheme.typography.labelMedium)
                }
                if (preview != null) InlineVideo(preview, Modifier.matchParentSize())
                Surface(Modifier.align(Alignment.TopStart).padding(12.dp), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (preview != null) {
                            Glyph(R.drawable.ic_muted, Modifier.size(14.dp))
                            Text(stringResource(if (preview.speed == 1f) R.string.inline_normal else R.string.inline_speed), style = MaterialTheme.typography.labelSmall)
                        } else {
                            Glyph(if (wallpaper.kind == WallpaperKind.Video) R.drawable.ic_video else R.drawable.ic_image, Modifier.size(14.dp))
                            Text(kindLabel(wallpaper.kind), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                if (favorite) Surface(Modifier.align(Alignment.TopEnd).padding(12.dp), shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primaryContainer) {
                    Icon(painterResource(R.drawable.ic_favorite_filled), stringResource(R.string.library_favorite_badge), Modifier.padding(8.dp).size(16.dp))
                }
                if (isSelected) Surface(Modifier.align(Alignment.BottomEnd).padding(12.dp), shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primary) {
                    Glyph(R.drawable.ic_check, Modifier.padding(6.dp).size(18.dp))
                }
            }
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(wallpaper.title.replace(MediaExtension, ""), style = MaterialTheme.typography.titleSmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!wallpaper.canJoinManualPlaylist()) {
                    Text(stringResource(R.string.stored_only), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary)
                }
                if (showSize) Text(Formatter.formatShortFileSize(LocalContext.current, wallpaper.sizeBytes),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (matchedTag != null) Text("#$matchedTag", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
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
    onResetToLibrary: (() -> Unit)? = null,
    playlistEntry: Boolean = false,
) {
    var tab by rememberSaveable(wallpaper.id.value) { mutableIntStateOf(1) }
    var scale by rememberSaveable(wallpaper.id.value) { mutableStateOf(initial.scale) }
    var dim by rememberSaveable(wallpaper.id.value) { mutableFloatStateOf(initial.dim) }
    var placement by rememberSaveable(wallpaper.id.value) { mutableStateOf(initial.placement) }
    val video = rememberSaveable(wallpaper.id.value, saver = VideoPreviewState.Saver) {
        VideoPreviewState().apply {
            speed = initial.speed
            muted = initial.previewMuted
            loop = initial.previewLoop
        }
    }

    fun move(value: WallpaperPlacement) { placement = value }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 720.dp).fillMaxWidth().height(availableEditorHeight())) {
            Column {
                if (playlistEntry) {
                    Text(stringResource(R.string.playlist_entry_scope), Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelLarge)
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(wallpaper.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = onDismiss) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.close))
                    }
                }
                if (onResetToLibrary != null) TextButton(onClick = onResetToLibrary, enabled = !saving, modifier = Modifier.padding(horizontal = 12.dp)) {
                        Text(stringResource(R.string.playlist_entry_reset))
                    }
                DetailsTabs(tab) { tab = it }
                Column(Modifier.weight(1f)) {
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
    applyError: String?, dim: Float = 0f, onDim: (Float) -> Unit = {}, placement: WallpaperPlacement = WallpaperPlacement(), onPlacement: (WallpaperPlacement) -> Unit = {}, onSaveControls: (() -> Unit)? = null, tab: Int = 0, savedStill: Long? = null, onStill: ((Long?) -> Unit)? = null, onReset: () -> Unit = {}) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var metadata by remember(wallpaper.filePath) { mutableStateOf<VideoMetadata?>(null) }
    var previewPath by remember(wallpaper.filePath) { mutableStateOf<String?>(null) }
    LaunchedEffect(wallpaper.filePath, lifecycle, videoState.suspended) {
        if (wallpaper.kind != WallpaperKind.Video || videoState.suspended) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (previewPath?.endsWith(".stream") == true) previewPath = null
            val info = readVideoMetadata(wallpaper.filePath)
            fun ready(path: String) {
                metadata = info
                previewPath = path
            }
            val preload = context.getSharedPreferences("appearance", 0).getBoolean("preload", true)
            ready(dev.pawllpaper.core.engine.PreviewCopies.resolve(context, wallpaper.filePath, info, preload, ::ready))
        }
    }
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val deviceAspect = configuration.screenWidthDp.toFloat() / configuration.screenHeightDp.coerceAtLeast(1)
    val imageRatio by produceState(0f, wallpaper.filePath) {
        if (wallpaper.kind == WallpaperKind.Image || wallpaper.kind == WallpaperKind.Gif) value = withContext(Dispatchers.IO) {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(wallpaper.filePath, bounds)
            if (bounds.outHeight > 0) bounds.outWidth.toFloat() / bounds.outHeight else 0f
        }
    }
    val sourceAspect = metadata?.let { it.width.toFloat() / it.height } ?: imageRatio
    val canPan = scale == WallpaperScale.Fill && sourceAspect > deviceAspect * 1.02f
    var testing by rememberSaveable(wallpaper.id.value, tab, canPan, placement.scroll) { mutableStateOf(false) }
    var page by rememberSaveable(wallpaper.id.value, tab, placement.scroll) { mutableFloatStateOf(.5f) }
    val simulate = testing && tab == 1 && canPan && placement.scroll
    val displayed = if (simulate) placement.atPage(page, sourceAspect, deviceAspect, scale) else placement
    val preparing = wallpaper.kind == WallpaperKind.Video && previewPath == null
    val previewItem = remember(wallpaper, previewPath) { previewPath?.let { wallpaper.copy(filePath = it) } ?: wallpaper }
    val pinned = tab == 1 && availableEditorHeight() >= 560.dp && LocalDensity.current.fontScale <= 1.4f
    val scroll = key(tab, wallpaper.id) { rememberScrollState() }
    val body = if (pinned) Modifier.fillMaxSize() else Modifier.fillMaxSize().verticalScroll(scroll)
    Column(body.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        var screenPreview by rememberSaveable(wallpaper.id.value) { mutableStateOf(true) }
        var fullscreen by rememberSaveable(wallpaper.id.value) { mutableStateOf(false) }
        val playable = wallpaper.canJoinManualPlaylist()
        if (tab == 0 || tab == 2) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(wallpaper.title.replace(MediaExtension, ""), style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() }, maxLines = if (tab == 0) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
                    Text(kindLabel(wallpaper.kind), style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (tab == 0 && playable) FilledTonalButton(enabled = !preparing, onClick = { fullscreen = true }) {
                    Text(stringResource(R.string.library_fullscreen))
                }
            }
        }
        if (tab == 0 && playable) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(screenPreview, { screenPreview = true }, shape = SegmentedButtonDefaults.itemShape(0, 2), icon = {}) {
                    Text(stringResource(R.string.library_screen_preview))
                }
                SegmentedButton(!screenPreview, { screenPreview = false }, shape = SegmentedButtonDefaults.itemShape(1, 2), icon = {}) {
                    Text(stringResource(R.string.library_original_preview))
                }
            }
        }
        val preview = remember { BringIntoViewRequester() }
        val scope = rememberCoroutineScope()
        if (tab != 2 && !fullscreen) {
            Box(Modifier.fillMaxWidth().bringIntoViewRequester(preview).clip(MaterialTheme.shapes.extraLarge)
                .background(MaterialTheme.colorScheme.surfaceContainerLow).padding(vertical = 8.dp)) {
                if (preparing) {
                    Box(Modifier.fillMaxWidth().height(246.dp), contentAlignment = Alignment.Center) {
                        AsyncImage(File(wallpaper.thumbnailPath), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    }
                } else WallpaperPreview(
                    previewItem, videoState, metadata, tab == 1 || screenPreview,
                    scale, dim, displayed, onPlacement, compact = tab == 1, onSaveStill = if (tab == 0) onStill else null,
                )
                if (simulate && !preparing) Box(Modifier.matchParentSize().pointerInput(Unit) {
                    detectHorizontalDragGestures { change, dx ->
                        change.consume()
                        page = (page - dx / (size.height * deviceAspect)).coerceIn(0f, 1f)
                    }
                })
            }
        }
        val smarty = context.getSharedPreferences("appearance", 0).getBoolean("smarty", false)
        if ((smarty || savedStill != null) && tab == 0 && !fullscreen && wallpaper.kind == WallpaperKind.Video && onStill != null) {
            ExpandableSection(stringResource(R.string.battery_frame)) {
                SmartyTools(wallpaper, null, scale, placement, true, savedStill, onStill, { time ->
                    videoState.previewStill(time)
                    scope.launch {
                        withFrameNanos { }
                        preview.bringIntoView()
                    }
                }) {}
            }
        }
        if (tab == 0 && canPan && screenPreview && !preparing) {
            PanSwitch(placement, onPlacement)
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
                        WallpaperPreview(previewItem,videoState,metadata,tab == 1 || screenPreview,scale,dim,placement,onPlacement,fullscreen = true, onSaveStill = onStill)
                    }
                }
            }
        }
        if (tab == 1 && playable) {
            val controls: @Composable (Int) -> Unit = { section ->
                when (section) {
                    0 -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (canPan) {
                            ScrollEditor(wallpaper, placement, onPlacement, testing, page) { target ->
                                testing = target != null
                                page = target ?: .5f
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = { onPlacement(placement.copy(horizontal = .5f, vertical = .5f)) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(stringResource(R.string.center_frame)) }
                            FilledTonalButton(onClick = { fullscreen = true }, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer)) { Text(stringResource(R.string.library_fullscreen)) }
                        }
                    }
                    1 -> {
                        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                    WallpaperScale.entries.forEachIndexed { index, option ->
                                        SegmentedButton(scale == option, { onScale(option) },
                                            shape = SegmentedButtonDefaults.itemShape(index, WallpaperScale.entries.size), icon = {}) {
                                            Text(stringResource(if (option == WallpaperScale.Fill) R.string.fill_screen else R.string.fit_screen))
                                        }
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
                        }
                    }
                    2 -> {
                        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                AdjustmentSlider(
                                    stringResource(R.string.library_dim_label),
                                    stringResource(R.string.library_percent, (dim * 100).toInt()),
                                    dim, 0f..0.6f, onDim,
                                )
                                AdjustmentSlider(stringResource(R.string.saturation), "${(placement.saturation * 100).toInt()}%",
                                    placement.saturation, 0f..2f) { onPlacement(placement.copy(saturation = it)) }
                                AdjustmentSlider(stringResource(R.string.contrast), "${(placement.contrast * 100).toInt()}%",
                                    placement.contrast, .5f..1.5f) { onPlacement(placement.copy(contrast = it)) }
                                AdjustmentSlider(stringResource(R.string.warmth), (placement.warmth * 100).toInt().toString(),
                                    placement.warmth, -1f..1f) { onPlacement(placement.copy(warmth = it)) }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(stringResource(R.string.mirror), Modifier.weight(1f))
                                    Switch(placement.mirror, { onPlacement(placement.copy(mirror = it)) })
                                }
                                TextButton(onClick = { onPlacement(placement.copy(saturation = 1f, contrast = 1f, warmth = 0f)) }) {
                                    Text(stringResource(R.string.reset_colors))
                                }
                            }
                        }
                    }
                    3 -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (smarty) ExpandableSection(stringResource(R.string.crop_help)) {
                            SmartyTools(wallpaper, metadata?.let { it.width.toFloat() / it.height }, scale, placement, false, null, null) {
                                onScale(it.scale)
                                onPlacement(placement.copy(zoom = it.placement.zoom, horizontal = it.placement.horizontal, vertical = it.placement.vertical))
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (onSaveControls != null) OutlinedButton(onClick = onSaveControls) {
                                Text(stringResource(R.string.remember_controls))
                            }
                            TextButton(onClick = onReset) { Text(stringResource(R.string.library_reset_controls)) }
                        }
                    }
                }
            }
            if (pinned) {
                LazyColumn(Modifier.weight(1f).destinationEnter(tab), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(4, contentType = { it }) { controls(it) }
                }
            } else {
                Column(Modifier.destinationEnter(tab), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    repeat(4) { controls(it) }
                }
            }
        }
        if (applyError != null && tab != 2) {
            Text(applyError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        if (!wallpaper.canJoinManualPlaylist()) {
            Text(stringResource(R.string.project_preserved), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (tab == 2) {
            Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    AsyncImage(File(wallpaper.thumbnailPath), null, Modifier.size(72.dp, 88.dp).clip(MaterialTheme.shapes.medium), contentScale = ContentScale.Crop)
                    Text(stringResource(R.string.offline_file, Formatter.formatFileSize(context, wallpaper.sizeBytes)), style = MaterialTheme.typography.titleMedium)
                }
            }
            if (wallpaper.kind == WallpaperKind.Video) dev.pawllpaper.ui.designsystem.SectionCard(stringResource(R.string.library_file_info)) {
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

@OptIn(ExperimentalMaterial3Api::class)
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
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer) {
                Text(valueLabel, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelLarge)
            }
        }
        val slider = remember(range) { SliderState(value = value, trackRange = range) }
        SideEffect { slider.value = value }
        Slider(
            state = slider, onValueChange = onValueChange, onValueChangeFinished = {},
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScrollEditor(wallpaper: Wallpaper, placement: WallpaperPlacement,
    change: (WallpaperPlacement) -> Unit, testing: Boolean, page: Float, preview: (Float?) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainerLow) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.pan_pages), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(if (placement.scroll) R.string.range_help else R.string.pan_help),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Switch(placement.scroll, { change(placement.copy(scroll = it)) })
            }
            if (!placement.scroll) return@Column
            val start = placement.scrollStart
            val end = (start + placement.travel).coerceAtMost(1f)
            val range = remember { RangeSliderState(start, end) }
            SideEffect { range.startValue = start; range.endValue = end }
            val label = stringResource(R.string.scroll_distance)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                Text(stringResource(R.string.library_percent, kotlin.math.round(placement.travel * 100).toInt()),
                    color = colors.primary, style = MaterialTheme.typography.titleSmall)
            }
            CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
                RangeSlider(state = range, onValueChange = { next ->
                    val left = kotlin.math.abs(next.start - start) > kotlin.math.abs(next.endInclusive - end)
                    val a = if (left) next.start.coerceAtMost(end - .05f).coerceAtLeast(0f) else start
                    val b = if (left) end else next.endInclusive.coerceAtLeast(start + .05f).coerceAtMost(1f)
                    change(placement.copy(horizontal = (a + b) / 2, travel = (b - a).coerceIn(.05f, 1f)))
                    preview(if (left) 0f else 1f)
                }, onValueChangeFinished = {}, modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
                    startThumb = { RangeGrip() }, endThumb = { RangeGrip() },
                    track = {
                        AsyncImage(File(wallpaper.thumbnailPath.ifEmpty { wallpaper.filePath }), null,
                            Modifier.fillMaxWidth().height(64.dp).clip(MaterialTheme.shapes.medium)
                                .background(colors.surfaceContainerHighest)
                                .drawWithContent {
                                    val x = start * size.width
                                    val w = placement.travel * size.width
                                    drawContent()
                                    drawRect(Color.Black.copy(alpha = .64f), size = Size(x, size.height))
                                    drawRect(Color.Black.copy(alpha = .64f), Offset(x + w, 0f),
                                        Size((size.width - x - w).coerceAtLeast(0f), size.height))
                                    drawRect(colors.primary, Offset(x, 0f), Size(w, size.height), style = Stroke(4.dp.toPx()))
                                    if (testing) {
                                        val cx = x + w * page
                                        drawLine(Color.White, Offset(cx, 0f), Offset(cx, size.height), 2.dp.toPx())
                                    }
                                }.graphicsLayer { scaleX = if (placement.mirror) -1f else 1f },
                            contentScale = ContentScale.Crop)
                    })
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(R.string.range_start, R.string.range_middle, R.string.range_end).forEachIndexed { index, text ->
                    val target = index * .5f
                    SegmentedButton(selected = testing && kotlin.math.abs(target - page) < .01f,
                        onClick = { preview(target) }, shape = SegmentedButtonDefaults.itemShape(index, 3), icon = {}) {
                        Text(stringResource(text))
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { change(placement.copy(horizontal = .5f, travel = 1f)); preview(null) }) {
                    Text(stringResource(R.string.full_range))
                }
                Spacer(Modifier.weight(1f))
                FilledTonalButton(onClick = { preview(if (testing) null else .5f) }) {
                    Text(stringResource(if (testing) R.string.finish_scroll else R.string.try_scroll))
                }
            }
        }
    }
}

@Composable
private fun RangeGrip() {
    Box(Modifier.size(18.dp, 64.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center) {
        Box(Modifier.size(3.dp, 22.dp).background(MaterialTheme.colorScheme.onPrimary, RoundedCornerShape(2.dp)))
    }
}

@Composable
private fun PanSwitch(placement: WallpaperPlacement, change: (WallpaperPlacement) -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.pan_pages), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.pan_help), style = MaterialTheme.typography.bodySmall)
            }
            Switch(placement.scroll, { change(placement.copy(scroll = it)) })
        }
    }
}

@Composable
private fun WallpaperPreview(wallpaper: Wallpaper, state: VideoPreviewState, metadata: VideoMetadata?, screen: Boolean, scale: WallpaperScale, dim: Float, placement: WallpaperPlacement, onPlacement: (WallpaperPlacement) -> Unit, fullscreen: Boolean = false, compact: Boolean = false, onSaveStill: ((Long) -> Unit)? = null) {
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    var imageAspect by remember(wallpaper.id.value) { mutableFloatStateOf(1f) }
    val maximumHeight = if (fullscreen) (configuration.screenHeightDp - if (wallpaper.kind == WallpaperKind.Video) 240 else 120).coerceIn(200,1000).dp else if (compact) (configuration.screenHeightDp * .28f).toInt().coerceIn(160, 300).dp else (configuration.screenHeightDp * .35f).toInt().coerceIn(180, 400).dp
    val aspect = if (screen) configuration.screenWidthDp.toFloat() / configuration.screenHeightDp.coerceAtLeast(1)
        else metadata?.let { it.width.toFloat() / it.height.coerceAtLeast(1) } ?: imageAspect
    if (wallpaper.kind == WallpaperKind.Video) {
        VideoPreview(
            path = wallpaper.filePath,
            streamDuration = metadata?.durationMs ?: 0L,
            state = state,
            hasAudio = metadata?.hasAudio,
            posterPath = wallpaper.thumbnailPath,
            aspectRatio = aspect,
            dim = dim,
            scale = if (screen) scale else WallpaperScale.Fit,
            maxFrameHeight = maximumHeight,
            showPlaybackControls = !compact,
            frameRate = metadata?.frameRate,
            onSaveStill = onSaveStill,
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
