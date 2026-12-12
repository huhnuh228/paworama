package dev.pawllpaper.core.engine

import android.graphics.SurfaceTexture
import android.opengl.*
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import dev.pawllpaper.core.model.WallpaperScale
import dev.pawllpaper.core.model.WallpaperPlacement
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

internal class VideoWallpaperSurface(
    output: Surface, private val width: Int, private val height: Int,
    private val scale: WallpaperScale, private val dim: Float, private val placement: WallpaperPlacement,
    initialFade: Float, private val onFirstFrame: () -> Unit, private val onError: () -> Unit,
) : AutoCloseable {
    private val thread = HandlerThread("Wallpaper GL").apply { start() }
    private val handler = Handler(thread.looper)
    private var display = EGL14.EGL_NO_DISPLAY
    private var context = EGL14.EGL_NO_CONTEXT
    private var window = EGL14.EGL_NO_SURFACE
    private var texture = 0
    private var program = 0
    private var closed = false
    private val closeRequested = java.util.concurrent.atomic.AtomicBoolean(false)
    private var videoAspect = 16f / 9f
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
    private var hasFrame = false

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
                    varying vec2 vUv;
                    void main() { gl_Position = vec4(aPosition * uScale + uOffset, 0.0, 1.0);
                        vUv = (uMatrix * vec4(aUv, 0.0, 1.0)).xy; }
                """.trimIndent())
                val fragment = shader(GLES20.GL_FRAGMENT_SHADER, """
                    #extension GL_OES_EGL_image_external : require
                    precision mediump float; varying vec2 vUv; uniform samplerExternalOES uTexture; uniform float uDim;
                    void main() { vec4 color = texture2D(uTexture, vUv); gl_FragColor = vec4(color.rgb * (1.0 - uDim), color.a); }
                """.trimIndent())
                program = GLES20.glCreateProgram()
                GLES20.glAttachShader(program, vertex); GLES20.glAttachShader(program, fragment)
                GLES20.glLinkProgram(program)
                val linked = IntArray(1); GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0)
                GLES20.glDeleteShader(vertex); GLES20.glDeleteShader(fragment)
                check(linked[0] != 0)
                textureSource = SurfaceTexture(texture)
                inputSurface = Surface(textureSource)
                textureSource.setOnFrameAvailableListener({
                    if (!closed) drawSafely(updateFrame = true)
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
    fun setVideoAspect(aspect: Float) { handler.post { videoAspect = aspect.coerceIn(0.1f, 10f) } }
    private fun shader(type: Int, source: String): Int {
        val id = GLES20.glCreateShader(type)
        GLES20.glShaderSource(id, source); GLES20.glCompileShader(id)
        val result = IntArray(1); GLES20.glGetShaderiv(id, GLES20.GL_COMPILE_STATUS, result, 0)
        if (result[0] == 0) { GLES20.glDeleteShader(id); error("Wallpaper shader compilation failed") }
        return id
    }
    fun setFade(value: Float) {
        handler.post {
            if (!closed) {
                fade = value
                if (hasFrame) drawSafely(updateFrame = false)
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

    private fun draw(updateFrame: Boolean) {
        if (updateFrame) {
            textureSource.updateTexImage()
            textureSource.getTransformMatrix(matrix)
            hasFrame = true
        }
        val frame = placement.frame(videoAspect,1f,width.toFloat(),height.toFloat(),scale)
        val scaleX = frame.width/width; val scaleY = frame.height/height
        GLES20.glViewport(0, 0, width, height)
        GLES20.glClearColor(0f, 0f, 0f, 1f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(program)
        val position = GLES20.glGetAttribLocation(program, "aPosition")
        val uv = GLES20.glGetAttribLocation(program, "aUv")
        GLES20.glEnableVertexAttribArray(position); GLES20.glEnableVertexAttribArray(uv)
        GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, vertices)
        GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, 0, coordinates)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uMatrix"), 1, false, matrix, 0)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "uOffset"), 2f*(frame.left+frame.width/2)/width-1f,1f-2f*(frame.top+frame.height/2)/height)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "uScale"), scaleX, scaleY)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTexture"), 0)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uDim"), 1f - (1f - dim) * (1f - fade))
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        check(EGL14.eglSwapBuffers(display, window))
    }
    private fun destroy() {
        closed = true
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
