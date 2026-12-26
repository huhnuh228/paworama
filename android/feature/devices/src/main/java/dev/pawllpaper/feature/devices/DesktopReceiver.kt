package dev.pawllpaper.feature.devices

import android.content.Context
import android.net.Uri
import dev.pawllpaper.core.network.DesktopTransferSink
import dev.pawllpaper.core.storage.*
import java.io.*
import java.security.MessageDigest
import java.util.UUID
import org.json.*

data class ReceivedPackage(val id: String, val title: String, val name: String, val bytes: Long, val sha256: String, val imported: Boolean = false, val projectId: String? = null)
internal class DesktopReceiver(context: Context, private val repository: WallpaperRepository,
    private val progress: (String, Long, Long) -> Unit, private val complete: (ReceivedPackage) -> Unit, private val remoteCancelled: () -> Unit = {}) : DesktopTransferSink {
    private val root = RetainedPackages(context).root
    private var output: FileOutputStream? = null
    private var stage: File? = null
    private var total = 0L
    private var received = 0L
    private var title = ""
    private var name = ""
    private var lastProgress = 0L
    init { root.listFiles()?.filter { it.extension == "part" }?.forEach { it.delete() } }
    override fun start(file: String, title: String, size: Long) {
        cancel()
        require(size in 1..4L * 1024 * 1024 * 1024 && root.usableSpace > size + 32L * 1024 * 1024) { "Insufficient storage for project" }
        this.title = title.take(500).ifBlank { "Desktop wallpaper" }; name = file.replace('\\', '/').substringAfterLast('/').take(200)
        total = size; received = 0; lastProgress = 0
        stage = File(root, "${UUID.randomUUID()}.part"); output = FileOutputStream(stage!!)
        progress(this.title, received, total)
    }
    override suspend fun data(bytes: ByteArray) {
        val sink = output ?: throw IOException("No active desktop transfer")
        if (bytes.isEmpty() || received + bytes.size > total || root.usableSpace < 16L * 1024 * 1024) throw IOException("Invalid transfer data or storage full")
        sink.write(bytes); received += bytes.size
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastProgress > 150) { progress(title, received, total); lastProgress = now }
        if (received == total) {
            sink.fd.sync(); sink.close(); output = null
            val file = stage!!; val id = file.nameWithoutExtension
            val destination = File(root, "$id.package")
            check(file.renameTo(destination)); stage = null
            val digest = MessageDigest.getInstance("SHA-256")
            destination.inputStream().use { input -> val buffer = ByteArray(65536); while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) } }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            val isZip = destination.inputStream().use { it.read() == 0x50 && it.read() == 0x4b }
            var projectId: String? = null
            val imported = if (isZip) repository.importProjectWithId(Uri.fromFile(destination)) { projectId = it } in setOf(ImportResult.Added, ImportResult.Duplicate) else false
            val item = ReceivedPackage(id, title, name, total, hash, imported, projectId)
            val metadata = JSONObject().put("title", title).put("name", name).put("bytes", total).put("sha256", hash).put("imported", imported).put("projectId", projectId)
            val temporary = File(root, "$id.json.part"); temporary.writeText(metadata.toString()); check(temporary.renameTo(File(root, "$id.json")))
            complete(item)
        }
    }
    override fun cancelFromDesktop() {
        cancel()
        remoteCancelled()
    }

    override fun cancel() { try { output?.close() } finally { output = null; stage?.delete(); stage = null } }
}
