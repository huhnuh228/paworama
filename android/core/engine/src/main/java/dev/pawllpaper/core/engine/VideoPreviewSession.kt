package dev.pawllpaper.core.engine

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import java.io.File

@androidx.annotation.OptIn(UnstableApi::class)
class VideoPreviewSession(context: Context, streaming: Boolean = false, source: String = "") : AutoCloseable {
    private val shareDecoderBudget = WallpaperSurfaceRenderer.hasPausedWallpaper && File(source).parentFile == PreviewCopies.folder(context)
    private val engine = wallpaperPlayerBuilder(context.applicationContext, streaming || shareDecoderBudget).build()
    val player: Player get() = engine
    var isClosed = false
        private set
    private val audioAttributes = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()

    fun open(path: String, positionMs: Long = 0) {
        check(!isClosed)
        if (!shareDecoderBudget) WallpaperSurfaceRenderer.releaseHiddenPlayers()
        engine.setHandleAudioBecomingNoisy(true)
        setMuted(true)
        engine.repeatMode = Player.REPEAT_MODE_ONE
        val file = File(path)
        val item = MediaItem.fromUri(Uri.fromFile(file))
        if (file.extension == "stream") {
            val source = androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory {
                PreviewStream(file)
            }.createMediaSource(item)
            engine.setMediaSource(source)
        } else engine.setMediaItem(item)
        engine.seekTo(positionMs.coerceAtLeast(0))
        engine.prepare()
    }
    fun openInline(path: String, speed: Float = 1.5f) {
        engine.trackSelectionParameters = engine.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        open(path)
        engine.setPlaybackSpeed(speed)
        engine.play()
    }

    fun seekPreview(positionMs: Long, fast: Boolean) {
        engine.setSeekParameters(if (fast) androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC
            else androidx.media3.exoplayer.SeekParameters.EXACT)
        engine.seekTo(positionMs)
        if (fast) engine.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT)
    }

    fun setMuted(muted: Boolean) {
        engine.setAudioAttributes(audioAttributes, !muted)
        engine.volume = if (muted) 0f else 1f
    }
    override fun close() {
        if (!isClosed) { engine.release(); isClosed = true }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun wallpaperPlayerBuilder(context: Context, streaming: Boolean = false, resume: VideoMetadata? = null): ExoPlayer.Builder {
    val renderers = if (resume != null) ResumeRenderers(context, resume) else DefaultRenderersFactory(context)
    if (streaming) {
        renderers.setMediaCodecSelector { mime, secure, tunnel ->
            MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunnel).sortedByDescending { it.softwareOnly }
        }
    } else if (Build.VERSION.SDK_INT >= 37) {
        renderers.setMediaCodecSelector { mimeType, secure, tunneling ->
            // Prefer the platform decoder because Goldfish AVC can reject shared buffers on Android 17.
            MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, secure, tunneling)
                .sortedBy { it.name == "c2.goldfish.h264.decoder" }
        }
    }
    return ExoPlayer.Builder(context, renderers).apply {
        if (streaming) setLoadControl(androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(3000, 10000, 200, 500).build())
    }
}
