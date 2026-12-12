package dev.pawllpaper.app

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import dev.pawllpaper.core.model.*
import dev.pawllpaper.feature.livewallpaper.WallpaperSelectionStore
import org.junit.*
import java.io.File

class RotationDeviceProbeTest {
    @Test fun stageFastRotationForSystemPreview() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("stage_rotation") == "true")
        Assume.assumeTrue(Build.FINGERPRINT.contains("generic") || Build.HARDWARE.contains("ranchu"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.filesDir, "rotation-validation").apply { mkdirs() }
        val specs = listOf("red" to Color.RED, "blue" to Color.BLUE).map { (id, color) ->
            val file = File(root, "$id.png")
            val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
            try { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } } finally { bitmap.recycle() }
            LiveWallpaperSpec(id, id, WallpaperKind.Image, file.absolutePath, "")
        }
        WallpaperSelectionStore(context).stageRotation(2, WallpaperRotation(specs, 2000, System.currentTimeMillis()))
    }
}
