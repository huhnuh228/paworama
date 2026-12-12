package dev.pawllpaper.feature.preview

import coil.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import java.io.File
import android.text.format.DateUtils
import android.view.LayoutInflater
import androidx.compose.foundation.layout.*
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
import androidx.media3.ui.PlayerView
import androidx.media3.ui.AspectRatioFrameLayout
import dev.pawllpaper.core.model.WallpaperScale
import dev.pawllpaper.core.model.WallpaperPlacement
import dev.pawllpaper.core.engine.VideoPreviewSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Stable
class VideoPreviewState {
    var suspended by mutableStateOf(false)
    var positionMs by mutableLongStateOf(0)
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
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var session by remember(path) { mutableStateOf<VideoPreviewSession?>(null) }
    var playing by remember(path) { mutableStateOf(false) }
    var buffering by remember(path) { mutableStateOf(true) }
    var frameRendered by remember(path) { mutableStateOf(false) }
    var failed by remember(path) { mutableStateOf(false) }
    var durationMs by remember(path) { mutableLongStateOf(0) }
    var retry by remember(path) { mutableIntStateOf(0) }
    var speedMenu by remember { mutableStateOf(false) }

    DisposableEffect(path, lifecycle, retry, state.suspended) {
        var owned: VideoPreviewSession? = null
        fun start() {
            if (owned != null || state.suspended) return
            failed = false
            buffering = true
            frameRendered = false
            val value = VideoPreviewSession(context)
            owned = value
            value.player.addListener(object : Player.Listener {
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
                    if (playbackState == Player.STATE_READY) durationMs = value.player.duration.coerceAtLeast(0)
                }
                override fun onRenderedFirstFrame() { frameRendered = true }
                override fun onPlayerError(error: PlaybackException) { failed = true; buffering = false; playing = false }
            })
            value.open(path, state.positionMs)
            value.setMuted(state.muted)
            value.player.repeatMode = if (state.loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            value.player.setPlaybackSpeed(state.speed)
            value.player.playWhenReady = state.wantsPlayback
            session = value
        }
        fun stop() {
            owned?.let { state.positionMs = it.player.currentPosition.coerceAtLeast(0); it.close() }
            owned = null
            session = null
            playing = false
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) { Lifecycle.Event.ON_START -> start(); Lifecycle.Event.ON_STOP -> stop(); else -> Unit }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) start()
        onDispose { lifecycle.removeObserver(observer); stop() }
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
            delay(20)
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
                    PlacementFrame(sourceAspect, scale, placement, onPlacement, Modifier.fillMaxSize()) { mediaModifier ->
                        AndroidView(
                            factory = { LayoutInflater.from(it).inflate(R.layout.video_surface, null) as PlayerView },
                            update = { it.player = session?.player; it.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL },
                            onRelease = { it.player = null },
                            modifier = mediaModifier,
                        )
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
                    if (dim > 0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dim)))
                    if (buffering && !failed) CircularProgressIndicator()
                    if (failed) Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.errorContainer) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.playback_error), style = MaterialTheme.typography.titleSmall)
                            TextButton(onClick = { retry++ }) { Text(stringResource(R.string.retry)) }
                        }
                    }
                }
            }

            if (showPlaybackControls) {
                PlaybackTimeline(
                    state = state,
                    durationMs = durationMs,
                    player = session?.player,
                    enabled = !failed && durationMs > 0,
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
                        enabled = session != null && !failed,
                    ) { Text(stringResource(if (wantsPlayback) R.string.pause else R.string.play)) }
                    Text(
                        stringResource(if (buffering) R.string.preview_buffering else if (playing) R.string.playing else R.string.paused),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelLarge,
                    )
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaybackTimeline(state: VideoPreviewState, durationMs: Long, player: Player?, enabled: Boolean) {
    var dragFraction by remember(player, durationMs) { mutableStateOf<Float?>(null) }
    val observedPosition = state.positionMs
    val currentFraction = if (durationMs > 0) (observedPosition.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val shownPosition = dragFraction?.let { (durationMs * it).toLong() } ?: observedPosition
    val fraction = dragFraction ?: currentFraction
    val sliderState = remember(player, durationMs) { SliderState(value = fraction) }
    SideEffect { sliderState.value = fraction }
    Column {
        val label = stringResource(R.string.playback_position)
        Slider(
            state = sliderState,
            enabled = enabled && player != null,
            onValueChange = { dragFraction = it },
            onValueChangeFinished = {
                dragFraction?.let {
                    val position = (it * durationMs).toLong()
                    player?.seekTo(position)
                    state.positionMs = position
                }
                dragFraction = null
            },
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
            Text(DateUtils.formatElapsedTime(shownPosition / 1000), style = MaterialTheme.typography.labelMedium)
            Text(DateUtils.formatElapsedTime(durationMs / 1000), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
