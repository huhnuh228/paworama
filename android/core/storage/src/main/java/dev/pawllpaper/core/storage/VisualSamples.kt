package dev.pawllpaper.core.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import dev.pawllpaper.core.model.*
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class VisualFrame(val millis: Long, val bitmap: Bitmap)

object VisualSamples {
    private val worker = Mutex()
    private val cache = object : LruCache<String, List<VisualFrame>>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: List<VisualFrame>) = value.sumOf { it.bitmap.byteCount }
    }
    private fun key(id: String) = MessageDigest.getInstance("SHA-256").digest(id.toByteArray())
        .joinToString("") { "%02x".format(it) }
    fun directory(context: Context): File {
        val folder = File(context.cacheDir, "smarty")
        if (!folder.exists()) {
            val previous = File(context.cacheDir, "xvision")
            if (previous.isDirectory && !previous.renameTo(folder) && !folder.exists()) return previous
        }
        return folder
    }
    fun vector(context: Context, id: String) = File(directory(context), "mobilenet-v3-small-1-${key(id)}")
    suspend fun forget(context: Context, id: String) = worker.withLock {
        cache.remove(id)
        vector(context, id).delete()
    }
    suspend fun clear(context: Context) = worker.withLock {
        cache.evictAll()
        check(directory(context).deleteRecursively())
    }

    suspend fun frames(item: Wallpaper, groups: Boolean = false, progress: suspend (Int) -> Unit = {}): List<VisualFrame> =
        withContext(Dispatchers.IO) {
            worker.withLock {
                val id = item.id.value
                require(File(item.filePath).isFile)
                cache.get(id)?.let { return@withLock if (groups) it.filterIndexed { i, _ -> i % 2 == 0 }.take(3) else it }
                val samples = mutableListOf<VisualFrame>()
                if (item.kind == WallpaperKind.Video) {
                    val decoder = MediaMetadataRetriever()
                    try {
                        decoder.setDataSource(item.filePath)
                        fun number(key: Int) = decoder.extractMetadata(key)?.toLongOrNull() ?: 0L
                        val duration = number(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        val width = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        val height = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                        val rotated = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) in listOf(90L, 270L)
                        require(width > 0 && height > 0 && duration > 0)
                        val factor = 320.0 / maxOf(width, height)
                        val w = ((if (rotated) height else width) * factor).toInt().coerceAtLeast(1)
                        val h = ((if (rotated) width else height) * factor).toInt().coerceAtLeast(1)
                        val steps = if (groups) listOf(10, 50, 90) else listOf(10, 30, 50, 70, 90)
                        for ((index, percent) in steps.withIndex()) {
                            currentCoroutineContext().ensureActive()
                            val time = duration * percent / 100
                            val frame = if (Build.VERSION.SDK_INT >= 27) {
                                decoder.getScaledFrameAtTime(time * 1000, MediaMetadataRetriever.OPTION_CLOSEST, w, h)
                            } else if (width * height <= 8_388_608) {
                                decoder.getFrameAtTime(time * 1000, MediaMetadataRetriever.OPTION_CLOSEST)?.let { raw ->
                                    Bitmap.createScaledBitmap(raw, w, h, true).also { if (raw !== it) raw.recycle() }
                                }
                            } else null
                            if (frame != null) {
                                if (samples.none { it.bitmap.sameAs(frame) }) samples.add(VisualFrame(time, frame))
                                else frame.recycle()
                            }
                            progress(index + 1)
                        }
                    } finally { decoder.release() }
                } else {
                    BitmapFactory.decodeFile(item.thumbnailPath)?.let { samples.add(VisualFrame(0, it)) }
                }
                currentCoroutineContext().ensureActive()
                if (samples.isNotEmpty() && !groups && File(item.filePath).exists()) cache.put(id, samples)
                samples
            }
        }
}
