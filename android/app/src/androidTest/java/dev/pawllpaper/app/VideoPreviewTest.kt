package dev.pawllpaper.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.getOrNull
import dev.pawllpaper.core.model.*
import dev.pawllpaper.feature.library.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import dev.pawllpaper.feature.preview.VideoPreview
import dev.pawllpaper.feature.preview.VideoPreviewState
import dev.pawllpaper.ui.designsystem.PawllpaperTheme
import org.junit.*
import org.junit.Assert.*
import java.io.File

class VideoPreviewTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var file: File
    @Before fun setup() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        file = File.createTempFile("preview-ui-", "", instrumentation.targetContext.cacheDir)
        instrumentation.context.assets.open("sample.mp4").use { input -> file.outputStream().use { input.copyTo(it) } }
    }
    @After fun cleanup() { file.delete() }
    @Test fun draggingShowsFramesBeforeReleaseAndPreservesPlayback() {
        val state = VideoPreviewState().apply { wantsPlayback = false; muted = false }
        compose.setContent { PawllpaperTheme { VideoPreview(file.absolutePath, state, hasAudio = true) } }
        val timeline = compose.onNodeWithContentDescription("Playback position")
        compose.waitUntil(8000) {
            compose.onAllNodes(hasContentDescription("Playback position") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        timeline.performTouchInput {
            down(percentOffset(.15f, .5f))
            moveTo(center)
            moveTo(percentOffset(.8f, .5f))
        }
        compose.onNodeWithTag("scrub-time").assertIsDisplayed()
        compose.waitUntil(5000) { state.positionMs > 600 }
        timeline.performTouchInput { moveTo(percentOffset(.25f, .5f)) }
        compose.waitUntil(5000) { state.positionMs in 100..400 }
        timeline.performTouchInput { up() }
        compose.onNodeWithTag("scrub-time").assertDoesNotExist()
        assertFalse(state.wantsPlayback)
        assertFalse(state.muted)
        compose.onNodeWithText("Play").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Playing").fetchSemanticsNodes().isNotEmpty() }
        timeline.performTouchInput { down(center); moveTo(percentOffset(.8f, .5f)) }
        compose.onNodeWithText("Scrubbing").assertIsDisplayed()
        timeline.performTouchInput { up() }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Playing").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(state.wantsPlayback)
        assertFalse(state.muted)
    }
    @Test fun inlinePlayerDisablesAudioAndUsesFastPlayback() {
        compose.runOnIdle {
            dev.pawllpaper.core.engine.VideoPreviewSession(compose.activity).use { session ->
                session.openInline(file.absolutePath)
                val player = session.player
                assertTrue(player.playWhenReady)
                assertEquals(1.5f, player.playbackParameters.speed, 0f)
                assertEquals(0f, player.volume, 0f)
                assertTrue(androidx.media3.common.C.TRACK_TYPE_AUDIO in player.trackSelectionParameters.disabledTrackTypes)
            }
        }
    }
    @Test fun inlinePlaybackFollowsTheGridAndRespectsTheSwitch() {
        val enabled = androidx.compose.runtime.mutableStateOf(true)
        val clips = (1..18).map {
            Wallpaper(WallpaperId("clip$it"), "Clip $it", WallpaperKind.Video, file.absolutePath, importedAt = it.toLong())
        }
        compose.setContent {
            PawllpaperTheme {
                LibraryScreen(360, galleryCopy, LibraryState(clips, false), ImportProgress(), {}, {},
                    appearance = AppearancePreferences(inlinePreviews = enabled.value))
            }
        }
        val playing = SemanticsMatcher("playing inline") {
            it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.TestTag)?.startsWith("playing-") == true
        }
        fun playingTag(): String {
            val nodes = compose.onAllNodes(playing, useUnmergedTree = true)
            compose.waitUntil(8000) { nodes.fetchSemanticsNodes().size == 1 }
            return nodes.fetchSemanticsNodes().single().config[androidx.compose.ui.semantics.SemanticsProperties.TestTag]
        }
        val first = playingTag()
        compose.onNodeWithTag("wallpaper-grid").performScrollToIndex(19)
        compose.onNodeWithTag(first, useUnmergedTree = true).assertDoesNotExist()
        assertNotEquals(first, playingTag())
        compose.runOnIdle { enabled.value = false }
        compose.onAllNodes(playing, useUnmergedTree = true).assertCountEquals(0)
        compose.runOnIdle { enabled.value = true }
        playingTag()
        compose.onNodeWithText("Clip 17").performClick()
        compose.onNodeWithText("Adjust").assertExists()
        compose.onAllNodes(playing, useUnmergedTree = true).assertCountEquals(0)
    }
    @Test fun playSeekControlsAndBackgroundRestore() {
        val state = VideoPreviewState()
        compose.setContent { PawllpaperTheme { VideoPreview(file.absolutePath, state, hasAudio = false) } }
        fun waitPaused() {
            compose.waitUntil(15_000) {
                compose.onAllNodes(hasText("Play") and isEnabled()).fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("Paused").fetchSemanticsNodes().isNotEmpty()
            }
        }
        compose.waitUntil(15_000) { state.positionMs > 100 }
        compose.onNodeWithText("Playing").assertExists()
        compose.onNodeWithText("Pause").performClick()
        compose.onNodeWithText("Paused").assertExists()
        compose.onNodeWithText("Playback options").performClick()
        compose.onNodeWithText("No audio").assertIsNotEnabled()
        compose.onNodeWithText("Loop").assertIsSelected()
        compose.onNodeWithText("Loop").performClick()
        compose.onNodeWithText("Loop").assertIsNotSelected()
        compose.onNodeWithText("1.0× speed").performClick()
        compose.onNodeWithText("0.5× speed").performClick()
        compose.onNodeWithContentDescription("Playback position").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(0.5f) }
        compose.waitUntil(5_000) { state.positionMs in 400L..650L }
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        val stopped = state.positionMs
        android.os.SystemClock.sleep(400)
        assertEquals(stopped, state.positionMs)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitPaused()
        compose.onNodeWithText("Paused").assertExists()
        assertFalse(state.loop)
        assertEquals(0.5f, state.speed, 0f)
        assertTrue(kotlin.math.abs(state.positionMs - stopped) < 150)
    }
}
