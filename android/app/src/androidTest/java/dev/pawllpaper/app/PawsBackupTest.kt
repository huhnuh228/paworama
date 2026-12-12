package dev.pawllpaper.app

import androidx.test.platform.app.InstrumentationRegistry
import dev.pawllpaper.core.model.AppearancePreferences
import dev.pawllpaper.core.model.RotationTrigger
import dev.pawllpaper.core.model.WallpaperPlaylist
import dev.pawllpaper.core.storage.ConfigurationRepository
import dev.pawllpaper.core.storage.PawsBackup
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

class PawsBackupTest {
    @Test fun settingsArchiveIsAnOrdinaryZipAndLegacyJsonStillImports() = runBlocking {
        val appearance = AppearancePreferences(system = false, dark = true)
        val playlist = WallpaperPlaylist("collection", "Evening", listOf("two", "one"), fade = true,
            trigger = RotationTrigger.ScreenWake)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File.createTempFile("paws-source", ".json", context.cacheDir).apply { delete() }
        val destination = File.createTempFile("paws-destination", ".json", context.cacheDir).apply { delete() }
        try {
            val writer = ConfigurationRepository(context, source)
            writer.savePlaylist(playlist)
            val json = writer.export(appearance)
            val bytes = archive(PawsBackup.Settings, json)
            ZipInputStream(bytes.inputStream()).use { zip ->
                assertEquals("settings.json", zip.nextEntry.name)
                assertEquals(json, zip.bufferedReader().readText())
                assertNull(zip.nextEntry)
            }
            val reader = ConfigurationRepository(context, destination)
            assertEquals(appearance, reader.restore(PawsBackup.Settings.read(bytes.inputStream())))
            assertEquals(listOf(playlist), reader.configuration.value.playlists)
            assertEquals(json, PawsBackup.Settings.read(json.byteInputStream()))
        } finally {
            source.delete()
            destination.delete()
        }
    }

    @Test fun playlistArchivePreservesOtherSettingsAndRejectsWrongType() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("paws-merge", ".json", context.cacheDir).apply { delete() }
        try {
            val repository = ConfigurationRepository(context, file)
            val appearance = AppearancePreferences(system = false, dark = true)
            val original = WallpaperPlaylist("original", "Original", listOf("one"))
            val new = WallpaperPlaylist("new", "New", listOf("two", "one"), shuffle = true)
            repository.restore(ConfigurationRepository.encode(
                dev.pawllpaper.core.model.UserConfiguration(playlists = listOf(original), appearance = appearance),
            ))
            val incoming = ConfigurationRepository.encode(dev.pawllpaper.core.model.UserConfiguration(playlists = listOf(new)))
            val zip = archive(PawsBackup.Playlists, incoming)
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { PawsBackup.Settings.read(zip.inputStream()) }
            }
            repository.restorePlaylists(PawsBackup.Playlists.read(zip.inputStream()))
            assertEquals(listOf(original, new), repository.configuration.value.playlists)
            assertEquals(appearance, repository.configuration.value.appearance)
            assertEquals(listOf(original, new), ConfigurationRepository.decode(repository.exportPlaylists()).playlists)
        } finally {
            file.delete()
        }
    }

    private suspend fun archive(paws: PawsBackup, json: String): ByteArray =
        ByteArrayOutputStream().also { paws.write(it, json) }.toByteArray()
}
