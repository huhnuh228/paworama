package dev.pawllpaper.core.model

@JvmInline value class WallpaperId(val value: String)
enum class WallpaperKind { Image, Video, Gif, Scene, Web, Application }
data class Wallpaper(val id: WallpaperId, val title: String, val kind: WallpaperKind, val filePath: String = "", val thumbnailPath: String = "", val sizeBytes: Long = 0, val importedAt: Long = 0)
data class Playlist(val id: String, val title: String, val wallpapers: List<WallpaperId>)
data class Device(val id: String, val name: String)
enum class ThemeMode { System, Light, Dark }
data class Settings(val theme: ThemeMode = ThemeMode.System, val dynamicColor: Boolean = false)
sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data class Connected(val device: Device) : ConnectionState
}
