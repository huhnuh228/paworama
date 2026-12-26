package dev.pawllpaper.core.storage

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import dev.pawllpaper.core.model.WallpaperKind
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

data class PortableSummary(val archive: PawsBackup, val json: String, val mediaCount: Int, val mediaBytes: Long)
data class PortableRestoreResult(val added: Int, val reused: Int, val missing: List<String>)

class PortableBackup(context: Context, private val repository: WallpaperRepository) {
    private val app = context.applicationContext

    suspend fun inspect(uri: Uri): PortableSummary? = withContext(Dispatchers.IO) {
        open(uri).use { input ->
            ZipInputStream(input.buffered()).use { zip ->
                if (zip.nextEntry?.name != "portable-paws.json") null else readHeader(zip).summary
            }
        }
    }

    suspend fun write(
        output: OutputStream,
        archive: PawsBackup,
        json: String,
        ids: Set<String>,
        progress: (Long, Long) -> Unit = { _, _ -> },
    ) = withContext(Dispatchers.IO) {
        repository.mutex.withLock {
            ConfigurationRepository.decode(json)
            require(ids.size <= 5000)
            val entries = ids.sorted().mapNotNull { id ->
                val row = repository.database.wallpapers().find(id) ?: return@mapNotNull null
                val directory = repository.root.child(id)
                val sourceFile = File(row.filePath).canonicalFile
                val source = sourceFile.relativeTo(directory).invariantSeparatorsPath
                val thumbnail = row.thumbnailPath.takeIf(String::isNotBlank)?.let { File(it).canonicalFile.relativeTo(directory).invariantSeparatorsPath }
                val project = if (id.startsWith("project-")) {
                    generateSequence(sourceFile.parentFile) { it.parentFile }
                        .takeWhile { it != directory }.firstOrNull { File(it, "project.json").isFile }
                        ?: error("Project manifest missing")
                } else null
                val assets = directory.walkTopDown().filter(File::isFile).mapNotNull { file ->
                    val name = file.relativeTo(directory).invariantSeparatorsPath
                    val include = if (project == null) name == source else file.path.startsWith(project.path + File.separator)
                    if (include || name == thumbnail) name to directory.child(name) else null
                }.toList()
                require(assets.any { it.first == source } && (thumbnail == null || assets.any { it.first == thumbnail }))
                Entry(row.id, row.title, WallpaperKind.valueOf(row.kind), source, thumbnail,
                    assets.sumOf { it.second.length() }, row.sizeBytes, row.importedAt) to assets
            }
            require(entries.sumOf { it.second.size } <= 50_000)
            val total = entries.sumOf { it.first.bytes }
            require(total <= maximumBytes)
            ZipOutputStream(output.buffered()).use { zip ->
                val header = JSONObject().put("version", 1).put("type", archive.name)
                    .put("configuration", JSONObject(json))
                    .put("wallpapers", JSONArray(entries.map { it.first.toJson() }))
                    .toString().toByteArray(Charsets.UTF_8)
                require(header.size <= headerLimit)
                zip.putNextEntry(ZipEntry("portable-paws.json"))
                zip.write(header)
                zip.closeEntry()
                var done = 0L
                var reported = 0L
                val buffer = ByteArray(64 * 1024)
                zip.setLevel(0)
                for ((entry, assets) in entries) for ((path, file) in assets) {
                    zip.putNextEntry(ZipEntry("media/${entry.id}/$path"))
                    file.inputStream().use { input ->
                        input.transferChunks(buffer) { count ->
                            zip.write(buffer, 0, count)
                            done += count
                            if (done - reported >= 1024 * 1024) {
                                reported = done
                                progress(done, total)
                            }
                        }
                    }
                    zip.closeEntry()
                }
                check(done == total)
                progress(done, total)
                zip.putNextEntry(ZipEntry("portable-complete"))
                zip.closeEntry()
            }
        }
    }

    suspend fun restore(
        uri: Uri,
        reviewed: PortableSummary,
        progress: (Long, Long) -> Unit = { _, _ -> },
        restoreConfiguration: suspend (PortableSummary) -> Unit,
    ): PortableRestoreResult = withContext(Dispatchers.IO) {
        repository.root.mkdirs()
        val stage = Files.createTempDirectory(repository.root.toPath(), ".portable-").toFile()
        try {
            val header = open(uri).use { raw ->
                ZipInputStream(raw.buffered()).use { zip ->
                    require(zip.nextEntry?.name == "portable-paws.json")
                    val header = readHeader(zip)
                    require(header.summary == reviewed)
                    extract(zip, stage, header, progress)
                    header
                }
            }
            for (record in header.entries.values) validate(stage.child(record.id), record)
            val config = ConfigurationRepository.decode(header.summary.json)
            val references = config.playlists.flatMap { it.wallpaperIds + it.entryControls.keys }.toSet()
            repository.mutex.withLock {
                currentCoroutineContext().ensureActive()
                withContext(NonCancellable) {
                    val moved = mutableListOf<File>()
                    try {
                        repository.database.withTransaction {
                            val dao = repository.database.wallpapers()
                            var added = 0
                            var reused = 0
                            for ((id, record) in header.entries) {
                                if (dao.find(id)?.let { File(it.filePath).isFile } == true) {
                                    reused++
                                    continue
                                }
                                val folder = repository.root.child(id)
                                check(!folder.exists() && stage.child(id).renameTo(folder))
                                moved.add(folder)
                                dao.insert(WallpaperRecord(id, record.title, record.kind.name, folder.child(record.media).path,
                                    record.thumbnail?.let { folder.child(it).path }.orEmpty(), record.size, record.importedAt))
                                added++
                            }
                            val missing = references.filter { dao.find(it)?.let { row -> File(row.filePath).isFile } != true }.sorted()
                            restoreConfiguration(header.summary)
                            PortableRestoreResult(added, reused, missing)
                        }
                    } catch (error: Throwable) {
                        moved.forEach { it.deleteRecursively() }
                        throw error
                    }
                }
            }
        } finally {
            stage.deleteRecursively()
        }
    }

    private fun open(uri: Uri) = app.contentResolver.openInputStream(uri) ?: error("Cannot open backup")

    private suspend fun extract(zip: ZipInputStream, stage: File, header: Header, progress: (Long, Long) -> Unit) {
        val remaining = header.entries.mapValues { it.value.bytes }.toMutableMap()
        val seen = HashSet<String>()
        val buffer = ByteArray(64 * 1024)
        var done = 0L
        var reported = 0L
        while (true) {
            val entry = zip.nextEntry ?: error("Backup ended before all media arrived")
            if (entry.name == "portable-complete") {
                require(!entry.isDirectory && zip.read() == -1 && zip.nextEntry == null)
                break
            }
            require(!entry.isDirectory && entry.name.startsWith("media/") && seen.size < 50_000 && seen.add(entry.name))
            val path = entry.name.removePrefix("media/")
            val id = path.substringBefore('/')
            val relative = path.substringAfter('/', "")
            require(id in remaining)
            val destination = stage.child(id).child(relative)
            destination.parentFile?.mkdirs()
            require(destination.createNewFile())
            destination.outputStream().use { output ->
                zip.transferChunks(buffer) { count ->
                    val left = remaining.getValue(id) - count
                    require(left >= 0)
                    check(stage.usableSpace > 16 * 1024 * 1024L)
                    remaining[id] = left
                    done += count
                    output.write(buffer, 0, count)
                    if (done - reported >= 1024 * 1024) {
                        reported = done
                        progress(done, header.summary.mediaBytes)
                    }
                }
            }
        }
        require(remaining.values.all { it == 0L })
        progress(done, header.summary.mediaBytes)
    }

    private suspend fun validate(folder: File, entry: Entry) {
        val source = folder.child(entry.media)
        require(source.isFile && (entry.thumbnail == null || folder.child(entry.thumbnail).isFile))
        val digest = MessageDigest.getInstance("SHA-256")
        val prefix = if (entry.id.startsWith("project-")) {
            val project = generateSequence(source.parentFile) { it.parentFile }
                .takeWhile { it != folder }.firstOrNull { File(it, "project.json").isFile } ?: error("Project manifest missing")
            require(project.path.startsWith(folder.path + File.separator))
            val manifest = File(project, "project.json")
            require(manifest.length() <= 2 * 1024 * 1024)
            val media = JSONObject(manifest.readText()).getString("file").replace('\\', '/')
            require(project.child(media) == source)
            for (file in project.walkTopDown().filter(File::isFile).sortedBy { it.relativeTo(project).invariantSeparatorsPath }) {
                val name = file.relativeTo(project).invariantSeparatorsPath.toByteArray(Charsets.UTF_8)
                digest.update(ByteBuffer.allocate(4).putInt(name.size).array())
                digest.update(name)
                digest.update(ByteBuffer.allocate(8).putLong(file.length()).array())
                file.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    input.transferChunks(buffer) { digest.update(buffer, 0, it) }
                }
            }
            require(folder.walkTopDown().filter(File::isFile).all { it.path.startsWith(project.path + File.separator) ||
                it.relativeTo(folder).invariantSeparatorsPath == entry.thumbnail })
            "project-"
        } else {
            require(entry.media == "media" && entry.kind in setOf(WallpaperKind.Image, WallpaperKind.Video, WallpaperKind.Gif))
            require(folder.walkTopDown().filter(File::isFile).all { it == source || it.relativeTo(folder).invariantSeparatorsPath == entry.thumbnail })
            source.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                input.transferChunks(buffer) { digest.update(buffer, 0, it) }
            }
            ""
        }
        require(entry.id == prefix + digest.digest().joinToString("") { "%02x".format(it) })
    }

    private fun File.child(path: String): File {
        require(path.isNotBlank() && path.length <= 2048 && path.none { it.isISOControl() || it == '\\' } &&
            path.split('/').none { it.isBlank() || it == "." || it == ".." })
        val candidate = File(this, path).canonicalFile
        require(candidate.path.startsWith(canonicalPath + File.separator))
        return candidate
    }

    private suspend fun readHeader(zip: ZipInputStream): Header {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        zip.transferChunks(buffer) {
            require(output.size() + it <= headerLimit)
            output.write(buffer, 0, it)
        }
        val value = JSONObject(output.toString("UTF-8"))
        require(value.getInt("version") == 1)
        val type = PawsBackup.valueOf(value.getString("type"))
        val json = value.getJSONObject("configuration").toString()
        ConfigurationRepository.decode(json)
        val list = value.getJSONArray("wallpapers")
        require(list.length() <= 5000)
        val entries = (0 until list.length()).map { Entry.fromJson(list.getJSONObject(it)) }.associateBy(Entry::id)
        require(entries.size == list.length())
        val bytes = entries.values.sumOf(Entry::bytes)
        require(bytes <= maximumBytes)
        return Header(PortableSummary(type, json, entries.size, bytes), entries)
    }

    private data class Header(val summary: PortableSummary, val entries: Map<String, Entry>)

    private data class Entry(
        val id: String, val title: String, val kind: WallpaperKind, val media: String, val thumbnail: String?,
        val bytes: Long, val size: Long, val importedAt: Long,
    ) {
        fun toJson() = JSONObject().put("id", id).put("title", title).put("kind", kind.name)
            .put("media", media).put("thumbnail", thumbnail).put("bytes", bytes).put("size", size).put("importedAt", importedAt)

        companion object {
            fun fromJson(json: JSONObject): Entry {
                val id = json.getString("id")
                val title = json.getString("title")
                val bytes = json.getLong("bytes")
                val size = json.getLong("size")
                val time = json.getLong("importedAt")
                require(id.matches(Regex("(project-)?[0-9a-f]{64}")) && title.length in 1..8192)
                require(bytes in 1..maximumBytes && size in 0..maximumBytes && time >= 0)
                val thumbnail = json.optString("thumbnail").ifBlank { null }
                require(thumbnail == null || thumbnail == "thumbnail.jpg")
                return Entry(id, title, WallpaperKind.valueOf(json.getString("kind")), json.getString("media"), thumbnail, bytes, size, time)
            }
        }
    }

    private companion object {
        const val maximumBytes = 8L * 1024 * 1024 * 1024
        const val headerLimit = 8 * 1024 * 1024
    }
}

private suspend inline fun InputStream.transferChunks(buffer: ByteArray, consume: (Int) -> Unit) {
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = read(buffer)
        if (count < 0) return
        if (count > 0) consume(count)
    }
}
