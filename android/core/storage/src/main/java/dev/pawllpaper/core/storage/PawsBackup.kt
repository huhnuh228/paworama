package dev.pawllpaper.core.storage

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

enum class PawsBackup(val fileName: String, private val entryName: String) {
    Settings("paworama-settings.paws", "settings.json"),
    Playlists("paworama-playlists.paws", "playlists.json");

    suspend fun write(output: OutputStream, json: String) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        require(bytes.size <= 2 * 1024 * 1024)
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry(entryName))
            zip.write(bytes)
            zip.closeEntry()
        }
    }

    suspend fun read(input: InputStream): String {
        val bytes = input.readBounded(3 * 1024 * 1024)
        val isZip = bytes.size >= 4 && bytes[0] == 80.toByte() && bytes[1] == 75.toByte()
        if (!isZip) {
            require(this == Settings && bytes.size <= 2 * 1024 * 1024)
            return bytes.toString(Charsets.UTF_8)
        }
        return ZipInputStream(bytes.inputStream()).use { zip ->
            val entry = zip.nextEntry
            require(entry != null && !entry.isDirectory && entry.name == entryName)
            val payload = zip.readBounded(2 * 1024 * 1024)
            require(zip.nextEntry == null)
            payload.toString(Charsets.UTF_8)
        }
    }

    companion object {
        const val MIME_TYPE = "application/vnd.paworama.paws"

        suspend fun readShared(input: InputStream): Pair<PawsBackup, String>? =
            ZipInputStream(input).use { zip ->
                val entry = zip.nextEntry ?: return@use null
                val backup = entries.firstOrNull { !entry.isDirectory && entry.name == it.entryName }
                    ?: return@use null
                val payload = zip.readBounded(2 * 1024 * 1024)
                require(zip.nextEntry == null)
                backup to payload.toString(Charsets.UTF_8)
            }
    }

}

private suspend fun InputStream.readBounded(limit: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = read(buffer)
        if (count < 0) return output.toByteArray()
        require(output.size() + count <= limit)
        output.write(buffer, 0, count)
    }
}
