package dev.pawllpaper.app

import android.app.WallpaperManager
import android.content.ComponentName
import androidx.test.platform.app.InstrumentationRegistry
import dev.pawllpaper.core.model.*
import dev.pawllpaper.feature.livewallpaper.*
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import java.io.File

class WallpaperApplyControllerTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var preferencesName: String
    private lateinit var file: File
    @Before fun setup() {
        preferencesName = "wallpaper-selection-test-${System.nanoTime()}"
        file = File.createTempFile("wallpaper-selection-", "", context.cacheDir).apply { writeText("test fixture") }
    }
    @After fun cleanup() { context.deleteSharedPreferences(preferencesName); file.delete() }
    @Test fun previewUsesFreeComponentAndDoesNotMutateActiveHomeOrLock() = runBlocking {
        val store = WallpaperSelectionStore(context, preferencesName)
        fun spec(id: String) = LiveWallpaperSpec(id, id, WallpaperKind.Image, file.absolutePath, "")
        store.stage(0, spec("home")); store.stage(1, spec("lock"))
        val active = mutableSetOf(ComponentName(context, PawllpaperServiceA::class.java), ComponentName(context, PawllpaperServiceB::class.java))
        val controller = WallpaperApplyController(context, store) { active.toSet() }
        val wallpaper = Wallpaper(WallpaperId("candidate"), "Candidate", WallpaperKind.Image, file.absolutePath)
        val intent = controller.prepare(wallpaper, WallpaperScale.Fit, 0.5f)
        assertEquals(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER, intent.action)
        @Suppress("DEPRECATION")
        val component = intent.getParcelableExtra<ComponentName>(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT)!!
        assertEquals(controller.component(2), component)
        assertEquals("home", store.read(0)!!.id); assertEquals("lock", store.read(1)!!.id)
        assertFalse(controller.isApplied(component))
        val restored = WallpaperSelectionStore(context, preferencesName).read(2)!!
        assertEquals("candidate", restored.id); assertEquals(WallpaperScale.Fit, restored.scale); assertEquals(0.5f, restored.speed, 0f)
        assertEquals(setOf(controller.component(0), controller.component(1)), active)
        active.clear(); active += component
        assertTrue(controller.isApplied(component))
        controller.finish(component)
    }
    @Test fun simultaneousPreviewCannotOverwriteReservedComponent() = runBlocking {
        val store = WallpaperSelectionStore(context, preferencesName)
        val active = setOf(ComponentName(context, PawllpaperServiceA::class.java), ComponentName(context, PawllpaperServiceB::class.java))
        val first = WallpaperApplyController(context, store) { active }
        val second = WallpaperApplyController(context, store) { active }
        val wallpaper = Wallpaper(WallpaperId("first"), "First", WallpaperKind.Image, file.absolutePath)
        val intent = first.prepare(wallpaper, WallpaperScale.Fill, 1f)
        @Suppress("DEPRECATION")
        val component = intent.getParcelableExtra<ComponentName>(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT)!!
        try {
            try { second.prepare(wallpaper.copy(id = WallpaperId("second")), WallpaperScale.Fit, 1f); fail("Reserved preview must not be overwritten") }
            catch (_: IllegalStateException) { }
            assertEquals("first", store.read(2)!!.id)
        } finally { first.finish(component) }
        second.prepare(wallpaper.copy(id = WallpaperId("second")), WallpaperScale.Fit, 1f)
        assertEquals("second", store.read(2)!!.id)
        second.finish(component)
    }
    @Test fun rotationPreviewAndNextCannotMutateOtherScreenOrPendingPreview() = runBlocking {
        val store = WallpaperSelectionStore(context, preferencesName)
        fun spec(id: String) = LiveWallpaperSpec(id, id, WallpaperKind.Image, file.absolutePath, "")
        val timeline = WallpaperRotation(listOf(spec("first"), spec("second")), 60_000, 1000)
        store.stageRotation(0, timeline); store.stage(1, spec("lock"))
        val active = setOf(ComponentName(context, PawllpaperServiceA::class.java), ComponentName(context, PawllpaperServiceB::class.java))
        val controller = WallpaperApplyController(context, store) { active }
        val intent = controller.prepareRotation(listOf(spec("preview-a"), spec("preview-b")), 300, false)
        @Suppress("DEPRECATION") val component = intent.getParcelableExtra<ComponentName>(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT)!!
        try {
            assertEquals(controller.component(2), component)
            assertEquals(listOf("first", "second"), store.rotation(0)!!.items.map { it.id })
            assertEquals("lock", store.read(1)!!.id)
            assertTrue(controller.next()); assertEquals(1, store.offset(0)); assertEquals(0, store.offset(2))
            assertEquals(listOf("preview-a", "preview-b"), WallpaperSelectionStore(context, preferencesName).rotation(2)!!.items.map { it.id })
        } finally { controller.finish(component) }
        store.stage(2, spec("single")); assertNull(store.rotation(2))
    }
    @Test fun shuffleTileNeverRepeatsOrChangesOtherSlots() = runBlocking {
        val store = WallpaperSelectionStore(context, preferencesName)
        val items = List(6) { LiveWallpaperSpec("$it", "Photo $it", WallpaperKind.Image, file.path, "") }
        val rotation = WallpaperRotation(items, 60_000, 1000)
        repeat(3) { store.stageRotation(it, rotation) }
        val controller = WallpaperApplyController(context, store) {
            setOf(ComponentName(context, PawllpaperServiceA::class.java), ComponentName(context, PawllpaperServiceB::class.java))
        }
        repeat(12) {
            val previous = store.offset(0)
            assertTrue(controller.shuffleOnce(0))
            assertNotEquals(previous, store.offset(0))
        }
        assertEquals(0, store.offset(1))
        assertEquals(0, store.offset(2))
        assertEquals(rotation, store.rotation(0))
        assertFalse(controller.shuffleOnce(2))
    }

    @Test fun adjustsActiveRotationWithoutResettingItsProgress() = runBlocking {
        val store = WallpaperSelectionStore(context, preferencesName)
        val first = LiveWallpaperSpec("first", "First", WallpaperKind.Image, file.path, "")
        val second = first.copy(id = "second")
        val timeline = WallpaperRotation(listOf(first, second), 60_000, 1000, fade = true,
            trigger = RotationTrigger.ScreenWake)
        store.stageRotation(0, timeline)
        store.stageRotation(1, timeline)
        store.advance(setOf(0))
        store.setPaused(setOf(0), true, 2000)
        val active = ComponentName(context, PawllpaperServiceA::class.java)
        WallpaperApplyController(context, store) { setOf(active) }.updateRotationControls("first",
            WallpaperControls(scale = WallpaperScale.Fit, dim = 0.3f, placement = WallpaperPlacement(1.3f)))
        val updated = store.rotation(0)!!
        assertEquals(timeline.copy(items = listOf(first.copy(scale = WallpaperScale.Fit,
            dim = 0.3f, placement = WallpaperPlacement(1.3f)), second)), updated)
        assertEquals(updated.items.first(), store.read(0))
        assertEquals(timeline, store.rotation(1))
        assertEquals(1, store.offset(0))
        assertEquals(2000L, store.pausedAt(0))
    }

    @Test fun screenWakeAdvancesOnceAndHonorsPauseAndBatteryHold() {
        val store = WallpaperSelectionStore(context, preferencesName)
        val restored = WallpaperSelectionStore(context, preferencesName)
        val item = LiveWallpaperSpec("first", "First", WallpaperKind.Image, file.path, "")
        val timeline = WallpaperRotation(listOf(item, item.copy(id = "second")), 60_000, 1000,
            fade = true, trigger = RotationTrigger.ScreenWake)
        store.stageRotation(0, timeline)
        store.stageRotation(1, timeline.copy(trigger = RotationTrigger.Manual))
        assertEquals(timeline, restored.rotation(0))
        store.onScreenState(0, awake = true, hold = false)
        assertEquals(0, restored.offset(0))
        store.onScreenState(0, awake = false, hold = false)
        restored.onScreenState(0, awake = true, hold = false)
        store.onScreenState(0, awake = true, hold = false)
        assertEquals(1, restored.offset(0))
        store.onScreenState(0, awake = false, hold = false)
        store.onScreenState(0, awake = true, hold = true)
        assertEquals(1, restored.offset(0))
        store.setPaused(setOf(0), true)
        store.onScreenState(0, awake = false, hold = false)
        store.onScreenState(0, awake = true, hold = false)
        assertEquals(1, restored.offset(0))
        store.onScreenState(1, awake = false, hold = false)
        store.onScreenState(1, awake = true, hold = false)
        assertEquals(0, restored.offset(1))
    }

    @Test fun lastWallpaperShortcutStagesFreshPreviewWithoutReplacingAppliedSnapshot() = runBlocking {
        val store = WallpaperSelectionStore(context, preferencesName)
        val item = LiveWallpaperSpec("last", "Last", WallpaperKind.Image, file.absolutePath, "", WallpaperScale.Fit, 0.5f)
        val rotation = WallpaperRotation(listOf(item, item.copy(id = "other")), 60_000, 1000)
        store.stageRotation(0, rotation); store.markServing(0)
        val controller = WallpaperApplyController(context, store) { setOf(ComponentName(context, PawllpaperServiceA::class.java)) }
        val intent = controller.prepareLast()
        @Suppress("DEPRECATION") val component = intent.getParcelableExtra<ComponentName>(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT)!!
        try {
            assertNotEquals(controller.component(0), component)
            assertEquals(rotation, store.rotation(0))
            val staged = store.rotation(if (component == controller.component(1)) 1 else 2)!!
            assertEquals(rotation.items, staged.items); assertTrue(staged.startedAt > rotation.startedAt)
        } finally { controller.finish(component) }
    }
    @Test fun pauseResumePreviousAndRestartPreserveProgressAndOtherSlots() = runBlocking {
        val store = WallpaperSelectionStore(context, preferencesName)
        val item = LiveWallpaperSpec("first", "First", WallpaperKind.Image, file.path, "", dim = 0.4f)
        store.stageRotation(0, WallpaperRotation(listOf(item, item.copy(id = "second")),60_000,1000))
        store.stageRotation(1, WallpaperRotation(listOf(item),60_000,1000))
        assertTrue(store.setPaused(setOf(0),true,61_500))
        assertEquals(61_500L, WallpaperSelectionStore(context,preferencesName).pausedAt(0))
        assertNull(store.pausedAt(1))
        assertTrue(store.advance(setOf(0),-1))
        val before = store.rotation(0)!!.indexAt(store.pausedAt(0)!!,store.offset(0))
        assertTrue(store.setPaused(setOf(0),false,181_500))
        assertNull(store.pausedAt(0))
        val resumed = store.rotation(0)!!
        assertEquals(before,resumed.indexAt(181_500,store.offset(0)))
        assertEquals(59_500L,resumed.delayUntilNext(181_500))
        assertEquals(0.4f,resumed.items.first().dim,0f)
        assertEquals(1000L,store.rotation(1)!!.startedAt)
        store.setPaused(setOf(0),true,182_000)
        store.stage(0,item); assertNull(store.pausedAt(0)); assertNull(store.rotation(0))
    }
    @Test fun deletionRejectsAppliedAndReservedAssetsAndAllowsUnusedOnes() = runBlocking {
        val store = WallpaperSelectionStore(context,preferencesName)
        val applied = LiveWallpaperSpec("used","Used",WallpaperKind.Image,file.path,"")
        store.stage(0,applied)
        val controller = WallpaperApplyController(context,store) { setOf(ComponentName(context,PawllpaperServiceA::class.java)) }
        var deleted = false
        try { controller.deleteUnused("used") { deleted = true }; fail("Applied file deletion allowed") } catch (_: WallpaperInUseException) { }
        assertFalse(deleted)
        val preview = controller.prepare(Wallpaper(WallpaperId("preview"),"Preview",WallpaperKind.Image,file.path),WallpaperScale.Fill,1f)
        @Suppress("DEPRECATION") val component = preview.getParcelableExtra<ComponentName>(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT)!!
        try {
            try { controller.deleteUnused("preview") { deleted = true }; fail("Preview file deletion allowed") } catch (_: WallpaperInUseException) { }
            assertFalse(deleted)
        } finally { controller.finish(component) }
        controller.deleteUnused("preview") { deleted = true }; assertTrue(deleted)
    }
    @Test fun missingOrUnsupportedMediaCannotBeStaged() {
        val store = WallpaperSelectionStore(context, preferencesName)
        try { store.stage(0, LiveWallpaperSpec("bad", "Bad", WallpaperKind.Scene, file.absolutePath, "")); fail("Scene must be rejected") } catch (_: IllegalArgumentException) { }
        file.delete()
        try { store.stage(0, LiveWallpaperSpec("missing", "Missing", WallpaperKind.Image, file.absolutePath, "")); fail("Missing file must be rejected") } catch (_: IllegalArgumentException) { }
        assertNull(store.read(0))
    }
}
