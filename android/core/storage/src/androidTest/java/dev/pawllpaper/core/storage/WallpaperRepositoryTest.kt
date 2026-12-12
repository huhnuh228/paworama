package dev.pawllpaper.core.storage

import android.graphics.Bitmap
import android.net.Uri
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class WallpaperRepositoryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var directory: File
    private lateinit var database: WallpaperDatabase
    private lateinit var repository: WallpaperRepository
    private lateinit var dbName: String
    @Before fun setup() {
        directory = File(context.cacheDir, "import-test-${UUID.randomUUID()}").apply { mkdirs() }
        dbName = "test-${UUID.randomUUID()}.db"
        database = Room.databaseBuilder(context, WallpaperDatabase::class.java, dbName).build()
        repository = WallpaperRepository(context, database, File(directory, "library"))
    }
    @After fun cleanup() {
        database.close()
        context.deleteDatabase(dbName)
        directory.deleteRecursively()
    }
    private fun image(): File = File(directory, "sample.png").also { file ->
        val bitmap = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.BLUE)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
    @Test fun importIsOfflineAndSurvivesDatabaseReopen() = runBlocking {
        val original = image()
        assertEquals(ImportResult.Added, repository.import(Uri.fromFile(original)))
        assertTrue(original.delete())
        database.close()
        database = Room.databaseBuilder(context, WallpaperDatabase::class.java, dbName).build()
        repository = WallpaperRepository(context, database, File(directory, "library"))
        val record = repository.wallpapers.first().single()
        assertEquals("sample.png", record.title)
        assertTrue(File(record.filePath).length() > 0)
        assertTrue(File(record.thumbnailPath).length() > 0)
    }
    @Test fun duplicateContentDoesNotCreateAnotherEntry() = runBlocking {
        val original = image()
        assertEquals(ImportResult.Added, repository.import(Uri.fromFile(original)))
        val renamed = File(directory, "different-name.png")
        original.copyTo(renamed)
        assertEquals(ImportResult.Duplicate, repository.import(Uri.fromFile(renamed)))
        assertEquals(1, repository.wallpapers.first().size)
        assertEquals(1, File(directory, "library").listFiles()!!.size)
    }
    @Test fun videoProducesAReadableThumbnail() = runBlocking {
        val file = File(directory, "sample.mp4")
        InstrumentationRegistry.getInstrumentation().context.assets.open("sample.mp4").use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        assertEquals(ImportResult.Added, repository.import(Uri.fromFile(file)))
        val record = repository.wallpapers.first().single()
        assertEquals(dev.pawllpaper.core.model.WallpaperKind.Video, record.kind)
        val thumbnail = android.graphics.BitmapFactory.decodeFile(record.thumbnailPath)
        assertNotNull(thumbnail)
        assertTrue(thumbnail.width <= 512)
        thumbnail.recycle()
    }
    @Test fun invalidMediaAndUnsupportedFilesAreNotPublished() = runBlocking {
        val invalid = File(directory, "invalid.png").apply { writeText("not an image") }
        val unsupported = File(directory, "notes.txt").apply { writeText("test") }
        assertEquals(ImportResult.Unsupported, repository.import(Uri.fromFile(invalid)))
        assertEquals(ImportResult.Unsupported, repository.import(Uri.fromFile(unsupported)))
        assertEquals(ImportResult.Failed, repository.import(Uri.fromFile(File(directory, "missing.png"))))
        assertTrue(repository.wallpapers.first().isEmpty())
        assertTrue(File(directory, "library").listFiles()!!.isEmpty())
    }
}
