package dev.pawllpaper.core.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.room.Room
import dev.pawllpaper.core.model.*
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface ImportResult {
    data object Added : ImportResult
    data object Duplicate : ImportResult
    data object Unsupported : ImportResult
    data object Failed : ImportResult
}

class WallpaperRepository(context: Context, internal val database: WallpaperDatabase, internal val root: File = File(context.filesDir, "wallpapers")) {
    private val context = context.applicationContext
    internal val mutex = Mutex()
    val wallpapers = database.wallpapers().observeAll().map { rows ->
        rows.map { Wallpaper(WallpaperId(it.id), it.title, WallpaperKind.valueOf(it.kind), it.filePath, it.thumbnailPath, it.sizeBytes, it.importedAt) }
    }

    suspend fun import(uri: Uri): ImportResult = importMedia(uri) {}

    suspend fun importMedia(uri: Uri, resolved: (String) -> Unit): ImportResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            root.mkdirs()
            root.listFiles()?.filter { it.name.startsWith(".import-") }?.forEach { it.deleteRecursively() }
            val staging = File(root, ".import-${UUID.randomUUID()}")
            var published: File? = null
            var committed = false
            try {
                check(staging.mkdir())
                val title = displayName(uri)
                val mime = context.contentResolver.getType(uri)
                    ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(title.substringAfterLast('.', "").lowercase())
                val kind = when {
                    mime == "image/gif" -> WallpaperKind.Gif
                    mime?.startsWith("image/") == true -> WallpaperKind.Image
                    mime?.startsWith("video/") == true -> WallpaperKind.Video
                    else -> return@withLock ImportResult.Unsupported
                }
                val media = File(staging, "media")
                val digest = MessageDigest.getInstance("SHA-256")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    media.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (staging.usableSpace < 16L * 1024 * 1024) throw IOException("Insufficient space")
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                        }
                    }
                } ?: throw IOException("Cannot open document")
                val id = digest.digest().joinToString("") { "%02x".format(it) }
                if (database.wallpapers().find(id) != null) {
                    resolved(id)
                    return@withLock ImportResult.Duplicate
                }
                val thumbnail = thumbnail(media, kind) ?: return@withLock ImportResult.Unsupported
                try {
                    File(staging, "thumbnail.jpg").outputStream().use { check(thumbnail.compress(Bitmap.CompressFormat.JPEG, 85, it)) }
                } finally { thumbnail.recycle() }
                currentCoroutineContext().ensureActive()
                val destination = File(root, id)
                if (destination.exists()) check(destination.deleteRecursively())
                check(staging.renameTo(destination))
                published = destination
                withContext(NonCancellable) {
                    database.wallpapers().insert(WallpaperRecord(id, title, kind.name,
                        File(destination, "media").absolutePath, File(destination, "thumbnail.jpg").absolutePath,
                        File(destination, "media").length(), System.currentTimeMillis()))
                    committed = true
                }
                resolved(id)
                ImportResult.Added
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                ImportResult.Failed
            } catch (_: RuntimeException) {
                ImportResult.Failed
            } finally {
                staging.deleteRecursively()
                if (!committed) published?.deleteRecursively()
            }
        }
    }

    suspend fun delete(id: String): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            val record = database.wallpapers().find(id) ?: return@withLock
            val directory = File(root,record.id).canonicalFile
            require(directory.parentFile == root.canonicalFile)
            val trash = File(root,".deleted-${UUID.randomUUID()}")
            withContext(NonCancellable) {
                val moved = directory.exists()
                if (moved) check(directory.renameTo(trash)) { "Cannot remove local files" }
                try { database.wallpapers().delete(id) }
                catch (error: Exception) { if (moved) check(trash.renameTo(directory)); throw error }
                if (moved) trash.deleteRecursively()
                VisualSamples.forget(context, id)
            }
            root.listFiles()?.filter { it.name.startsWith(".deleted-") }?.forEach { it.deleteRecursively() }
        }
    }

    suspend fun exportProject(id: String, destination: Uri, title: String): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            val record = database.wallpapers().find(id) ?: throw IOException("Wallpaper unavailable")
            val directory = File(root, record.id).canonicalFile
            require(directory.parentFile == root.canonicalFile)
            val source = File(record.filePath).canonicalFile
            require(source.isFile && source.path.startsWith(directory.path + File.separator))
            context.contentResolver.openOutputStream(destination, "wt")?.use { output ->
                java.util.zip.ZipOutputStream(output.buffered()).use { zip ->
                    suspend fun add(name: String, file: File) {
                        require(file.canonicalPath.startsWith(directory.path + File.separator))
                        zip.putNextEntry(java.util.zip.ZipEntry(name))
                        file.inputStream().use { input ->
                            val buffer = ByteArray(65536)
                            while (true) { currentCoroutineContext().ensureActive(); val count = input.read(buffer); if (count < 0) break; zip.write(buffer,0,count) }
                        }
                        zip.closeEntry()
                    }
                    if (id.startsWith("project-")) {
                        val project = generateSequence(source.parentFile) { it.parentFile?.takeIf { parent -> parent.path.startsWith(directory.path + File.separator) } }
                            .firstOrNull { File(it,"project.json").isFile } ?: throw IOException("Project manifest unavailable")
                        project.walkTopDown().filter { it.isFile }.forEach { add(it.relativeTo(project).invariantSeparatorsPath,it) }
                    } else {
                        val type = if (record.kind == WallpaperKind.Video.name) "video" else "image"
                        val name = if (record.kind == WallpaperKind.Gif.name) "wallpaper.gif" else "wallpaper"
                        zip.putNextEntry(java.util.zip.ZipEntry("project.json"))
                        zip.write(org.json.JSONObject().put("title",title).put("type",type).put("file",name).toString().toByteArray(Charsets.UTF_8)); zip.closeEntry()
                        add(name,source)
                    }
                }
            } ?: throw IOException("Cannot open destination")
        }
    }

    suspend fun importProject(uri: Uri, folder: Boolean = false, progress: (ProjectImportProgress) -> Unit = {}): ImportResult =
        importProjectWithId(uri, folder, progress) {}

    suspend fun importProjectWithId(
        uri: Uri,
        folder: Boolean = false,
        progress: (ProjectImportProgress) -> Unit = {},
        resolved: (String) -> Unit,
    ): ImportResult = withContext(Dispatchers.IO) {
        mutex.withLock { ProjectImporter(context, database, root, ::thumbnail).import(uri, folder, progress, resolved) }
    }

    suspend fun withExistingProject(id: String, action: () -> Unit) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (id.startsWith("project-") && database.wallpapers().find(id)?.let { File(it.filePath).isFile } == true) {
                action()
            }
        }
    }

    private fun displayName(uri: Uri): String {
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst() && !it.isNull(0)) return it.getString(0)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "Wallpaper"
    }

    private fun thumbnail(file: File, kind: WallpaperKind): Bitmap? {
        if (kind == WallpaperKind.Video) {
            val retriever = MediaMetadataRetriever()
            return try {
                retriever.setDataSource(file.absolutePath)
                val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return null
                val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return null
                if (width <= 0 || height <= 0) return null
                val scale = minOf(1f, 512f / maxOf(width, height))
                retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    maxOf(1, (width * scale).toInt()), maxOf(1, (height * scale).toInt()))
            } finally { retriever.release() }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply { inSampleSize = 1 }
        while (maxOf(bounds.outWidth, bounds.outHeight) / options.inSampleSize > 1024) options.inSampleSize *= 2
        return BitmapFactory.decodeFile(file.absolutePath, options)
    }

    companion object {
        fun create(context: Context): WallpaperRepository = WallpaperRepository(context,
            Room.databaseBuilder(context.applicationContext, WallpaperDatabase::class.java, "wallpapers.db").build())
    }
}
