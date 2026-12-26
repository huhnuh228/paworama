package dev.pawllpaper.app

import android.graphics.Bitmap
import android.net.Uri
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import dev.pawllpaper.core.model.*
import dev.pawllpaper.core.storage.*
import java.io.*
import java.util.zip.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*

class ProjectImportTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var database: WallpaperDatabase
    private lateinit var root: File
    private lateinit var repository: WallpaperRepository
    @Before fun setup() {
        database = Room.inMemoryDatabaseBuilder(context, WallpaperDatabase::class.java).build()
        root = File(context.cacheDir, "project-test-${System.nanoTime()}").apply { mkdirs() }
        repository = WallpaperRepository(context, database, File(root, "library"))
    }
    @After fun cleanup() { database.close(); root.deleteRecursively() }
    private fun archive(name: String, records: List<Pair<String, ByteArray>>): Uri {
        val file = File(root, name)
        ZipOutputStream(file.outputStream()).use { zip -> records.forEach { (name, data) -> zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry() } }
        return Uri.fromFile(file)
    }
    private fun png(): ByteArray {
        val bitmap = Bitmap.createBitmap(32, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.MAGENTA) }
        return ByteArrayOutputStream().use { out -> try { bitmap.compress(Bitmap.CompressFormat.PNG, 100, out); out.toByteArray() } finally { bitmap.recycle() } }
    }
    @Test fun mediaAndDuplicateResolveTheSameTransferTarget() = runBlocking {
        val uri = Uri.fromFile(File(root, "image.png").apply { writeBytes(png()) })
        val ids = mutableListOf<String>()
        assertEquals(ImportResult.Added, repository.importMedia(uri) { ids.add(it) })
        assertEquals(ImportResult.Duplicate, repository.importMedia(uri) { ids.add(it) })
        assertEquals(List(2) { repository.wallpapers.first().single().id.value }, ids)
    }

    @Test fun wholeSceneProjectIsPreservedDeduplicatedAndNeverTreatedAsPlayableVideo() = runBlocking {
        val records = listOf("project.json" to """{"title":"Complete scene","type":"scene","file":"scene.pkg","preview":"preview.png"}""".toByteArray(),
            "scene.pkg" to byteArrayOf(1,2,3), "preview.png" to png(), "assets/fonts/example.bin" to byteArrayOf(4,5,6))
        val progress = mutableListOf<ProjectImportProgress>()
        assertEquals(ImportResult.Added, repository.importProject(archive("scene.zip", records.map { "Complete scene 123/" + it.first to it.second })) { progress.add(it) })
        val item = repository.wallpapers.first().single()
        assertEquals(WallpaperKind.Scene, item.kind); assertEquals("Complete scene", item.title)
        assertArrayEquals(byteArrayOf(1,2,3), File(item.filePath).readBytes())
        assertArrayEquals(byteArrayOf(4,5,6), File(File(item.filePath).parentFile, "assets/fonts/example.bin").readBytes())
        assertTrue(File(item.thumbnailPath).length() > 0)
        assertEquals(4, progress.last().files)
        assertEquals(ImportResult.Duplicate, repository.importProject(archive("same-without-wrapper.zip", records.reversed())))
        assertEquals(1, repository.wallpapers.first().size)
        val exported = File(root,"exported.zip")
        repository.exportProject(item.id.value,Uri.fromFile(exported),item.title)
        java.util.zip.ZipFile(exported).use { zip ->
            assertEquals(records.map { it.first }.toSet(),zip.entries().asSequence().map { it.name }.toSet())
            records.forEach { (name, bytes) -> assertArrayEquals(bytes,zip.getInputStream(zip.getEntry(name)).readBytes()) }
        }
        assertEquals(ImportResult.Duplicate,repository.importProject(Uri.fromFile(exported)))
    }
    @Test fun imageProjectIsPlayableAndKeepsAdditionalAssets() = runBlocking {
        val image = png()
        val records = listOf("project.json" to """{"title":"Image project","type":"image","file":"art/picture.png"}""".toByteArray(),
            "art/picture.png" to image, "notes.txt" to "preserve me".toByteArray())
        assertEquals(ImportResult.Added, repository.importProject(archive("image.zip", records)))
        val item = repository.wallpapers.first().single()
        assertEquals(WallpaperKind.Image, item.kind); assertArrayEquals(image, File(item.filePath).readBytes())
        assertTrue(File(item.thumbnailPath).isFile)
    }
    @Test fun deletingProjectRemovesItsAssetsAndIndexWithoutTouchingOtherFiles() = runBlocking {
        val records = listOf("project.json" to """{"title":"Delete me","type":"image","file":"picture.png"}""".toByteArray(),"picture.png" to png(),"asset.bin" to byteArrayOf(1,2,3))
        assertEquals(ImportResult.Added,repository.importProject(archive("delete.zip",records)))
        val item = repository.wallpapers.first().single()
        val unrelated = File(root,"leave-me.txt").apply { writeText("keep") }
        repository.delete(item.id.value)
        assertTrue(repository.wallpapers.first().isEmpty()); assertFalse(File(item.filePath).exists())
        assertEquals("keep",unrelated.readText())
        repository.delete(item.id.value)
    }
    @Test fun traversalConflictsMissingEntryAndCancellationNeverPublishPartialProjects() = runBlocking {
        val invalid = listOf(
            listOf("../escaped" to byteArrayOf(1)),
            listOf("same" to byteArrayOf(1), "SAME" to byteArrayOf(2)),
            listOf("project.json" to """{"type":"scene","file":"missing.pkg"}""".toByteArray()),
            listOf("project.json" to """{"type":"scene","file":"../escape.pkg"}""".toByteArray()))
        invalid.forEachIndexed { index, entries ->
            assertNotEquals(ImportResult.Added, repository.importProject(archive("invalid-$index.zip", entries)))
            assertTrue(repository.wallpapers.first().isEmpty())
        }
        try {
            repository.importProject(archive("cancel.zip", listOf("large.bin" to ByteArray(150_000)))) { throw CancellationException("User cancelled") }
            fail("Cancellation swallowed")
        } catch (_: CancellationException) { }
        assertTrue(repository.wallpapers.first().isEmpty())
        assertTrue(File(root, "library").listFiles().orEmpty().isEmpty())
        assertFalse(File(root, "escaped").exists())
    }
}
