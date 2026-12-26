package dev.pawllpaper.feature.playlists

import android.content.Context
import android.graphics.Bitmap
import dev.pawllpaper.core.storage.VisualSamples
import java.io.DataInputStream
import java.io.DataOutputStream
import kotlinx.coroutines.CancellationException
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.imageembedder.ImageEmbedder
import dev.pawllpaper.core.model.Wallpaper
import dev.pawllpaper.core.model.WallpaperKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

internal fun canSuggestGroup(wallpaper: Wallpaper): Boolean =
    wallpaper.kind in setOf(WallpaperKind.Image, WallpaperKind.Video, WallpaperKind.Gif)

internal data class VisualScanResult(
    val analyzed: Int,
    val skipped: Int,
    val vectors: List<Pair<String, FloatArray>>,
)

internal suspend fun suggestVisualGroups(
    context: Context,
    wallpapers: List<Wallpaper>,
    onProgress: suspend (Int) -> Unit,
): VisualScanResult = withContext(Dispatchers.IO) {
    val options = ImageEmbedder.ImageEmbedderOptions.builder()
        .setBaseOptions(BaseOptions.builder().setModelAssetPath("vision/mobilenet_v3_small.tflite").build())
        .setL2Normalize(true)
        .build()
    val vectors = mutableListOf<Pair<String, FloatArray>>()
    ImageEmbedder.createFromOptions(context, options).use { embedder ->
        wallpapers.forEachIndexed { index, wallpaper ->
            currentCoroutineContext().ensureActive()
            val file = VisualSamples.vector(context, wallpaper.id.value)
            val cached = if (file.length() == 4096L) runCatching {
                DataInputStream(file.inputStream().buffered()).use { input -> FloatArray(1024) { input.readFloat() } }
            }.getOrNull()?.takeIf { it.all(Float::isFinite) } else null
            val vector = cached ?: try { embedWallpaper(embedder, wallpaper) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { null }
            if (vector != null) {
                vectors.add(wallpaper.id.value to vector)
                if (cached == null && vector.size == 1024) runCatching {
                    file.parentFile?.mkdirs()
                    DataOutputStream(file.outputStream().buffered()).use { output -> vector.forEach(output::writeFloat) }
                }
            }
            withContext(Dispatchers.Main.immediate) { onProgress(index + 1) }
        }
    }
    VisualScanResult(vectors.size, wallpapers.size - vectors.size, vectors)
}

private suspend fun embedWallpaper(embedder: ImageEmbedder, wallpaper: Wallpaper): FloatArray? {
    fun embed(bitmap: Bitmap): FloatArray {
        val image = BitmapImageBuilder(bitmap).build()
        return try {
            embedder.embed(image).embeddingResult().embeddings().first().floatEmbedding()
        } finally {
            image.close()
        }
    }

    val vectors = VisualSamples.frames(wallpaper, groups = true).map {
        currentCoroutineContext().ensureActive()
        val copy = it.bitmap.copy(Bitmap.Config.ARGB_8888, false)
        try { embed(copy) } finally { copy.recycle() }
    }
    if (vectors.isEmpty()) return null
    val mean = FloatArray(vectors.first().size) { index -> vectors.sumOf { it[index].toDouble() }.toFloat() }
    val norm = sqrt(mean.sumOf { it.toDouble() * it })
    if (!norm.isFinite() || norm <= 0.0) return null
    return FloatArray(mean.size) { (mean[it] / norm).toFloat() }
}

internal fun groupVisualVectors(vectors: List<Pair<String, FloatArray>>, threshold: Double = .65): List<List<String>> {
    val groups = mutableListOf<MutableList<Pair<String, FloatArray>>>()
    for (entry in vectors) {
        val match = groups.firstOrNull { group ->
            group.all { (_, other) ->
                similarity(entry.second, other) >= threshold
            }
        }
        if (match == null) groups.add(mutableListOf(entry)) else match.add(entry)
    }
    return groups.filter { it.size >= 2 }.map { group -> group.map { it.first } }
}


private fun similarity(first: FloatArray, second: FloatArray): Double =
    first.indices.sumOf { index -> (first[index] * second[index]).toDouble() }
