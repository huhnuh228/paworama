package dev.pawllpaper.app

import android.content.Context
import android.net.Uri
import dev.pawllpaper.core.storage.ConfigurationRepository
import dev.pawllpaper.core.storage.PawsBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class SharedRestore(
    val archive: PawsBackup,
    val json: String,
    val playlists: Int,
    val controls: Int,
    val libraryEntries: Int,
    val batterySaverStill: Boolean?,
)

internal suspend fun inspectSharedBackup(context: Context, uri: Uri): SharedRestore? = withContext(Dispatchers.IO) {
    val input = context.contentResolver.openInputStream(uri) ?: error("Shared file unavailable")
    val (archive, json) = input.use { PawsBackup.readShared(it) } ?: return@withContext null
    val configuration = ConfigurationRepository.decode(json)
    val battery = JSONObject(json).opt("batterySaverStill")
    require(battery == null || battery is Boolean)
    SharedRestore(archive, json, configuration.playlists.size, configuration.controls.size,
        configuration.library.size, battery as? Boolean)
}
