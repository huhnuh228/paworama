package dev.pawllpaper.core.engine

import android.content.Context
import android.os.Handler
import androidx.media3.common.Format
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

internal data class ResumeQueue(val items: List<MediaItem>, val original: VideoMetadata)

@androidx.annotation.OptIn(UnstableApi::class)
internal suspend fun resumeQueue(context: Context, path: String, position: Long, original: MediaItem): ResumeQueue? =
    withContext(Dispatchers.IO) {
        val metadata = readVideoMetadata(path) ?: return@withContext null
        if (position >= metadata.durationMs) return@withContext null
        val recovery = PreviewCopies.recovery(context, path, metadata, create = false)
        val copy = if (recovery != path) recovery else PreviewCopies.resolve(context, path, metadata, create = false)
        if (copy == path) {
            android.util.Log.d("PawPlayback", "Recovery cache miss for ${metadata.width}x${metadata.height}")
            return@withContext null
        }
        val source = MediaExtractor()
        try {
            source.setDataSource(path)
            val index = (0 until source.trackCount).firstOrNull {
                source.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: return@withContext null
            source.selectTrack(index)
            val timeUs = position * 1000
            source.seekTo(timeUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val threshold = if (recovery != path) 100_000L else 350_000L
            if (source.sampleTime < 0 || timeUs - source.sampleTime < threshold) return@withContext null
            source.seekTo(timeUs, MediaExtractor.SEEK_TO_NEXT_SYNC)
            val next = source.sampleTime
            val end = metadata.durationMs * 1000
            android.util.Log.d("PawPlayback", "recovery high=${copy == recovery} nextUs=$next timeUs=$timeUs")
            val preview = MediaItem.Builder().setUri(Uri.fromFile(File(copy))).setMediaId("resume")
            // Start the full-size decoder at a sync sample so it never has to decode the skipped GOP.
            val items = buildList {
                if (next in (timeUs + 1) until end) {
                    if (next - timeUs > 5_000_000) return@withContext null
                    preview.setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setEndPositionUs(next).build())
                    add(preview.build())
                    add(original.buildUpon().setMediaId("tail").setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder().setStartPositionUs(next).setStartsAtKeyFrame(true).build()
                    ).build())
                } else {
                    if (end - timeUs > 5_000_000) return@withContext null
                    add(preview.build())
                }
                add(original)
            }
            ResumeQueue(items, metadata)
        } catch (_: IOException) { null }
        catch (_: RuntimeException) { null }
        finally { source.release() }
    }

@androidx.annotation.OptIn(UnstableApi::class)
internal class ResumeRenderers(context: Context, private val source: VideoMetadata) : DefaultRenderersFactory(context) {
    override fun buildVideoRenderers(context: Context, mode: Int, selector: MediaCodecSelector, fallback: Boolean,
        handler: Handler, listener: VideoRendererEventListener, joiningMs: Long, out: ArrayList<Renderer>) {
        out.add(object : MediaCodecVideoRenderer(context, codecAdapterFactory, selector, joiningMs, fallback, handler, listener, 50) {
            private var lowLatency = false

            override fun getMediaFormat(format: Format, mime: String, limits: CodecMaxValues, rate: Float,
                noPostProcess: Boolean, tunnelingAudioSessionId: Int): MediaFormat {
                val config = super.getMediaFormat(format, mime, limits, rate, noPostProcess, tunnelingAudioSessionId)
                if (lowLatency) config.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                return config
            }

            override fun onInputFormatChanged(holder: androidx.media3.exoplayer.FormatHolder): androidx.media3.exoplayer.DecoderReuseEvaluation? {
                // Full-resolution playback needs normal reordering after the short preview.
                if (lowLatency && holder.format?.let { maxOf(it.width, it.height) > 2560 } == true) {
                    lowLatency = false
                    codec?.setParameters(android.os.Bundle().apply { putInt(MediaFormat.KEY_LOW_LATENCY, 0) })
                }
                return super.onInputFormatChanged(holder)
            }

            override fun getCodecMaxValues(info: MediaCodecInfo, format: Format, formats: Array<out Format>): CodecMaxValues {
                val limits = super.getCodecMaxValues(info, format, formats)
                lowLatency = android.os.Build.VERSION.SDK_INT >= 30 && info.adaptive && format.sampleMimeType == source.codec &&
                    maxOf(format.width, format.height) <= 2560 && maxOf(source.width, source.height) > 2560 &&
                    info.capabilities?.isFeatureSupported(android.media.MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency) == true
                if (!lowLatency) return limits
                // Include the upcoming original in adaptive playback limits before configuring the smaller first segment.
                val full = format.buildUpon().setWidth(source.width).setHeight(source.height).setMaxInputSize(Format.NO_VALUE).build()
                val original = super.getCodecMaxValues(info, full, arrayOf(full))
                return CodecMaxValues(maxOf(limits.width, original.width), maxOf(limits.height, original.height),
                    maxOf(limits.inputSize, original.inputSize))
            }
        })
    }
}
