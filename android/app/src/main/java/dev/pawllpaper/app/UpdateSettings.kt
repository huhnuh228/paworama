package dev.pawllpaper.app

import android.content.Intent
import androidx.core.net.toUri
import android.provider.Settings
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import dev.pawllpaper.ui.designsystem.R as DesignResources
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import dev.pawllpaper.ui.designsystem.SectionCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class UpdateFileProvider : FileProvider()

@Composable
internal fun UpdateSettings(download: UpdateDownload) {
    val context = LocalContext.current
    val repository = BuildConfig.UPDATE_REPOSITORY
    val updater = remember(context) { GitHubUpdates(context.applicationContext, repository) }
    val scope = rememberCoroutineScope()
    val update = download.available
    var unavailable by remember(download.file) { mutableStateOf(false) }
    var message by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    val progress = download.progress
    SectionCard(stringResource(R.string.updates_title)) {
        Text(stringResource(R.string.updates_installed, BuildConfig.VERSION_NAME))
        dev.pawllpaper.ui.designsystem.ExpandableSection(stringResource(R.string.changes_title)) {
            Text(stringResource(R.string.changes_body))
        }
        if (repository.isEmpty()) {
            Text(stringResource(R.string.updates_unconfigured), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            if (busy || progress != null) {
                val downloadProgress = progress
                if (downloadProgress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator(progress = { downloadProgress }, modifier = Modifier.fillMaxWidth())
            }
            if (download.message != 0) Text(stringResource(download.message), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (message != 0) Text(stringResource(message), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (message == R.string.updates_rate_limited || message == R.string.updates_check_failed) {
                val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
                TextButton(onClick = {
                    try {
                        uriHandler.openUri("https://github.com/$repository/releases/latest")
                    } catch (_: IllegalArgumentException) {
                        message = R.string.updates_browser_failed
                    }
                }) { Text(stringResource(R.string.updates_open_release)) }
            }
            update?.let { available ->
                Text(stringResource(R.string.updates_available, available.version))
                val apk = download.file?.takeUnless { unavailable }
                if (apk == null) {
                    Button(enabled = !busy && progress == null, onClick = {
                        message = 0
                        download.start(updater, available)
                    }) { Text(stringResource(R.string.updates_download)) }
                } else {
                    Button(onClick = {
                        message = 0
                        try {
                            if (!apk.isFile) {
                                unavailable = true
                                message = R.string.updates_download_failed
                            } else if (!context.packageManager.canRequestPackageInstalls()) {
                                context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    "package:${context.packageName}".toUri()))
                                message = R.string.updates_allow_install
                            } else {
                                val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
                                context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(uri, "application/vnd.android.package-archive")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                })
                            }
                        } catch (_: RuntimeException) {
                            message = R.string.updates_installer_failed
                        }
                    }) { Text(stringResource(R.string.updates_install)) }
                }
            }
            if (update == null) {
                Button(enabled = !busy, onClick = {
                    busy = true
                    message = 0
                    scope.launch {
                        try {
                            when (val result = updater.check()) {
                                UpdateCheck.Current -> message = R.string.updates_current
                                UpdateCheck.NoRelease -> message = R.string.updates_no_release
                                UpdateCheck.RateLimited -> message = R.string.updates_rate_limited
                                UpdateCheck.MissingApk -> message = R.string.updates_missing_apk
                                is UpdateCheck.Available -> download.available = result.update
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            message = R.string.updates_check_failed
                        } finally {
                            busy = false
                        }
                    }
                }) {
                    Icon(painterResource(DesignResources.drawable.ic_system_update), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.updates_check))
                }
            }
        }
    }
}
