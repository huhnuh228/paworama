package dev.pawllpaper.app

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pawllpaper.core.storage.ConfigurationRepository
import dev.pawllpaper.core.storage.PortableSummary

@Composable
internal fun PortableReviewDialog(summary: PortableSummary, enabled: Boolean, onDismiss: () -> Unit, onRestore: () -> Unit) {
    val context = LocalContext.current
    val count = remember(summary) { ConfigurationRepository.decode(summary.json).playlists.size }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.portable_restore_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.portable_restore_media, summary.mediaCount,
                    Formatter.formatShortFileSize(context, summary.mediaBytes), count))
                Text(stringResource(R.string.portable_restore_help), style = MaterialTheme.typography.bodyMedium)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
        confirmButton = { Button(onClick = onRestore, enabled = enabled) { Text(stringResource(R.string.shared_restore_action)) } },
    )
}

@Composable
internal fun MissingBackupMediaDialog(missing: List<String>, onDismiss: () -> Unit, onImport: () -> Unit, onImportProject: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.portable_missing_title)) },
        text = {
            Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.portable_missing_help, missing.size))
                for (title in missing) Text(title, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onImportProject) { Text(stringResource(R.string.portable_import_project)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) } },
        confirmButton = { Button(onClick = onImport) { Text(stringResource(R.string.portable_relink)) } },
    )
}
