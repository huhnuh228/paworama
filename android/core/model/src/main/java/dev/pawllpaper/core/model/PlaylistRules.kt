package dev.pawllpaper.core.model

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

enum class MediaOrientation { Any, Portrait, Landscape, Square }
enum class ScheduleScreen { Home, Lock }

data class SmartPlaylistRules(
    val favorites: Boolean = false,
    val tag: String = "",
    val kind: WallpaperKind? = null,
    val orientation: MediaOrientation = MediaOrientation.Any,
    val recent: Boolean = false,
) {
    fun matches(wallpaper: Wallpaper, preferences: WallpaperPreferences, actual: MediaOrientation?, now: Long): Boolean =
        wallpaper.kind in setOf(WallpaperKind.Image, WallpaperKind.Video, WallpaperKind.Gif) &&
            !preferences.archived && (!favorites || preferences.favorite) &&
            (tag.isBlank() || preferences.tags.any { it.equals(tag.trim(), ignoreCase = true) }) &&
            (kind == null || kind == wallpaper.kind) &&
            (orientation == MediaOrientation.Any || orientation == actual) &&
            (!recent || wallpaper.importedAt in (now - 7 * 86_400_000L)..now && wallpaper.importedAt > 0)
}

data class DayNightSchedule(
    val dayMinute: Int = 7 * 60,
    val nightMinute: Int = 20 * 60,
    val dayPlaylist: String? = null,
    val nightPlaylist: String? = null,
    val fallbackPlaylist: String? = null,
) {
    init { require(dayMinute in 0..1439 && nightMinute in 0..1439 && dayMinute != nightMinute) }

    fun at(now: Long, zone: ZoneId = ZoneId.systemDefault()): SchedulePeriod {
        val date = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val boundaries = (-1L..1L).flatMap { offset ->
            listOf(dayMinute to true, nightMinute to false).map { (minute, isDay) ->
                date.plusDays(offset).atTime(LocalTime.of(minute / 60, minute % 60))
                    .atZone(zone).toInstant().toEpochMilli() to isDay
            }
        }.sortedBy { it.first }
        val (start, day) = boundaries.last { it.first <= now }
        val end = boundaries.first { it.first > now }.first
        return SchedulePeriod(day, start, end, if (day) dayPlaylist else nightPlaylist)
    }
}

data class SchedulePeriod(val day: Boolean, val start: Long, val end: Long, val playlistId: String?)
