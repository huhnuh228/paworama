package dev.pawllpaper.app

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pawllpaper.core.storage.*
import dev.pawllpaper.feature.devices.DesktopTransferActivity
import dev.pawllpaper.feature.devices.DevicesViewModel
import dev.pawllpaper.feature.library.LibraryViewModel
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date

@Composable
internal fun TransferActivityDialog(
    library: LibraryViewModel,
    devices: DevicesViewModel,
    download: UpdateDownload,
    history: TransferHistory,
    backupProgress: Float?,
    onCancelBackup: () -> Unit,
    onRetry: (TransferRecord) -> Unit,
    onOpenLibrary: (String?) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val state by library.library.collectAsState()
    val records by history.records.collectAsState()
    val media by library.progress.collectAsState()
    val project by devices.state.collectAsState()
    val desktop by devices.transfer.collectAsState()
    val finished = records.filter { it.result != TransferResult.Running }
    val receiving = desktop?.takeIf { it.status == DesktopTransferActivity.Status.Receiving }
    val active = media.busy || project.busy || receiving != null || download.progress != null || backupProgress != null
    val date = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.activity_title)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (active) item { Text(stringResource(R.string.activity_in_progress), style = MaterialTheme.typography.titleSmall) }
                if (media.busy) item {
                    ActiveTransfer(TransferKind.Media,
                        stringResource(R.string.activity_media_count, media.completed, media.total, media.added, media.duplicates, media.failed),
                        media.completed.toFloat() / media.total.coerceAtLeast(1), library::cancelImport)
                }
                if (project.busy) item {
                    ActiveTransfer(TransferKind.Project, stringResource(R.string.activity_project_count, project.progress.files,
                        Formatter.formatShortFileSize(context, project.progress.bytes)), null, devices::cancel)
                }
                if (receiving != null) item {
                    ActiveTransfer(TransferKind.Desktop, stringResource(R.string.activity_desktop_bytes, receiving.title,
                        Formatter.formatShortFileSize(context, receiving.received),
                        Formatter.formatShortFileSize(context, receiving.total)),
                        receiving.received.toFloat() / receiving.total.coerceAtLeast(1L), devices::disconnect)
                }
                download.progress?.let { fraction -> item {
                    ActiveTransfer(TransferKind.Update, "", fraction, download::cancel)
                } }
                if (backupProgress != null) item {
                    ActiveTransfer(TransferKind.Backup, "", backupProgress, onCancelBackup)
                }
                if (finished.isNotEmpty()) item {
                    Text(stringResource(R.string.activity_history), style = MaterialTheme.typography.titleSmall)
                }
                items(finished, key = { it.id }) { record ->
                    val busy = when (record.kind) {
                        TransferKind.Media -> media.busy
                        TransferKind.Project, TransferKind.Folder, TransferKind.Retained -> project.busy
                        TransferKind.Desktop -> receiving != null
                        TransferKind.Update -> download.progress != null
                        TransferKind.Backup -> backupProgress != null
                    }
                    val status = when (record.result) {
                        TransferResult.Complete -> R.string.activity_complete
                        TransferResult.Failed -> R.string.activity_failed
                        TransferResult.Cancelled -> R.string.activity_cancelled
                        else -> R.string.activity_interrupted
                    }
                    val colors = MaterialTheme.colorScheme
                    TransferCard(record.kind) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Surface(color = if (record.result == TransferResult.Failed) colors.errorContainer
                                else if (record.result == TransferResult.Complete) colors.primaryContainer else colors.surfaceContainerHighest,
                                contentColor = if (record.result == TransferResult.Failed) colors.onErrorContainer
                                else if (record.result == TransferResult.Complete) colors.onPrimaryContainer else colors.onSurfaceVariant,
                                shape = MaterialTheme.shapes.small) {
                                Text(stringResource(status), Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelMedium)
                            }
                            Text(date.format(Date(record.timestamp)), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant)
                        }
                        if (record.detail.isNotBlank()) Text(record.detail, style = MaterialTheme.typography.bodyMedium)
                        if (record.result != TransferResult.Complete) {
                            TextButton(enabled = !busy, onClick = { onRetry(record) }) {
                                Text(stringResource(if (record.kind == TransferKind.Desktop) R.string.activity_resend else R.string.activity_retry))
                            }
                        } else if (record.kind != TransferKind.Update) {
                            val target = record.wallpaperId?.let { id -> state.wallpapers.find { it.id.value == id } }
                            TextButton(onClick = { onOpenLibrary(target?.id?.value) }) {
                                Text(stringResource(if (target == null) R.string.activity_open_library else R.string.open_wallpaper))
                            }
                        }
                    }
                }
                if (!active && finished.isEmpty()) item {
                    Text(stringResource(R.string.activity_empty), style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(android.R.string.ok)) } },
    )
}

@Composable
private fun ActiveTransfer(kind: TransferKind, detail: String, progress: Float?, cancel: () -> Unit) {
    TransferCard(kind) {
        if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodyMedium)
        if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else {
            val value = progress.coerceIn(0f, 1f)
            LinearProgressIndicator(progress = { value }, modifier = Modifier.fillMaxWidth())
            Text(NumberFormat.getPercentInstance().format(value), style = MaterialTheme.typography.labelMedium)
        }
        TextButton(onClick = cancel) { Text(stringResource(android.R.string.cancel)) }
    }
}

@Composable
private fun TransferCard(kind: TransferKind, content: @Composable ColumnScope.() -> Unit) {
    val (label, icon) = when (kind) {
        TransferKind.Media -> R.string.activity_media to R.drawable.ic_library
        TransferKind.Project, TransferKind.Folder, TransferKind.Retained -> R.string.activity_projects to R.drawable.ic_storage_archive
        TransferKind.Desktop -> R.string.activity_desktop to R.drawable.ic_devices
        TransferKind.Update -> R.string.activity_update to R.drawable.ic_transfer_activity
        TransferKind.Backup -> R.string.activity_backup to R.drawable.ic_storage_archive
    }
    Surface(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(painterResource(icon), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(label), style = MaterialTheme.typography.titleSmall)
            }
            content()
        }
    }
}
