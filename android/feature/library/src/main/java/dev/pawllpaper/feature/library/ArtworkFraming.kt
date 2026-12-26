package dev.pawllpaper.feature.library

import android.graphics.Bitmap
import dev.pawllpaper.core.storage.VisualSamples
import dev.pawllpaper.core.model.FramingSubject
import dev.pawllpaper.core.model.FramingSuggestion
import dev.pawllpaper.core.model.Wallpaper
import dev.pawllpaper.core.model.WallpaperPlacement
import dev.pawllpaper.core.model.WallpaperScale
import dev.pawllpaper.core.model.suggestFraming
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

private const val SampleSize = 64

internal suspend fun suggestArtworkFraming(
    wallpaper: Wallpaper,
    sourceAspect: Float?,
    screenAspect: Float,
    progress: suspend (Int) -> Unit = {},
): FramingSuggestion? = withContext(Dispatchers.Default) {
    val samples = VisualSamples.frames(wallpaper, progress = progress)
    val first = samples.firstOrNull()?.bitmap ?: return@withContext null
    val aspect = sourceAspect ?: (first.width.toFloat() / first.height)
    if (!aspect.isFinite() || aspect <= 0f || screenAspect <= 0f) return@withContext null
    val regions = samples.map { listOfNotNull(artworkRegion(it.bitmap)) }
    if (regions.all { it.isEmpty() }) return@withContext null
    if (regions.any { it.isEmpty() }) return@withContext FramingSuggestion(WallpaperScale.Fit, WallpaperPlacement())
    suggestFraming(aspect, screenAspect, regions) ?: FramingSuggestion(WallpaperScale.Fill, WallpaperPlacement())
}

internal fun stillScore(bitmap: Bitmap): Double {
    val sample = Bitmap.createScaledBitmap(bitmap, 64, 64, true)
    val pixels = IntArray(4096)
    sample.getPixels(pixels, 0, 64, 0, 0, 64, 64)
    if (sample !== bitmap) sample.recycle()
    val light = pixels.map { ((it shr 16 and 255) * 3 + (it shr 8 and 255) * 6 + (it and 255)) / 10 }
    var sharpness = 0.0
    for (y in 1..62) for (x in 1..62) {
        val i = y * 64 + x
        val edge = abs(4 * light[i] - light[i-1] - light[i+1] - light[i-64] - light[i+64])
        val weight = if (x in 12..51 && y in 8..55) 1.5 else 1.0
        sharpness += edge * weight
    }
    return sharpness / 3844 - abs(light.average() - 128) / 12 - light.count { it < 8 || it > 247 } / 200.0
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
