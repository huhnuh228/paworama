package dev.pawllpaper.core.engine

import android.animation.ValueAnimator
import android.content.Context
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.graphics.*
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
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
    private var visible = false
    private var closed = false
    private var generation = 0
    private var decoder: Job? = null
    private var player: ExoPlayer? = null
    private var videoSurface: VideoWallpaperSurface? = null
    private var artwork: Artwork? = null
    private var animationStart = 0L
    private var errorOverlay = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var fade = 0f
    private var animator: ValueAnimator? = null
    private var waitingForFadeIn = false
    private var frameScheduled = false
    private val frame = Runnable { frameScheduled = false; drawArtwork() }

    fun attach(holder: SurfaceHolder, width: Int, height: Int, spec: LiveWallpaperSpec?) {
        checkMain(); check(!closed)
        stop()
        this.holder = holder; this.width = width; this.height = height; this.spec = spec
        if (visible) start()
    }
    fun transitionTo(selection: LiveWallpaperSpec?) {
        checkMain()
        fun swap() {
            stop()
            spec = selection
            waitingForFadeIn = true
            fade = 1f
            start()
        }

        if (!visible || holder?.surface?.isValid != true) {
            stop()
            spec = selection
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

    private fun reveal() {
        if (!waitingForFadeIn) return
        waitingForFadeIn = false
        animateFade(0f, 360)
    }

    fun setVisible(visible: Boolean) {
        checkMain()
        if (closed || this.visible == visible) return
        this.visible = visible
        if (visible) start() else stop()
    }
    fun detach() { checkMain(); stop(); holder = null }
    fun redraw() { checkMain(); if (visible && artwork != null) drawArtwork() }
    private fun start() {
        if (closed || !visible || holder?.surface?.isValid != true || width <= 0 || height <= 0) return
        val selection = spec
        if (selection == null) { showError(); return }
        _state.value = WallpaperRenderState.Loading
        errorOverlay = false
        when (selection.kind) {
            WallpaperKind.Video -> startVideo(selection)
            WallpaperKind.Image, WallpaperKind.Gif -> loadArtwork(selection.filePath, selection.kind, false)
            else -> showError()
        }
    }
    private fun startVideo(selection: LiveWallpaperSpec) {
        val expected = generation
        try {
            val surface = VideoWallpaperSurface(
                holder!!.surface, width, height, selection.scale, selection.dim, selection.placement, fade,
                onFirstFrame = {
                    handler.post {
                        if (expected == generation && visible) {
                            _state.value = WallpaperRenderState.Ready
                            reveal()
                        }
                    }
                },
                onError = { handler.post { if (expected == generation && visible) videoFailed() } },
            )
            videoSurface = surface
            val tracks = DefaultTrackSelector(context)
            tracks.parameters = tracks.buildUponParameters().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
            val value = wallpaperPlayerBuilder(context).setTrackSelector(tracks).build()
            player = value
            value.volume = 0f
            value.repeatMode = Player.REPEAT_MODE_ONE
            value.setVideoSurface(surface.inputSurface)
            value.addListener(object : Player.Listener {
                override fun onVideoSizeChanged(size: VideoSize) {
                    if (expected != generation || size.height == 0) return
                    var aspect = size.width * size.pixelWidthHeightRatio / size.height
                    if (size.unappliedRotationDegrees == 90 || size.unappliedRotationDegrees == 270) aspect = 1f / aspect
                    surface.setVideoAspect(aspect)
                }
                override fun onPlayerError(error: PlaybackException) { if (expected == generation && visible) videoFailed() }
            })
            value.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(File(selection.filePath))))
            value.setPlaybackSpeed(selection.speed)
            value.prepare(); value.play()
        } catch (_: RuntimeException) { videoFailed() }
    }
    private fun videoFailed() {
        stopVideo()
        errorOverlay = true
        _state.value = WallpaperRenderState.Failed
        val thumbnail = spec?.thumbnailPath
        if (!thumbnail.isNullOrBlank() && File(thumbnail).isFile) loadArtwork(thumbnail, WallpaperKind.Image, true)
        else showError()
    }
    private fun loadArtwork(path: String, kind: WallpaperKind, error: Boolean) {
        val expected = generation
        decoder?.cancel()
        decoder = scope.launch {
            withContext(artworkDispatcher) {
                try {
                    ensureActive()
                    val decoded = decodeArtwork(File(path), kind)
                    withContext(NonCancellable + Dispatchers.Main.immediate) {
                        if (expected == generation && visible && holder?.surface?.isValid == true && !closed) {
                            artwork = decoded; errorOverlay = error; animationStart = SystemClock.uptimeMillis()
                            decoded.drawable?.let { drawable ->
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
    private fun decodeArtwork(file: File, kind: WallpaperKind): Artwork {
        if (Build.VERSION.SDK_INT >= 28) {
            val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val factor = minOf(1f, 2048f / maxOf(info.size.width, info.size.height))
                decoder.setTargetSize(maxOf(1, (info.size.width * factor).toInt()), maxOf(1, (info.size.height * factor).toInt()))
            }
            return Artwork(drawable = drawable)
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0)
        if (kind == WallpaperKind.Gif) {
            require(file.length() <= 8L * 1024 * 1024 && bounds.outWidth.toLong() * bounds.outHeight <= 2_000_000)
            return Artwork(movie = Movie.decodeFile(file.absolutePath) ?: throw IOException("Invalid GIF"))
        }
        val options = BitmapFactory.Options().apply { inSampleSize = 1 }
        while (maxOf(bounds.outWidth, bounds.outHeight) / options.inSampleSize > 2048) options.inSampleSize *= 2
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
            canvas.drawColor(Color.BLACK)
            val frame = (spec?.placement ?: WallpaperPlacement()).frame(art.width.toFloat(),art.height.toFloat(),width.toFloat(),height.toFloat(),spec?.scale ?: WallpaperScale.Fill)
            canvas.save()
            canvas.translate(frame.left,frame.top)
            canvas.scale(frame.width/art.width,frame.height/art.height)
            art.bitmap?.let { canvas.drawBitmap(it, 0f, 0f, paint) }
            art.drawable?.let { it.setBounds(0, 0, art.width, art.height); it.draw(canvas) }
            @Suppress("DEPRECATION")
            art.movie?.let { val duration = it.duration().takeIf { value -> value > 0 } ?: 1000; it.setTime(((SystemClock.uptimeMillis() - animationStart) % duration).toInt()); it.draw(canvas, 0f, 0f) }
            canvas.restore()
            val dim = spec?.dim ?: 0f
            if (dim > 0) canvas.drawColor(Color.argb((dim * 255).toInt(), 0, 0, 0))
            if (errorOverlay) drawErrorLabel(canvas)
            if (fade > 0) canvas.drawColor(Color.argb((fade * 255).toInt(), 0, 0, 0))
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
            color = Color.WHITE; textSize = 16f * context.resources.displayMetrics.scaledDensity
        }
        val text = context.getString(R.string.wallpaper_render_error)
        val layout = android.text.StaticLayout.Builder.obtain(text, 0, text.length, textPaint, maxOf(1, (width - 2 * padding).toInt()))
            .setAlignment(android.text.Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build()
        paint.color = Color.BLACK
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
        player?.let { it.clearVideoSurface(); it.release() }; player = null
        try { videoSurface?.close() } catch (_: RuntimeException) {   }
        videoSurface = null
    }
    private fun stop() {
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
    private class Artwork(val bitmap: Bitmap? = null, val drawable: Drawable? = null, val movie: Movie? = null) : AutoCloseable {
        val width get() = bitmap?.width ?: drawable?.intrinsicWidth ?: movie!!.width()
        val height get() = bitmap?.height ?: drawable?.intrinsicHeight ?: movie!!.height()
        override fun close() { if (Build.VERSION.SDK_INT >= 28 && drawable is AnimatedImageDrawable) drawable.stop(); drawable?.callback = null; if (drawable is android.graphics.drawable.BitmapDrawable) drawable.bitmap.recycle(); bitmap?.recycle() }
    }
    companion object {
        @OptIn(ExperimentalCoroutinesApi::class)
        private val artworkDispatcher = Dispatchers.IO.limitedParallelism(1)
    }
}
