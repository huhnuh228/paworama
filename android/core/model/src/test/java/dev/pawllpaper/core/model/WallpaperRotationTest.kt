package dev.pawllpaper.core.model

import org.junit.Test
import org.junit.Assert.*

class WallpaperRotationTest {
    private val items = listOf("a", "b", "c").map { LiveWallpaperSpec(it, it, WallpaperKind.Image, "/$it", "") }
    @Test fun clockAndManualAdvanceAreStableAcrossRecreation() {
        val first = WallpaperRotation(items, 60_000, 1_000_000)
        assertEquals(0, first.indexAt(1_000_000)); assertEquals(0, first.indexAt(1_059_999)); assertEquals(1, first.indexAt(1_060_000))
        assertEquals(0, first.indexAt(1_180_000)); assertEquals(2, first.indexAt(1_060_000, 1))
        val restored = first.copy(items = items.toList())
        assertEquals(first.indexAt(2_000_000, 2), restored.indexAt(2_000_000, 2))
    }
    @Test fun visibilityResumeCatchesUpAndSchedulingNeverBusyLoops() {
        val timeline = WallpaperRotation(items, 60_000, 1_000_000)
        assertEquals(60_000, timeline.delayUntilNext(1_000_000)); assertEquals(1, timeline.delayUntilNext(1_059_999))
        assertEquals(60_000, timeline.delayUntilNext(1_060_000)); assertEquals(0, timeline.indexAt(0))
        assertEquals(1, timeline.indexAt(1_600_000))
        assertEquals(2, timeline.indexAt(1_000_000, -1))
    }
    @Test fun nonTimerModesKeepTheSelectedOffsetAcrossElapsedTime() {
        for (trigger in listOf(RotationTrigger.ScreenWake, RotationTrigger.Manual)) {
            val timeline = WallpaperRotation(items, 60_000, 1_000_000, fade = true, trigger = trigger)
            assertEquals(0, timeline.indexAt(2_000_000))
            assertEquals(1, timeline.indexAt(2_000_000, 1))
            assertEquals(2, timeline.indexAt(2_000_000, -1))
        }
    }

    @Test fun emptyOrUnboundedRotationIsRejected() {
        for (bad in listOf(0L, -1L, 86_400_001L)) try { WallpaperRotation(items, bad, 0); fail("Invalid interval") } catch (_: IllegalArgumentException) { }
        try { WallpaperRotation(emptyList(), 60_000, 0); fail("Empty rotation") } catch (_: IllegalArgumentException) { }
    }
}
