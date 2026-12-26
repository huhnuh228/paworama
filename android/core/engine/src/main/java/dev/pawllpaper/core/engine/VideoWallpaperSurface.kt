package dev.pawllpaper.core.engine

import android.graphics.SurfaceTexture
import android.opengl.*
import android.os.Handler
import android.os.HandlerThread
import android.view.Choreographer
import android.view.Surface
import dev.pawllpaper.core.model.WallpaperScale
import dev.pawllpaper.core.model.WallpaperPlacement
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

internal class VideoWallpaperSurface(
    output: Surface, width: Int, height: Int,
    private val scale: WallpaperScale, private val dim: Float, private val placement: WallpaperPlacement,
    initialFade: Float, initialSaturation: Float, private val onFirstFrame: () -> Unit,
    private val onLateResume: (Long) -> Unit, private val onError: () -> Unit,
) : AutoCloseable {
    private val thread = HandlerThread("Wallpaper GL", android.os.Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)
    private var display = EGL14.EGL_NO_DISPLAY
    private var context = EGL14.EGL_NO_CONTEXT
    private var window = EGL14.EGL_NO_SURFACE
    private var texture = 0
    private var program = 0
    @Volatile private var closed = false
    val usable get() = !closed && !closeRequested.get()
    @Volatile var lastFrameAt = 0L
        private set
    @Volatile var resumeAt = 0L
    private val closeRequested = java.util.concurrent.atomic.AtomicBoolean(false)
    private var videoAspect = 0f
    private lateinit var textureSource: SurfaceTexture
    lateinit var inputSurface: Surface
        private set
    private val matrix = FloatArray(16)
    private val vertices = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0)
    }
    private val coordinates = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)); position(0)
    }
    private var fade = initialFade
    private var saturation = initialSaturation
    private var sampleStart = 0L
    private var sampleX = 0f
    private var cropShift = 0f
    private var cropX = 0f
    private var frameCount = 0
    private var maxGap = 0L
    private var slowFrames = 0
    private var hasFrame = false
    private var matrixLocation = 0
    private var toneLocation = 0
    private var gradeLocation = 0
    private var scaleLocation = 0
    private var offsetLocation = 0
    private var viewportWidth = width
    private var viewportHeight = height
    private val dimensions = IntArray(2)
    private var resizeChecks = 4
    private var geometryDirty = true
    private var toneDirty = true
    private var newFrame = false
    private var scheduled = false
    private lateinit var clock: Choreographer
    private val render = Choreographer.FrameCallback { frameTime ->
        scheduled = false
        if (!closed && !closeRequested.get()) {
            advancePage(frameTime)
            drawSafely(newFrame)
            newFrame = false
            if (page != targetPage) requestDraw()
        }
    }

    // Decoder and animator callbacks can arrive in the same refresh. Present only the latest pair.
    private fun requestDraw() {
        if (videoAspect == 0f || scheduled || closed || closeRequested.get() || (!hasFrame && !newFrame)) return
        scheduled = true
        clock.postFrameCallback(render)
    }

    init {
        val ready = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        handler.post {
            try {
                display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
                check(display != EGL14.EGL_NO_DISPLAY)
                val version = IntArray(2)
                check(EGL14.eglInitialize(display, version, 0, version, 1))
                val configs = arrayOfNulls<EGLConfig>(1)
                val count = IntArray(1)
                check(EGL14.eglChooseConfig(display, intArrayOf(
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                    EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE,
                ), 0, configs, 0, 1, count, 0) && count[0] > 0)
                val config = configs[0]!!
                context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
                window = EGL14.eglCreateWindowSurface(display, config, output, intArrayOf(EGL14.EGL_NONE), 0)
                check(window != EGL14.EGL_NO_SURFACE && context != EGL14.EGL_NO_CONTEXT)
                check(EGL14.eglMakeCurrent(display, window, window, context))
                val ids = IntArray(1)
                GLES20.glGenTextures(1, ids, 0); texture = ids[0]
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                val vertex = shader(GLES20.GL_VERTEX_SHADER, """
                    attribute vec2 aPosition; attribute vec2 aUv;
                    uniform mat4 uMatrix; uniform vec2 uOffset; uniform vec2 uScale;
                    varying highp vec2 vUv;
                    void main() { gl_Position = vec4(aPosition * uScale + uOffset, 0.0, 1.0);
                        vUv = (uMatrix * vec4(aUv, 0.0, 1.0)).xy; }
                """.trimIndent())
                val fragment = shader(GLES20.GL_FRAGMENT_SHADER, """
                    #extension GL_OES_EGL_image_external : require
                    precision mediump float; varying highp vec2 vUv; uniform samplerExternalOES uTexture; uniform vec2 uTone; uniform vec2 uGrade;
                    void main() {
                        vec4 color = texture2D(uTexture, vUv);
                        float gray = dot(color.rgb, vec3(0.213, 0.715, 0.072));
                        vec3 graded = (mix(vec3(gray), color.rgb, uTone.y) - 0.5) * uGrade.x + 0.5;
                        gl_FragColor = vec4((graded + vec3(uGrade.y, 0.0, -uGrade.y)) * uTone.x, color.a);
                    }
                """.trimIndent())
                program = GLES20.glCreateProgram()
                GLES20.glAttachShader(program, vertex); GLES20.glAttachShader(program, fragment)
                GLES20.glLinkProgram(program)
                val linked = IntArray(1); GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0)
                GLES20.glDeleteShader(vertex); GLES20.glDeleteShader(fragment)
                check(linked[0] != 0)
                clock = Choreographer.getInstance()
                GLES20.glUseProgram(program)
                GLES20.glViewport(0, 0, width, height)
                GLES20.glClearColor(0f, 0f, 0f, 1f)
                val position = GLES20.glGetAttribLocation(program, "aPosition")
                val uv = GLES20.glGetAttribLocation(program, "aUv")
                GLES20.glEnableVertexAttribArray(position)
                GLES20.glEnableVertexAttribArray(uv)
                GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, vertices)
                GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, 0, coordinates)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTexture"), 0)
                matrixLocation = GLES20.glGetUniformLocation(program, "uMatrix")
                gradeLocation = GLES20.glGetUniformLocation(program, "uGrade")
                toneLocation = GLES20.glGetUniformLocation(program, "uTone")
                offsetLocation = GLES20.glGetUniformLocation(program, "uOffset")
                scaleLocation = GLES20.glGetUniformLocation(program, "uScale")
                textureSource = SurfaceTexture(texture)
                inputSurface = Surface(textureSource)
                textureSource.setOnFrameAvailableListener({
                    // Size and frame callbacks arrive independently. Never show a guessed crop.
                    newFrame = true
                    requestDraw()
                }, handler)
            } catch (error: RuntimeException) { failure.set(error); destroy(); thread.quitSafely() }
            finally { ready.countDown() }
        }
        if (!ready.await(3, TimeUnit.SECONDS)) {
            handler.post { destroy(); thread.quitSafely() }
            error("EGL initialization timed out")
        }
        failure.get()?.let { throw IllegalStateException("Cannot create wallpaper surface", it) }
    }
    private var page: Float? = null
    private var targetPage: Float? = null
    private var previousDraw = 0L

    private fun advancePage(frameTime: Long) {
        val elapsed = (frameTime - previousDraw).coerceIn(0L, 50_000_000L)
        previousDraw = frameTime
        val target = targetPage ?: return
        val current = page ?: return
        if (target == current) return
        // Offsets can arrive in bursts. Follow the latest one on vsync without overshooting.
        val next = target + (current - target) * kotlin.math.exp(-elapsed / 20_000_000.0).toFloat()
        page = if (kotlin.math.abs(target - next) < .0001f) target else next
        geometryDirty = true
    }

    fun setPage(offset: Float?) {
        if (!placement.scroll) return
        handler.post {
            if (!closed && targetPage != offset) {
                targetPage = offset
                if (page == null || offset == null || !hasFrame) {
                    page = offset
                    geometryDirty = true
                }
                requestDraw()
            }
        }
    }

    fun setVideoAspect(aspect: Float) {
        handler.post {
            if (!aspect.isFinite() || aspect <= 0f || closed) return@post
            videoAspect = aspect.coerceIn(0.1f, 10f)
            geometryDirty = true
            requestDraw()
        }
    }
    private fun shader(type: Int, source: String): Int {
        val id = GLES20.glCreateShader(type)
        GLES20.glShaderSource(id, source); GLES20.glCompileShader(id)
        val result = IntArray(1); GLES20.glGetShaderiv(id, GLES20.GL_COMPILE_STATUS, result, 0)
        if (result[0] == 0) { GLES20.glDeleteShader(id); error("Wallpaper shader compilation failed") }
        return id
    }
    fun setSaturation(value: Float) {
        handler.post {
            if (!closed) {
                saturation = value
                toneDirty = true
                requestDraw()
            }
        }
    }

    fun setFade(value: Float) {
        handler.post {
            if (!closed) {
                fade = value
                toneDirty = true
                requestDraw()
            }
        }
    }

    private fun drawSafely(updateFrame: Boolean) {
        try {
            val first = !hasFrame
            draw(updateFrame)
            if (first) onFirstFrame()
        } catch (_: RuntimeException) {
            closed = true
            onError()
        }
    }

    fun redraw() {
        handler.post {
            if (!usable) return@post
            resizeChecks = 4
            requestDraw()
        }
    }

    private fun refreshViewport(): Boolean {
        if (!EGL14.eglQuerySurface(display, window, EGL14.EGL_WIDTH, dimensions, 0) ||
            !EGL14.eglQuerySurface(display, window, EGL14.EGL_HEIGHT, dimensions, 1)) return false
        val w = dimensions[0]
        val h = dimensions[1]
        if (w <= 0 || h <= 0 || (w == viewportWidth && h == viewportHeight)) return false
        viewportWidth = w
        viewportHeight = h
        GLES20.glViewport(0, 0, w, h)
        geometryDirty = true
        return true
    }

    private fun draw(updateFrame: Boolean) {
        if (resizeChecks > 0) refreshViewport()
        if (updateFrame) {
            textureSource.updateTexImage()
            textureSource.getTransformMatrix(matrix)
            GLES20.glUniformMatrix4fv(matrixLocation, 1, false, matrix, 0)
            hasFrame = true
        }
        if (geometryDirty) {
            val width = viewportWidth
            val height = viewportHeight
            val frame = placement.atPage(page, videoAspect, width.toFloat() / height, scale).frame(videoAspect, 1f, width.toFloat(), height.toFloat(), scale)
            cropX = frame.left
            if (sampleStart != 0L) cropShift = maxOf(cropShift, kotlin.math.abs(cropX - sampleX))
            GLES20.glUniform2f(offsetLocation, 2f * (frame.left + frame.width / 2) / width - 1f,
                1f - 2f * (frame.top + frame.height / 2) / height)
            GLES20.glUniform2f(scaleLocation, (if (placement.mirror) -frame.width else frame.width) / width, frame.height / height)
            geometryDirty = false
        }
        if (toneDirty) {
            val brightness = wallpaperBrightness(dim, fade, saturation)
            GLES20.glUniform2f(gradeLocation, placement.contrast, placement.warmth * 0.12f * saturation)
            GLES20.glUniform2f(toneLocation, brightness, saturation * placement.saturation)
            toneDirty = false
        }
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        check(EGL14.eglSwapBuffers(display, window))
        // On wake the window can adopt its new buffer size only after the first swap.
        if (resizeChecks > 0) {
            resizeChecks--
            if (refreshViewport()) requestDraw()
        }
        if (updateFrame) {
            val previous = lastFrameAt
            lastFrameAt = android.os.SystemClock.uptimeMillis()
            val resume = resumeAt
            if (resume > 0 && lastFrameAt >= resume) {
                resumeAt = 0L
                if (previous != 0L && lastFrameAt - resume >= 120L) onLateResume(resume)
                sampleX = cropX
                cropShift = 0f
                sampleStart = lastFrameAt
                frameCount = 0
                maxGap = 0L
                slowFrames = 0
                android.util.Log.d("PawPlayback", "frame after resume ms=" + (lastFrameAt - resume))
            } else if (sampleStart != 0L) {
                val gap = lastFrameAt - previous
                maxGap = maxOf(maxGap, gap)
                if (gap > 40) slowFrames++
                frameCount++
                if (lastFrameAt - sampleStart >= 3000) {
                    android.util.Log.d("PawPlayback", "resume frames=$frameCount maxGapMs=$maxGap over40ms=$slowFrames cropShiftPx=$cropShift")
                    sampleStart = 0
                }
            }
        }
    }
    private fun destroy() {
        closed = true
        if (scheduled) clock.removeFrameCallback(render)
        if (::inputSurface.isInitialized) inputSurface.release()
        if (::textureSource.isInitialized) { textureSource.setOnFrameAvailableListener(null); textureSource.release() }
        if (program != 0) GLES20.glDeleteProgram(program)
        if (texture != 0) GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread(); EGL14.eglTerminate(display)
        }
    }
    override fun close() {
        if (!closeRequested.compareAndSet(false, true)) return
        val done = CountDownLatch(1)
        handler.post { try { destroy() } finally { thread.quitSafely(); done.countDown() } }
        check(done.await(2, TimeUnit.SECONDS)) { "EGL teardown timed out" }
    }
}
