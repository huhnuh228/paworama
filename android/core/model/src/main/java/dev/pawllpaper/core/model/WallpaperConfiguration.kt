package dev.pawllpaper.core.model

data class WallpaperControls(val scale: WallpaperScale = WallpaperScale.Fill, val speed: Float = 1f,
    val previewMuted: Boolean = true, val previewLoop: Boolean = true, val dim: Float = 0f, val placement: WallpaperPlacement = WallpaperPlacement())
enum class RotationTrigger { Interval, ScreenWake, Manual }

data class WallpaperPlaylist(val id: String, val title: String, val wallpaperIds: List<String>,
    val intervalSeconds: Int = 300, val shuffle: Boolean = false,
    val fade: Boolean = false, val trigger: RotationTrigger = RotationTrigger.Interval)
data class AppearancePreferences(val system: Boolean = true, val dark: Boolean = false, val dynamic: Boolean = false)
data class WallpaperPreferences(val title: String? = null, val favorite: Boolean = false, val archived: Boolean = false)
data class ActiveRotation(val slot: Int, val title: String, val index: Int, val count: Int, val paused: Boolean, val intervalSeconds: Int, val batteryHold: Boolean = false,
    val trigger: RotationTrigger = RotationTrigger.Interval)
data class UserConfiguration(val playlists: List<WallpaperPlaylist> = emptyList(), val controls: Map<String, WallpaperControls> = emptyMap(),
    val appearance: AppearancePreferences = AppearancePreferences(), val library: Map<String, WallpaperPreferences> = emptyMap())

data class WallpaperRotation(val items: List<LiveWallpaperSpec>, val intervalMillis: Long, val startedAt: Long,
    val fade: Boolean = false, val trigger: RotationTrigger = RotationTrigger.Interval) {
    init { require(items.isNotEmpty() && items.size <= 200 && intervalMillis in 1000..86_400_000 && startedAt >= 0) }
    fun indexAt(now: Long, offset: Int = 0): Int {
        val elapsed = now.coerceAtLeast(startedAt) - startedAt
        val steps = if (trigger == RotationTrigger.Interval) elapsed / intervalMillis else 0L
        return Math.floorMod(steps + offset, items.size.toLong()).toInt()
    }
    fun delayUntilNext(now: Long): Long = intervalMillis - (now.coerceAtLeast(startedAt) - startedAt) % intervalMillis
}
