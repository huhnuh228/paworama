package dev.pawllpaper.core.model

enum class WallpaperScale { Fill, Fit }
data class LiveWallpaperSpec(
    val id: String, val title: String, val kind: WallpaperKind, val filePath: String,
    val thumbnailPath: String, val scale: WallpaperScale = WallpaperScale.Fill, val speed: Float = 1f, val dim: Float = 0f, val placement: WallpaperPlacement = WallpaperPlacement(),
)
