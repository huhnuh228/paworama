package dev.pawllpaper.feature.preview

import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.media.*
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.*
import java.util.concurrent.ConcurrentSkipListMap
import kotlin.math.abs

internal class ScrubFrames(private val duration: Long) {
    private val frames = ConcurrentSkipListMap<Long, Bitmap>()
    @Volatile private var complete = false
    private val interval = maxOf(150L, (duration + 63) / 64)

    fun nearest(ms: Long): Bitmap? {
        val before = frames.floorEntry(ms)
        val after = frames.ceilingEntry(ms)
        val best = when {
            before == null -> after
            after == null -> before
            ms - before.key <= after.key - ms -> before
            else -> after
        }
        return best?.takeIf { abs(it.key - ms) <= interval }?.value
    }

    suspend fun prepare(path: String, power: PowerManager) = withContext(Dispatchers.IO) {
        if (complete || duration <= 1000 || power.isPowerSaveMode || frames.size >= 64) return@withContext
        val source = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            source.setDataSource(path)
            val track = (0 until source.trackCount).firstOrNull {
                source.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: return@withContext
            source.selectTrack(track)
            val format = source.getTrackFormat(track)
            // The thumbnail decoder allocates full-resolution buffers even for a 216 px output.
            val pixels = format.getInteger(MediaFormat.KEY_WIDTH).toLong() * format.getInteger(MediaFormat.KEY_HEIGHT)
            if (pixels > 3200L * 1800) { complete = true; return@withContext }
            val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) format.getInteger(MediaFormat.KEY_ROTATION) else 0
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            format.setInteger(MediaFormat.KEY_PRIORITY, 1)
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            decoder = codec
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var end = false
            var next = if (frames.isEmpty()) 0L else (frames.lastKey() / interval + 1) * interval
            if (next >= duration) return@withContext
            if (next > 0) source.seekTo(next * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val deadline = SystemClock.elapsedRealtime() + 12000
            // Decode sequentially so nearby samples share the work of decoding from the previous keyframe.
            while (next < duration && SystemClock.elapsedRealtime() < deadline) {
                ensureActive()
                if (!end) {
                    val input = codec.dequeueInputBuffer(1500)
                    if (input >= 0) {
                        val bytes = source.readSampleData(codec.getInputBuffer(input)!!, 0)
                        end = bytes < 0
                        if (end) codec.queueInputBuffer(input, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        else {
                            codec.queueInputBuffer(input, 0, bytes, source.sampleTime, 0)
                            source.advance()
                        }
                    }
                }
                val output = codec.dequeueOutputBuffer(info, 1500)
                if (output < 0) continue
                try {
                    val time = info.presentationTimeUs / 1000
                    if (info.size > 0 && time >= next) {
                        if (power.isPowerSaveMode) break
                        codec.getOutputImage(output)?.use { image ->
                            if (image.format == ImageFormat.YUV_420_888 && frames.size < 64)
                                frames[time] = thumbnail(image, rotation)
                        }
                        next = (time / interval + 1) * interval
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { complete = true; break }
                } finally { codec.releaseOutputBuffer(output, false) }
            }
            if (next >= duration) complete = true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // Some devices allow only one decoder. The main player still handles uncached seeks.
        } finally {
            decoder?.release()
            source.release()
        }
    }

    private fun thumbnail(image: Image, rotation: Int): Bitmap {
        val rect = image.cropRect
        val scale = 216f / maxOf(rect.width(), rect.height())
        val w = (rect.width() * scale).toInt().coerceAtLeast(1)
        val h = (rect.height() * scale).toInt().coerceAtLeast(1)
        val pixels = IntArray(w * h)
        val (y, u, v) = image.planes
        val luma = y.buffer
        val cb = u.buffer
        val cr = v.buffer
        for (row in 0 until h) {
            val sy = rect.top + row * rect.height() / h
            for (col in 0 until w) {
                val sx = rect.left + col * rect.width() / w
                val light = ((luma.get(sy * y.rowStride + sx * y.pixelStride).toInt() and 255) - 16) * 298
                val blue = (cb.get(sy / 2 * u.rowStride + sx / 2 * u.pixelStride).toInt() and 255) - 128
                val red = (cr.get(sy / 2 * v.rowStride + sx / 2 * v.pixelStride).toInt() and 255) - 128
                pixels[row * w + col] = android.graphics.Color.rgb(
                    ((light + 409 * red) shr 8).coerceIn(0,255),
                    ((light - 100 * blue - 208 * red) shr 8).coerceIn(0,255),
                    ((light + 516 * blue) shr 8).coerceIn(0,255))
            }
        }
        val bitmap = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.RGB_565)
        return if (rotation == 0) bitmap else Bitmap.createBitmap(bitmap, 0, 0, w, h,
            Matrix().apply { setRotate(rotation.toFloat()) }, true)
    }
}
