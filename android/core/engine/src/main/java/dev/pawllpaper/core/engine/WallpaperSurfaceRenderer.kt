package dev.pawllpaper.core.engine

import android.animation.ValueAnimator
import android.content.Context
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.graphics.*
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.media.MediaMetadataRetriever
import android.os.*
import android.view.SurfaceHolder
import android.view.Surface
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import dev.pawllpaper.core.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException

sealed interface WallpaperRenderState {
    data object Idle : WallpaperRenderState
    data object Loading : WallpaperRenderState
    data object Ready : WallpaperRenderState
    data object Failed : WallpaperRenderState
}

@androidx.annotation.OptIn(UnstableApi::class)
class WallpaperSurfaceRenderer(context: Context) : AutoCloseable {
    private val context = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<WallpaperRenderState>(WallpaperRenderState.Idle)
    val state = _state.asStateFlow()
    private var holder: SurfaceHolder? = null
    private var canvasSurface: Surface? = null
    private var width = 0
    private var height = 0
    private var spec: LiveWallpaperSpec? = null
    private var still = false
    private var frameTime: Long? = null
    private var visible = false
    private var closed = false
    private var generation = 0
    private var retries = 0
    private var retryVideo: Runnable? = null
    private var decoder: Job? = null
    private var player: ExoPlayer? = null
    private var videoSurface: VideoWallpaperSurface? = null
    private var artwork: Artwork? = null
    private var animationStart = 0L
    private var errorOverlay = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var pendingStill: Long? = null
    private var colorAnimator: ValueAnimator? = null
    private var saturation = 1f
    private var fade = 0f
    private var animator: ValueAnimator? = null
    private var waitingForFadeIn = false
    private var frameScheduled = false
    private val frame = Runnable { frameScheduled = false; drawArtwork() }

    private var playOnce = false
    private var playbackPaused = false
    private var resumePosition = 0L
    val playbackPosition: Long get() = player?.let {
        it.currentPosition + (it.currentMediaItem?.clippingConfiguration?.startPositionMs ?: 0L)
    } ?: resumePosition

    private fun updateRepeat(video: Player) {
        video.repeatMode = if (playOnce || video.currentMediaItemIndex < video.mediaItemCount - 1)
            Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
    }
    fun playbackEnded(id: String): Boolean = spec?.id == id && player?.playbackState == Player.STATE_ENDED
    var onVideoEnded: ((String) -> Unit)? = null

    fun configurePlayback(once: Boolean, paused: Boolean) {
        checkMain()
        playOnce = once
        playbackPaused = paused
        player?.let {
            updateRepeat(it)
            if (visible || paused) it.playWhenReady = !paused
        }
    }

    fun attach(holder: SurfaceHolder, width: Int, height: Int, spec: LiveWallpaperSpec?, still: Boolean = false, fadeIn: Boolean = false, stillTime: Long? = null) {
        checkMain(); check(!closed)
        // Surface recreation can precede the first decoded frame. Keep the seek pending until reveal.
        if (still || this.spec?.id != spec?.id || this.spec?.filePath != spec?.filePath) pendingStill = null
        else if (this.still) pendingStill = artwork?.frameMillis ?: frameTime ?: 0L
        resumePosition = if (this.spec?.id == spec?.id && this.spec?.filePath == spec?.filePath) playbackPosition else 0L
        stop()
        this.holder = holder; this.width = width; this.height = height; this.spec = spec
        this.still = still
        frameTime = stillTime
        if (pendingStill == null && fadeIn && ValueAnimator.areAnimatorsEnabled()) {
            waitingForFadeIn = true
            fade = 1f
        }
        if (visible) start()
    }
    fun transitionTo(selection: LiveWallpaperSpec?) {
        checkMain()
        pendingStill = null
        resumePosition = 0L
        fun swap() {
            stop()
            spec = selection
            still = false
            waitingForFadeIn = true
            fade = 1f
            start()
        }

        if (!visible || holder?.surface?.isValid != true) {
            stop()
            spec = selection
            still = false
            waitingForFadeIn = true
            fade = 1f
        } else if (_state.value == WallpaperRenderState.Ready) {
            animateFade(1f, 260, ::swap)
        } else {
            swap()
        }
    }

    private fun animateFade(target: Float, millis: Long, onEnd: () -> Unit = {}) {
        cancelFadeAnimation()
        animator = ValueAnimator.ofFloat(fade, target).apply {
            duration = millis
            addUpdateListener {
                fade = it.animatedValue as Float
                videoSurface?.setFade(fade)
                if (artwork != null) drawArtwork()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    animator = null
                    onEnd()
                }
            })
        }
        animator?.start()
    }

    private fun cancelFadeAnimation() {
        animator?.removeAllListeners()
        animator?.removeAllUpdateListeners()
        animator?.cancel()
        animator = null
    }

    private fun setSaturation(value: Float) {
        val surface = videoSurface
        if (surface != null) {
            surface.setSaturation(value)
            return
        }
        saturation = value
        paint.colorFilter = (spec?.placement ?: WallpaperPlacement()).colorFilter(value)
        artwork?.drawable?.colorFilter = paint.colorFilter
        if (artwork != null) drawArtwork()
    }

    private fun reveal() {
        if (pendingStill != null) {
            pendingStill = null
            if (ValueAnimator.areAnimatorsEnabled()) {
                colorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 600
                    setInterpolator { t ->
                        val remaining = 1f - t
                        1f - remaining * remaining * remaining
                    }
                    addUpdateListener { setSaturation(it.animatedValue as Float) }
                    start()
                }
            } else setSaturation(1f)
        }
        if (!waitingForFadeIn) return
        waitingForFadeIn = false
        animateFade(0f, 360)
    }

    private var page: Float? = null
    fun setPage(offset: Float?) {
        if (page == offset) return
        page = offset
        if (spec?.placement?.scroll != true) return
        videoSurface?.setPage(offset)
        if (artwork != null) drawArtwork()
    }
    companion object {
        @OptIn(ExperimentalCoroutinesApi::class)
        private val artworkDispatcher = Dispatchers.IO.limitedParallelism(1)
        private val parked = mutableSetOf<WallpaperSurfaceRenderer>()

        internal val hasPausedWallpaper get() = parked.isNotEmpty()

        internal fun releaseHiddenPlayers() {
            parked.toList().forEach { it.releaseHidden() }
        }
    }

    fun releaseHidden() {
        if (!visible && player != null) {
            resumePosition = playbackPosition
            stop()
        }
    }
    private var visibleSince = 0L
    private var lastRecovery = -30000L
    private val verifyFrames = object : Runnable {
        override fun run() {
            val video = player ?: return
            val output = videoSurface ?: return
            if (!visible || closed || still || video.playbackState == Player.STATE_ENDED) return
            val now = SystemClock.uptimeMillis()
            val fps = (video.videoFormat?.frameRate ?: -1f) * video.playbackParameters.speed
            val timeout = if (output.lastFrameAt == 0L) 3000L else if (fps > 0f) maxOf(1250L, (3000f / fps).toLong()) else 4000L
            // A ready decoder may advance its clock without presenting another texture.
            if (!playbackPaused && video.playWhenReady &&
                now - maxOf(visibleSince, output.lastFrameAt) > timeout && now - lastRecovery > 30000L) {
                lastRecovery = now
                android.util.Log.w("PawPlayback", "Restoring stalled wallpaper surface")
                videoFailed()
                return
            }
            handler.postDelayed(this, 1500)
        }
    }

    private var speedRamp: ValueAnimator? = null

    private fun finishRamp() {
        speedRamp?.end()
        speedRamp = null
    }

    private fun easeIntoPlayback(target: Float) {
        val video = player ?: return
        if (!visible || playbackPaused || !video.playWhenReady || !ValueAnimator.areAnimatorsEnabled() ||
            context.getSystemService(PowerManager::class.java).isPowerSaveMode) return
        finishRamp()
        var lastUpdate = -40L
        speedRamp = ValueAnimator.ofFloat(target * .80f, target).apply {
            duration = 300L
            interpolator = android.animation.TimeInterpolator { t ->
                val remaining = 1f - t
                1f - remaining * remaining * remaining
            }
            addUpdateListener {
                // Limit speed messages to the decoder while still delivering the exact final speed.
                if (player === video && (it.currentPlayTime - lastUpdate >= 32L || it.animatedFraction >= 1f)) {
                    lastUpdate = it.currentPlayTime
                    video.setPlaybackSpeed(it.animatedValue as Float)
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (speedRamp === animation) speedRamp = null
                }
            })
            start()
        }
    }

    private fun watchFrames() {
        handler.removeCallbacks(verifyFrames)
        visibleSince = videoSurface?.resumeAt?.takeIf { it > 0 } ?: SystemClock.uptimeMillis()
        handler.postDelayed(verifyFrames, 1500)
    }

    private val pauseHidden = Runnable {
        if (!visible) {
            player?.pause()
            resumePosition = playbackPosition
            android.util.Log.d("PawPlayback", "paused ms=$resumePosition")
        }
    }

    private fun canResume(): Boolean {
        val video = player ?: return false
        return videoSurface?.usable == true && video.playerError == null &&
            (video.playbackState == Player.STATE_READY || video.playbackState == Player.STATE_BUFFERING)
    }

    fun anticipateHome() {
        if (visible || this !in parked || playbackPaused || player?.isPlaying == true) return
        videoSurface?.resumeAt = SystemClock.uptimeMillis()
        player?.play()
        handler.removeCallbacks(pauseHidden)
        handler.postDelayed(pauseHidden, 600)
    }

    fun setVisible(visible: Boolean, allowTransition: Boolean = false) {
        checkMain()
        if (closed) return
        if (this.visible == visible) {
            if (!visible && !allowTransition) releaseHidden()
            return
        }
        this.visible = visible
        if (visible) {
            if (parked.remove(this)) {
                handler.removeCallbacks(pauseHidden)
                if (canResume()) {
                    if (_state.value == WallpaperRenderState.Loading && (videoSurface?.lastFrameAt ?: 0L) > 0L) {
                        retries = 0
                        _state.value = WallpaperRenderState.Ready
                        reveal()
                    }
                    videoSurface?.redraw()
                    watchFrames()
                    player?.playWhenReady = !playbackPaused
                    android.util.Log.d("PawPlayback", "warm resume ms=$playbackPosition")
                    return
                }
                stop()
            }
            start()
        } else {
            finishRamp()
            handler.removeCallbacks(verifyFrames)
            resumePosition = playbackPosition
            if (allowTransition && !playOnce && !still && canResume() &&
                !context.getSystemService(PowerManager::class.java).isPowerSaveMode) {
                // Launcher transitions can outlast visibility. Pause after the animation and retain the decoder for quick returns.
                parked.add(this)
                if (player?.playbackState == Player.STATE_BUFFERING) pauseHidden.run()
                else handler.postDelayed(pauseHidden, 320)
            } else stop()
        }
    }
    fun detach() { checkMain(); resumePosition = playbackPosition; stop(); holder = null }
    fun redraw() {
        checkMain()
        if (!visible) return
        videoSurface?.redraw()
        if (artwork != null) drawArtwork()
    }
    private fun start() {
        if (closed || !visible || holder?.surface?.isValid != true || width <= 0 || height <= 0) return
        val selection = spec
        if (selection == null) { showError(); return }
        _state.value = WallpaperRenderState.Loading
        errorOverlay = false
        setSaturation(if (still || pendingStill != null) 0f else 1f)
        when (selection.kind) {
            WallpaperKind.Video -> if (still) loadArtwork(selection.filePath, selection.kind, false, still = true)
                else startVideo(selection)
            WallpaperKind.Image, WallpaperKind.Gif -> loadArtwork(selection.filePath, selection.kind, false, still)
            else -> showError()
        }
    }
    private fun startVideo(selection: LiveWallpaperSpec) {
        val original = MediaItem.fromUri(android.net.Uri.fromFile(File(selection.filePath)))
        val position = pendingStill ?: resumePosition
        val started = SystemClock.uptimeMillis()
        val expected = generation
        decoder = scope.launch {
            val queue = if (position >= 100 && pendingStill == null && !playOnce && !playbackPaused && retries == 0 &&
                !context.getSystemService(PowerManager::class.java).isPowerSaveMode) {
                try { resumeQueue(context, selection.filePath, position, original) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (e: Exception) { android.util.Log.w("PawPlayback", "Recovery lookup failed", e); null }
            } else {
                if (position >= 100) android.util.Log.d("PawPlayback", "Direct seek once=$playOnce paused=$playbackPaused still=$pendingStill retries=$retries")
                null
            }
            if (expected == generation && visible) prepareVideo(selection, queue?.items ?: listOf(original), position, started, queue?.original)
        }
    }

    private fun prepareVideo(selection: LiveWallpaperSpec, queue: List<MediaItem>, startMs: Long, startedAt: Long, source: VideoMetadata?) {
        val expected = generation
        try {
            val surface = VideoWallpaperSurface(
                holder!!.surface, width, height, selection.scale, selection.dim, selection.placement, fade,
                initialSaturation = if (pendingStill == null) 1f else 0f,
                onLateResume = { started ->
                    handler.post {
                        if (expected == generation && started >= visibleSince - 100L) easeIntoPlayback(selection.speed)
                    }
                },
                onFirstFrame = {
                    handler.post {
                        if (expected == generation && visible && _state.value == WallpaperRenderState.Loading) {
                            retries = 0
                            _state.value = WallpaperRenderState.Ready
                            reveal()
                        }
                    }
                },
                onError = { handler.post {
                    if (expected == generation) {
                        if (visible) videoFailed() else releaseHidden()
                    }
                } },
            )
            videoSurface = surface
            surface.resumeAt = startedAt
            visibleSince = surface.resumeAt
            surface.setPage(page)
            val tracks = DefaultTrackSelector(context)
            tracks.parameters = tracks.buildUponParameters().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
            // These are local files. Network-sized read-ahead can retain most of a large looping clip.
            val buffer = androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(750, 2000, 100, 250)
                .setTargetBufferBytes(12 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build()
            val value = wallpaperPlayerBuilder(context, resume = source).setTrackSelector(tracks).setLoadControl(buffer).build()
            player = value
            value.volume = 0f
            value.setVideoSurface(surface.inputSurface)
            value.addListener(object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    if (expected != generation) return
                    updateRepeat(value)
                    if (queue.size > 1 && reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) android.util.Log.d("PawPlayback", "resume segment=" + value.currentMediaItemIndex)
                }
                override fun onVideoSizeChanged(size: VideoSize) {
                    if (expected != generation || size.height == 0) return
                    if (source != null) android.util.Log.d("PawPlayback", "resume video=" + size.width + "x" + size.height)
                    val aspect = if (source != null && value.currentMediaItemIndex == 0) source.width.toFloat() / source.height
                        else size.width * size.pixelWidthHeightRatio / size.height
                    surface.setVideoAspect(aspect)
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED && playOnce && expected == generation && visible) {
                        handler.post { if (expected == generation && visible) onVideoEnded?.invoke(selection.id) }
                    }
                }
                override fun onPlayerError(error: PlaybackException) {
                    if (expected != generation) return
                    if (visible) videoFailed() else handler.post {
                        if (expected == generation && !visible) stop()
                    }
                }
            })
            android.util.Log.d("PawPlayback", "resume ms=$startMs")
            value.setMediaItems(queue, 0, startMs)
            updateRepeat(value)
            value.setPlaybackSpeed(selection.speed)
            value.playWhenReady = !playbackPaused
            value.prepare()
            watchFrames()
        } catch (_: RuntimeException) { videoFailed() }
    }
    private fun videoFailed() {
        if (player?.playbackState == Player.STATE_READY) resumePosition = playbackPosition
        generation++
        stopVideo()
        val selection = spec
        if (selection != null && File(selection.filePath).isFile && retries < 3 && visible && !closed) {
            // The picker and the new wallpaper can briefly compete for the same hardware decoder.
            val wait = 350L shl retries++
            val expected = generation
            retryVideo = Runnable {
                if (expected != generation || !visible || closed || holder?.surface?.isValid != true) return@Runnable
                retryVideo = null
                startVideo(selection)
            }.also { handler.postDelayed(it, wait) }
            return
        }
        errorOverlay = true
        _state.value = WallpaperRenderState.Failed
        val thumbnail = spec?.thumbnailPath
        if (!thumbnail.isNullOrBlank() && File(thumbnail).isFile) loadArtwork(thumbnail, WallpaperKind.Image, true)
        else showError()
    }
    private fun loadArtwork(path: String, kind: WallpaperKind, error: Boolean, still: Boolean = false) {
        val expected = generation
        val selection = spec
        val targetWidth = width
        val targetHeight = height
        val timestamp = frameTime
        decoder?.cancel()
        decoder = scope.launch {
            withContext(artworkDispatcher) {
                try {
                    ensureActive()
                    val decoded = try {
                        decodeArtwork(File(path), kind, still, targetWidth, targetHeight, selection, timestamp)
                    } catch (failure: Exception) {
                        if (failure is CancellationException) throw failure
                        val thumbnail = selection?.thumbnailPath?.takeIf { still && it.isNotBlank() && it != path }
                            ?: throw failure
                        decodeArtwork(File(thumbnail), WallpaperKind.Image, false, targetWidth, targetHeight, selection)
                    }
                    withContext(NonCancellable + Dispatchers.Main.immediate) {
                        if (expected == generation && visible && holder?.surface?.isValid == true && !closed) {
                            artwork = decoded; errorOverlay = error; animationStart = SystemClock.uptimeMillis()
                            decoded.drawable?.let { drawable ->
                                drawable.colorFilter = paint.colorFilter
                                drawable.callback = object : Drawable.Callback {
                                    override fun invalidateDrawable(who: Drawable) { if (expected == generation && visible) scheduleFrame() }
                                    override fun scheduleDrawable(who: Drawable, what: Runnable, time: Long) { handler.postAtTime(what, who, time) }
                                    override fun unscheduleDrawable(who: Drawable, what: Runnable) { handler.removeCallbacks(what, who) }
                                }
                                if (Build.VERSION.SDK_INT >= 28 && drawable is AnimatedImageDrawable) { drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE; drawable.start() }
                            }
                            val drawn = drawArtwork()
                            _state.value = if (error || !drawn) WallpaperRenderState.Failed else WallpaperRenderState.Ready
                            reveal()
                        } else decoded.close()
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: IOException) { withContext(NonCancellable + Dispatchers.Main.immediate) { if (expected == generation && visible) showError() } }
                catch (_: RuntimeException) { withContext(NonCancellable + Dispatchers.Main.immediate) { if (expected == generation && visible) showError() } }
            }
        }
    }
    @Suppress("DEPRECATION")
    private fun decodeArtwork(
        file: File,
        kind: WallpaperKind,
        still: Boolean,
        targetWidth: Int,
        targetHeight: Int,
        selection: LiveWallpaperSpec?,
        timestamp: Long? = null,
    ): Artwork {
        fun scale(sourceWidth: Int, sourceHeight: Int): Float {
            val placement = selection?.placement ?: WallpaperPlacement()
            val frame = placement.frame(sourceWidth.toFloat(), sourceHeight.toFloat(),
                targetWidth.toFloat(), targetHeight.toFloat(), selection?.scale ?: WallpaperScale.Fill)
            val requested = maxOf(frame.width / sourceWidth, frame.height / sourceHeight)
            val pixelBudget = kotlin.math.sqrt(8_388_608.0 / (sourceWidth.toDouble() * sourceHeight)).toFloat()
            return minOf(1f, requested, 4096f / maxOf(sourceWidth, sourceHeight), pixelBudget)
        }

        if (kind == WallpaperKind.Video) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                require(width > 0 && height > 0)
                val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()
                val rotated = rotation == 90 || rotation == 270
                val sourceWidth = if (rotated) height else width
                val sourceHeight = if (rotated) width else height
                val factor = scale(sourceWidth, sourceHeight)
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val at = timestamp?.takeIf { it in 0 until duration }
                val time = (at ?: 0L) * 1000
                val option = if (at == null) MediaMetadataRetriever.OPTION_CLOSEST_SYNC else MediaMetadataRetriever.OPTION_CLOSEST
                val frame = if (Build.VERSION.SDK_INT >= 27) {
                    retriever.getScaledFrameAtTime(time, option,
                        (sourceWidth * factor).toInt().coerceAtLeast(1),
                        (sourceHeight * factor).toInt().coerceAtLeast(1))
                } else {
                    require(width.toLong() * height <= 8_388_608L)
                    retriever.getFrameAtTime(time, option)
                }
                return Artwork(bitmap = frame ?: throw IOException("Could not decode wallpaper frame"), frameMillis = at ?: 0L)
            } finally {
                retriever.release()
            }
        }
        if (Build.VERSION.SDK_INT >= 28) {
            val source = ImageDecoder.createSource(file)
            val configure = ImageDecoder.OnHeaderDecodedListener { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val factor = if (still || kind == WallpaperKind.Image) scale(info.size.width, info.size.height)
                    else minOf(1f, 2048f / maxOf(info.size.width, info.size.height))
                decoder.setTargetSize(maxOf(1, (info.size.width * factor).toInt()), maxOf(1, (info.size.height * factor).toInt()))
            }
            return if (still) Artwork(bitmap = ImageDecoder.decodeBitmap(source, configure))
                else Artwork(drawable = ImageDecoder.decodeDrawable(source, configure))
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0)
        if (kind == WallpaperKind.Gif && !still) {
            require(file.length() <= 8L * 1024 * 1024 && bounds.outWidth.toLong() * bounds.outHeight <= 2_000_000)
            return Artwork(movie = Movie.decodeFile(file.absolutePath) ?: throw IOException("Invalid GIF"))
        }
        val options = BitmapFactory.Options().apply { inSampleSize = 1 }
        val desired = scale(bounds.outWidth, bounds.outHeight)
        while (1f / (options.inSampleSize * 2) >= desired) options.inSampleSize *= 2
        while (bounds.outWidth.toLong() * bounds.outHeight / options.inSampleSize / options.inSampleSize > 8_388_608L ||
            maxOf(bounds.outWidth, bounds.outHeight) / options.inSampleSize > 4096
        ) options.inSampleSize *= 2
        var bitmap = BitmapFactory.decodeFile(file.absolutePath, options) ?: throw IOException("Invalid image")
        val orientation = if (bounds.outMimeType == "image/jpeg") android.media.ExifInterface(file.absolutePath).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) else 1
        val matrix = Matrix()
        when (orientation) {
            2 -> matrix.setScale(-1f, 1f); 3 -> matrix.setRotate(180f); 4 -> matrix.setScale(1f, -1f)
            5 -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            6 -> matrix.setRotate(90f)
            7 -> { matrix.setRotate(270f); matrix.postScale(-1f, 1f) }
            8 -> matrix.setRotate(270f)
        }
        if (!matrix.isIdentity) { val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true); if (rotated !== bitmap) bitmap.recycle(); bitmap = rotated }
        return Artwork(bitmap = bitmap)
    }
    private fun scheduleFrame() { if (!frameScheduled) { frameScheduled = true; handler.postDelayed(frame, 33) } }
    private fun drawArtwork(): Boolean {
        if (!visible) return false
        val art = artwork ?: return false
        val drawn = drawCanvas { canvas ->
            val width = canvas.width
            val height = canvas.height
            if (width <= 0 || height <= 0) return@drawCanvas
            canvas.drawColor(Color.BLACK)
            val placement = (spec?.placement ?: WallpaperPlacement()).atPage(page, art.width.toFloat() / art.height,
                width.toFloat() / height, spec?.scale ?: WallpaperScale.Fill)
            val frame = placement.frame(art.width.toFloat(),art.height.toFloat(),width.toFloat(),height.toFloat(),spec?.scale ?: WallpaperScale.Fill)
            canvas.save()
            canvas.translate(frame.left,frame.top)
            if (placement.mirror) { canvas.translate(frame.width, 0f); canvas.scale(-1f, 1f) }
            canvas.scale(frame.width/art.width,frame.height/art.height)
            art.bitmap?.let { canvas.drawBitmap(it, 0f, 0f, paint) }
            art.drawable?.let { it.setBounds(0, 0, art.width, art.height); it.draw(canvas) }
            @Suppress("DEPRECATION")
            art.movie?.let { val duration = it.duration().takeIf { value -> value > 0 } ?: 1000; it.setTime(((SystemClock.uptimeMillis() - animationStart) % duration).toInt()); it.draw(canvas, 0f, 0f, paint) }
            canvas.restore()
            val brightness = wallpaperBrightness(spec?.dim ?: 0f, fade, saturation)
            if (brightness < 1f) canvas.drawColor(Color.argb(((1f - brightness) * 255).toInt(), 0, 0, 0))
            if (errorOverlay) drawErrorLabel(canvas)
        }
        if (art.movie != null) scheduleFrame()
        return drawn
    }
    private fun drawCanvas(draw: (Canvas) -> Unit): Boolean {
        val target = holder ?: return false
        if (!target.surface.isValid) return false
        var canvas: Canvas? = null
        var drawn = false
        try {
            if (canvasSurface == null) {
                // Lock a separate Surface handle so the holder can reconnect to EGL for video.
                val parcel = Parcel.obtain()
                try { target.surface.writeToParcel(parcel, 0); parcel.setDataPosition(0); canvasSurface = Surface.CREATOR.createFromParcel(parcel) }
                finally { parcel.recycle() }
            }
            canvas = canvasSurface!!.lockCanvas(null); canvas?.let { draw(it); drawn = true }
        }
        catch (_: RuntimeException) { _state.value = WallpaperRenderState.Failed }
        finally { canvas?.let { try { canvasSurface?.unlockCanvasAndPost(it) } catch (_: RuntimeException) { drawn = false; _state.value = WallpaperRenderState.Failed } } }
        return drawn
    }
    private fun drawErrorLabel(canvas: Canvas) {
        val padding = 16f * context.resources.displayMetrics.density
        val textPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 16f, context.resources.displayMetrics)
        }
        val text = context.getString(R.string.wallpaper_render_error)
        val layout = android.text.StaticLayout.Builder.obtain(text, 0, text.length, textPaint, maxOf(1, (width - 2 * padding).toInt()))
            .setAlignment(android.text.Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build()
        paint.color = Color.BLACK
        canvas.translate(0f, (height - layout.height - padding * 2).coerceAtLeast(0f) / 2f)
        canvas.drawRect(0f, 0f, width.toFloat(), layout.height + padding * 2, paint)
        canvas.save(); canvas.translate(padding, padding); layout.draw(canvas); canvas.restore()
    }
    private fun showError() {
        cancelFadeAnimation()
        waitingForFadeIn = false
        fade = 0f
        _state.value = WallpaperRenderState.Failed
        drawCanvas { it.drawColor(Color.BLACK); drawErrorLabel(it) }
    }
    private fun stopVideo() {
        finishRamp()
        handler.removeCallbacks(verifyFrames)
        player?.let { it.clearVideoSurface(); it.release() }; player = null
        try { videoSurface?.close() } catch (_: RuntimeException) {   }
        videoSurface = null
    }
    private fun stop() {
        parked.remove(this)
        handler.removeCallbacks(pauseHidden)
        retryVideo?.let { handler.removeCallbacks(it) }
        retryVideo = null
        retries = 0
        colorAnimator?.cancel()
        colorAnimator = null
        paint.colorFilter = null
        saturation = 1f
        cancelFadeAnimation()
        waitingForFadeIn = false
        fade = 0f
        generation++
        decoder?.cancel(); decoder = null
        handler.removeCallbacks(frame); frameScheduled = false
        stopVideo()
        canvasSurface?.release(); canvasSurface = null
        artwork?.let { art -> art.drawable?.let { handler.removeCallbacksAndMessages(it) }; art.close() }; artwork = null
        _state.value = WallpaperRenderState.Idle
    }
    private fun checkMain() { check(Looper.myLooper() == Looper.getMainLooper()) }
    override fun close() { checkMain(); if (!closed) { detach(); closed = true; scope.cancel() } }
    @Suppress("DEPRECATION")
    private class Artwork(val frameMillis: Long = 0L, val bitmap: Bitmap? = null, val drawable: Drawable? = null, val movie: Movie? = null) : AutoCloseable {
        val width get() = bitmap?.width ?: drawable?.intrinsicWidth ?: movie!!.width()
        val height get() = bitmap?.height ?: drawable?.intrinsicHeight ?: movie!!.height()
        override fun close() { if (Build.VERSION.SDK_INT >= 28 && drawable is AnimatedImageDrawable) drawable.stop(); drawable?.callback = null; if (drawable is android.graphics.drawable.BitmapDrawable) drawable.bitmap.recycle(); bitmap?.recycle() }
    }
}

internal fun wallpaperBrightness(dim: Float, fade: Float, saturation: Float): Float =
    (1f - dim) * (1f - fade) * (.75f + .25f * saturation)
