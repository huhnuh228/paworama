package dev.pawllpaper.feature.devices

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.Formatter
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import dev.pawllpaper.ui.designsystem.SectionCard
import dev.pawllpaper.ui.designsystem.destinationEnter
import dev.pawllpaper.ui.designsystem.ExpandableSection
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import dev.pawllpaper.ui.designsystem.R as DesignResources
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pawllpaper.core.storage.ImportResult
import dev.pawllpaper.ui.designsystem.BrandMark

private enum class DesktopAction { Discover, Connect, PairAgain }

@Composable
fun DevicesScreen(title: String, viewModel: DevicesViewModel, onLibrary: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val connection by viewModel.connection.collectAsStateWithLifecycle()
    val peers by viewModel.peers.collectAsStateWithLifecycle()
    val lastReceived by viewModel.lastReceived.collectAsStateWithLifecycle()
    val discovering by viewModel.discovering.collectAsStateWithLifecycle()
    var host by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf("7889") }
    var pin by remember { mutableStateOf("") }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val section = selectedTab.coerceIn(0, 1)
    var manual by rememberSaveable { mutableStateOf(false) }
    var searched by rememberSaveable { mutableStateOf(false) }
    var showPin by remember { mutableStateOf(false) }
    var exportingId by rememberSaveable { mutableStateOf<String?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) exportingId?.let { viewModel.export(it, uri) }
        exportingId = null
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, viewModel) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) viewModel.disconnect() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); viewModel.disconnect() }
    }
    val context = LocalContext.current
    var pendingAction by rememberSaveable { mutableStateOf<DesktopAction?>(null) }
    var networkPermissionDenied by rememberSaveable { mutableStateOf(false) }
    fun runDesktopAction(action: DesktopAction) {
        networkPermissionDenied = false
        when (action) {
            DesktopAction.Discover -> {
                searched = true
                viewModel.discover()
            }
            DesktopAction.Connect, DesktopAction.PairAgain -> {
                viewModel.connect(host, port.toIntOrNull() ?: return, pin, action == DesktopAction.PairAgain)
            }
        }
    }

    val requestNetwork = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        val action = pendingAction
        pendingAction = null
        if (allowed && action != null) runDesktopAction(action)
        networkPermissionDenied = !allowed
    }

    fun desktopAction(action: DesktopAction) {
        if (Build.VERSION.SDK_INT >= 37 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingAction = action
            requestNetwork.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        } else {
            runDesktopAction(action)
        }
    }
    val archive = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { uri -> viewModel.import(uri, false) } }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let { uri -> viewModel.import(uri, true) } }
    fun savePackage(item: ReceivedPackage) {
        exportingId = item.id
        export.launch(item.name.ifBlank { "wallpaper.mpkg" })
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    Column(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
        TabRow(selectedTabIndex = section) {
            listOf(R.string.devices_tab_connect, R.string.devices_tab_import)
                .forEachIndexed { index, label ->
                    Tab(
                        selected = section == index,
                        onClick = { selectedTab = index },
                        text = { Text(stringResource(label)) },
                        icon = {
                            val symbol = if (index == 0) DesignResources.drawable.ic_connect_desktop else DesignResources.drawable.ic_import
                            Icon(painterResource(symbol), contentDescription = null)
                        },
                    )
                }
        }
        key(section) {
    LazyColumn(Modifier.weight(1f).fillMaxWidth().destinationEnter(section).testTag("devices-list"),
        contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (section == 0) item {
        SectionCard(stringResource(R.string.desktop_connect)) {
                Text(stringResource(R.string.desktop_connect_help), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (connection.connected) {
                    Text(stringResource(R.string.connected_to, connection.host), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    Text(stringResource(R.string.keep_open), style = MaterialTheme.typography.bodySmall)
                    if (connection.total > 0) {
                        Text(connection.transferTitle)
                        val progress by animateFloatAsState(
                            targetValue = (connection.received.toFloat() / connection.total).coerceIn(0f, 1f),
                            animationSpec = tween(150), label = "transfer progress",
                        )
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        Text(stringResource(R.string.receive_progress, Formatter.formatFileSize(context, connection.received), Formatter.formatFileSize(context, connection.total)))
                    }
                    OutlinedButton(onClick = viewModel::disconnect, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.disconnect)) }
                } else {
                    Button(onClick = { desktopAction(DesktopAction.Discover) }, enabled = !discovering && !connection.connecting, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(if (discovering) R.string.searching else R.string.find_desktop)) }
                    if (discovering) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (searched && !discovering && peers.isEmpty()) Text(stringResource(R.string.devices_no_results), style = MaterialTheme.typography.bodyMedium)
                    peers.forEach { peer ->
                        TextButton(onClick = { host = peer.host; port = peer.port.toString(); manual = true }, modifier = Modifier.fillMaxWidth()) { Text("${peer.name} · ${peer.host}:${peer.port}") }
                    }
                    TextButton(onClick = { manual = !manual }, enabled = !connection.connecting) { Text(stringResource(if (manual) R.string.devices_hide_manual else R.string.devices_manual)) }
                    if (manual) {
                    OutlinedTextField(host, { host = it.trim().take(100) }, label = { Text(stringResource(R.string.desktop_ip)) }, singleLine = true, enabled = !connection.connecting, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(pin, { pin = it.filter { char -> char in '0'..'9' }.take(4) }, label = { Text(stringResource(R.string.desktop_pin)) }, singleLine = true, enabled = !connection.connecting,
                        supportingText = { Text(stringResource(R.string.devices_pin_help)) },
                        trailingIcon = { TextButton(onClick = { showPin = !showPin }) { Text(stringResource(if (showPin) R.string.devices_hide_pin else R.string.devices_show_pin)) } },
                        visualTransformation = if (showPin) VisualTransformation.None else PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
                    ExpandableSection(stringResource(R.string.devices_advanced)) {
                    OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, label = { Text(stringResource(R.string.desktop_port)) }, singleLine = true, enabled = !connection.connecting,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                        Text(stringResource(R.string.keep_open), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Button(onClick = { desktopAction(DesktopAction.Connect) }, enabled = host.isNotBlank() && port.toIntOrNull() in 1..65535 && (pin.isEmpty() || pin.length == 4) && !connection.connecting, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(if (connection.connecting) R.string.connecting else R.string.pair_connect))
                    }
                    }
                    if (connection.connecting) TextButton(onClick = viewModel::disconnect) { Text(stringResource(R.string.cancel_connection)) }
                }
                if (networkPermissionDenied) {
                    Text(
                        stringResource(R.string.devices_local_network_permission),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                connection.error?.let { error ->
                    Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    if (error.startsWith("Desktop identity changed")) TextButton(onClick = { desktopAction(DesktopAction.PairAgain) }) { Text(stringResource(R.string.pair_again)) }
                }
            }
        }
        if (section == 1) item {
        SectionCard(stringResource(R.string.receive_project)) {
                Text(stringResource(R.string.receive_help), style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { archive.launch(arrayOf("application/zip", "application/x-zip-compressed")) }, enabled = !state.busy && !connection.connected && !connection.connecting, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.import_zip)) }
                OutlinedButton(onClick = { folder.launch(null) }, enabled = !state.busy && !connection.connected && !connection.connecting, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.import_folder)) }
                if (state.busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(stringResource(R.string.import_progress, state.progress.files, Formatter.formatFileSize(context, state.progress.bytes)))
                    TextButton(onClick = viewModel::cancel) { Text(stringResource(R.string.cancel)) }
                }
                if (state.result != null || state.cancelled) {
                    Text(stringResource(when (state.result) { ImportResult.Added -> R.string.import_added; ImportResult.Duplicate -> R.string.import_duplicate
                        ImportResult.Unsupported -> R.string.import_unsupported; ImportResult.Failed -> R.string.import_failed; null -> R.string.import_cancelled }),
                        color = if (state.result == ImportResult.Failed || state.result == ImportResult.Unsupported) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                    if (state.result == ImportResult.Added || state.result == ImportResult.Duplicate) TextButton(onClick = onLibrary) { Text(stringResource(R.string.open_library)) }
                }
            }
        }
        if (section == 0) lastReceived?.let { receipt ->
            item {
                SectionCard(receipt.title) {
                    Text(stringResource(if (receipt.imported) R.string.package_imported else R.string.package_pending))
                    if (receipt.imported) TextButton(onClick = onLibrary) { Text(stringResource(R.string.open_library)) }
                    TextButton(onClick = { savePackage(receipt) }) { Text(stringResource(R.string.save_package)) }
                }
            }
        }
        if (section == 0) item {
            ExpandableSection(stringResource(R.string.desktop_steps)) {
                Text(stringResource(R.string.step_download), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.step_send), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.step_import), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.scene_status), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (section == 0) item { Text(if (connection.connected) stringResource(R.string.keep_open) else title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    }
    }
    }
}

