package dev.pawllpaper.core.engine

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

data class VideoMetadata(val durationMs: Long, val width: Int, val height: Int, val frameRate: Float?, val bitrate: Long?, val hasAudio: Boolean, val codec: String?)

private data class MetadataKey(val path: String, val size: Long, val modified: Long)
private val metadataCache = android.util.LruCache<MetadataKey, VideoMetadata>(32)

suspend fun readVideoMetadata(path: String): VideoMetadata? = withContext(Dispatchers.IO) {
    val file = java.io.File(path)
    val cacheKey = MetadataKey(path, file.length(), file.lastModified())
    metadataCache.get(cacheKey)?.let { return@withContext it }
    val retriever = MediaMetadataRetriever()
    val extractor = MediaExtractor()
    try {
        retriever.setDataSource(path)
        fun number(key: Int) = retriever.extractMetadata(key)?.toLongOrNull() ?: 0L
        val rotation = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
        val rawWidth = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
        val rawHeight = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
        if (rawWidth <= 0 || rawHeight <= 0) return@withContext null
        var codec: String? = null
        var frameRate: Float? = null
        extractor.setDataSource(path)
        for (index in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)
            if (mime?.startsWith("video/") == true) {
                codec = mime
                val format = extractor.getTrackFormat(index)
                if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                    frameRate = try { format.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() } catch (_: ClassCastException) { format.getFloat(MediaFormat.KEY_FRAME_RATE) }
                }
                break
            }
        }
        VideoMetadata(number(MediaMetadataRetriever.METADATA_KEY_DURATION),
            if (rotation == 90L || rotation == 270L) rawHeight else rawWidth,
            if (rotation == 90L || rotation == 270L) rawWidth else rawHeight,
            frameRate ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull(),
            number(MediaMetadataRetriever.METADATA_KEY_BITRATE).takeIf { it > 0 },
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes", codec).also { metadataCache.put(cacheKey, it) }
    } catch (_: IOException) { null }
    catch (_: RuntimeException) { null }
    finally { extractor.release(); retriever.release() }
}
