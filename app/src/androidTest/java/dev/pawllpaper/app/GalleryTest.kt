package dev.pawllpaper.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import dev.pawllpaper.core.model.*
import dev.pawllpaper.feature.library.*
import dev.pawllpaper.ui.designsystem.PawllpaperTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class GalleryTest {
    @get:Rule val compose = createComposeRule()
    private val wallpapers = listOf(
        Wallpaper(WallpaperId("z"), "Zebra", WallpaperKind.Image),
        Wallpaper(WallpaperId("a"), "Aurora", WallpaperKind.Video),
    )
    @Test fun gallerySortFilterAndCompactDetails() {
        compose.setContent { PawllpaperTheme { LibraryScreen(411, galleryCopy, LibraryState(wallpapers, loading = false), ImportProgress(), {}, {}) } }
        val zebra = hasText("Zebra") and hasClickAction()
        val aurora = hasText("Aurora") and hasClickAction()
        assertTrue(compose.onNode(zebra).fetchSemanticsNode().boundsInRoot.left < compose.onNode(aurora).fetchSemanticsNode().boundsInRoot.left)
        compose.onNodeWithText("Newest first").performClick()
        compose.onNodeWithText("Name A–Z").performClick()
        assertTrue(compose.onNode(aurora).fetchSemanticsNode().boundsInRoot.left < compose.onNode(zebra).fetchSemanticsNode().boundsInRoot.left)
        compose.onNodeWithText("Media type").performClick()
        compose.onNodeWithTag("media-filter-2").performClick()
        compose.onNode(zebra).assertDoesNotExist()
        compose.onNode(aurora).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.onNodeWithText("Wallpaper details").assertExists()
        compose.onNodeWithContentDescription("Close").performClick()
        compose.onNodeWithText("Wallpaper details").assertDoesNotExist()
    }
    @Test fun applyUsesSelectedFraming() {
        var received: Triple<String, WallpaperScale, Float>? = null
        compose.setContent {
            PawllpaperTheme {
                LibraryScreen(411, galleryCopy, LibraryState(wallpapers, loading = false), ImportProgress(), {}, {},
                    onSetWallpaper = { wallpaper, scale, speed -> received = Triple(wallpaper.id.value, scale, speed) })
            }
        }
        compose.onNode(hasText("Zebra") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.onNodeWithText("Adjust").performClick()
        compose.onNodeWithText("Fit entire image").performScrollTo().performClick()
        compose.onNodeWithText("Set wallpaper").assertIsDisplayed().performClick()
        compose.runOnIdle { org.junit.Assert.assertEquals(Triple("z", WallpaperScale.Fit, 1f), received) }
    }
    @Test fun selectionMovesBetweenSheetAndMediumDetailPane() {
        val width = mutableIntStateOf(599)
        compose.setContent {
            PawllpaperTheme {
                Box(Modifier.requiredWidth(width.intValue.dp)) {
                    LibraryScreen(width.intValue, galleryCopy, LibraryState(wallpapers, loading = false), ImportProgress(), {}, {})
                }
            }
        }
        compose.onNode(hasText("Zebra") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.onNodeWithText("Wallpaper details").assertExists()
        compose.runOnIdle { width.intValue = 600 }
        compose.onNodeWithText("Wallpaper details").assertDoesNotExist()
        compose.onNodeWithText("Info").performClick()
        compose.onNodeWithText("Stored offline", substring = true).assertExists()
        compose.runOnIdle { width.intValue = 599 }
        compose.onNodeWithText("Wallpaper details").assertExists()
    }
}
