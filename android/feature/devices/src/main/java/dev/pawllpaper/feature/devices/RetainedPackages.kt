package dev.pawllpaper.feature.devices

import android.content.Context
import java.io.File
import java.util.UUID
import org.json.JSONObject

internal class RetainedPackages(context: Context) {
    val root = File(context.filesDir, "desktop-inbox").apply { mkdirs() }

    fun source(id: String): File {
        require(UUID.fromString(id).toString() == id)
        return File(root, "$id.package")
    }

    private fun receipt(id: String) = File(root, "$id.json")

    fun list(): List<ReceivedPackage> = root.listFiles().orEmpty()
        .filter { it.extension == "json" }
        .sortedByDescending(File::lastModified)
        .mapNotNull { metadata ->
            runCatching {
                val id = metadata.nameWithoutExtension
                val file = source(id)
                if (!file.isFile || metadata.length() !in 1..16_384) return@runCatching null
                val json = JSONObject(metadata.readText())
                ReceivedPackage(id, json.getString("title"), json.getString("name"), file.length(),
                    json.getString("sha256"), json.optBoolean("imported"), json.optString("projectId").takeIf { it.isNotBlank() })
            }.getOrNull()
        }

    fun link(id: String, projectId: String) {
        val metadata = receipt(id)
        val atomic = android.util.AtomicFile(metadata)
        val json = JSONObject(metadata.readText()).put("imported", true).put("projectId", projectId)
        val output = atomic.startWrite()
        try {
            output.write(json.toString().toByteArray(Charsets.UTF_8))
            atomic.finishWrite(output)
        } catch (error: Exception) {
            atomic.failWrite(output)
            throw error
        }
    }

    fun expiredCopies(now: Long): List<ReceivedPackage> =
        list().filter { it.projectId != null && source(it.id).lastModified() in 1 until (now - 86_400_000L) }

    fun remove(id: String) {
        val file = source(id)
        val metadata = receipt(id)
        check(metadata.isFile)
        check(!file.exists() || file.delete())
        metadata.delete()
    }
}
