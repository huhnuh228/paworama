package dev.pawllpaper.core.storage

import android.graphics.BitmapFactory
import android.util.LruCache
import dev.pawllpaper.core.model.MediaOrientation
import dev.pawllpaper.core.model.Wallpaper
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val orientations = LruCache<String, MediaOrientation>(600)

suspend fun smartOrientations(wallpapers: List<Wallpaper>): Map<String, MediaOrientation> = withContext(Dispatchers.IO) {
    wallpapers.mapNotNull { wallpaper ->
        val thumbnail = File(wallpaper.thumbnailPath)
        val key = "${thumbnail.path}:${thumbnail.lastModified()}"
        val value = orientations.get(key) ?: run {
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(thumbnail.path, size)
            if (size.outWidth <= 0 || size.outHeight <= 0) return@mapNotNull null
            val detected = when {
                size.outWidth > size.outHeight -> MediaOrientation.Landscape
                size.outWidth < size.outHeight -> MediaOrientation.Portrait
                else -> MediaOrientation.Square
            }
            orientations.put(key, detected)
            detected
        }
        wallpaper.id.value to value
    }.toMap()
}
