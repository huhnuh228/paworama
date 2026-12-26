package dev.pawllpaper.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import dev.pawllpaper.core.model.Wallpaper
import dev.pawllpaper.core.model.WallpaperKind
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ShareFileProvider : FileProvider()

internal fun shareName(title: String): String =
    title.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").take(100).trim(' ', '.').ifBlank { "Wallpaper" }

internal suspend fun shareExport(context: Context, name: String, mime: String, write: suspend (File) -> Unit) {
    val directory = withContext(Dispatchers.IO) {
        File(context.cacheDir, "shared-exports").apply { mkdirs() }.let {
            java.nio.file.Files.createTempDirectory(it.toPath(), "export-").toFile()
        }
    }
    val file = File(directory, name)
    try {
        withContext(Dispatchers.IO) { write(file) }
        shareFile(context, file, name, mime)
    } catch (failure: Exception) {
        directory.deleteRecursively()
        throw failure
    }
}

internal suspend fun shareMedia(context: Context, wallpaper: Wallpaper) {
    val file = File(wallpaper.filePath)
    val formats = MimeTypeMap.getSingleton()
    val mime = withContext(Dispatchers.IO) {
        check(file.isFile)
        when (wallpaper.kind) {
            WallpaperKind.Gif -> "image/gif"
            WallpaperKind.Image -> BitmapFactory.Options().also {
                it.inJustDecodeBounds = true
                BitmapFactory.decodeFile(file.path, it)
            }.outMimeType ?: "image/*"
            WallpaperKind.Video -> {
                val retriever = android.media.MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.path)
                    retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
                        ?.takeIf { it.startsWith("video/") }
                        ?: formats.getMimeTypeFromExtension(wallpaper.title.substringAfterLast('.', "").lowercase())
                            ?.takeIf { it.startsWith("video/") } ?: "video/*"
                } finally {
                    retriever.release()
                }
            }
            else -> error("Wallpaper is a project")
        }
    }
    val title = shareName(wallpaper.title)
    val extension = formats.getExtensionFromMimeType(mime)
    val originalMime = formats.getMimeTypeFromExtension(title.substringAfterLast('.', "").lowercase())
    val name = if (extension != null && originalMime != mime) "$title.$extension" else title
    shareFile(context, file, name, mime)
}

private fun shareFile(context: Context, file: File, name: String, mime: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.sharing", file, name)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, null))
}

internal fun Intent.sharedWallpaperUris(): List<Uri> = runCatching {
    val uris = when (action) {
        Intent.ACTION_SEND -> listOfNotNull(
            if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") getParcelableExtra<Uri>(Intent.EXTRA_STREAM),
        )
        Intent.ACTION_SEND_MULTIPLE ->
            if (Build.VERSION.SDK_INT >= 33) getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else @Suppress("DEPRECATION") getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        else -> emptyList()
    }
    uris.filter { it.scheme == "content" }.distinct().take(32)
}.getOrDefault(emptyList())
