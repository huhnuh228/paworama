package dev.pawllpaper.core.model

import org.junit.Assert.*
import org.junit.Test

class FramingSuggestionTest {
    private val left = FramingSubject(.05f, .2f, .23f, .8f, .9f)
    private val right = FramingSubject(.77f, .2f, .95f, .8f, .9f)

    @Test fun offCenterSubjectCanStayInFill() {
        val result = suggestFraming(1.6f, .5f, listOf(listOf(left)))!!
        assertEquals(WallpaperScale.Fill, result.scale)
        val frame = result.placement.frame(1.6f, 1f, .5f, 1f, result.scale)
        assertTrue(frame.left + frame.width * left.left >= -.01f)
        assertTrue(frame.left + frame.width * left.right <= .51f)
    }

    @Test fun subjectMovementAcrossFramesGetsOneStableFit() {
        val result = suggestFraming(1.6f, .5f, listOf(listOf(left), listOf(right)))
        assertEquals(FramingSuggestion(WallpaperScale.Fit, WallpaperPlacement()), result)
    }

    @Test fun centeredOrUnreliableSubjectsLeaveCurrentFramingAlone() {
        assertNull(suggestFraming(1.6f, .5f, listOf(listOf(left.copy(confidence = .3f)))))
        assertNull(suggestFraming(1.6f, .5f, listOf(listOf(FramingSubject(.45f, .2f, .55f, .8f, .9f)))))
    }
}
