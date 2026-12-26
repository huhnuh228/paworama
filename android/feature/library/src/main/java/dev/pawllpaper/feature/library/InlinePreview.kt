package dev.pawllpaper.feature.library

import android.content.*
import android.graphics.Matrix
import android.os.PowerManager
import android.view.TextureView
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.*
import dev.pawllpaper.core.engine.VideoPreviewSession
import dev.pawllpaper.core.model.Wallpaper
import dev.pawllpaper.core.model.WallpaperKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlin.math.abs

internal data class InlinePreview(val id: String, val session: VideoPreviewSession, val speed: Float)

@Composable
internal fun rememberInlinePreview(
    grid: LazyGridState, items: Map<String, Wallpaper>, enabled: Boolean,
): State<InlinePreview?>? {
    if (!enabled || !LocalWindowInfo.current.isWindowFocused) return null
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val power = context.getSystemService(PowerManager::class.java)
    var saving by remember { mutableStateOf(power.isPowerSaveMode) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { saving = power.isPowerSaveMode }
        }
        context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        saving = power.isPowerSaveMode
        onDispose { context.unregisterReceiver(receiver) }
    }
    if (saving) return null
    val active = remember { mutableStateOf<InlinePreview?>(null) }
    LaunchedEffect(grid, items, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            launch {
                snapshotFlow { grid.isScrollInProgress }.collect { scrolling ->
                    active.value?.session?.player?.playWhenReady = !scrolling
                }
            }
            snapshotFlow {
                if (grid.isScrollInProgress) return@snapshotFlow null
                val layout = grid.layoutInfo
                val top = layout.viewportStartOffset
                val bottom = layout.viewportEndOffset
                layout.visibleItemsInfo.filter {
                    val height = it.size.height
                    val visible = minOf(bottom, it.offset.y + height) - maxOf(top, it.offset.y)
                    visible * 2 >= height && items[it.key]?.kind == WallpaperKind.Video
                }.sortedBy { abs(2 * it.offset.y + it.size.height - top - bottom) }
                    .map { it.key as String }
            }.filterNotNull().distinctUntilChanged().collectLatest { ids ->
                active.value = null
                if (ids.isNotEmpty()) delay(800)
                for (id in ids) {
                    snapshotFlow { grid.isScrollInProgress }.first { !it }
                    val path = items[id]?.filePath?.takeIf { it.isNotBlank() } ?: continue
                    val metadata = dev.pawllpaper.core.engine.readVideoMetadata(path)
                    coroutineScope {
                        val first = CompletableDeferred<String>()
                        launch {
                            val source = dev.pawllpaper.core.engine.PreviewCopies.resolve(context, path, metadata,
                                context.getSharedPreferences("appearance", 0).getBoolean("preload", true)) { first.complete(it) }
                            first.complete(source)
                        }
                        val source = first.await()
                        val streaming = source.endsWith(".stream")
                        val oversized = metadata != null && metadata.width.toLong() * metadata.height > 3840L * 2160
                        val speed = if (streaming || (source == path && oversized)) 1f else 1.5f
                        val owner = VideoPreviewSession(context, streaming, source)
                        try {
                            active.value = InlinePreview(id, owner, speed)
                            withFrameNanos { }
                            snapshotFlow { grid.isScrollInProgress }.first { !it }
                            owner.openInline(source, speed)
                            delay(4500)
                        } finally {
                            active.value = null
                            owner.close()
                        }
                    }
                    delay(250)
                }
            }
        }
    }
    return active
}

@Composable
internal fun InlineVideo(preview: InlinePreview, modifier: Modifier) {
    val context = LocalContext.current
    val texture = remember(preview) { TextureView(context).apply { alpha = 0f } }
    var ready by remember(preview) { mutableStateOf(false) }
    AndroidView(factory = { texture }, modifier = if (ready) modifier.testTag("playing-" + preview.id) else modifier)
    DisposableEffect(texture) {
        val player = preview.session.player
        fun crop() {
            val size = player.videoSize
            if (size.width <= 0 || size.height <= 0 || texture.width == 0 || texture.height == 0) return
            val ratio = size.width * size.pixelWidthHeightRatio / size.height * texture.height / texture.width
            texture.setTransform(Matrix().apply {
                setScale(maxOf(1f, ratio), maxOf(1f, 1f / ratio), texture.width / 2f, texture.height / 2f)
            })
        }
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) = crop()
            override fun onRenderedFirstFrame() {
                crop()
                ready = true
                texture.animate().alpha(1f).setDuration(120).start()
            }
            override fun onPlayerError(error: PlaybackException) { texture.animate().cancel(); texture.alpha = 0f; ready = false }
        }
        texture.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> crop() }
        player.addListener(listener)
        player.setVideoTextureView(texture)
        onDispose {
            texture.animate().cancel()
            if (!preview.session.isClosed) {
                player.removeListener(listener)
                player.clearVideoTextureView(texture)
            }
        }
    }
}
