package dev.pawllpaper.app

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.*
import androidx.test.platform.app.InstrumentationRegistry
import dev.pawllpaper.core.model.*
import dev.pawllpaper.core.storage.ConfigurationRepository
import dev.pawllpaper.feature.library.WallpaperAdjustDialog
import dev.pawllpaper.feature.playlists.*
import dev.pawllpaper.ui.designsystem.PawllpaperTheme
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class PlaylistsScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val store = ViewModelStore()
    private lateinit var root: File
    @After fun cleanup() { InstrumentationRegistry.getInstrumentation().runOnMainSync { store.clear() }; root.deleteRecursively() }
    @Test fun createOrderSaveApplyAndDeleteCollectionWithoutDeletingMedia() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(context.cacheDir, "playlist-ui-${System.nanoTime()}").apply { mkdirs() }
        val repository = ConfigurationRepository(context, File(root, "config.json"))
        val applied = AtomicReference<WallpaperPlaylist>(); val next = AtomicInteger()
        val model = ViewModelProvider(store, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T = PlaylistsViewModel(repository) as T
        })[PlaylistsViewModel::class.java]
        val media = listOf("First", "Second").map { Wallpaper(WallpaperId(it.lowercase()), it, WallpaperKind.Image) }
        val adjusting = AtomicReference<Wallpaper>()
        val savedControls = AtomicReference<WallpaperControls>()
        compose.setContent {
            PawllpaperTheme {
                var inAdjust by remember { mutableStateOf<Wallpaper?>(null) }
                PlaylistsScreen(model, media, false, null, applied::set, { next.incrementAndGet() }, {},
                    onAdjustWallpaper = { adjusting.set(it); inAdjust = it })
                inAdjust?.let { wallpaper ->
                    WallpaperAdjustDialog(wallpaper, WallpaperControls(), saving = false,
                        onDismiss = { inAdjust = null },
                        onSave = { savedControls.set(it); inAdjust = null })
                }
            }
        }
        compose.waitUntil(5_000) { repository.loaded.value }
        compose.onNodeWithText("Find similar wallpapers").assertDoesNotExist()
        compose.onNodeWithText("Create playlist").performClick()
        compose.onNodeWithText("Playlist name").performTextInput("Unsaved name")
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Keep editing").performClick()
        compose.onNodeWithText("Playlist name").assertTextContains("Unsaved name")
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Discard").performClick()
        compose.onNodeWithText("Create playlist").performClick()
        compose.onNodeWithText("Playlist name").performTextInput("Evening rotation")
        compose.onNodeWithTag("playlist-editor").performScrollToNode(hasText("On screen wake"))
        compose.onNodeWithText("On screen wake").performClick().assertIsSelected()
        compose.onNodeWithTag("playlist-editor").performScrollToNode(hasText("Fade between wallpapers"))
        compose.onNodeWithText("Fade between wallpapers").performClick().assertIsOn()
        compose.onNodeWithTag("playlist-editor").performScrollToNode(hasText("Search your library"))
        compose.onNodeWithText("Search your library").performTextInput("Missing")
        compose.onNodeWithTag("playlist-editor").performScrollToNode(hasText("No wallpapers match.", substring = true))
        compose.onNodeWithText("No wallpapers match.", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("playlist-editor").performScrollToNode(hasText("Search your library"))
        compose.onNodeWithText("Search your library").performTextClearance()
        compose.onNodeWithTag("playlist-editor").performScrollToNode(hasText("First"))
        compose.onNodeWithText("First").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }
        compose.onNodeWithText("First").assertIsOn()
        compose.onNodeWithTag("playlist-editor").performScrollToNode(hasText("Second"))
        compose.onNodeWithText("Second").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }
        compose.onNodeWithText("Second").assertIsOn()
        compose.onNodeWithTag("playlist-editor").performScrollToNode(hasContentDescription("Adjust Second"))
        compose.onNodeWithContentDescription("Adjust Second").performClick()
        assertEquals(media[1], adjusting.get())
        compose.onNodeWithText("Save").performClick()
        assertEquals(WallpaperControls(), savedControls.get())
        compose.onNodeWithTag("playlist-editor").performScrollToNode(hasContentDescription("Second: move up"))
        compose.onNodeWithContentDescription("Second: move up").performClick()
        compose.onNodeWithText("Save playlist").performClick()
        compose.waitUntil(5_000) { repository.configuration.value.playlists.isNotEmpty() }
        assertEquals(listOf("second", "first"), repository.configuration.value.playlists.single().wallpaperIds)
        compose.onNodeWithTag("playlists-list").performScrollToNode(hasText("Preview and apply rotation"))
        compose.onNodeWithText("Preview and apply rotation").performClick()
        assertEquals("Evening rotation", applied.get().title)
        assertEquals(dev.pawllpaper.core.model.RotationTrigger.ScreenWake, applied.get().trigger)
        org.junit.Assert.assertTrue(applied.get().fade)
        compose.onNodeWithText("Next wallpaper now").performScrollTo().performClick(); assertEquals(1, next.get())
        compose.onNodeWithTag("playlists-list").performScrollToNode(hasText("Delete"))
        compose.onNodeWithText("Delete").performClick()
        compose.onAllNodesWithText("Delete").onLast().performClick()
        compose.waitUntil(5_000) { repository.configuration.value.playlists.isEmpty() }
        assertEquals(2, media.size)
    }
}
