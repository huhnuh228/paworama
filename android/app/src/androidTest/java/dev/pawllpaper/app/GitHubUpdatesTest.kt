package dev.pawllpaper.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GitHubUpdatesTest {
    private val repository = "owner/paworama"
    private val digest = "a".repeat(64)

    private fun release(version: String = "v1.10.0") = JSONObject()
        .put("tag_name", version)
        .put("assets", JSONArray().put(JSONObject()
            .put("name", "Paworama.apk")
            .put("state", "uploaded")
            .put("browser_download_url", "https://github.com/$repository/releases/download/$version/Paworama.apk")
            .put("size", 600L)
            .put("digest", "sha256:$digest")))

    @Test fun comparesStableVersionsNumericallyAndRequiresAnUploadedApk() {
        val result = parseGitHubRelease(release(), "1.9.9", repository) as UpdateCheck.Available
        assertEquals("1.10.0", result.update.version)
        assertEquals(digest, result.update.sha256)
        assertEquals(UpdateCheck.Current, parseGitHubRelease(release(), "2.0.0", repository))
        assertEquals(UpdateCheck.NoRelease, parseGitHubRelease(release().put("prerelease", true), "1.0.0", repository))
        assertEquals(UpdateCheck.MissingApk, parseGitHubRelease(release().put("assets", JSONArray()), "1.0.0", repository))
    }

    @Test fun matchesTheActualAssetCase() {
        val data = release()
        data.getJSONArray("assets").getJSONObject(0).put("name", "paworama.apk")
            .put("browser_download_url", "https://github.com/$repository/releases/download/v1.10.0/paworama.apk")
        assertTrue(parseGitHubRelease(data, "1.0.0", repository) is UpdateCheck.Available)
    }

    @Test fun rejectsUntrustedUrlsAndMissingDigests() {
        val untrusted = release()
        untrusted.getJSONArray("assets").getJSONObject(0).put("browser_download_url", "https://example.invalid/Paworama.apk")
        assertEquals(UpdateCheck.MissingApk, parseGitHubRelease(untrusted, "1.0.0", repository))
        val missingDigest = release()
        missingDigest.getJSONArray("assets").getJSONObject(0).remove("digest")
        assertEquals(UpdateCheck.MissingApk, parseGitHubRelease(missingDigest, "1.0.0", repository))
    }
}
