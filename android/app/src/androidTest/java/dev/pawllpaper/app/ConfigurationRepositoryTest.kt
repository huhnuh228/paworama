package dev.pawllpaper.app

import androidx.test.platform.app.InstrumentationRegistry
import dev.pawllpaper.core.model.*
import dev.pawllpaper.core.storage.ConfigurationRepository
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import java.io.File

class ConfigurationRepositoryTest {
    private lateinit var root: File
    private lateinit var repository: ConfigurationRepository
    @Before fun setup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(context.cacheDir, "config-test-${System.nanoTime()}").apply { mkdirs() }
        repository = ConfigurationRepository(context, File(root, "config.json"))
    }
    @After fun cleanup() { root.deleteRecursively() }
    @Test fun stillAndPlaybackOptionsSurviveSettingsRestore() = runBlocking {
        val options = AppearancePreferences(startFade = false, autoplay = false, preload = false,
            scanLimit = 48, tileTarget = "Lock", compact = true, inlinePreviews = false, smarty = true)
        repository.saveLibraryPreferences("video", WallpaperPreferences(stillMs = 1573))
        val data = repository.export(options)
        repository.saveLibraryPreferences("video", WallpaperPreferences())
        assertEquals(options, repository.restore(data))
        assertEquals(1573L, repository.configuration.value.library.getValue("video").stillMs)
        assertFalse(data.contains("boot_wallpaper"))
    }

    @Test fun undoRestoresOrderAndOnlyUnchangedSchedules() = runBlocking {
        val first = WallpaperPlaylist("a", "One", listOf("two", "one"),
            entryControls = mapOf("one" to WallpaperControls(speed = 2f)))
        val second = WallpaperPlaylist("b", "Two", listOf("three"))
        repository.savePlaylist(first)
        repository.savePlaylist(second)
        val home = DayNightSchedule(dayPlaylist = "a", nightPlaylist = "b", fallbackPlaylist = "a")
        val lock = DayNightSchedule(nightPlaylist = "a")
        repository.saveSchedule(ScheduleScreen.Home, home)
        repository.saveSchedule(ScheduleScreen.Lock, lock)
        val deleted = checkNotNull(repository.deletePlaylist("a"))
        assertNull(repository.configuration.value.schedules[ScheduleScreen.Lock])
        val newer = DayNightSchedule(dayPlaylist = "b")
        repository.saveSchedule(ScheduleScreen.Lock, newer)
        repository.undoDelete(deleted)
        assertEquals(listOf(first, second), repository.configuration.value.playlists)
        assertEquals(mapOf(ScheduleScreen.Home to home, ScheduleScreen.Lock to newer), repository.configuration.value.schedules)
        repository.savePlaylist(first.copy(title = "Edited"))
        repository.undoDelete(deleted)
        assertEquals("Edited", repository.configuration.value.playlists.last().title)
    }

    @Test fun controlsAndOrderedPlaylistsSurviveReopenAndBackupMergesReferences() = runBlocking {
        val playlist = WallpaperPlaylist("first", "Evening", listOf("one", "two"), 60, true)
        val controls = WallpaperControls(WallpaperScale.Fit, 0.5f, false, false, placement = WallpaperPlacement(scroll = true, saturation = .65f, contrast = 1.3f, warmth = -.2f, mirror = true, travel = .35f))
        repository.savePlaylist(playlist); repository.saveControls("one", controls)
        val appearance = AppearancePreferences(false, true, true)
        val backup = repository.export(appearance)
        assertFalse(backup.contains("/data/")); assertFalse(backup.contains("pin")); assertFalse(backup.contains("filePath"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val restored = ConfigurationRepository(context, File(root, "config.json")); restored.load()
        assertEquals(playlist, restored.configuration.value.playlists.single()); assertEquals(controls, restored.configuration.value.controls["one"])
        restored.savePlaylist(WallpaperPlaylist("second", "Keep this", listOf("missing-media")))
        restored.saveControls("two", WallpaperControls(speed = 2f))
        assertEquals(appearance, restored.restore(backup))
        assertEquals(setOf("first", "second"), restored.configuration.value.playlists.map { it.id }.toSet())
        assertEquals(2f, restored.configuration.value.controls["two"]!!.speed, 0f)
        restored.deletePlaylist("first")
        assertEquals("second", restored.configuration.value.playlists.single().id)
        assertEquals(controls, restored.configuration.value.controls["one"])
    }
    @Test fun libraryPreferencesAndDimmingPersistAndOldBackupsRemainReadable() = runBlocking {
        val preferences = WallpaperPreferences("My wallpaper", true, true)
        repository.saveLibraryPreferences("one", preferences)
        repository.saveControls("one", WallpaperControls(dim = 0.4f,placement = WallpaperPlacement(2f,.25f,.75f)))
        repository.savePlaylist(WallpaperPlaylist("fast", "Quick rotation", listOf("one"), 10))
        val backup = repository.export(AppearancePreferences())
        repository.restore(backup)
        assertEquals(preferences, repository.configuration.value.library["one"])
        assertEquals(0.4f, repository.configuration.value.controls["one"]!!.dim, 0f)
        assertEquals(WallpaperPlacement(2f,.25f,.75f),repository.configuration.value.controls["one"]!!.placement)
        val legacy = org.json.JSONObject(backup).apply { remove("library"); getJSONObject("controls").getJSONObject("one").apply { remove("dim"); remove("zoom"); remove("horizontal"); remove("vertical") } }
        val decoded = ConfigurationRepository.decode(legacy.toString())
        assertEquals(WallpaperPlacement(),decoded.controls["one"]!!.placement)
        assertTrue(decoded.library.isEmpty()); assertEquals(0f, decoded.controls["one"]!!.dim, 0f)
        val before = File(root,"config.json").readBytes()
        val invalid = org.json.JSONObject(backup).apply { getJSONObject("controls").getJSONObject("one").put("dim", 0.9) }
        try { repository.restore(invalid.toString()); fail("Invalid dimming accepted") } catch (_: IllegalArgumentException) { }
        assertArrayEquals(before, File(root,"config.json").readBytes())
    }
    @Test fun explicitValidRestoreRepairsDamagedConfigurationAndKeepsRecoveryCopy() = runBlocking {
        File(root, "config.json").writeText("damaged configuration")
        try { repository.load(); fail("Corruption hidden") } catch (_: Exception) { }
        val backup = ConfigurationRepository.encode(UserConfiguration(playlists = listOf(WallpaperPlaylist("recovered", "Recovered", listOf("one")))))
        repository.restore(backup)
        assertEquals("Recovered", repository.configuration.value.playlists.single().title)
        assertTrue(root.listFiles()!!.any { it.name.contains(".recovery-") && it.readText() == "damaged configuration" })
    }
    @Test fun malformedRestoreNeverMutatesExistingSetup() = runBlocking {
        repository.savePlaylist(WallpaperPlaylist("safe", "Keep me", listOf("one")))
        val before = File(root, "config.json").readBytes()
        val valid = repository.export(AppearancePreferences())
        val malformed = listOf("{}", valid.replace("\"version\":1", "\"version\":99"),
            valid.replace("\"intervalSeconds\":300", "\"intervalSeconds\":0"),
            valid.replace("[\"one\"]", "[\"one\",\"one\"]"), "x".repeat(2 * 1024 * 1024 + 1))
        malformed.forEach { bad ->
            try { repository.restore(bad); fail("Invalid backup accepted") } catch (_: Exception) { }
            assertArrayEquals(before, File(root, "config.json").readBytes()); assertEquals("Keep me", repository.configuration.value.playlists.single().title)
        }
    }
}
