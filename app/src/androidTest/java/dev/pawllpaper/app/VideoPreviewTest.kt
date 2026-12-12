package dev.pawllpaper.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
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
