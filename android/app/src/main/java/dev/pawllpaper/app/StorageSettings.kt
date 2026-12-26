@file:OptIn(coil.annotation.ExperimentalCoilApi::class)

package dev.pawllpaper.app

import android.content.Context
import dev.pawllpaper.core.storage.VisualSamples
import android.text.format.Formatter
import androidx.compose.material3.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.pawllpaper.feature.devices.DevicesViewModel
import dev.pawllpaper.ui.designsystem.ExpandableSection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import coil.imageLoader
import dev.pawllpaper.ui.designsystem.SectionCard
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class StorageUsage(
    val library: Long,
    val startup: Long,
    val thumbnails: Long,
    val inbox: Long,
    val previews: Long,
    val shares: Long,
    val reclaimableShares: Long,
    val updates: Long,
    val reclaimableArchives: Long = 0,
) {
    val total get() = startup + library + thumbnails + inbox + previews + shares + updates
    val reclaimable get() = previews + reclaimableShares + reclaimableArchives
}

private fun File.diskBytes(): Long = walkTopDown().filter(File::isFile).sumOf(File::length)

private fun oldShares(root: File): List<File> {
    val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
    return root.listFiles().orEmpty().filter {
        it.isDirectory && it.name.startsWith("export-") && it.lastModified() in 1 until cutoff
    }
}

private fun storageUsage(context: Context): StorageUsage {
    val files = context.filesDir
    val cache = context.cacheDir
    val library = File(files, "wallpapers").listFiles().orEmpty()
        .filter { it.isDirectory && !it.name.startsWith('.') }
    val thumbnails = library.sumOf { File(it, "thumbnail.jpg").length() }
    val shares = File(cache, "shared-exports")
    return StorageUsage(
        startup = dev.pawllpaper.feature.livewallpaper.BootWallpaper.bytes(context),
        library = library.sumOf(File::diskBytes) - thumbnails,
        thumbnails = thumbnails,
        inbox = File(files, "desktop-inbox").diskBytes(),
        previews = File(cache, "preview-video").diskBytes() + dev.pawllpaper.core.engine.PreviewCopies.recoveryFolder(context).diskBytes() + (context.imageLoader.diskCache?.size ?: 0L) + VisualSamples.directory(context).diskBytes(),
        shares = shares.diskBytes(),
        reclaimableShares = oldShares(shares).sumOf(File::diskBytes),
        updates = File(cache, "updates").diskBytes(),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StorageSettings(librarySize: Int, devices: DevicesViewModel, onReimport: () -> Unit, onOpenLibrary: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latest by devices.lastReceived.collectAsState()
    var showPackages by rememberSaveable { mutableStateOf(false) }
    var confirmCleanup by rememberSaveable { mutableStateOf(false) }
    var usage by remember { mutableStateOf<StorageUsage?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var cleaning by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var cleanupMessage by remember { mutableIntStateOf(0) }

    LaunchedEffect(librarySize, latest?.id, refresh) {
        loading = true
        try {
            val archives = devices.cleanupEligibleBytes()
            usage = withContext(Dispatchers.IO) { storageUsage(context).copy(reclaimableArchives = archives) }
            loadFailed = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            loadFailed = true
        } finally {
            loading = false
        }
    }

    if (showPackages) RetainedPackagesDialog(
        devices, onChanged = { refresh++ }, onReimport = onReimport, onClose = { showPackages = false },
    )
    val cleanup = usage
    if (confirmCleanup && cleanup != null) {
        AlertDialog(
            onDismissRequest = { confirmCleanup = false },
            title = { Text(stringResource(R.string.storage_cleanup_review)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.storage_cleanup_estimate, sizeLabel(cleanup.reclaimable)))
                    if (cleanup.previews > 0) StorageAmount(R.string.storage_previews, cleanup.previews)
                    if (cleanup.reclaimableShares > 0) StorageAmount(R.string.storage_cleanup_shares, cleanup.reclaimableShares)
                    if (cleanup.reclaimableArchives > 0) {
                        StorageAmount(R.string.storage_cleanup_archives, cleanup.reclaimableArchives)
                    }
                    Text(stringResource(R.string.storage_cleanup_scope), style = MaterialTheme.typography.bodySmall)
                }
            },
            dismissButton = { TextButton(onClick = { confirmCleanup = false }) { Text(stringResource(android.R.string.cancel)) } },
            confirmButton = {
                TextButton(onClick = {
                    confirmCleanup = false
                    cleaning = true
                    cleanupMessage = 0
                    scope.launch {
                        try {
                            devices.clearExpiredCopies()
                            withContext(Dispatchers.IO) {
                                context.imageLoader.diskCache?.clear()
                                VisualSamples.clear(context)
                                File(context.cacheDir, "preview-video").deleteRecursively()
                                dev.pawllpaper.core.engine.PreviewCopies.recoveryFolder(context).deleteRecursively()
                                oldShares(File(context.cacheDir, "shared-exports")).forEach { check(it.deleteRecursively()) }
                            }
                            cleanupMessage = R.string.storage_cleanup_done
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            cleanupMessage = R.string.storage_cleanup_failed
                        } finally {
                            cleaning = false
                            refresh++
                        }
                    }
                }) { Text(stringResource(R.string.storage_clear)) }
            },
        )
    }

    SectionCard(stringResource(R.string.storage_title)) {
        usage?.let { sizes ->
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.storage_files_used), style = MaterialTheme.typography.labelLarge)
                    Text(sizeLabel(sizes.total), style = MaterialTheme.typography.headlineMedium)
                    if (sizes.total > 0) StorageBreakdownBar(sizes)
                    StorageAmount(R.string.storage_group_library, sizes.library + sizes.thumbnails + sizes.startup, MaterialTheme.colorScheme.primary)
                    StorageAmount(R.string.storage_group_desktop, sizes.inbox, MaterialTheme.colorScheme.tertiary)
                    StorageAmount(R.string.storage_group_cache, sizes.previews + sizes.shares + sizes.updates, MaterialTheme.colorScheme.secondary)
                }
            }
            if (sizes.reclaimable > 0) {
                FilledTonalButton(onClick = { confirmCleanup = true }, enabled = !cleaning && !loading && !loadFailed) {
                    Text(stringResource(R.string.storage_review_cleanup, sizeLabel(sizes.reclaimable)))
                }
            } else if (!loading && !loadFailed) {
                Text(stringResource(R.string.storage_nothing_to_clear), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ExpandableSection(stringResource(R.string.storage_breakdown)) {
                StorageAmount(R.string.storage_library, sizes.library)
                if (sizes.startup > 0) StorageAmount(R.string.boot_copies, sizes.startup)
                StorageAmount(R.string.storage_thumbnails, sizes.thumbnails)
                StorageAmount(R.string.storage_inbox, sizes.inbox)
                StorageAmount(R.string.storage_previews, sizes.previews)
                StorageAmount(R.string.storage_shares, sizes.shares)
                StorageAmount(R.string.storage_updates, sizes.updates)
            }
        }
        if (loading || cleaning) dev.pawllpaper.ui.designsystem.PawLoading(Modifier.fillMaxWidth(), compact = true)
        if (loadFailed || cleanupMessage != 0) Text(
            stringResource(if (loadFailed) R.string.storage_error else cleanupMessage),
            color = if (loadFailed || cleanupMessage == R.string.storage_cleanup_failed) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        OutlinedButton(onClick = { showPackages = true }, enabled = !cleaning, modifier = Modifier.fillMaxWidth()) {
            Icon(painterResource(R.drawable.ic_storage_archive), null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.retained_review))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onOpenLibrary) { Text(stringResource(R.string.storage_open_library)) }
            TextButton(onClick = { refresh++ }, enabled = !cleaning && !loading) { Text(stringResource(R.string.storage_refresh)) }
        }
    }
}

@Composable
private fun StorageBreakdownBar(sizes: StorageUsage) {
    Row(Modifier.fillMaxWidth().height(8.dp).clip(MaterialTheme.shapes.small)) {
        for ((bytes, color) in listOf(
            sizes.library + sizes.thumbnails + sizes.startup to MaterialTheme.colorScheme.primary,
            sizes.inbox to MaterialTheme.colorScheme.tertiary,
            sizes.previews + sizes.shares + sizes.updates to MaterialTheme.colorScheme.secondary,
        )) {
            if (bytes > 0) Box(Modifier.weight(bytes.toFloat()).fillMaxHeight().background(color))
        }
    }
}

@Composable
private fun StorageAmount(label: Int, bytes: Long, swatch: Color? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (swatch != null) Box(Modifier.size(8.dp).clip(MaterialTheme.shapes.small).background(swatch))
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(sizeLabel(bytes), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun sizeLabel(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)
