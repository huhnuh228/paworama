package dev.pawllpaper.core.model

import org.junit.Test
import org.junit.Assert.*

class WallpaperPlacementTest {
    @Test fun fillCoversEachLockScreenSizeAtBothScrollLimits() {
        val placement = WallpaperPlacement(scroll = true, travel = .65f)
        for ((w, h) in listOf(540f to 1212f, 1080f to 2424f, 2424f to 1080f, 1080f to 2424f)) {
            for (aspect in listOf(2560f / 1546, 4772f / 2880)) {
                for (offset in listOf(0f, .5f, 1f)) {
                    val frame = placement.atPage(offset, aspect, w / h, WallpaperScale.Fill)
                        .frame(aspect, 1f, w, h, WallpaperScale.Fill)
                    assertTrue(frame.left <= .001f && frame.top <= .001f)
                    assertTrue(frame.left + frame.width >= w - .001f && frame.top + frame.height >= h - .001f)
                }
            }
        }
    }

    @Test fun partialTravelStaysInsideTheCrop() {
        for (center in listOf(0f, .5f, 1f)) {
            val p = WallpaperPlacement(horizontal = center, scroll = true, travel = .4f)
            fun x(page: Float) = p.atPage(page, 2f, .5f, WallpaperScale.Fill).horizontal
            assertEquals(.4f, x(1f) - x(0f), .0001f)
            assertEquals(center.coerceIn(.2f, .8f), x(.5f), .0001f)
        }
    }

    @Test fun launcherProgressTracksTheFullUsableRange() {
        val p = WallpaperPlacement(horizontal = .3f, scroll = true)
        for (page in 0..4) {
            val adjusted = p.atPage(page / 4f, 2f, .5f, WallpaperScale.Fill)
            assertEquals(-75f * page, adjusted.frame(200f,100f,100f,200f,WallpaperScale.Fill).left, .001f)
        }
        assertEquals(p, p.atPage(null, 2f, .5f, WallpaperScale.Fill))
        assertEquals(p, p.atPage(.8f, .5f, .5f, WallpaperScale.Fill))
        assertEquals(p, p.atPage(.8f, 2f, .5f, WallpaperScale.Fit))
        assertFalse(AppearancePreferences().smarty)
    }

    @Test fun fillFitAndPanPreserveAspectAtDifferentDisplaySizes() {
        val fill = WallpaperPlacement().frame(200f,100f,100f,200f,WallpaperScale.Fill)
        assertEquals(WallpaperFrame(-150f,0f,400f,200f),fill)
        val fit = WallpaperPlacement().frame(200f,100f,100f,200f,WallpaperScale.Fit)
        assertEquals(WallpaperFrame(0f,75f,100f,50f),fit)
        val corner = WallpaperPlacement(2f,1f,0f).frame(200f,100f,100f,200f,WallpaperScale.Fill)
        assertEquals(-700f,corner.left,0f); assertEquals(0f,corner.top,0f)
        assertEquals(800f,corner.width,0f); assertEquals(400f,corner.height,0f)
        val large = WallpaperPlacement(2f,1f,0f).frame(200f,100f,200f,400f,WallpaperScale.Fill)
        assertEquals(corner.left*2,large.left,0f); assertEquals(corner.width*2,large.width,0f)
    }
    @Test fun pinchKeepsTheTouchedPointAndPanClampsAtEdges() {
        val placed = WallpaperPlacement().transform(1f,100f,100f,WallpaperScale.Fill,0f,0f,2f,25f,25f)
        val frame = placed.frame(1f,1f,100f,100f,WallpaperScale.Fill)
        assertEquals(-25f,frame.left,.001f); assertEquals(-25f,frame.top,.001f)
        val panned = placed.transform(1f,100f,100f,WallpaperScale.Fill,1000f,-1000f,1f,50f,50f)
        assertEquals(0f,panned.horizontal,0f); assertEquals(1f,panned.vertical,0f)
    }
    @Test fun invalidSettingsAreRejected() {
        listOf({ WallpaperPlacement(0f) },{ WallpaperPlacement(Float.NaN) },{ WallpaperPlacement(horizontal = 2f) }).forEach { invalid ->
            try { invalid(); fail("Invalid placement accepted") } catch (_: IllegalArgumentException) { }
        }
    }
}
