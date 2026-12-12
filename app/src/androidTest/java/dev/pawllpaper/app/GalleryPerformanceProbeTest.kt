package dev.pawllpaper.app

import android.graphics.Bitmap
import android.graphics.Color
import android.os.*
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import dev.pawllpaper.core.model.*
import dev.pawllpaper.feature.library.*
import dev.pawllpaper.ui.designsystem.PawllpaperTheme
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.util.Collections

class GalleryPerformanceProbeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @Test fun measureCachedGalleryScroll() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("profile_gallery") == "true")
        Assume.assumeTrue(Build.HARDWARE.contains("ranchu"))
        val root = File(compose.activity.cacheDir, "profile-${System.nanoTime()}").apply { mkdirs() }
        val frames = Collections.synchronizedList(mutableListOf<Long>())
        val handler = HandlerThread("gallery-frame-metrics").apply { start() }
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ -> frames.add(metrics.getMetric(FrameMetrics.TOTAL_DURATION)) }
        try {
            val thumbnails = (0..11).map { index ->
                val file = File(root, "$index.png")
                val bitmap = Bitmap.createBitmap(256,256,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.HSVToColor(floatArrayOf(index*30f,0.5f,0.7f))) }
                try { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { bitmap.recycle() }
                file
            }
            val media = (0..119).map { Wallpaper(WallpaperId("profile-$it"), "Wallpaper ${it+1}", WallpaperKind.Image, thumbnails[it%12].path, thumbnails[it%12].path) }
            compose.setContent { PawllpaperTheme { LibraryScreen(411, galleryCopy, LibraryState(media,false), ImportProgress(), {}, {}) } }
            compose.waitForIdle()
            compose.runOnIdle { compose.activity.window.addOnFrameMetricsAvailableListener(listener, Handler(handler.looper)) }
            repeat(16) { compose.onNodeWithTag("wallpaper-grid").performTouchInput { if (it < 8) swipeUp() else swipeDown() } }
            compose.waitForIdle()
            val values = synchronized(frames) { frames.sorted() }
            assertTrue("No frame metrics collected", values.size >= 20)
            val p95 = values[((values.size-1)*0.95).toInt()] / 1_000_000.0
            val output = "frames=${values.size}, p95_ms=$p95, max_ms=${values.last()/1_000_000.0}, workload=120 items / 12 cached 256px thumbnails, debug emulator"
            InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("gallery_profile",output) })
            assertTrue("UI stalled: $output", p95 < 1000)
        } finally {
            compose.runOnIdle { compose.activity.window.removeOnFrameMetricsAvailableListener(listener) }
            handler.quitSafely(); root.deleteRecursively()
        }
    }
}
