package dev.pawllpaper.app

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModel
import dev.pawllpaper.core.model.*
import dev.pawllpaper.core.storage.ConfigurationRepository
import dev.pawllpaper.core.storage.TransferHistory
import dev.pawllpaper.feature.library.*
import dev.pawllpaper.feature.playlists.*
import dev.pawllpaper.ui.designsystem.PawllpaperTheme
import java.io.File
import org.junit.*

class MilestoneThreeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun walkthroughCanReachImportWithLargeText() {
        var picked = false
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                PawllpaperTheme { FirstSetup({ picked = true }, {}, {}) }
            }
        }
        compose.onNodeWithText("Your library stays on this device", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Add from this phone").performScrollTo().assertHasClickAction().assertIsDisplayed().performClick()
        Assert.assertTrue(picked)
    }

    @Test fun diagnosticsRequireExplicitCopy() {
        val history = TransferHistory(compose.activity)
        compose.setContent {
            PawllpaperTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) { HelpSettings(27, 4, history) }
            }
        }
        compose.onNodeWithText("My desktop is missing").performClick()
        compose.onNodeWithText("same local network", substring = true).assertExists()
        compose.onNodeWithText("Preview diagnostics").performScrollTo().performClick()
        compose.onNodeWithText("Wallpapers 27\nPlaylists 4", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Copy summary").assertHasClickAction()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Copy summary").assertDoesNotExist()
    }

    @Test fun transferOpensStoredProjectWithoutPlaybackControls() {
        val project = Wallpaper(WallpaperId("project-demo"), "Scene example", WallpaperKind.Scene)
        val target = mutableStateOf<String?>(null)
        compose.setContent {
            PawllpaperTheme {
                LibraryScreen(410, galleryCopy, LibraryState(listOf(project), false), ImportProgress(), {}, {},
                    openWallpaperId = target.value, onOpened = { target.value = null })
            }
        }
        compose.onNodeWithText("Stored only").assertHasClickAction()
        compose.runOnIdle { target.value = project.id.value }
        compose.onNodeWithText("Adjust").assertDoesNotExist()
        compose.onNodeWithText("Info").performClick()
        compose.onNodeWithText("Export project ZIP", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Close").performClick()
        compose.onNodeWithText("Stored only").assertExists()
    }

    @Test fun playlistEditorWithLargeText() {
        val context = compose.activity
        val file = File(context.cacheDir, "wide-${System.nanoTime()}.json")
        val repository = ConfigurationRepository(context, file)
        val store = ViewModelStore()
        val model = ViewModelProvider(store, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = PlaylistsViewModel(repository) as T
        })[PlaylistsViewModel::class.java]
        val media = listOf(Wallpaper(WallpaperId("example"), "Example", WallpaperKind.Image))
        try {
            compose.setContent {
                val density = LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(density, 1.5f)) {
                    PawllpaperTheme { PlaylistsScreen(model, media, false, null, {}, {}, {}) }
                }
            }
            compose.waitUntil(5000) { repository.loaded.value }
            compose.onNodeWithText("Create playlist").performClick()
            compose.onNodeWithText("Playlist name").performTextInput("Travel")
            androidx.test.espresso.Espresso.closeSoftKeyboard()
            compose.onNodeWithTag("playlist-editor").performScrollToNode(hasText("Example"))
            compose.onNodeWithText("Example").performClick().assertIsOn()
            compose.onNodeWithText("Save playlist").assertIsDisplayed().performClick()
            compose.waitUntil(5000) { repository.configuration.value.playlists.isNotEmpty() }
            Assert.assertEquals(listOf("example"), repository.configuration.value.playlists.single().wallpaperIds)
        } finally {
            compose.runOnIdle { store.clear() }
            file.delete()
        }
    }
}
