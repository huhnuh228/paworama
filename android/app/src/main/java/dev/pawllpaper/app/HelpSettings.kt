package dev.pawllpaper.app

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pawllpaper.core.storage.TransferHistory
import dev.pawllpaper.core.storage.TransferResult
import dev.pawllpaper.ui.designsystem.ExpandableSection
import dev.pawllpaper.ui.designsystem.SectionCard

@Composable
internal fun HelpSettings(wallpapers: Int, playlists: Int, history: TransferHistory) {
    val context = LocalContext.current
    var preview by remember { mutableStateOf<String?>(null) }
    SectionCard(stringResource(R.string.help_title)) {
        for ((title, answer) in listOf(
            R.string.help_storage to R.string.help_storage_body,
            R.string.help_pair to R.string.help_pair_body,
            R.string.help_restore to R.string.help_restore_body,
            R.string.help_update to R.string.help_update_body,
        )) {
            ExpandableSection(stringResource(title)) {
                Text(stringResource(answer), style = MaterialTheme.typography.bodyMedium)
            }
        }
        OutlinedButton(onClick = {
            val records = history.records.value
            preview = context.getString(R.string.diagnostic_report, BuildConfig.VERSION_NAME, Build.VERSION.SDK_INT,
                wallpapers, playlists, records.size, records.count { it.result == TransferResult.Failed })
        }) { Text(stringResource(R.string.diagnostic_preview)) }
    }
    preview?.let { report ->
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text(stringResource(R.string.diagnostic_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(report)
                    Text(stringResource(R.string.diagnostic_privacy), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText(context.getString(R.string.diagnostic_title), report))
                    preview = null
                }) { Text(stringResource(R.string.diagnostic_copy)) }
            },
            dismissButton = { TextButton(onClick = { preview = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}
