package dev.pawllpaper.core.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import dev.pawllpaper.core.model.WallpaperKind
import java.io.*
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlinx.coroutines.*
import org.json.JSONObject

data class ProjectImportProgress(val files: Int = 0, val bytes: Long = 0)

internal class ProjectImporter(private val context: Context, private val database: WallpaperDatabase, private val root: File,
    private val thumbnail: (File, WallpaperKind) -> android.graphics.Bitmap?) {
    private var files = 0
    private var bytes = 0L
    private var lastProgress = 0L
    private val paths = HashSet<String>()
    private val maximumBytes = 4L * 1024 * 1024 * 1024
    suspend fun import(uri: Uri, folder: Boolean, progress: (ProjectImportProgress) -> Unit, resolved: (String) -> Unit): ImportResult = withContext(Dispatchers.IO) {
        root.mkdirs()
        root.listFiles()?.filter { it.name.startsWith(".project-") }?.forEach { it.deleteRecursively() }
        val stage = File(root, ".project-${UUID.randomUUID()}")
        var published: File? = null
        var committed = false
        try {
            check(stage.mkdir())
            if (folder) {
                val document = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
                copyTree(document, stage, "", 0, progress)
            } else {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    ZipInputStream(BufferedInputStream(stream)).use { zip ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val entry = zip.nextEntry ?: break
                            val name = entry.name.trimEnd('/')
                            if (name.isBlank()) throw IOException("Invalid archive path")
                            val destination = safeFile(stage, name)
                            if (entry.isDirectory) {
                                register(name + "/")
                                if (!destination.mkdirs() && !destination.isDirectory) throw IOException("Invalid directory")
                            } else {
                                register(name)
                                destination.parentFile?.mkdirs()
                                copy(zip, destination, progress)
                            }
                            zip.closeEntry()
                        }
                    }
                } ?: throw IOException("Cannot open archive")
            }
            val project = if (File(stage, "project.json").isFile) stage else {
                val children = stage.listFiles().orEmpty()
                if (children.size != 1 || !children[0].isDirectory || !File(children[0], "project.json").isFile) return@withContext ImportResult.Unsupported
                children[0]
            }
            val manifest = File(project, "project.json")
            if (manifest.length() > 1024 * 1024) return@withContext ImportResult.Unsupported
            val metadata = JSONObject(manifest.readText())
            val title = metadata.optString("title").take(500).ifBlank { "Wallpaper project" }
            val kind = when (metadata.optString("type").lowercase()) {
                "video" -> WallpaperKind.Video; "image" -> WallpaperKind.Image
                "scene" -> WallpaperKind.Scene; "web" -> WallpaperKind.Web; "application" -> WallpaperKind.Application
                else -> return@withContext ImportResult.Unsupported
            }
            val entryName = metadata.optString("file").replace('\\', '/')
            val entry = safeFile(project, entryName)
            if (!entry.isFile) return@withContext ImportResult.Unsupported
            val actualKind = if (kind == WallpaperKind.Image && entry.extension.equals("gif", true)) WallpaperKind.Gif else kind
            val digest = MessageDigest.getInstance("SHA-256")
            project.walkTopDown().filter { it.isFile }.sortedBy { it.relativeTo(project).invariantSeparatorsPath }.forEach { file ->
                currentCoroutineContext().ensureActive()
                val path = file.relativeTo(project).invariantSeparatorsPath.toByteArray(Charsets.UTF_8)
                digest.update(java.nio.ByteBuffer.allocate(4).putInt(path.size).array()); digest.update(path)
                digest.update(java.nio.ByteBuffer.allocate(8).putLong(file.length()).array())
                file.inputStream().use { input ->
                    val buffer = ByteArray(65536)
                    while (true) { currentCoroutineContext().ensureActive(); val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
                }
            }
            val id = "project-" + digest.digest().joinToString("") { "%02x".format(it) }
            if (database.wallpapers().find(id) != null) {
                resolved(id)
                return@withContext ImportResult.Duplicate
            }
            var thumbnailRelative = ""
            val previewName = metadata.optString("preview").replace('\\', '/')
            val preview = previewName.takeIf { it.isNotBlank() }?.let { safeFile(project, it) }?.takeIf { it.isFile }
            val thumb = if (actualKind in setOf(WallpaperKind.Video, WallpaperKind.Image, WallpaperKind.Gif)) thumbnail(entry, actualKind)
                else preview?.let { thumbnail(it, WallpaperKind.Image) }
            if (actualKind in setOf(WallpaperKind.Video, WallpaperKind.Image, WallpaperKind.Gif) && thumb == null) return@withContext ImportResult.Unsupported
            val projectRelative = if (project == stage) "" else project.name + "/"
            val payload = File(root, ".project-${UUID.randomUUID()}")
            check(payload.mkdir())
            try {
                check(stage.renameTo(File(payload, "payload")))
                if (thumb != null) {
                    try { File(payload, "thumbnail.jpg").outputStream().use { check(thumb.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it)) } }
                    finally { thumb.recycle() }
                    thumbnailRelative = "thumbnail.jpg"
                }
                currentCoroutineContext().ensureActive()
                val destination = File(root, id)
                if (destination.exists()) check(destination.deleteRecursively())
                check(payload.renameTo(destination)); published = destination
                withContext(NonCancellable) {
                    database.wallpapers().insert(WallpaperRecord(id, title, actualKind.name,
                        File(destination, "payload/$projectRelative$entryName").absolutePath,
                        if (thumbnailRelative.isBlank()) "" else File(destination, thumbnailRelative).absolutePath,
                        bytes, System.currentTimeMillis()))
                    committed = true
                }
            } finally { payload.deleteRecursively() }
            progress(ProjectImportProgress(files, bytes))
            resolved(id)
            ImportResult.Added
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { ImportResult.Failed }
        finally { stage.deleteRecursively(); if (!committed) published?.deleteRecursively() }
    }
    private fun safeFile(base: File, path: String): File {
        if (path.isBlank() || path.length > 1024 || path.startsWith('/') || path.contains('\\') || path.contains(':') || path.contains('\u0000') ||
            path.split('/').any { it.isBlank() || it == "." || it == ".." } || path.count { it == '/' } > 32) throw IOException("Invalid project path")
        val file = File(base, path).canonicalFile
        if (!file.path.startsWith(base.canonicalPath + File.separator)) throw IOException("Invalid project path")
        return file
    }
    private fun register(path: String) {
        if (++files > 20_000 || !paths.add(path.lowercase(java.util.Locale.ROOT))) throw IOException("Too many or conflicting files")
    }
    private suspend fun copy(input: InputStream, destination: File, progress: (ProjectImportProgress) -> Unit) {
        destination.outputStream().use { output ->
            val buffer = ByteArray(65536)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer); if (count < 0) break
                bytes += count
                if (bytes > maximumBytes || root.usableSpace < 32L * 1024 * 1024) throw IOException("Project exceeds available storage")
                output.write(buffer, 0, count)
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - lastProgress > 150) { progress(ProjectImportProgress(files, bytes)); lastProgress = now }
            }
        }
    }
    private suspend fun copyTree(document: Uri, stage: File, prefix: String, depth: Int, progress: (ProjectImportProgress) -> Unit) {
        if (depth > 32) throw IOException("Project too deep")
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(document, DocumentsContract.getDocumentId(document))
        context.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                currentCoroutineContext().ensureActive()
                val name = cursor.getString(1) ?: throw IOException("Missing name")
                if (name.contains('/')) throw IOException("Invalid name")
                val path = prefix + name
                val target = safeFile(stage, path)
                val child = DocumentsContract.buildDocumentUriUsingTree(document, cursor.getString(0))
                if (cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                    register(path + "/"); check(target.mkdirs()); copyTree(child, stage, "$path/", depth + 1, progress)
                } else {
                    register(path)
                    context.contentResolver.openInputStream(child)?.use { copy(it, target, progress) } ?: throw IOException("Missing file")
                }
            }
        } ?: throw IOException("Cannot read folder")
    }
}
