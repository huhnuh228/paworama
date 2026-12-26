package dev.pawllpaper.feature.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import dev.pawllpaper.core.model.Wallpaper
import dev.pawllpaper.core.model.WallpaperKind
import dev.pawllpaper.core.model.WallpaperPlaylist
import dev.pawllpaper.core.model.WallpaperPreferences

sealed interface LibraryBatchAction {
    data object Delete : LibraryBatchAction
    data class Favorite(val value: Boolean) : LibraryBatchAction
    data class Archive(val value: Boolean) : LibraryBatchAction
    data class AddToPlaylist(val playlistId: String?, val title: String = "") : LibraryBatchAction
}

fun Wallpaper.canJoinManualPlaylist(): Boolean =
    kind in setOf(WallpaperKind.Image, WallpaperKind.Video, WallpaperKind.Gif)

@Composable
internal fun LibrarySelectionBar(
    count: Int,
    shown: Int,
    available: Int,
    busy: Boolean,
    onClose: () -> Unit,
    onToggleShown: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalIconButton(onClick = onClose, enabled = !busy) {
                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.bulk_exit))
            }
            Text(pluralStringResource(R.plurals.bulk_selection_count, count, count),
                Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleMedium)
            FilledTonalButton(onClick = onToggleShown, enabled = !busy && available > 0,
                modifier = Modifier.widthIn(max = 154.dp), contentPadding = PaddingValues(horizontal = 14.dp)) {
                Text(stringResource(if (available > 0 && shown == available) R.string.bulk_clear_shown else R.string.bulk_select_shown))
            }
        }
        if (shown < count) Text(pluralStringResource(R.plurals.bulk_hidden_count, count - shown, count - shown),
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    HorizontalDivider(color = colors.outlineVariant)
}

@Composable
internal fun LibrarySelectionActions(
    selected: List<Wallpaper>,
    preferences: Map<String, WallpaperPreferences>,
    busy: Boolean,
    onAction: (LibraryBatchAction) -> Unit,
    onPlaylist: () -> Unit,
) {
    val enabled = selected.isNotEmpty() && !busy
    val favorite = selected.isNotEmpty() && selected.all { preferences[it.id.value]?.favorite == true }
    val archived = selected.isNotEmpty() && selected.all { preferences[it.id.value]?.archived == true }
    val colors = MaterialTheme.colorScheme
    var confirm by remember(selected) { mutableStateOf(false) }
    if (confirm && enabled) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(pluralStringResource(R.plurals.delete_count, selected.size, selected.size)) },
        text = { Text(stringResource(R.string.bulk_delete_help)) },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.library_cancel)) } },
        confirmButton = {
            Button(onClick = { confirm = false; onAction(LibraryBatchAction.Delete) },
                colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError)) {
                Text(stringResource(R.string.bulk_delete_confirm))
            }
        },
    )
    Surface(Modifier.padding(horizontal = 16.dp, vertical = 10.dp).widthIn(max = 520.dp),
        shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth().padding(6.dp).height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            SelectionAction(if (favorite) R.drawable.ic_favorite_filled else R.drawable.ic_favorite,
                if (favorite) R.string.bulk_unfavorite else R.string.bulk_favorite, enabled) {
                onAction(LibraryBatchAction.Favorite(!favorite))
            }
            SelectionAction(R.drawable.ic_archive, if (archived) R.string.bulk_unarchive else R.string.bulk_archive, enabled) {
                onAction(LibraryBatchAction.Archive(!archived))
            }
            SelectionAction(R.drawable.ic_playlist_add, R.string.bulk_playlist,
                enabled && selected.any { it.canJoinManualPlaylist() }, primary = true, click = onPlaylist)
            SelectionAction(R.drawable.ic_delete, R.string.bulk_delete, enabled) { confirm = true }
        }
    }
}

@Composable
private fun RowScope.SelectionAction(icon: Int, label: Int, enabled: Boolean, primary: Boolean = false, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = click, enabled = enabled, modifier = Modifier.weight(1f).fillMaxHeight(),
        shape = MaterialTheme.shapes.large,
        color = if (primary && enabled) colors.primaryContainer else colors.surfaceContainerHigh,
        contentColor = when {
            !enabled -> colors.onSurface.copy(alpha = .38f)
            icon == R.drawable.ic_delete -> colors.error
            primary -> colors.onPrimaryContainer
            else -> colors.onSurface
        }) {
        Column(Modifier.padding(horizontal = 4.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
            Icon(painterResource(icon), null, Modifier.size(22.dp))
            Text(stringResource(label), style = MaterialTheme.typography.labelMedium,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

@Composable
internal fun ChooseBulkPlaylist(
    playlists: List<WallpaperPlaylist>,
    wallpapers: List<Wallpaper>,
    onDismiss: () -> Unit,
    onConfirm: (LibraryBatchAction.AddToPlaylist) -> Unit,
) {
    val manual = playlists.filter { it.smart == null }
    val supported = wallpapers.filter { it.canJoinManualPlaylist() }
    var creating by rememberSaveable { mutableStateOf(false) }
    var title by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (creating) R.string.bulk_new_playlist else R.string.bulk_playlist)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (supported.size < wallpapers.size) Text(
                    pluralStringResource(R.plurals.bulk_unsupported, wallpapers.size - supported.size, wallpapers.size - supported.size),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (creating) OutlinedTextField(title, { title = it.take(120) },
                    label = { Text(stringResource(R.string.bulk_playlist_name)) }, singleLine = true)
                else {
                    if (manual.isEmpty()) Text(stringResource(R.string.bulk_no_manual))
                    LazyColumn(Modifier.heightIn(max = 280.dp)) {
                        items(manual, key = { it.id }) { playlist ->
                            TextButton(
                                onClick = { onConfirm(LibraryBatchAction.AddToPlaylist(playlist.id)) },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(playlist.title) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (creating) Button(onClick = { onConfirm(LibraryBatchAction.AddToPlaylist(null, title.trim())) },
                enabled = title.isNotBlank()) { Text(stringResource(R.string.bulk_create)) }
            else TextButton(onClick = { creating = true }) { Text(stringResource(R.string.bulk_new_playlist)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}
