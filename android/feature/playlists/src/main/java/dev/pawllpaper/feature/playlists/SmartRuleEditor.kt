package dev.pawllpaper.feature.playlists

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.pawllpaper.core.model.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SmartRuleEditor(
    rules: SmartPlaylistRules,
    onFavorites: (Boolean) -> Unit,
    onTag: (String) -> Unit,
    onKind: (WallpaperKind?) -> Unit,
    onOrientation: (MediaOrientation) -> Unit,
    onRecent: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.smart_rules), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.smart_help), style = MaterialTheme.typography.bodySmall)
        for ((label, checked, toggle) in listOf(
            Triple(R.string.smart_favorites, rules.favorites, onFavorites),
            Triple(R.string.smart_recent, rules.recent, onRecent),
        )) {
            ListItem(
                modifier = Modifier.toggleable(checked, role = Role.Switch, onValueChange = toggle),
                trailingContent = { Switch(checked, onCheckedChange = null) },
            ) { Text(stringResource(label)) }
        }
        OutlinedTextField(rules.tag, { onTag(it.take(32)) }, label = { Text(stringResource(R.string.smart_tag)) },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.smart_media))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((kind, label) in listOf(null to R.string.smart_any, WallpaperKind.Image to R.string.smart_images,
                WallpaperKind.Video to R.string.smart_videos, WallpaperKind.Gif to R.string.smart_gifs)) {
                FilterChip(rules.kind == kind, { onKind(kind) }, { Text(stringResource(label)) })
            }
        }
        Text(stringResource(R.string.smart_orientation))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((direction, label) in listOf(MediaOrientation.Any to R.string.smart_any,
                MediaOrientation.Portrait to R.string.smart_portrait, MediaOrientation.Landscape to R.string.smart_landscape,
                MediaOrientation.Square to R.string.smart_square)) {
                FilterChip(rules.orientation == direction, { onOrientation(direction) }, { Text(stringResource(label)) })
            }
        }
    }
}
