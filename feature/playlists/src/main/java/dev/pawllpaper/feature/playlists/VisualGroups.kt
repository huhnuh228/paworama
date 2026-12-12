package dev.pawllpaper.feature.playlists

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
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

internal const val VisualScanLimit = 200

internal data class VisualScanResult(
    val analyzed: Int,
    val skipped: Int,
    val groups: List<List<String>>,
    val closestPair: List<String>,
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
            embedWallpaper(embedder, wallpaper)?.let { vectors.add(wallpaper.id.value to it) }
            withContext(Dispatchers.Main.immediate) { onProgress(index + 1) }
        }
    }
    val groups = groupVisualVectors(vectors)
    val pair = if (groups.isEmpty()) closestVisualPair(vectors) else emptyList()
    VisualScanResult(vectors.size, wallpapers.size - vectors.size, groups, pair)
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

    val vectors = mutableListOf<FloatArray>()
    if (wallpaper.kind == WallpaperKind.Video && Build.VERSION.SDK_INT >= 27) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(wallpaper.filePath)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            if (duration > 0 && width > 0 && height > 0) {
                val factor = 256f / maxOf(width, height)
                for (fraction in listOf(.15, .5, .85)) {
                    currentCoroutineContext().ensureActive()
                    val frame = retriever.getScaledFrameAtTime(
                        (duration * fraction * 1000).toLong(),
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        (width * factor).toInt().coerceAtLeast(1),
                        (height * factor).toInt().coerceAtLeast(1),
                    )
                    if (frame != null) {
                        try { vectors.add(embed(frame)) } finally { frame.recycle() }
                    }
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
        } finally {
            retriever.release()
        }
    }
    if (vectors.isEmpty()) {
        val bitmap = BitmapFactory.decodeFile(wallpaper.thumbnailPath) ?: return null
        try { vectors.add(embed(bitmap)) } finally { bitmap.recycle() }
    }
    val mean = FloatArray(vectors.first().size) { index -> vectors.sumOf { it[index].toDouble() }.toFloat() }
    val norm = sqrt(mean.sumOf { it.toDouble() * it })
    if (!norm.isFinite() || norm <= 0.0) return null
    return FloatArray(mean.size) { (mean[it] / norm).toFloat() }
}

internal fun groupVisualVectors(vectors: List<Pair<String, FloatArray>>): List<List<String>> {
    val groups = mutableListOf<MutableList<Pair<String, FloatArray>>>()
    for (entry in vectors) {
        val match = groups.firstOrNull { group ->
            group.all { (_, other) ->
                similarity(entry.second, other) >= .65
            }
        }
        if (match == null) groups.add(mutableListOf(entry)) else match.add(entry)
    }
    return groups.filter { it.size >= 2 }.map { group -> group.map { it.first } }
}


private fun similarity(first: FloatArray, second: FloatArray): Double =
    first.indices.sumOf { index -> (first[index] * second[index]).toDouble() }

private fun closestVisualPair(vectors: List<Pair<String, FloatArray>>): List<String> {
    var bestScore = Double.NEGATIVE_INFINITY
    var bestPair = emptyList<String>()
    for ((index, first) in vectors.withIndex()) {
        for (next in index + 1 until vectors.size) {
            val second = vectors[next]
            val score = similarity(first.second, second.second)
            if (score > bestScore) {
                bestScore = score
                bestPair = listOf(first.first, second.first)
            }
        }
    }
    return bestPair
}
