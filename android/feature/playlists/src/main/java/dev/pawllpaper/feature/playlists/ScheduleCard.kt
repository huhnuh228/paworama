package dev.pawllpaper.feature.playlists

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import android.text.format.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Calendar
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pawllpaper.core.model.*
import dev.pawllpaper.ui.designsystem.ExpandableSection
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaylistScheduleSettings(
    playlistId: String,
    title: String,
    schedules: Map<ScheduleScreen, DayNightSchedule>,
    pending: Set<ScheduleScreen>,
    saved: Boolean,
    targets: Map<ScheduleScreen, String>,
    busy: Boolean,
    applying: Boolean,
    onChange: (ScheduleScreen, DayNightSchedule) -> Unit,
    onApply: (ScheduleScreen, DayNightSchedule) -> Unit,
) {
    var editing by rememberSaveable(playlistId) { mutableStateOf<ScheduleScreen?>(null) }

    ExpandableSection(stringResource(R.string.schedules_title)) {
        for (screen in ScheduleScreen.entries) {
            val schedule = schedules[screen]
            val active = targets[screen]
            val assigned = schedule?.let { playlistId in listOf(it.dayPlaylist, it.nightPlaylist, it.fallbackPlaylist) } == true
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(painterResource(if (screen == ScheduleScreen.Home) R.drawable.ic_schedule_home else R.drawable.ic_schedule_lock),
                            contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(screen.label()), style = MaterialTheme.typography.titleMedium)
                    }
                    if (assigned) {
                        val assignments = listOfNotNull(
                            schedule.dayMinute.takeIf { schedule.dayPlaylist == playlistId }?.let {
                                stringResource(R.string.schedules_day_assignment, scheduleClock(it))
                            },
                            schedule.nightMinute.takeIf { schedule.nightPlaylist == playlistId }?.let {
                                stringResource(R.string.schedules_night_assignment, scheduleClock(it))
                            },
                            stringResource(R.string.schedules_fallback).takeIf { schedule.fallbackPlaylist == playlistId },
                        )
                        Text(assignments.joinToString("  /  "), style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(when {
                            screen in pending || !saved -> R.string.schedules_save_to_apply
                            active == "shared" -> R.string.schedules_shared
                            active == "active" -> R.string.schedules_active
                            screen == ScheduleScreen.Lock && targets[ScheduleScreen.Home] == "shared" -> R.string.schedules_lock_shared
                            else -> R.string.schedules_inactive
                        }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Text(stringResource(R.string.schedules_unassigned), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { editing = screen }, enabled = !busy) {
                            Text(stringResource(if (assigned) R.string.schedules_edit_short else R.string.schedules_assign))
                        }
                        if (assigned) FilledTonalButton(onClick = { onApply(screen, schedule) }, enabled = saved && screen !in pending && !applying && !busy) {
                            Text(stringResource(R.string.schedules_preview))
                        }
                    }
                }
            }
        }
    }

    editing?.let { screen ->
        key(screen) {
            val initial = schedules[screen] ?: DayNightSchedule()
            var day by rememberSaveable { mutableIntStateOf(initial.dayMinute) }
            var night by rememberSaveable { mutableIntStateOf(initial.nightMinute) }
            var choosing by rememberSaveable { mutableStateOf<ScheduleBlock?>(null) }
            var useDay by rememberSaveable { mutableStateOf(initial.dayPlaylist == playlistId) }
            var useNight by rememberSaveable { mutableStateOf(initial.nightPlaylist == playlistId) }
            var useFallback by rememberSaveable { mutableStateOf(initial.fallbackPlaylist == playlistId) }
            val valid = day != night
            val replacing = listOf(useDay to initial.dayPlaylist, useNight to initial.nightPlaylist, useFallback to initial.fallbackPlaylist)
                .any { (chosen, other) -> chosen && other != null && other != playlistId }
            AlertDialog(
                onDismissRequest = { if (!busy) editing = null },
                title = { Text(stringResource(R.string.schedules_edit_target, stringResource(screen.label()))) },
                text = {
                    Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.titleSmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(useDay, { useDay = !useDay }, { Text(stringResource(R.string.schedules_day_playlist)) })
                            FilterChip(useNight, { useNight = !useNight }, { Text(stringResource(R.string.schedules_night_playlist)) })
                            FilterChip(useFallback, { useFallback = !useFallback }, { Text(stringResource(R.string.schedules_fallback)) })
                        }
                        if (replacing) Text(stringResource(R.string.schedules_replaces), color = MaterialTheme.colorScheme.primary)
                        HorizontalDivider(Modifier.padding(vertical = 4.dp))
                        ScheduleTimeButton(R.string.schedules_day, day) { choosing = ScheduleBlock.Day }
                        ScheduleTimeButton(R.string.schedules_night, night) { choosing = ScheduleBlock.Night }
                        if (!valid) Text(stringResource(R.string.schedules_times_distinct), color = MaterialTheme.colorScheme.error)
                        Text(stringResource(R.string.schedules_times_shared), style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        fun assignment(selected: Boolean, existing: String?) =
                            if (selected) playlistId else existing?.takeUnless { it == playlistId }
                        onChange(screen, DayNightSchedule(day, night,
                            assignment(useDay, initial.dayPlaylist), assignment(useNight, initial.nightPlaylist),
                            assignment(useFallback, initial.fallbackPlaylist)))
                        editing = null
                    }, enabled = valid && !busy) { Text(stringResource(R.string.schedules_done)) }
                },
                dismissButton = { TextButton(onClick = { editing = null }, enabled = !busy) { Text(stringResource(android.R.string.cancel)) } },
            )
            choosing?.let { block ->
                ScheduleTimePicker(block, if (block == ScheduleBlock.Day) day else night,
                    onDismiss = { choosing = null },
                    onTime = { minutes ->
                        if (block == ScheduleBlock.Day) day = minutes else night = minutes
                        choosing = null
                    })
            }
        }
    }
}

private fun ScheduleScreen.label() = if (this == ScheduleScreen.Home) R.string.schedules_home else R.string.schedules_lock
private enum class ScheduleBlock { Day, Night }

@Composable
private fun ScheduleTimeButton(label: Int, minute: Int, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        Icon(painterResource(R.drawable.ic_schedule_time), null, Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(stringResource(label), Modifier.weight(1f))
        Text(scheduleClock(minute), style = MaterialTheme.typography.labelLarge)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScheduleTimePicker(block: ScheduleBlock, minute: Int, onDismiss: () -> Unit, onTime: (Int) -> Unit) {
    val context = LocalContext.current
    val state = rememberTimePickerState(initialHour = minute / 60, initialMinute = minute % 60,
        is24Hour = DateFormat.is24HourFormat(context))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (block == ScheduleBlock.Day) R.string.schedules_day else R.string.schedules_night)) },
        text = { TimeInput(state) },
        confirmButton = {
            TextButton(onClick = { onTime(state.hour * 60 + state.minute) }, enabled = state.isInputValid) {
                Text(stringResource(R.string.schedules_set_time))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
private fun scheduleClock(minute: Int): String {
    val context = LocalContext.current
    val locale = Locale.getDefault()
    val pattern = DateFormat.getBestDateTimePattern(locale, if (DateFormat.is24HourFormat(context)) "Hm" else "hm")
    val time = Calendar.getInstance().apply {
        clear()
        set(2000, Calendar.JANUARY, 1, minute / 60, minute % 60)
    }
    return SimpleDateFormat(pattern, locale).format(Date(time.timeInMillis))
}
