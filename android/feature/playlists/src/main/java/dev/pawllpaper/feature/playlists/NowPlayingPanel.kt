package dev.pawllpaper.feature.playlists

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import java.io.File
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pawllpaper.core.model.ActiveRotation
import dev.pawllpaper.core.model.RotationTrigger
import dev.pawllpaper.core.model.ScheduleScreen
import dev.pawllpaper.ui.designsystem.SectionCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NowPlayingPanel(
    rotations: List<ActiveRotation>,
    onStep: (Int, Int) -> Unit,
    onPause: (Int, Boolean) -> Unit,
) {
    SectionCard(stringResource(R.string.playlists_now_rotating)) {
        rotations.forEach { rotation ->
            key(rotation.slot) {
                RotationCard(rotation, { direction -> onStep(rotation.slot, direction) },
                    { paused -> onPause(rotation.slot, paused) })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RotationCard(rotation: ActiveRotation, onStep: (Int) -> Unit, onPause: (Boolean) -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val label = when {
                rotation.shared -> R.string.playlists_shared_target
                rotation.screen == ScheduleScreen.Home -> R.string.schedules_home
                rotation.screen == ScheduleScreen.Lock -> R.string.schedules_lock
                else -> null
            }
            if (label != null) Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(painterResource(if (rotation.screen == ScheduleScreen.Lock) R.drawable.ic_schedule_lock else R.drawable.ic_schedule_home),
                    contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(label), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (rotation.thumbnailPath.isNotBlank()) AsyncImage(
                    model = File(rotation.thumbnailPath),
                    contentDescription = null,
                    modifier = Modifier.size(56.dp, 66.dp).clip(MaterialTheme.shapes.small),
                    contentScale = ContentScale.Crop,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(rotation.title, style = MaterialTheme.typography.titleLarge, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    val status = when {
                        rotation.paused -> R.string.playlists_paused_status
                        rotation.batteryHold -> R.string.playlists_battery_status
                        rotation.trigger == RotationTrigger.ScreenWake -> R.string.playlists_status_wake
                        rotation.trigger == RotationTrigger.Manual -> R.string.playlists_status_manual
                        rotation.trigger == RotationTrigger.VideoEnd -> R.string.playlists_status_video_end
                        else -> R.string.playlists_active_status
                    }
                    Text(stringResource(status, rotation.index + 1, rotation.count),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (rotation.nextChangeAt != null || rotation.nextTitle != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                rotation.nextChangeAt?.let { time ->
                    val context = LocalContext.current
                    val locale = Locale.getDefault()
                    val pattern = DateFormat.getBestDateTimePattern(locale,
                        if (DateFormat.is24HourFormat(context)) "Hms" else "hms")
                    val clock = SimpleDateFormat(pattern, locale).format(Date(time))
                    val value = if (DateUtils.isToday(time)) clock else
                        SimpleDateFormat("EEE", locale).format(Date(time)) + " · " + clock
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(painterResource(R.drawable.ic_schedule_time), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                        Column {
                            Text(stringResource(R.string.playlists_next_change_label), style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(value, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
                rotation.nextTitle?.let { title ->
                    Text(stringResource(R.string.playlists_up_next, title),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (rotation.count > 1) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onStep(-1) }) { Text(stringResource(R.string.playlists_previous)) }
                    if (rotation.trigger != RotationTrigger.Manual) FilledTonalButton(
                        onClick = { onPause(!rotation.paused) }, enabled = !rotation.batteryHold,
                    ) {
                        Text(stringResource(if (rotation.paused) R.string.playlists_resume_short else R.string.playlists_pause_short))
                    }
                    OutlinedButton(onClick = { onStep(1) }) { Text(stringResource(R.string.playlists_next_short)) }
                }
            }
        }
    }
}
