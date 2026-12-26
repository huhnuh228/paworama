package dev.pawllpaper.core.storage

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import dev.pawllpaper.core.model.*
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PortableBackupTest {
    @Test fun restoresOriginalMediaAndControlsAndRejectsChangedContent() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(ctx.cacheDir, "portable-test-${UUID.randomUUID()}").apply { mkdirs() }
        val originDatabase = Room.inMemoryDatabaseBuilder(ctx, WallpaperDatabase::class.java).build()
        val destinationDatabase = Room.inMemoryDatabaseBuilder(ctx, WallpaperDatabase::class.java).build()
        try {
            val origin = WallpaperRepository(ctx, originDatabase, File(root, "origin"))
            val destination = WallpaperRepository(ctx, destinationDatabase, File(root, "destination"))
            val png = File(root, "test.png")
            val bitmap = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
            png.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
            assertEquals(ImportResult.Added, origin.import(Uri.fromFile(png)))
            val video = File(root, "sample.mp4")
            InstrumentationRegistry.getInstrumentation().context.assets.open("sample.mp4").use { input ->
                video.outputStream().use { input.copyTo(it) }
            }
            assertEquals(ImportResult.Added, origin.import(Uri.fromFile(video)))
            val project = File(root, "source.zip")
            ZipOutputStream(project.outputStream()).use { zip ->
                for ((name, value) in listOf(
                    "wrapped/project.json" to """{"title":"Project fixture","type":"image","file":"image.png"}""".toByteArray(),
                    "wrapped/image.png" to png.readBytes(),
                    "wrapped/asset.txt" to "additional asset".toByteArray(),
                )) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(value)
                    zip.closeEntry()
                }
            }
            assertEquals(ImportResult.Added, origin.importProject(Uri.fromFile(project)))
            val media = origin.wallpapers.first()
            val normal = media.first { it.kind == WallpaperKind.Image && !it.id.value.startsWith("project-") }
            val clip = media.first { it.kind == WallpaperKind.Video }
            val packaged = media.first { it.id.value.startsWith("project-") }
            val originalIds = listOf(packaged.id.value, normal.id.value, clip.id.value, "missing")
            val override = WallpaperControls(scale = WallpaperScale.Fit, speed = 1.25f, dim = .25f)
            val playlist = WallpaperPlaylist("test", "Fixture", originalIds,
                entryControls = mapOf(packaged.id.value to override))
            val librarySettings = WallpaperControls(dim = .2f)
            val config = ConfigurationRepository.encode(UserConfiguration(listOf(playlist), mapOf(normal.id.value to librarySettings)))

            val portableFile = File(root, "portable.paws")
            portableFile.outputStream().use { stream ->
                PortableBackup(ctx, origin).write(stream, PawsBackup.Playlists, config, media.map { it.id.value }.toSet())
            }
            val broken = File(root, "broken.paws")
            ZipInputStream(portableFile.inputStream()).use { input ->
                ZipOutputStream(broken.outputStream()).use { output ->
                    while (true) {
                        val entry = input.nextEntry ?: break
                        val bytes = input.readBytes()
                        if (entry.name == "media/${normal.id.value}/media") bytes[0] = (bytes[0].toInt() xor 1).toByte()
                        output.putNextEntry(ZipEntry(entry.name))
                        output.write(bytes)
                        output.closeEntry()
                    }
                }
            }

            val importer = PortableBackup(ctx, destination)
            val corrupt = Uri.fromFile(broken)
            val corruptHeader = checkNotNull(importer.inspect(corrupt))
            var published = false
            assertTrue(runCatching { importer.restore(corrupt, corruptHeader) { published = true } }.isFailure)
            assertFalse(published)
            assertTrue(destination.wallpapers.first().isEmpty())

            val uri = Uri.fromFile(portableFile)
            val summary = checkNotNull(importer.inspect(uri))
            assertEquals(3, summary.mediaCount)
            val restoredConfig = ConfigurationRepository(ctx, File(root, "settings.json"))
            assertTrue(runCatching { importer.restore(uri, summary) { error("Configuration write failed") } }.isFailure)
            assertTrue(destination.wallpapers.first().isEmpty())
            val first = importer.restore(uri, summary) { restoredConfig.restorePortablePlaylists(it.json) }
            assertEquals(PortableRestoreResult(3, 0, listOf("missing")), first)
            assertEquals(playlist, restoredConfig.configuration.value.playlists.single())
            assertEquals(librarySettings, restoredConfig.configuration.value.controls[normal.id.value])
            val restored = destination.wallpapers.first().associateBy { it.id.value }
            assertArrayEquals(png.readBytes(), File(restored.getValue(normal.id.value).filePath).readBytes())
            assertArrayEquals(video.readBytes(), File(restored.getValue(clip.id.value).filePath).readBytes())
            assertEquals("additional asset", File(restored.getValue(packaged.id.value).filePath).resolveSibling("asset.txt").readText())
            assertEquals(PortableRestoreResult(0, 3, listOf("missing")),
                importer.restore(uri, summary) { restoredConfig.restorePortablePlaylists(it.json) })
        } finally {
            originDatabase.close()
            destinationDatabase.close()
            root.deleteRecursively()
        }
        Unit
    }
}
