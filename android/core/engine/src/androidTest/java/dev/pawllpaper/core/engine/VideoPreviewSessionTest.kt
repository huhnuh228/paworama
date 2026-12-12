package dev.pawllpaper.core.engine

import androidx.media3.common.*
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class VideoPreviewSessionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var file: File
    @Before fun setup() {
        file = File.createTempFile("video-preview-", "", instrumentation.targetContext.cacheDir)
        instrumentation.context.assets.open("sample.mp4").use { input -> file.outputStream().use { input.copyTo(it) } }
    }
    @After fun cleanup() { file.delete() }
    @Test fun metadataReadsActualFileAndRejectsMissingSource() = runBlocking {
        val metadata = readVideoMetadata(file.absolutePath)!!
        assertEquals(128, metadata.width)
        assertEquals(96, metadata.height)
        assertTrue(metadata.durationMs in 950L..1050L)
        assertEquals("video/avc", metadata.codec)
        assertFalse(metadata.hasAudio)
        assertNull(readVideoMetadata(file.absolutePath + ".missing"))
    }
    @Test fun fiftyDecoderOpenCloseCyclesRemainUsable() {
        repeat(50) { cycle ->
            val ready = CountDownLatch(1)
            val failure = AtomicReference<PlaybackException?>()
            lateinit var session: VideoPreviewSession
            instrumentation.runOnMainSync {
                session = VideoPreviewSession(instrumentation.targetContext)
                session.player.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_READY) ready.countDown() }
                    override fun onPlayerError(error: PlaybackException) { failure.set(error); ready.countDown() }
                })
                session.open(file.absolutePath)
            }
            try {
                assertTrue("Decoder timed out on cycle $cycle", ready.await(15, TimeUnit.SECONDS))
                assertNull("Playback failed on cycle $cycle", failure.get())
                instrumentation.runOnMainSync {
                    assertEquals(0f, session.player.volume, 0f)
                    assertEquals(Player.REPEAT_MODE_ONE, session.player.repeatMode)
                    assertFalse(session.player.playWhenReady)
                }
            } finally { instrumentation.runOnMainSync { session.close(); session.close(); assertTrue(session.isClosed) } }
        }
    }
}
