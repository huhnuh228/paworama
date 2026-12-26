package dev.pawllpaper.app

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal data class GitHubUpdate(val version: String, val url: URI, val size: Long, val sha256: String)

internal sealed interface UpdateCheck {
    data object NoRelease : UpdateCheck
    data object RateLimited : UpdateCheck
    data object Current : UpdateCheck
    data object MissingApk : UpdateCheck
    data class Available(val update: GitHubUpdate) : UpdateCheck
}

private const val MaxApkBytes = 250L * 1024 * 1024
private val releasedVersion = Regex("v?([0-9]{1,9})[.]([0-9]{1,9})[.]([0-9]{1,9})")
private val githubHosts = setOf("api.github.com", "github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")

internal fun parseGitHubRelease(json: JSONObject, installedVersion: String, repository: String): UpdateCheck {
    fun numbers(value: String) = releasedVersion.matchEntire(value)?.groupValues?.drop(1)?.map(String::toInt)
    val version = json.getString("tag_name")
    val remote = numbers(version) ?: return UpdateCheck.NoRelease
    val current = numbers(installedVersion) ?: throw IOException("Invalid installed version")
    val difference = remote.zip(current).firstOrNull { (a, b) -> a != b }
    if (json.optBoolean("draft") || json.optBoolean("prerelease")) return UpdateCheck.NoRelease
    if (difference == null || difference.first < difference.second) return UpdateCheck.Current

    val assets = json.getJSONArray("assets")
    val apk = (0 until assets.length()).map(assets::getJSONObject).firstOrNull {
        it.optString("name").equals("Paworama.apk", ignoreCase = true) && it.optString("state") == "uploaded"
    } ?: return UpdateCheck.MissingApk
    val url = URI(apk.getString("browser_download_url"))
    val size = apk.getLong("size")
    val digest = apk.optString("digest")
    val path = "/$repository/releases/download/$version/${apk.getString("name")}"
    if (url.scheme != "https" || url.host != "github.com" || url.path != path ||
        url.port != -1 || url.userInfo != null || url.query != null || url.fragment != null ||
        size !in 1..MaxApkBytes || !digest.matches(Regex("sha256:[a-f0-9]{64}"))
    ) return UpdateCheck.MissingApk
    return UpdateCheck.Available(GitHubUpdate(version.removePrefix("v"), url, size, digest.removePrefix("sha256:")))
}

internal class GitHubUpdates(private val context: Context, private val repository: String) {
    suspend fun check(): UpdateCheck = withContext(Dispatchers.IO) {
        val connection = connect(URI("https://api.github.com/repos/$repository/releases/latest"), api = true)
        try {
            when (connection.responseCode) {
                404 -> UpdateCheck.NoRelease
                429 -> UpdateCheck.RateLimited
                403 -> if (connection.getHeaderField("X-RateLimit-Remaining") == "0" ||
                    connection.getHeaderField("Retry-After") != null
                ) UpdateCheck.RateLimited else throw IOException("GitHub update check forbidden")
                200 -> connection.inputStream.use {
                    val raw = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        ensureActive()
                        val count = it.read(buffer)
                        if (count < 0) break
                        if (raw.size() + count > 1024 * 1024) throw IOException("Release metadata too large")
                        raw.write(buffer, 0, count)
                    }
                    parseGitHubRelease(JSONObject(raw.toString("UTF-8")), BuildConfig.VERSION_NAME, repository)
                }
                else -> throw IOException("GitHub update check failed")
            }
        } finally {
            connection.disconnect()
        }
    }

    suspend fun download(update: GitHubUpdate, progress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, "updates").apply { mkdirs() }
        val staging = File.createTempFile("paworama-update-", ".apk", context.cacheDir)
        val ready = File(folder, "Paworama-${update.version}.apk")
        try {
            val connection = connect(update.url)
            try {
                if (connection.responseCode != 200) throw IOException("Update download failed")
                val hash = MessageDigest.getInstance("SHA-256")
                var bytes = 0L
                connection.inputStream.use { input ->
                    staging.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var lastReported = 0L
                        while (true) {
                            ensureActive()
                            val count = input.read(buffer)
                            if (count == -1) break
                            bytes += count
                            if (bytes > update.size) throw IOException("Update is larger than expected")
                            output.write(buffer, 0, count)
                            hash.update(buffer, 0, count)
                            if (bytes - lastReported >= 512 * 1024 || bytes == update.size) {
                                lastReported = bytes
                                progress(bytes.toFloat() / update.size)
                            }
                        }
                    }
                }
                val digest = hash.digest().joinToString("") { "%02x".format(it) }
                if (bytes != update.size || digest != update.sha256) throw IOException("Update checksum does not match")
            } finally {
                connection.disconnect()
            }
            verify(staging, update.version)
            ensureActive()
            if (!staging.renameTo(ready)) throw IOException("Cannot save verified update")
            folder.listFiles()?.filter { it.extension == "apk" && it != ready }?.forEach { it.delete() }
            ready
        } finally {
            staging.delete()
        }
    }

    @Suppress("DEPRECATION")
    private fun verify(file: File, version: String) {
        val packages = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val candidate = packages.getPackageArchiveInfo(file.absolutePath, flags) ?: throw IOException("Unreadable APK")
        val installed = packages.getPackageInfo(context.packageName, flags)
        fun PackageInfo.signers() =
            (if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures).orEmpty().toSet()
        fun PackageInfo.code() = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()
        val signature = installed.signers()
        if (candidate.packageName != context.packageName || candidate.versionName != version ||
            candidate.code() <= installed.code() || signature.isEmpty() || candidate.signers() != signature
        ) throw IncompatibleUpdate()
    }

    private fun connect(start: URI, api: Boolean = false): HttpsURLConnection {
        var url = start
        repeat(5) {
            if (url.scheme != "https" || url.host !in githubHosts || url.port != -1 || url.userInfo != null) {
                throw IOException("Unexpected update host")
            }
            val connection = url.toURL().openConnection() as HttpsURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 12_000
            connection.readTimeout = 15_000
            if (api) connection.setRequestProperty("Accept", "application/vnd.github+json")
            try {
                if (connection.responseCode !in setOf(301, 302, 303, 307, 308)) return connection
                val location = connection.getHeaderField("Location") ?: throw IOException("Missing redirect")
                url = url.resolve(location)
            } catch (error: Exception) {
                connection.disconnect()
                throw error
            }
            connection.disconnect()
        }
        throw IOException("Too many redirects")
    }
}

internal class IncompatibleUpdate : IOException()
