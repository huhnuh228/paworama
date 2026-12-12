package dev.pawllpaper.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pawllpaper.ui.designsystem.BrandMark

@Composable
internal fun FirstSetup(onImport: () -> Unit, onDevices: () -> Unit, onSkip: () -> Unit) {
    AlertDialog(
        onDismissRequest = onSkip,
        icon = { BrandMark(Modifier.size(48.dp)) },
        title = { Text(stringResource(R.string.setup_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.setup_intro), style = MaterialTheme.typography.bodyMedium)
                FilledTonalButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.setup_import))
                }
                OutlinedButton(onClick = onDevices, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.setup_devices))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onSkip) { Text(stringResource(R.string.setup_skip)) }
        },
    )
}
