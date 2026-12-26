package dev.pawllpaper.feature.settings

import android.net.Uri
import android.text.format.Formatter
import java.io.OutputStream
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.selection.toggleable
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

data class PortableBackupOptions(
    val bytes: Long,
    val write: suspend (OutputStream, (Long, Long) -> Unit) -> Unit,
    val share: suspend () -> Unit,
    val onRestore: suspend (Uri) -> Boolean,
)

@Composable
fun BackupSettings(
    repository: ConfigurationRepository,
    appearance: AppearancePreferences,
    batterySaverStill: Boolean,
    onBatterySaverRestored: (Boolean) -> Unit,
    shareBackup: (suspend (PawsBackup, String) -> Unit)? = null,
    portable: PortableBackupOptions? = null,
    onRestored: (AppearancePreferences) -> Unit,
) {
    BackupCard(
        archive = PawsBackup.Settings,
        portable = portable,
        title = R.string.backup_title,
        summary = R.string.backup_summary,
        exportLabel = R.string.export_settings,
        shareBackup = shareBackup,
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
}

@Composable
fun ShortcutHelp() {
    ExpandableSection(stringResource(R.string.settings_everyday)) {
        Text(stringResource(R.string.shortcuts_help), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ExpandableSection(stringResource(R.string.display_title)) {
            Text(stringResource(R.string.display_help), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}


@Composable
fun PlaylistBackup(repository: ConfigurationRepository, shareBackup: (suspend (PawsBackup, String) -> Unit)? = null, portable: PortableBackupOptions? = null) {
    BackupCard(
        archive = PawsBackup.Playlists,
        portable = portable,
        title = R.string.playlist_backup_title,
        summary = R.string.playlist_backup_summary,
        exportLabel = R.string.export_playlists,
        shareBackup = shareBackup,
        restoreLabel = R.string.restore_playlists,
        restoredLabel = R.string.playlist_backup_restored,
        exportJson = repository::exportPlaylists,
        restoreJson = repository::restorePlaylists,
    )
}

@Composable
private fun BackupCard(
    archive: PawsBackup,
    portable: PortableBackupOptions?,
    title: Int,
    summary: Int,
    exportLabel: Int,
    restoreLabel: Int,
    restoredLabel: Int,
    shareBackup: (suspend (PawsBackup, String) -> Unit)?,
    exportJson: suspend () -> String,
    restoreJson: suspend (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableIntStateOf(0) }
    var include by rememberSaveable { mutableStateOf(false) }
    var writingMedia by rememberSaveable { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Float?>(null) }

    fun runBackup(successMessage: Int, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = 0
        scope.launch {
            try {
                action()
                if (message == 0) message = successMessage
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = R.string.backup_error
            } finally {
                progress = null
                busy = false
            }
        }
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) runBackup(R.string.backup_exported) {
            val options = portable?.takeIf { writingMedia }
            val json = if (options == null) exportJson() else null
            withContext(Dispatchers.IO) {
                val output = context.contentResolver.openOutputStream(uri, "wt") ?: error("Cannot open backup")
                output.use {
                    if (options != null) options.write(it) { done, total ->
                        progress = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
                    } else archive.write(it, checkNotNull(json))
                }
            }
        }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runBackup(0) {
            if (portable?.onRestore?.invoke(uri) != true) {
                val json = withContext(Dispatchers.IO) {
                    val input = context.contentResolver.openInputStream(uri) ?: error("Cannot read backup")
                    input.use { archive.read(it) }
                }
                restoreJson(json)
                message = restoredLabel
            }
        }
    }

    SectionCard(stringResource(title)) {
        Text(stringResource(summary), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (portable != null) ListItem(
            modifier = Modifier.toggleable(include, enabled = !busy && portable.bytes > 0, role = Role.Switch) { include = it },
            supportingContent = {
                Text(stringResource(if (portable.bytes > 0) R.string.backup_media_estimate else R.string.backup_media_empty,
                    Formatter.formatShortFileSize(context, portable.bytes)))
            },
            trailingContent = { Switch(include, null, enabled = !busy && portable.bytes > 0) },
        ) { Text(stringResource(R.string.backup_include_wallpapers)) }
        val button = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        OutlinedButton(onClick = {
            writingMedia = include && portable != null && portable.bytes > 0
            export.launch(if (writingMedia) archive.fileName.replace(".paws", "-with-wallpapers.paws") else archive.fileName)
        }, enabled = !busy, modifier = button) {
            Icon(painterResource(DesignResources.drawable.ic_export), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(exportLabel))
        }
        if (shareBackup != null) OutlinedButton(
            onClick = { runBackup(0) {
                if (include && portable != null && portable.bytes > 0) portable.share() else shareBackup(archive, exportJson())
            } },
            enabled = !busy,
            modifier = button,
        ) { Text(stringResource(R.string.share_backup)) }
        OutlinedButton(onClick = { restore.launch(arrayOf("*/*")) }, enabled = !busy, modifier = button) {
            Icon(painterResource(DesignResources.drawable.ic_import), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(restoreLabel))
        }
        if (busy) {
            val fraction = progress
            if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
        }
        if (message != 0) Text(
            stringResource(message),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}
