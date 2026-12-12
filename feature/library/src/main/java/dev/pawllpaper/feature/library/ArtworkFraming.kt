package dev.pawllpaper.feature.library

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import dev.pawllpaper.core.model.FramingSubject
import dev.pawllpaper.core.model.FramingSuggestion
import dev.pawllpaper.core.model.Wallpaper
import dev.pawllpaper.core.model.WallpaperKind
import dev.pawllpaper.core.model.WallpaperPlacement
import dev.pawllpaper.core.model.WallpaperScale
import dev.pawllpaper.core.model.suggestFraming
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.abs

private const val SampleSize = 64

internal suspend fun suggestArtworkFraming(
    wallpaper: Wallpaper,
    sourceAspect: Float?,
    screenAspect: Float,
): FramingSuggestion? = withContext(Dispatchers.IO) {
    val regions = mutableListOf<List<FramingSubject>>()
    var aspect = sourceAspect
    if (wallpaper.kind == WallpaperKind.Video && Build.VERSION.SDK_INT >= 27) {
        MediaMetadataRetriever().useForFraming { retriever ->
            retriever.setDataSource(wallpaper.filePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: return@useForFraming
            for (fraction in listOf(.1, .3, .5, .7, .9)) {
                currentCoroutineContext().ensureActive()
                val bitmap = retriever.getScaledFrameAtTime(
                    (durationMs * fraction * 1000).toLong(),
                    MediaMetadataRetriever.OPTION_CLOSEST, SampleSize, SampleSize,
                )
                if (bitmap != null) {
                    try {
                        regions.add(listOfNotNull(artworkRegion(bitmap)))
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
        }
    }
    if (regions.isEmpty()) {
        val bitmap = BitmapFactory.decodeFile(wallpaper.thumbnailPath) ?: return@withContext null
        try {
            if (aspect == null) aspect = bitmap.width.toFloat() / bitmap.height
            regions.add(listOfNotNull(artworkRegion(bitmap)))
        } finally {
            bitmap.recycle()
        }
    }

    val ratio = aspect ?: return@withContext null
    if (!ratio.isFinite() || ratio <= 0f || !screenAspect.isFinite() || screenAspect <= 0f) {
        return@withContext null
    }
    if (regions.any { it.isEmpty() }) return@withContext FramingSuggestion(WallpaperScale.Fit, WallpaperPlacement())
    suggestFraming(ratio, screenAspect, regions) ?: FramingSuggestion(WallpaperScale.Fill, WallpaperPlacement())
}

private inline fun MediaMetadataRetriever.useForFraming(block: (MediaMetadataRetriever) -> Unit) {
    try {
        block(this)
    } finally {
        release()
    }
}

private fun artworkRegion(bitmap: Bitmap): FramingSubject? {
    val sample = Bitmap.createScaledBitmap(bitmap, SampleSize, SampleSize, true)
    val pixels = IntArray(SampleSize * SampleSize)
    try {
        sample.getPixels(pixels, 0, SampleSize, 0, 0, SampleSize, SampleSize)
    } finally {
        if (sample !== bitmap) sample.recycle()
    }
    val columns = FloatArray(SampleSize)
    val rows = FloatArray(SampleSize)
    fun contrast(a: Int, b: Int): Int =
        abs((a shr 16 and 255) - (b shr 16 and 255)) +
            abs((a shr 8 and 255) - (b shr 8 and 255)) + abs((a and 255) - (b and 255))
    for (y in 1 until SampleSize - 1) {
        for (x in 1 until SampleSize - 1) {
            val index = y * SampleSize + x
            val weight = (contrast(pixels[index - 1], pixels[index + 1]) +
                contrast(pixels[index - SampleSize], pixels[index + SampleSize]) - 24).coerceAtLeast(0)
            columns[x] += weight
            rows[y] += weight
        }
    }
    val total = columns.sum()
    if (total < 1000f) return null

    fun quantile(weights: FloatArray, fraction: Float): Int {
        var running = 0f
        return weights.indexOfFirst { weight ->
            running += weight
            running >= total * fraction
        }.coerceAtLeast(0)
    }
    fun low(weights: FloatArray) = ((quantile(weights, .08f) - 2f) / SampleSize).coerceAtLeast(0f)
    fun high(weights: FloatArray) = ((quantile(weights, .92f) + 3f) / SampleSize).coerceAtMost(1f)
    return FramingSubject(low(columns), low(rows), high(columns), high(rows), confidence = .6f)
}
