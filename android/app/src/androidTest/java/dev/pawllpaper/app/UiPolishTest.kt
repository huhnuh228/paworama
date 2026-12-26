package dev.pawllpaper.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import dev.pawllpaper.core.model.*
import dev.pawllpaper.feature.library.*
import dev.pawllpaper.ui.designsystem.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.*
import org.junit.Assert.*

class UiPolishTest {
    @get:Rule val compose = createComposeRule()
    @Test fun longPressDeleteRequiresConfirmation() {
        val items = listOf("Lake", "Forest").map { Wallpaper(WallpaperId(it), it, WallpaperKind.Image) }
        var removed = emptyList<Wallpaper>()
        compose.setContent {
            PawllpaperTheme {
                LibraryScreen(360, galleryCopy, LibraryState(items, false), ImportProgress(), {}, {},
                    onBulkAction = { batch, action, done ->
                        assertEquals(LibraryBatchAction.Delete, action)
                        removed = batch
                        done()
                    })
            }
        }
        compose.onNode(hasText("Lake") and hasClickAction()).performScrollTo().performTouchInput { longClick() }
        compose.onNodeWithText("Select all shown").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Delete 2 wallpapers?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertTrue(removed.isEmpty())
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Delete permanently").performClick()
        compose.runOnIdle { assertEquals(items.toSet(), removed.toSet()) }
    }

    @Test fun delayedLoaderSkipsFastLoads() {
        val progress = SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo)
        compose.mainClock.autoAdvance = false
        compose.setContent { PawllpaperTheme { PawLoading() } }
        compose.mainClock.advanceTimeBy(150)
        compose.onNode(progress).assertDoesNotExist()
        compose.mainClock.advanceTimeBy(250)
        compose.onNode(progress).assertIsDisplayed()
    }
    @Test fun detailsKeepApplyReachableAtDoubleTextSizeAndClearSearch() {
        val media = Wallpaper(WallpaperId("image"), "Long wallpaper title for a small screen", WallpaperKind.Image)
        var applied = false
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                PawllpaperTheme { LibraryScreen(360, galleryCopy, LibraryState(listOf(media), false), ImportProgress(), {}, {}, onSetWallpaper = { _,_,_ -> applied = true }) }
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput("missing")
        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNode(hasSetTextAction()).assertTextContains("")
        compose.onNode(hasText(media.title) and hasClickAction()).performScrollTo().performClick()
        compose.onNodeWithText("Set wallpaper").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("Adjust").performClick()
        compose.onNodeWithText("Fit entire image").performScrollTo().performClick()
        compose.onNodeWithText("Set wallpaper").assertIsDisplayed().performClick()
        assertTrue(applied)
    }
    @Test fun favoritesRenameArchiveExportAndFullscreenHaveWorkingActions() {
        val item = Wallpaper(WallpaperId("managed"),"Original name",WallpaperKind.Image)
        val preferences = androidx.compose.runtime.mutableStateOf(emptyMap<String,WallpaperPreferences>())
        var exported = false
        var deleted = false
        compose.setContent {
            val metadata = preferences.value[item.id.value] ?: WallpaperPreferences()
            val media = item.copy(title = metadata.title ?: item.title)
            PawllpaperTheme { LibraryScreen(360,galleryCopy,LibraryState(listOf(media),false),ImportProgress(),{}, {},
                libraryPreferences = preferences.value, onLibraryPreferences = { wallpaper,value -> preferences.value = preferences.value + (wallpaper.id.value to value) }, onExport = { exported = true }, onDelete = { deleted = true }) }
        }
        compose.onNode(hasText("Original name") and hasClickAction()).performClick()
        compose.onNodeWithContentDescription("Add to favorites").performClick()
        assertTrue(preferences.value["managed"]!!.favorite)
        compose.onNodeWithText("Full screen").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Close full-screen preview").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("More actions for Original name").performClick()
        compose.onNodeWithText("Rename").performClick()
        compose.onNodeWithText("Wallpaper name").performTextClearance()
        compose.onNodeWithText("Wallpaper name").performTextInput("My sunset")
        compose.onNodeWithText("Save").performClick()
        assertEquals("My sunset",preferences.value["managed"]!!.title)
        compose.onNodeWithContentDescription("More actions for My sunset").performClick()
        compose.onNodeWithText("Export project ZIP").performClick(); assertTrue(exported)
        compose.onNodeWithContentDescription("More actions for My sunset").performClick()
        compose.onNodeWithText("Archive from library").performClick()
        assertTrue(preferences.value["managed"]!!.archived)
        compose.onNodeWithText("Archived").performScrollTo().performClick()
        compose.onNode(hasText("My sunset") and hasClickAction()).performClick()
        compose.onNodeWithContentDescription("More actions for My sunset").performClick()
        compose.onNodeWithText("Restore to library").performClick()
        assertFalse(preferences.value["managed"]!!.archived)
        compose.onNodeWithText("Archived").performScrollTo().performClick()
        compose.onNode(hasText("My sunset") and hasClickAction()).performClick()
        compose.onNodeWithContentDescription("More actions for My sunset").performClick()
        compose.onNodeWithText("Delete wallpaper").performClick()
        compose.onNodeWithText("Cancel").performClick(); assertFalse(deleted)
        compose.onNodeWithContentDescription("More actions for My sunset").performClick()
        compose.onNodeWithText("Delete wallpaper").performClick()
        compose.onNodeWithText("Delete wallpaper").performClick(); assertTrue(deleted)
    }
    @Test fun positionControlsReachTheAppliedSnapshot() {
        val wallpaper = Wallpaper(WallpaperId("position"),"Position me",WallpaperKind.Image)
        var applied: WallpaperControls? = null
        compose.setContent { PawllpaperTheme { LibraryScreen(360,galleryCopy,LibraryState(listOf(wallpaper),false),ImportProgress(),{}, {},onApplyControls = { _, controls -> applied = controls }) } }
        compose.onNode(hasText("Position me") and hasClickAction()).performClick()
        compose.onNodeWithText("Adjust").performClick()
        compose.onNodeWithContentDescription("Wallpaper zoom").performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(2f) }
        compose.onNodeWithContentDescription("Horizontal position").performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(0f) }
        compose.onNodeWithContentDescription("Vertical position").performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(1f) }
        compose.onNodeWithText("Set wallpaper").performClick()
        assertEquals(WallpaperPlacement(2f,0f,1f),applied!!.placement)
    }
    @Test fun disclosureExposesStateAndKeepsContentUntilCollapsed() {
        compose.setContent { PawllpaperTheme { ExpandableSection("Information") { androidx.compose.material3.Text("Details") } } }
        compose.onNodeWithText("Information").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("Details").assertDoesNotExist()
        compose.onNodeWithText("Information").performClick()
        compose.onNodeWithText("Details").assertIsDisplayed()
        compose.onNodeWithText("Information").performClick()
        compose.onNodeWithText("Details").assertDoesNotExist()
    }
    @Test fun semanticTextAndActionColorsMeetContrastInBothThemes() {
        fun contrast(a: Color, b: Color): Float {
            val x = a.luminance(); val y = b.luminance()
            return (maxOf(x,y) + 0.05f) / (minOf(x,y) + 0.05f)
        }
        val dark = androidx.compose.runtime.mutableStateOf(false)
        var pairs = emptyList<Pair<Color,Color>>()
        compose.setContent { PawllpaperTheme(dark.value) { val c = MaterialTheme.colorScheme; pairs = listOf(
            c.onSurface to c.surface, c.onSurfaceVariant to c.surfaceContainerLow,
            c.onPrimary to c.primary, c.onPrimaryContainer to c.primaryContainer,
            c.onSurfaceVariant to c.surfaceContainerHigh, c.onSecondaryContainer to c.secondaryContainer) } }
        repeat(2) { index ->
            compose.runOnIdle { pairs.forEach { assertTrue("Theme $index contrast ${contrast(it.first,it.second)}", contrast(it.first,it.second) >= 4.5f) } }
            compose.runOnIdle { dark.value = true }
        }
    }
}
