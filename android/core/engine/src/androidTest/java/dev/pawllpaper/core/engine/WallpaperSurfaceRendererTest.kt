package dev.pawllpaper.core.engine

import android.app.Activity
import android.graphics.*
import android.os.*
import android.view.*
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dev.pawllpaper.core.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SurfaceTestActivity : Activity() {
    lateinit var view: SurfaceView
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        view = SurfaceView(this)
        setContentView(view, ViewGroup.LayoutParams(128, 256))
    }
}
class WallpaperSurfaceRendererTest {
    private lateinit var scenario: ActivityScenario<SurfaceTestActivity>
    private lateinit var renderer: WallpaperSurfaceRenderer
    private lateinit var directory: File
    private lateinit var image: File
    private lateinit var video: File
    private lateinit var gif: File
    @Before fun setup() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        directory = File(instrumentation.targetContext.cacheDir, "surface-test-${System.nanoTime()}").apply { mkdirs() }
        image = File(directory, "image")
        val bitmap = Bitmap.createBitmap(128, 96, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.RED)
        canvas.drawRect(0f, 48f, 128f, 96f, Paint().apply { color = Color.BLUE })
        image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }; bitmap.recycle()
        video = File(directory, "video"); gif = File(directory, "gif")
        for ((asset, output) in listOf("framing.mp4" to video, "animated.gif" to gif)) {
            instrumentation.context.assets.open(asset).use { input -> output.outputStream().use { input.copyTo(it) } }
        }
        scenario = ActivityScenario.launch(SurfaceTestActivity::class.java)
        waitSurface()
        scenario.onActivity { renderer = WallpaperSurfaceRenderer(it) }
    }
    @After fun cleanup() {
        scenario.moveToState(Lifecycle.State.RESUMED)
        scenario.onActivity { renderer.close() }
        scenario.close(); directory.deleteRecursively()
    }
    private fun waitSurface() {
        repeat(100) {
            var valid = false
            scenario.onActivity { valid = it.view.holder.surface.isValid && it.view.width == 128 && it.view.height == 256 }
            if (valid) return
            SystemClock.sleep(20)
        }
        error("No test surface")
    }
    private fun show(file: File, kind: WallpaperKind, scale: WallpaperScale, dim: Float = 0f, placement: WallpaperPlacement = WallpaperPlacement()) {
        scenario.onActivity {
            renderer.setVisible(false)
            renderer.attach(it.view.holder, it.view.width, it.view.height, LiveWallpaperSpec(file.name, file.name, kind, file.absolutePath, "", scale, dim = dim, placement = placement))
            renderer.setVisible(true)
        }
        val result = runBlocking { withTimeout(15_000) { renderer.state.first { it == WallpaperRenderState.Ready || it == WallpaperRenderState.Failed } } }
        assertEquals(WallpaperRenderState.Ready, result)
    }
    private fun pixels(): Bitmap {
        repeat(20) {
            val bitmap = Bitmap.createBitmap(128, 256, Bitmap.Config.ARGB_8888)
            val complete = CountDownLatch(1)
            var result = -1
            scenario.onActivity { activity -> PixelCopy.request(activity.view, bitmap, { result = it; complete.countDown() }, Handler(Looper.getMainLooper())) }
            assertTrue(complete.await(3, TimeUnit.SECONDS))
            if (result == PixelCopy.SUCCESS) return bitmap
            bitmap.recycle(); SystemClock.sleep(50)
        }
        error("No rendered buffer")
    }
    @Test fun wakeUsesTheActualBufferEvenWithStaleHalfSizeDimensions() {
        for ((file, kind) in listOf(video to WallpaperKind.Video, image to WallpaperKind.Image)) {
            scenario.onActivity {
                renderer.setVisible(false)
                renderer.attach(it.view.holder, 64, 128, LiveWallpaperSpec(file.name, file.name, kind,
                    file.path, "", WallpaperScale.Fill, placement = WallpaperPlacement(scroll = true)))
                renderer.setVisible(true)
            }
            runBlocking { withTimeout(15_000) { renderer.state.first { it == WallpaperRenderState.Ready } } }
            val bitmap = pixels()
            try {
                assertTrue(Color.red(bitmap.getPixel(110, 20)) > 100)
                assertTrue(Color.blue(bitmap.getPixel(110, 236)) > 100)
            } finally { bitmap.recycle() }
        }
    }

    @Test fun videoStillUsesTheOriginalFrameInsteadOfTheThumbnail() {
        val thumbnail = File(directory, "black.png")
        val black = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        black.eraseColor(Color.BLACK)
        thumbnail.outputStream().use { black.compress(Bitmap.CompressFormat.PNG, 100, it) }
        black.recycle()
        val spec = LiveWallpaperSpec("video", "Video", WallpaperKind.Video, video.path, thumbnail.path)
        scenario.onActivity {
            renderer.attach(it.view.holder, it.view.width, it.view.height, spec, still = true, stillTime = 500L)
            renderer.setVisible(true)
        }
        runBlocking { withTimeout(15_000) { renderer.state.first { it == WallpaperRenderState.Ready } } }
        val bitmap = pixels()
        try {
            val top = bitmap.getPixel(64, 20)
            val bottom = bitmap.getPixel(64, 236)
            assertTrue("Saver should dim red after converting to gray", Color.red(top) in 33..46)
            assertTrue(Color.red(bottom) in 8..18)
            assertTrue(kotlin.math.abs(Color.red(top) - Color.blue(top)) <= 2)
        } finally { bitmap.recycle() }
        scenario.onActivity {
            renderer.configurePlayback(once = false, paused = true)
            renderer.attach(it.view.holder, it.view.width, it.view.height, spec)
        }
        runBlocking { withTimeout(15_000) { renderer.state.first { it == WallpaperRenderState.Ready } } }
        scenario.onActivity { assertEquals(500L, renderer.playbackPosition) }
        val scale = android.provider.Settings.Global.getFloat(
            InstrumentationRegistry.getInstrumentation().targetContext.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f
        )
        if (scale >= .5f) {
            SystemClock.sleep((100 * scale).toLong())
            val sample = pixels()
            val color = sample.getPixel(64, 20)
            sample.recycle()
            val luma = .213f * Color.red(color) + .715f * Color.green(color) + .072f * Color.blue(color)
            assertTrue("Brightness should rise with saturation", luma in 41f..56f)
            assertTrue("Expected partially restored color", Color.red(color) - Color.blue(color) in 1..240)
        }
        SystemClock.sleep((700 * scale).toLong() + 100)
        val restored = pixels()
        try {
            assertTrue(Color.red(restored.getPixel(64, 20)) > 180)
            assertTrue(Color.blue(restored.getPixel(64, 236)) > 180)
        } finally {
            restored.recycle()
        }
        scenario.onActivity { renderer.configurePlayback(once = false, paused = false) }
        SystemClock.sleep(180)
        scenario.onActivity { assertTrue(renderer.playbackPosition > 500L) }
    }

    @Test fun imageAndVideoKeepOrientationAndCorrectFitOrFill() {
        for ((file, kind) in listOf(image to WallpaperKind.Image, video to WallpaperKind.Video)) {
            show(file, kind, WallpaperScale.Fill)
            SystemClock.sleep(100)
            pixels().let {
                assertTrue("Top must stay red for $kind", Color.red(it.getPixel(64, 20)) > 180)
                assertTrue("Bottom must stay blue for $kind", Color.blue(it.getPixel(64, 236)) > 180)
                it.recycle()
            }
            show(file, kind, WallpaperScale.Fit)
            SystemClock.sleep(100)
            pixels().let {
                assertTrue("Fit must letterbox for $kind", Color.red(it.getPixel(64, 20)) < 30 && Color.blue(it.getPixel(64, 20)) < 30)
                assertTrue(Color.red(it.getPixel(64, 110)) > 180)
                assertTrue(Color.blue(it.getPixel(64, 146)) > 180)
                it.recycle()
            }
        }
    }
    @Test fun fadesThroughDarknessWhenSwitchingBetweenImageAndVideo() {
        show(image, WallpaperKind.Image, WallpaperScale.Fill)
        for ((file, kind) in listOf(video to WallpaperKind.Video, image to WallpaperKind.Image)) {
            scenario.onActivity {
                renderer.transitionTo(LiveWallpaperSpec(file.name, file.name, kind, file.absolutePath, ""))
            }
            var darkest = 255
            repeat(8) {
                val bitmap = pixels()
                darkest = minOf(darkest, Color.red(bitmap.getPixel(64, 20)))
                bitmap.recycle()
                SystemClock.sleep(40)
            }
            assertTrue("Transition to $kind should darken the outgoing frame", darkest < 120)
            runBlocking { withTimeout(15_000) { renderer.state.first { it == WallpaperRenderState.Ready } } }
            SystemClock.sleep(450)
            val bitmap = pixels()
            assertTrue("Transition to $kind should restore full brightness", Color.red(bitmap.getPixel(64, 20)) > 180)
            bitmap.recycle()
        }
    }

    @Test fun imageAndVideoDimmingUseTheSameBrightness() {
        for ((file, kind) in listOf(image to WallpaperKind.Image, video to WallpaperKind.Video)) {
            show(file,kind,WallpaperScale.Fill,0.5f)
            SystemClock.sleep(150)
            pixels().let { bitmap ->
                assertTrue("Dimmed red for $kind",Color.red(bitmap.getPixel(64,20)) in 90..160)
                assertTrue("Dimmed blue for $kind",Color.blue(bitmap.getPixel(64,236)) in 90..160)
                bitmap.recycle()
            }
        }
    }
    @Test fun imageAndVideoUseTheSameZoomedTopAndBottomPlacement() {
        for ((file,kind) in listOf(image to WallpaperKind.Image,video to WallpaperKind.Video)) {
            show(file,kind,WallpaperScale.Fill,placement = WallpaperPlacement(2f,.5f,0f))
            SystemClock.sleep(120)
            pixels().let { assertTrue("Top placement for $kind",Color.red(it.getPixel(64,128)) > 180); it.recycle() }
            show(file,kind,WallpaperScale.Fill,placement = WallpaperPlacement(2f,.5f,1f))
            SystemClock.sleep(120)
            pixels().let { assertTrue("Bottom placement for $kind",Color.blue(it.getPixel(64,128)) > 180); it.recycle() }
        }
    }
    @Test fun gifAdvancesAndHiddenRendererStops() {
        show(gif, WallpaperKind.Gif, WallpaperScale.Fill)
        val first = pixels().let { it.getPixel(64, 128).also { _ -> it.recycle() } }
        var changed = false
        repeat(30) {
            SystemClock.sleep(70)
            val color = pixels().let { it.getPixel(64, 128).also { _ -> it.recycle() } }
            if (color != first) changed = true
        }
        assertTrue("GIF must animate", changed)
        scenario.onActivity { renderer.setVisible(false) }
        assertEquals(WallpaperRenderState.Idle, renderer.state.value)
        SystemClock.sleep(400)
        assertEquals(WallpaperRenderState.Idle, renderer.state.value)
        scenario.onActivity { renderer.setVisible(true) }
        runBlocking { withTimeout(15_000) { renderer.state.first { it == WallpaperRenderState.Ready } } }
        pixels().recycle()
    }
    @Test fun fiftyRealSurfaceSwitchesAndSurfaceRecreation() {
        val sources = listOf(image to WallpaperKind.Image, video to WallpaperKind.Video, gif to WallpaperKind.Gif)
        repeat(50) { cycle ->
            val (file, kind) = sources[cycle % sources.size]
            show(file, kind, if (cycle % 2 == 0) WallpaperScale.Fill else WallpaperScale.Fit)
            pixels().recycle()
            scenario.onActivity { renderer.setVisible(false); renderer.detach() }
            assertEquals(WallpaperRenderState.Idle, renderer.state.value)
            if (cycle % 10 == 9) {
                scenario.moveToState(Lifecycle.State.CREATED)
                scenario.moveToState(Lifecycle.State.RESUMED)
                waitSurface()
            }
        }
    }
    @Test fun pageOffsetsAndColorChangesReachTheSurface() {
        val source = Bitmap.createBitmap(128,96,Bitmap.Config.ARGB_8888)
        val canvas = Canvas(source)
        canvas.drawColor(Color.WHITE)
        canvas.drawRect(0f,0f,64f,96f,Paint().apply { color = Color.BLACK })
        image.outputStream().use { source.compress(Bitmap.CompressFormat.PNG,100,it) }
        source.recycle()
        show(image, WallpaperKind.Image, WallpaperScale.Fill, placement = WallpaperPlacement(scroll = true, contrast = .5f))
        scenario.onActivity { renderer.setPage(0f) }
        pixels().let { assertTrue(Color.red(it.getPixel(64,128)) in 55..75); it.recycle() }
        scenario.onActivity { renderer.setPage(1f) }
        pixels().let { assertTrue(Color.red(it.getPixel(64,128)) in 180..200); it.recycle() }
        show(video, WallpaperKind.Video, WallpaperScale.Fill, placement = WallpaperPlacement(saturation = 0f))
        pixels().let {
            val color = it.getPixel(64,20)
            assertTrue(Color.red(color) > 20 && kotlin.math.abs(Color.red(color) - Color.blue(color)) <= 3)
            it.recycle()
        }
    }

    @Test fun startupRecoversWithoutVisibilityChange() {
        val pending = File(directory, "pending.mp4").apply { writeText("not ready") }
        scenario.onActivity {
            renderer.attach(it.view.holder, 128, 256, LiveWallpaperSpec("handoff", "Video", WallpaperKind.Video, pending.absolutePath, ""))
            renderer.setVisible(true)
        }
        SystemClock.sleep(500)
        video.copyTo(pending, overwrite = true)
        runBlocking { withTimeout(7000) { renderer.state.first { it == WallpaperRenderState.Ready } } }
    }
    @Test fun missingSourceReportsFailureAndCanRecover() {
        scenario.onActivity {
            renderer.attach(it.view.holder, 128, 256, LiveWallpaperSpec("bad", "Missing", WallpaperKind.Video, File(directory, "missing").absolutePath, ""))
            renderer.setVisible(true)
        }
        runBlocking { withTimeout(15_000) { renderer.state.first { it == WallpaperRenderState.Failed } } }
        show(image, WallpaperKind.Image, WallpaperScale.Fill)
    }
}
