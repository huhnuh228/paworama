package dev.pawllpaper.app

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pawllpaper.feature.devices.DevicesViewModel
import dev.pawllpaper.feature.devices.DevicesViewModel.RetainedPackageReview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun RetainedPackagesDialog(model: DevicesViewModel, onChanged: () -> Unit, onReimport: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latest by model.lastReceived.collectAsState()
    val importing by model.state.collectAsState()
    var packages by remember { mutableStateOf<List<RetainedPackageReview>?>(null) }
    var selected by remember { mutableStateOf<RetainedPackageReview?>(null) }
    var exportId by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableIntStateOf(0) }
    var revision by remember { mutableIntStateOf(0) }
    LaunchedEffect(latest?.id, revision, importing.busy) {
        try {
            packages = model.reviewRetainedPackages()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            packages = emptyList()
            message = R.string.retained_load_error
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val id = exportId
        exportId = null
        if (uri != null && id != null) scope.launch {
            busy = true
            message = 0
            try {
                model.saveRetainedPackage(id, uri)
                message = R.string.retained_saved
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = R.string.retained_error
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(stringResource(R.string.retained_title)) },
        text = {
            Column {
                packages?.let { items ->
                    if (items.isEmpty()) Text(stringResource(R.string.retained_empty))
                    LazyColumn(Modifier.heightIn(max = 410.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(items, key = { it.item.id }) { review ->
                            val item = review.item
                            RetainedPackageCard(
                                review = review,
                                busy = busy,
                                canImport = !importing.busy,
                                onImport = {
                                    model.reimportRetained(item.id)
                                    onClose()
                                    onReimport()
                                },
                                onSave = {
                                    exportId = item.id
                                    export.launch(shareName(item.name))
                                },
                                onRemove = { selected = review },
                            )
                        }
                    }
                }
                if (packages == null || busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (message != 0) Text(
                    stringResource(message),
                    color = if (message == R.string.retained_saved || message == R.string.retained_removed)
                        MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                )
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = onClose) { Text(stringResource(android.R.string.ok)) } },
    )

    selected?.let { review ->
        val item = review.item
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(stringResource(R.string.retained_remove)) },
            text = { Text(stringResource(
                if (review.hasLibraryCopy == true) R.string.retained_remove_imported else R.string.retained_remove_only_copy,
                item.title, Formatter.formatShortFileSize(context, item.bytes),
            )) },
            dismissButton = { TextButton(onClick = { selected = null }) { Text(stringResource(android.R.string.cancel)) } },
            confirmButton = {
                TextButton(onClick = {
                    selected = null
                    busy = true
                    message = 0
                    scope.launch {
                        try {
                            model.removeRetainedPackage(item.id)
                            message = R.string.retained_removed
                            revision++
                            onChanged()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            message = R.string.retained_error
                        } finally {
                            busy = false
                        }
                    }
                }) { Text(stringResource(R.string.retained_remove)) }
            },
        )
    }
}


@Composable
private fun RetainedPackageCard(
    review: RetainedPackageReview,
    busy: Boolean,
    canImport: Boolean,
    onImport: () -> Unit,
    onSave: () -> Unit,
    onRemove: () -> Unit,
) {
    val context = LocalContext.current
    val item = review.item
    var actions by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(painterResource(R.drawable.ic_storage_archive), contentDescription = null,
                    modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Text(item.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Box {
                    IconButton(onClick = { actions = true }, enabled = !busy) {
                        Icon(painterResource(R.drawable.ic_storage_more), stringResource(R.string.retained_actions, item.title))
                    }
                    DropdownMenu(expanded = actions, onDismissRequest = { actions = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.retained_save)) }, onClick = {
                            actions = false
                            onSave()
                        })
                        DropdownMenuItem(text = { Text(stringResource(R.string.retained_remove), color = MaterialTheme.colorScheme.error) }, onClick = {
                            actions = false
                            onRemove()
                        })
                    }
                }
            }
            Text(stringResource(when {
                review.hasLibraryCopy == true -> R.string.retained_imported
                review.hasLibraryCopy == null && item.imported -> R.string.retained_previous_import
                else -> R.string.retained_only_copy
            }, Formatter.formatShortFileSize(context, item.bytes)),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilledTonalButton(onClick = onImport, enabled = !busy && canImport) {
                Text(stringResource(R.string.retained_reimport))
            }
        }
    }
}
