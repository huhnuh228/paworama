package dev.pawllpaper.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.*
import dev.pawllpaper.ui.designsystem.SectionCard
import dev.pawllpaper.ui.designsystem.ExpandableSection
import dev.pawllpaper.core.model.AppearancePreferences
import dev.pawllpaper.core.storage.ConfigurationRepository
import dev.pawllpaper.core.storage.PawsBackup
import dev.pawllpaper.ui.designsystem.R as DesignResources
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable
fun BackupSettings(
    repository: ConfigurationRepository,
    appearance: AppearancePreferences,
    batterySaverStill: Boolean,
    onBatterySaverRestored: (Boolean) -> Unit,
    onRestored: (AppearancePreferences) -> Unit,
) {
    BackupCard(
        archive = PawsBackup.Settings,
        title = R.string.backup_title,
        summary = R.string.backup_summary,
        exportLabel = R.string.export_settings,
        restoreLabel = R.string.restore_settings,
        restoredLabel = R.string.backup_restored,
        exportJson = {
            JSONObject(repository.export(appearance))
                .put("batterySaverStill", batterySaverStill)
                .toString()
        },
        restoreJson = { json ->
            val powerSetting = JSONObject(json).opt("batterySaverStill")
            require(powerSetting == null || powerSetting is Boolean)
            val restored = repository.restore(json)
            onRestored(restored)
            if (powerSetting is Boolean) onBatterySaverRestored(powerSetting)
        },
    )
    ExpandableSection(stringResource(R.string.settings_everyday)) {
        Text(stringResource(R.string.shortcuts_help), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ExpandableSection(stringResource(R.string.display_title)) {
            Text(stringResource(R.string.display_help), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}


@Composable
fun PlaylistBackup(repository: ConfigurationRepository) {
    BackupCard(
        archive = PawsBackup.Playlists,
        title = R.string.playlist_backup_title,
        summary = R.string.playlist_backup_summary,
        exportLabel = R.string.export_playlists,
        restoreLabel = R.string.restore_playlists,
        restoredLabel = R.string.playlist_backup_restored,
        exportJson = repository::exportPlaylists,
        restoreJson = repository::restorePlaylists,
    )
}

@Composable
private fun BackupCard(
    archive: PawsBackup,
    title: Int,
    summary: Int,
    exportLabel: Int,
    restoreLabel: Int,
    restoredLabel: Int,
    exportJson: suspend () -> String,
    restoreJson: suspend (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableIntStateOf(0) }

    fun runBackup(successMessage: Int, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = 0
        scope.launch {
            try {
                action()
                message = successMessage
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = R.string.backup_error
            } finally {
                busy = false
            }
        }
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) runBackup(R.string.backup_exported) {
            val json = exportJson()
            withContext(Dispatchers.IO) {
                val output = context.contentResolver.openOutputStream(uri, "wt") ?: error("Cannot open backup")
                output.use { archive.write(it, json) }
            }
        }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runBackup(restoredLabel) {
            val json = withContext(Dispatchers.IO) {
                val input = context.contentResolver.openInputStream(uri) ?: error("Cannot read backup")
                input.use { archive.read(it) }
            }
            restoreJson(json)
        }
    }

    SectionCard(stringResource(title)) {
        Text(stringResource(summary), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val button = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        OutlinedButton(onClick = { export.launch(archive.fileName) }, enabled = !busy, modifier = button) {
            Icon(painterResource(DesignResources.drawable.ic_export), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(exportLabel))
        }
        OutlinedButton(onClick = { restore.launch(arrayOf("*/*")) }, enabled = !busy, modifier = button) {
            Icon(painterResource(DesignResources.drawable.ic_import), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(restoreLabel))
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (message != 0) Text(
            stringResource(message),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}
