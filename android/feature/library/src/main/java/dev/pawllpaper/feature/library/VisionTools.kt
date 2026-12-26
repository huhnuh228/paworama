package dev.pawllpaper.feature.library

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.pawllpaper.core.model.*
import dev.pawllpaper.core.storage.VisualFrame
import dev.pawllpaper.core.storage.VisualSamples
import dev.pawllpaper.feature.preview.PlacementFrame
import kotlinx.coroutines.*

@Composable
internal fun SmartyTools(
    wallpaper: Wallpaper,
    videoAspect: Float?,
    scale: WallpaperScale,
    placement: WallpaperPlacement,
    still: Boolean,
    saved: Long?,
    onStill: ((Long?) -> Unit)?,
    previewStill: ((Long) -> Unit)? = null,
    onCrop: (FramingSuggestion) -> Unit,
) {
    val screen = LocalConfiguration.current
    val target = screen.screenWidthDp.toFloat() / screen.screenHeightDp.coerceAtLeast(1)
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var step by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var proposal by remember(target) { mutableStateOf<FramingSuggestion?>(null) }
    var frames by remember { mutableStateOf(emptyList<VisualFrame>()) }
    var selected by remember { mutableIntStateOf(0) }
    val title = stringResource(if (still) R.string.pick_still else R.string.suggest_crop)
    fun dismiss() {
        job?.cancel()
        job = null
        frames = emptyList()
        proposal = null
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("appearance", 0).getBoolean("smarty", false)) if (job != null) {
            if (wallpaper.kind == WallpaperKind.Video) LinearProgressIndicator(
                progress = { step / 5f }, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
            TextButton(onClick = ::dismiss) { Text(stringResource(android.R.string.cancel)) }
        } else {
            OutlinedButton(onClick = {
                failed = false
                step = 0
                job = scope.launch {
                    try {
                        val samples = VisualSamples.frames(wallpaper) { count -> withContext(Dispatchers.Main) { step = count } }
                        ensureActive()
                        if (still) {
                            frames = withContext(Dispatchers.Default) { samples.sortedByDescending { stillScore(it.bitmap) }.take(3) }
                            selected = 0
                        } else {
                            proposal = suggestArtworkFraming(wallpaper, videoAspect, target)
                            if (proposal != null) frames = samples.take(1)
                        }
                        failed = frames.isEmpty()
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { failed = true }
                    finally { if (isActive) job = null }
                }
            }) { Text(title) }
        }
        if (failed) Text(stringResource(R.string.vision_no_result), style = MaterialTheme.typography.bodyMedium)
        if (still && saved != null) {
            Text(stringResource(R.string.saved_still, timestamp(saved)), style = MaterialTheme.typography.bodyMedium)
            FlowRow {
                TextButton(onClick = { previewStill?.invoke(saved) }) { Text(stringResource(R.string.edit_still)) }
                TextButton(onClick = { onStill?.invoke(null) }) { Text(stringResource(R.string.still_reset)) }
            }
        }
    }
    if (frames.isEmpty() || (!still && proposal == null)) return
    AlertDialog(
        onDismissRequest = ::dismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (still) {
                    Text(stringResource(R.string.still_explanation))
                    Column(Modifier.selectableGroup()) {
                        frames.forEachIndexed { index, frame ->
                            Row(Modifier.fillMaxWidth().selectable(index == selected, role = Role.RadioButton,
                                onClick = { selected = index }).padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                RadioButton(index == selected, null)
                                Image(frame.bitmap.asImageBitmap(), null, Modifier.size(90.dp))
                                Text(timestamp(frame.millis))
                            }
                        }
                    }
                    TextButton(onClick = {
                        previewStill?.invoke(frames[selected].millis)
                        dismiss()
                    }) { Text(stringResource(R.string.edit_still)) }
                } else proposal?.let { suggestion ->
                    val bitmap = frames.first().bitmap
                    val aspect = videoAspect ?: (bitmap.width.toFloat() / bitmap.height)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CropPreview(bitmap, aspect, target, FramingSuggestion(scale, placement), R.string.current_crop, Modifier.weight(1f))
                        CropPreview(bitmap, aspect, target, suggestion, R.string.new_crop, Modifier.weight(1f)) {
                            proposal = suggestion.copy(placement = it)
                        }
                    }
                    Text(stringResource(R.string.edit_crop))
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        WallpaperScale.entries.forEachIndexed { index, option ->
                            SegmentedButton(suggestion.scale == option, { proposal = suggestion.copy(scale = option) },
                                shape = SegmentedButtonDefaults.itemShape(index, WallpaperScale.entries.size), icon = {}) {
                                Text(stringResource(if (option == WallpaperScale.Fill) R.string.fill_screen else R.string.fit_screen))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (still) onStill?.invoke(frames[selected].millis) else proposal?.let(onCrop)
                dismiss()
            }) { Text(stringResource(if (still) R.string.save_still else R.string.use_crop)) }
        },
        dismissButton = { TextButton(onClick = ::dismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

private fun timestamp(time: Long) = "%d:%02d.%03d".format(time / 60000, time / 1000 % 60, time % 1000)

@Composable
private fun CropPreview(bitmap: Bitmap, aspect: Float, target: Float, crop: FramingSuggestion, label: Int, modifier: Modifier, onPlacement: ((WallpaperPlacement) -> Unit)? = null) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        PlacementFrame(aspect, crop.scale, crop.placement, onPlacement, Modifier.fillMaxWidth().aspectRatio(target)) {
            Image(bitmap.asImageBitmap(), null, modifier = it, contentScale = ContentScale.FillBounds)
        }
        Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
    }
}
