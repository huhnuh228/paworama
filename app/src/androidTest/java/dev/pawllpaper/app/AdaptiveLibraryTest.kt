package dev.pawllpaper.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import dev.pawllpaper.feature.library.*
import dev.pawllpaper.ui.designsystem.PawllpaperTheme
import org.junit.Rule
import org.junit.Test

class AdaptiveLibraryTest {
    @get:Rule val compose = createComposeRule()
    @Test fun emptyGalleryKeepsMediumWidthAndAddsExpandedPreview() {
        val width = mutableIntStateOf(599)
        compose.setContent {
            PawllpaperTheme {
                Box(Modifier.requiredWidth(width.intValue.dp)) {
                    LibraryScreen(width.intValue, galleryCopy,
                        LibraryState(loading = false), ImportProgress(), {}, {})
                }
            }
        }
        compose.onNodeWithText("Wallpaper preview").assertDoesNotExist()
        compose.runOnIdle { width.intValue = 600 }
        compose.onNodeWithText("Wallpaper preview").assertDoesNotExist()
        compose.runOnIdle { width.intValue = 839 }
        compose.onNodeWithText("Wallpaper preview").assertDoesNotExist()
        compose.runOnIdle { width.intValue = 840 }
        compose.onNodeWithText("Wallpaper preview").assertExists()
    }
}

internal val galleryCopy = LibraryCopy("Search", listOf("All", "Images", "Video", "Scenes"), "Empty", "Add files", "No matches", "Clear filters", "Clear", "Wallpaper preview", "Choose a wallpaper", "Wallpaper properties", "Choose a wallpaper")
