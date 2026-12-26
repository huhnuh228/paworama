package dev.pawllpaper.feature.livewallpaper

import dev.pawllpaper.core.model.*
import kotlinx.coroutines.flow.Flow

interface ManagedPlaylistSource {
    val stillFrames: Flow<Map<String, Long>> get() = kotlinx.coroutines.flow.emptyFlow()
    val playlistCatalog: Flow<PlaylistCatalog>
}

data class PlaylistCatalog(
    val config: UserConfiguration,
    val wallpapers: List<Wallpaper>,
    val orientations: Map<String, MediaOrientation>,
) {
    fun rotation(id: String?, now: Long, previous: WallpaperRotation? = null): WallpaperRotation? {
        val playlist = config.playlists.find { it.id == id } ?: return null
        val media = if (playlist.smart != null) {
            val rules = playlist.smart ?: return null
            wallpapers.filter {
                rules.matches(it, config.library[it.id.value] ?: WallpaperPreferences(), orientations[it.id.value], now)
            }.take(200)
        } else {
            val available = wallpapers.associateBy { it.id.value }
            playlist.wallpaperIds.mapNotNull(available::get)
        }
        val items = media.filter { it.kind in setOf(WallpaperKind.Image, WallpaperKind.Video, WallpaperKind.Gif) }.map {
            val key = it.id.value
            val controls = playlist.entryControls[key] ?: config.controls[key] ?: WallpaperControls()
            LiveWallpaperSpec(key, config.library[key]?.title ?: it.title, it.kind, it.filePath, it.thumbnailPath,
                controls.scale, controls.speed, controls.dim, controls.placement)
        }
        if (items.isEmpty()) return null
        val ordered = if (playlist.shuffle && playlist.smart != null) {
            items.sortedBy { it.id }.shuffled(kotlin.random.Random(playlist.id.hashCode() xor playlist.shuffleSeed))
        } else if (playlist.shuffle) {
            val byId = items.associateBy { it.id }
            val old = previous?.takeIf { it.playlistId == playlist.id }?.items
            if (old != null && old.size == items.size && old.all { it.id in byId }) old.map { byId.getValue(it.id) }
            else items.shuffled()
        } else items
        return WallpaperRotation(ordered, playlist.intervalSeconds * 1000L, now, playlist.fade, playlist.trigger, playlist.id)
    }
}
