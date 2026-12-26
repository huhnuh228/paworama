package dev.pawllpaper.feature.playlists

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import dev.pawllpaper.core.model.Wallpaper
import java.io.File
import kotlinx.coroutines.*

@Composable
internal fun GroupPicker(media: List<Wallpaper>, limit: Int, close: () -> Unit, edit: (List<String>) -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val byId = remember(media) { media.associateBy { it.id.value } }
    var selected by remember { mutableStateOf(media.take(limit).map { it.id.value }.toSet()) }
    var query by remember { mutableStateOf("") }
    var progress by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<VisualScanResult?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var error by remember { mutableStateOf(false) }
    val batch = selected.mapNotNull(byId::get)
    var strictness by remember { mutableIntStateOf(1) }
    val review = result
    fun dismiss() {
        job?.cancel()
        close()
    }
    AlertDialog(
        onDismissRequest = ::dismiss,
        title = { Text(stringResource(R.string.group_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (job != null) {
                    Text(stringResource(R.string.group_progress, progress, batch.size))
                    LinearProgressIndicator(progress = { progress.toFloat() / batch.size.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
                } else if (review != null) {
                    Text(stringResource(R.string.group_summary, review.analyzed, review.skipped))
                    val groups = remember(review, strictness) {
                        groupVisualVectors(review.vectors, listOf(.5, .65, .8)[strictness])
                    }
                    Text(stringResource(R.string.match_strength), style = MaterialTheme.typography.labelLarge)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf(R.string.match_broad, R.string.match_normal, R.string.match_strict).forEachIndexed { index, label ->
                            SegmentedButton(strictness == index, { strictness = index },
                                shape = SegmentedButtonDefaults.itemShape(index, 3), icon = {}) {
                                Text(stringResource(label))
                            }
                        }
                    }
                    if (groups.isEmpty()) Text(stringResource(R.string.no_groups))
                    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(groups) { group ->
                            Card {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    group.mapNotNull(byId::get).forEach { member -> MediaRow(member) }
                                    FilledTonalButton(onClick = { edit(group.filter(byId::containsKey)) }) {
                                        Text(stringResource(R.string.group_edit))
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Text(stringResource(R.string.group_intro, batch.size, limit))
                    OutlinedTextField(query, { query = it }, singleLine = true,
                        label = { Text(stringResource(R.string.playlists_search)) })
                    TextButton(onClick = {
                        selected = if (selected.isNotEmpty()) emptySet()
                            else media.filter { it.title.contains(query, true) }.take(limit).map { it.id.value }.toSet()
                    }) { Text(stringResource(if (selected.isEmpty()) R.string.group_select else R.string.group_clear)) }
                    if (error) Text(stringResource(R.string.group_error), color = MaterialTheme.colorScheme.error)
                    LazyColumn(Modifier.weight(1f, fill = false)) {
                        items(media.filter { it.title.contains(query, true) }, key = { it.id.value }) { item ->
                            val id = item.id.value
                            val checked = id in selected
                            val enabled = checked || selected.size < limit
                            Row(Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Checkbox,
                                onValueChange = { selected = if (it) selected + id else selected - id }),
                                verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked, null, enabled = enabled)
                                MediaRow(item)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (job == null && batch.isNotEmpty()) TextButton(onClick = { edit(batch.map { it.id.value }) }) {
                Text(stringResource(R.string.use_selection))
            }
            if (job == null && review == null) TextButton(enabled = batch.size in 2..limit, onClick = {
                progress = 0
                error = false
                job = scope.launch {
                    try { result = suggestVisualGroups(context, batch) { progress = it } }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { error = true }
                    finally { job = null }
                }
            }) { Text(stringResource(R.string.scan_groups)) }
            else if (review != null) TextButton(onClick = { result = null }) { Text(stringResource(R.string.choose_again)) }
        },
        dismissButton = { TextButton(onClick = ::dismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
private fun MediaRow(item: Wallpaper) {
    Row(Modifier.fillMaxWidth().padding(6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AsyncImage(File(item.thumbnailPath), null, Modifier.size(40.dp).clip(MaterialTheme.shapes.small),
            contentScale = ContentScale.Crop)
        Text(item.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}
