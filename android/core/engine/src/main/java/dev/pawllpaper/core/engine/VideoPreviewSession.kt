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
class VideoPreviewSession(context: Context) : AutoCloseable {
    private val engine = wallpaperPlayerBuilder(context.applicationContext).build()
    val player: Player get() = engine
    var isClosed = false
        private set
    private val audioAttributes = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()

    fun open(path: String, positionMs: Long = 0) {
        check(!isClosed)
        engine.setHandleAudioBecomingNoisy(true)
        setMuted(true)
        engine.repeatMode = Player.REPEAT_MODE_ONE
        engine.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path))))
        engine.seekTo(positionMs.coerceAtLeast(0))
        engine.prepare()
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
internal fun wallpaperPlayerBuilder(context: Context): ExoPlayer.Builder {
    val renderers = DefaultRenderersFactory(context)
    if (Build.VERSION.SDK_INT >= 37) {
        renderers.setMediaCodecSelector { mimeType, secure, tunneling ->
            // The Goldfish AVC decoder can reject shared-memory buffers on Android 17.
            // Try the platform decoder first when both are available.
            MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, secure, tunneling)
                .sortedBy { it.name == "c2.goldfish.h264.decoder" }
        }
    }
    return ExoPlayer.Builder(context, renderers)
}
