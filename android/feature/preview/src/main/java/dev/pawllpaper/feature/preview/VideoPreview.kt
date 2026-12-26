package dev.pawllpaper.feature.preview

import coil.compose.AsyncImage
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import java.io.File
import android.text.format.DateUtils
import android.view.TextureView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import dev.pawllpaper.ui.designsystem.ExpandableSection
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import dev.pawllpaper.core.model.WallpaperScale
import dev.pawllpaper.core.model.WallpaperPlacement
import dev.pawllpaper.core.engine.VideoPreviewSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Stable
class VideoPreviewState {
    var suspended by mutableStateOf(false)
    var positionMs by mutableLongStateOf(0)
    internal var requestedStill by mutableStateOf<Long?>(null)
    fun previewStill(time: Long) {
        wantsPlayback = false
        requestedStill = time
    }
    var wantsPlayback by mutableStateOf(true)
    var muted by mutableStateOf(true)
    var loop by mutableStateOf(true)
    var speed by mutableFloatStateOf(1f)
    companion object {
        val Saver = listSaver<VideoPreviewState, Any>(
            save = { listOf(it.positionMs, it.muted, it.loop, it.speed, it.wantsPlayback) },
            restore = { VideoPreviewState().apply { positionMs = it[0] as Long; muted = it[1] as Boolean; loop = it[2] as Boolean; speed = it[3] as Float; wantsPlayback = it.getOrNull(4) as? Boolean ?: true } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun VideoPreview(
    path: String,
    state: VideoPreviewState,
    hasAudio: Boolean?,
    modifier: Modifier = Modifier,
    aspectRatio: Float = 16f / 9f,
    dim: Float = 0f,
    scale: WallpaperScale = WallpaperScale.Fit,
    maxFrameHeight: Dp = 320.dp,
    sourceAspect: Float = aspectRatio,
    placement: WallpaperPlacement = WallpaperPlacement(),
    onPlacement: ((WallpaperPlacement) -> Unit)? = null,
    showPlaybackControls: Boolean = true,
    posterPath: String? = null,
    onSaveStill: ((Long) -> Unit)? = null,
    frameRate: Float? = null,
    streamDuration: Long = 0L,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val previewKey = if (path.endsWith(".stream")) path.removeSuffix(".stream").substringBeforeLast(".") + ".mp4" else path
    val currentPath by rememberUpdatedState(path)
    var session by remember(previewKey) { mutableStateOf<VideoPreviewSession?>(null) }
    var playing by remember(previewKey) { mutableStateOf(false) }
    var buffering by remember(previewKey) { mutableStateOf(true) }
    var frameRendered by remember(previewKey) { mutableStateOf(false) }
    var failed by remember(previewKey) { mutableStateOf(false) }
    val streaming by rememberUpdatedState(path.endsWith(".stream"))
    var durationMs by remember(previewKey) { mutableLongStateOf(if (streaming) streamDuration else 0L) }
    var retry by remember(previewKey) { mutableIntStateOf(0) }
    var recovery by remember(previewKey) { mutableIntStateOf(0) }
    var recovering by remember(previewKey) { mutableStateOf(false) }
    val frames = remember(path, durationMs) { ScrubFrames(durationMs) }
    val scrub = remember(session, frames) { TimelineScrub(session, state, durationMs, frames) }
    LaunchedEffect(path, session, frames, frameRendered, showPlaybackControls) {
        if (!streaming && session != null && frameRendered && showPlaybackControls &&
            context.getSharedPreferences("appearance", 0).getBoolean("preload", true)) {
            delay(300)
            frames.prepare(path, context.getSystemService(android.os.PowerManager::class.java))
        }
    }
    var speedMenu by remember { mutableStateOf(false) }

    LaunchedEffect(recovering, recovery, state.suspended) {
        if (recovering && !state.suspended) {
            delay(350L shl (recovery - 1))
            recovering = false
        }
    }
    LaunchedEffect(path, session) {
        val player = session?.player ?: return@LaunchedEffect
        if (!streaming && player.currentMediaItem?.localConfiguration?.uri?.path?.endsWith(".stream") == true) {
            val position = player.currentPosition.coerceAtLeast(0)
            player.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(File(path))), position)
            player.prepare()
        }
    }
    LaunchedEffect(path) {
        if (!streaming && failed) failed = false
    }
    DisposableEffect(previewKey, lifecycle, retry, state.suspended, recovering, failed) {
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var owned: VideoPreviewSession? = null
        var listener: Player.Listener? = null
        fun start() {
            if (owned != null || state.suspended || recovering || failed) return
            failed = false
            buffering = true
            frameRendered = false
            val value = VideoPreviewSession(context, streaming, currentPath)
            owned = value
            val events = object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    playing = isPlaying
                    state.positionMs = value.player.currentPosition.coerceAtLeast(0)
                }
                override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                    state.positionMs = newPosition.positionMs.coerceAtLeast(0)
                }
                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) {
                        state.wantsPlayback = false
                    }
                }
                override fun onPlaybackStateChanged(playbackState: Int) {
                    buffering = playbackState == Player.STATE_BUFFERING
                    if (!streaming && playbackState == Player.STATE_READY) durationMs = value.player.duration.coerceAtLeast(0)
                }
                override fun onRenderedFirstFrame() {
                    frameRendered = true
                    android.util.Log.d("PawPreview", "first frame " + value.player.videoSize.width + " stream=" + streaming)
                }
                override fun onPlayerError(error: PlaybackException) {
                    if (owned !== value) return
                    val decoderFailure = error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                        error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                        error.errorCode == PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED
                    playing = false
                    frameRendered = false
                    if (!streaming && decoderFailure && recovery < 3) {
                        recovery++
                        recovering = true
                        buffering = true
                    } else {
                        failed = true
                        buffering = false
                    }
                }
            }
            listener = events
            value.player.addListener(events)
            value.open(currentPath, state.positionMs)
            value.setMuted(state.muted)
            value.player.repeatMode = if (state.loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            value.player.setPlaybackSpeed(state.speed)
            value.player.playWhenReady = state.wantsPlayback
            session = value
        }
        fun stop() {
            val current = owned ?: return
            owned = null
            listener?.let(current.player::removeListener)
            listener = null
            state.positionMs = current.player.currentPosition.coerceAtLeast(0)
            // Stop posts codec teardown to the playback thread. Release waits for it, so let the closing window draw first.
            current.player.stop()
            handler.postDelayed({ current.close() }, 100)
            session = null
            playing = false
        }
        // Let the outgoing thumbnail or picker return its decoder buffers before preparing the preview.
        val begin = Runnable { start() }
        fun scheduleStart() {
            handler.removeCallbacks(begin)
            handler.postDelayed(begin, if (streaming) 0 else 160)
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> scheduleStart()
                Lifecycle.Event.ON_PAUSE -> { handler.removeCallbacks(begin); stop() }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { handler.removeCallbacks(begin); lifecycle.removeObserver(observer); stop() }
    }
    LaunchedEffect(session, state.requestedStill, durationMs) {
        val time = state.requestedStill ?: return@LaunchedEffect
        val player = session?.player ?: return@LaunchedEffect
        if (durationMs <= 0) return@LaunchedEffect
        player.pause()
        state.positionMs = time.coerceIn(0, durationMs - 1)
        player.seekTo(state.positionMs)
        state.requestedStill = null
    }
    LaunchedEffect(session, state.muted, state.loop, state.speed) {
        session?.let {
            it.setMuted(state.muted)
            it.player.repeatMode = if (state.loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            it.player.setPlaybackSpeed(state.speed)
        }
    }
    LaunchedEffect(session, playing, showPlaybackControls) {
        val current = session ?: return@LaunchedEffect
        if (!playing || !showPlaybackControls) return@LaunchedEffect
        while (isActive && !current.isClosed) {
            state.positionMs = current.player.currentPosition.coerceAtLeast(0)
            delay(33)
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val ratio = aspectRatio.coerceIn(.25f, 4f)
                val frameHeight = minOf(maxWidth / ratio, maxFrameHeight)
                Box(
                    Modifier.width(frameHeight * ratio).height(frameHeight)
                        .clip(MaterialTheme.shapes.large),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!recovering && !failed) PlacementFrame(sourceAspect, scale, placement, onPlacement, Modifier.fillMaxSize()) { mediaModifier ->
                        val texture = remember(context) { TextureView(context) }
                        AndroidView(factory = { texture }, modifier = mediaModifier)
                        DisposableEffect(texture, session) {
                            val owner = session
                            owner?.player?.setVideoTextureView(texture)
                            onDispose {
                                if (owner != null && !owner.isClosed) owner.player.clearVideoTextureView(texture)
                            }
                        }
                    }
                    if (!frameRendered && !posterPath.isNullOrBlank()) {
                        PlacementFrame(sourceAspect, scale, placement, null, Modifier.fillMaxSize()) { mediaModifier ->
                            AsyncImage(
                                model = File(posterPath),
                                contentDescription = null,
                                modifier = mediaModifier,
                                contentScale = ContentScale.FillBounds,
                            )
                        }
                    }
                    scrub.thumbnail?.let { bitmap ->
                        PlacementFrame(sourceAspect, scale, placement, null, Modifier.fillMaxSize()) { mediaModifier ->
                            androidx.compose.foundation.Image(bitmap.asImageBitmap(), null, mediaModifier, contentScale = ContentScale.FillBounds)
                        }
                    }
                    if (dim > 0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dim)))
                    if (scrub.active) {
                        ScrubTime(scrub, Modifier.align(Alignment.BottomCenter).padding(8.dp))
                    } else if (buffering && !failed && !recovering) dev.pawllpaper.ui.designsystem.PawLoading(compact = true)
                }
                if (failed && !streaming) Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.playback_error), style = MaterialTheme.typography.titleSmall)
                            TextButton(onClick = { recovery = 0; failed = false; retry++ }) { Text(stringResource(R.string.retry)) }
                        }
                }
            }

            if (showPlaybackControls) {
                PlaybackTimeline(
                    state = state,
                    durationMs = durationMs,
                    scrub = scrub,
                    enabled = !streaming && !failed && !recovering && durationMs > 0,
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val wantsPlayback = state.wantsPlayback && session?.player?.playbackState != Player.STATE_ENDED
                    FilledTonalButton(
                        onClick = {
                            session?.player?.let { player ->
                                state.wantsPlayback = !wantsPlayback
                                if (state.wantsPlayback && player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                                player.playWhenReady = state.wantsPlayback
                            }
                        },
                        enabled = session != null && !failed && !scrub.active,
                    ) { Text(stringResource(if (wantsPlayback) R.string.pause else R.string.play)) }
                    Text(
                        stringResource(if (scrub.active) R.string.scrubbing else if (buffering) R.string.preview_buffering else if (playing) R.string.playing else R.string.paused),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                if (onSaveStill != null) {
                    if (!streaming && !state.wantsPlayback && durationMs > 0 && !failed) {
                        val rate = frameRate?.takeIf { it.isFinite() && it >= 1f } ?: 30f
                        val step = (1000.0 / rate + .5).toLong().coerceAtLeast(1)
                        val time = state.positionMs
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(enabled = time > 0, onClick = { state.previewStill(time - step) }) {
                                Text(stringResource(R.string.back_ms, step))
                            }
                            Text("%d:%02d.%03d".format(time / 60000, time / 1000 % 60, time % 1000),
                                style = MaterialTheme.typography.labelLarge)
                            TextButton(enabled = time < durationMs - 1, onClick = { state.previewStill(time + step) }) {
                                Text(stringResource(R.string.forward_ms, step))
                            }
                        }
                    }
                    OutlinedButton(
                        enabled = frameRendered && !failed && !scrub.active && !buffering && durationMs > 0,
                        onClick = {
                            session?.player?.let { player ->
                                player.pause()
                                state.wantsPlayback = false
                                state.positionMs = player.currentPosition.coerceIn(0, durationMs - 1)
                                onSaveStill(state.positionMs)
                                android.widget.Toast.makeText(context, R.string.frame_saved, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        },
                    ) { Text(stringResource(R.string.use_current_frame)) }
                }
                ExpandableSection(stringResource(R.string.preview_options)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(
                            selected = !state.muted,
                            onClick = { state.muted = !state.muted },
                            enabled = hasAudio != false,
                            label = { Text(stringResource(if (hasAudio == false) R.string.no_audio else if (state.muted) R.string.sound_off else R.string.sound_on)) },
                        )
                        FilterChip(selected = state.loop, onClick = { state.loop = !state.loop },
                            label = { Text(stringResource(R.string.loop)) })
                        Box {
                            TextButton(onClick = { speedMenu = true }) {
                                Text(stringResource(R.string.speed_value, state.speed.toString()))
                            }
                            DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                                listOf(0.5f, 1f, 1.5f, 2f).forEach { speed ->
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.speed_value, speed.toString())) },
                                        onClick = { state.speed = speed; speedMenu = false },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private class TimelineScrub(
    val session: VideoPreviewSession?,
    private val state: VideoPreviewState,
    private val duration: Long,
    private val frames: ScrubFrames,
) : Player.Listener {
    var fraction by mutableStateOf<Float?>(null)
        private set
    val active by derivedStateOf { fraction != null }
    var thumbnail by mutableStateOf<android.graphics.Bitmap?>(null)
        private set
    private var start = 0L
    private var resume = false
    private var pending: Long? = null
    private var waiting = false
    private var approximate = false
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val nextFrame = Runnable {
        waiting = false
        seekLatest()
    }
    private val settle = Runnable {
        if (fraction != null && session != null && !session.isClosed) {
            pending = null
            waiting = true
            approximate = false
            session.seekPreview(timeMs().coerceAtMost(duration - 1), fast = false)
        }
    }

    fun attach() { session?.player?.addListener(this) }

    fun detach() {
        handler.removeCallbacks(nextFrame)
        handler.removeCallbacks(settle)
        if (session == null || session.isClosed) return
        session.player.removeListener(this)
        finish(cancel = true)
    }

    fun move(value: Float) {
        if (session == null || session.isClosed || duration <= 0) return
        val player = session.player
        if (fraction == null) {
            start = player.currentPosition
            resume = player.playWhenReady && player.playbackState != Player.STATE_ENDED
            player.pause()
            player.volume = 0f
        }
        fraction = value
        val target = timeMs().coerceAtMost(duration - 1)
        thumbnail = frames.nearest(target)
        pending = if (thumbnail == null) target else null
        seekLatest()
        if (duration > 4000 || thumbnail != null) {
            handler.removeCallbacks(settle)
            handler.postDelayed(settle, 190)
        }
    }

    // Decode one frame at a time. Queuing every touch event can starve the decoder on long GOPs.
    private fun seekLatest() {
        val target = pending ?: return
        if (waiting || session == null || session.isClosed) return
        pending = null
        if (session.player.currentPosition == target) return
        waiting = true
        approximate = duration > 4000
        session.seekPreview(target, fast = approximate)
        // Seeking twice to the same keyframe produces no new frame callback.
        handler.postDelayed(nextFrame, 100)
    }

    override fun onRenderedFirstFrame() {
        if (!approximate && session?.player?.currentPosition == timeMs()) thumbnail = null
        handler.removeCallbacks(nextFrame)
        nextFrame.run()
    }

    override fun onPlayerError(error: PlaybackException) {
        resume = false
        finish(cancel = true)
    }

    fun finish(cancel: Boolean = false) {
        val value = fraction ?: return
        handler.removeCallbacks(nextFrame)
        handler.removeCallbacks(settle)
        fraction = null
        thumbnail = null
        pending = null
        waiting = false
        if (session == null || session.isClosed) return
        val target = if (cancel) start else (duration * value).toLong().coerceIn(0, duration - 1)
        val player = session.player
        if ((approximate || player.currentPosition != target) && player.playerError == null) {
            session.seekPreview(target, fast = false)
        }
        approximate = false
        state.positionMs = target
        session.setMuted(state.muted)
        state.wantsPlayback = resume && state.wantsPlayback
        player.playWhenReady = state.wantsPlayback
    }

    fun timeMs() = (duration * (fraction ?: 0f)).toLong()
}

@Composable
private fun ScrubTime(scrub: TimelineScrub, modifier: Modifier) {
    val tenths = scrub.timeMs() / 100
    Surface(modifier.testTag("scrub-time"), shape = MaterialTheme.shapes.large,
        color = Color.Black.copy(alpha = .74f), contentColor = Color.White) {
        Text(remember(tenths) { DateUtils.formatElapsedTime(tenths / 10) + "." + tenths % 10 },
            Modifier.padding(horizontal = 12.dp, vertical = 5.dp), style = MaterialTheme.typography.labelLarge)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaybackTimeline(state: VideoPreviewState, durationMs: Long, scrub: TimelineScrub, enabled: Boolean) {
    val player = scrub.session?.player
    val interactions = remember(scrub) { MutableInteractionSource() }
    DisposableEffect(scrub) {
        scrub.attach()
        onDispose { scrub.detach() }
    }
    LaunchedEffect(interactions) {
        interactions.interactions.collect { if (it is DragInteraction.Cancel) scrub.finish(cancel = true) }
    }
    val sliderState = remember(scrub) { SliderState() }
    LaunchedEffect(scrub, state) {
        snapshotFlow {
            scrub.fraction ?: if (durationMs > 0) (state.positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
        }.collect { sliderState.value = it }
    }
    val seconds by remember(scrub, state) {
        derivedStateOf { (scrub.fraction?.let { (durationMs * it).toLong() } ?: state.positionMs) / 1000 }
    }
    Column {
        val label = stringResource(R.string.playback_position)
        Slider(
            state = sliderState,
            enabled = enabled && player != null,
            interactionSource = interactions,
            onValueChange = { scrub.move(it) },
            onValueChangeFinished = { scrub.finish() },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
            track = { sliderState ->
                SliderDefaults.Track(
                    sliderState = sliderState,
                    modifier = Modifier.height(6.dp),
                    enabled = enabled && player != null,
                    drawStopIndicator = null,
                    thumbTrackGapSize = 2.dp,
                )
            },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(remember(seconds) { DateUtils.formatElapsedTime(seconds) }, style = MaterialTheme.typography.labelMedium)
            Text(remember(durationMs) { DateUtils.formatElapsedTime(durationMs / 1000) }, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
