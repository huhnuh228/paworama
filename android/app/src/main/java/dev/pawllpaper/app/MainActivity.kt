package dev.pawllpaper.app

import dev.pawllpaper.feature.livewallpaper.WallpaperPowerPolicy
import dev.pawllpaper.ui.designsystem.SectionCard
import android.os.Build
import android.os.Bundle
import android.app.Activity
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import dev.pawllpaper.core.storage.PawsBackup
import dev.pawllpaper.core.storage.PortableBackup
import dev.pawllpaper.core.storage.PortableSummary
import dev.pawllpaper.core.storage.PortableRestoreResult
import dev.pawllpaper.core.storage.TransferResult
import dev.pawllpaper.feature.settings.PortableBackupOptions
import kotlinx.coroutines.Job
import dev.pawllpaper.core.storage.TransferKind
import dev.pawllpaper.core.model.*
import dev.pawllpaper.feature.playlists.PlaylistsViewModel
import dev.pawllpaper.feature.settings.BackupSettings
import dev.pawllpaper.feature.settings.PlaylistBackup
import dev.pawllpaper.feature.livewallpaper.WallpaperApplyController
import dev.pawllpaper.feature.livewallpaper.WallpaperInUseException
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pawllpaper.feature.library.LibraryViewModel
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.core.content.edit
import androidx.core.view.WindowCompat
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pawllpaper.feature.library.LibraryCopy
import dev.pawllpaper.feature.library.LibraryScreen
import dev.pawllpaper.feature.library.LibraryBatchAction
import dev.pawllpaper.feature.library.canJoinManualPlaylist
import dev.pawllpaper.core.storage.LibraryFlag
import dev.pawllpaper.feature.library.WallpaperAdjustDialog
import dev.pawllpaper.feature.devices.DevicesScreen
import dev.pawllpaper.feature.devices.DevicesViewModel
import dev.pawllpaper.feature.playlists.PlaylistsScreen
import dev.pawllpaper.feature.livewallpaper.PlaylistCatalog
import dev.pawllpaper.core.storage.smartOrientations
import dev.pawllpaper.feature.settings.SettingsScreen
import dev.pawllpaper.feature.settings.SettingsPage
import dev.pawllpaper.feature.settings.ShortcutHelp
import dev.pawllpaper.ui.designsystem.PawllpaperTheme
import dev.pawllpaper.ui.designsystem.BrandMark
import dev.pawllpaper.ui.designsystem.destinationEnter

class MainActivity : ComponentActivity() {
    private var shortcutAction by mutableStateOf<String?>(null)
    private var shortcutRequest by mutableLongStateOf(0)
    private var sharedUris by mutableStateOf(emptyList<Uri>())
    private var sharedType by mutableStateOf<String?>(null)

    private fun readShare(intent: Intent) {
        sharedUris = intent.sharedWallpaperUris()
        sharedType = intent.type
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        shortcutAction = intent.action
        shortcutRequest = System.nanoTime()
        readShare(intent)
    }
    override fun onSaveInstanceState(outState: Bundle) { outState.putLong("shortcut-request", shortcutRequest); outState.putBoolean("share-consumed", sharedUris.isEmpty()); super.onSaveInstanceState(outState) }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        shortcutAction = intent.action; shortcutRequest = savedInstanceState?.getLong("shortcut-request") ?: System.nanoTime()
        if (savedInstanceState?.getBoolean("share-consumed") != true) readShare(intent)
        enableEdgeToEdge()
        setContent { PawllpaperApp(shortcutAction, shortcutRequest, sharedUris, sharedType) { sharedUris = emptyList() } }
    }
}

private enum class Destination(val label: Int, val icon: Int) {
    Library(R.string.library, R.drawable.ic_library),
    Devices(R.string.devices, R.drawable.ic_devices),
    Playlists(R.string.playlists, R.drawable.ic_playlists),
    Settings(R.string.settings, R.drawable.ic_settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PawllpaperApp(
    shortcutAction: String? = null,
    shortcutRequest: Long = 0,
    sharedUris: List<Uri> = emptyList(),
    sharedType: String? = null,
    onShareConsumed: () -> Unit = {},
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val resources by rememberUpdatedState(LocalResources.current)
    val container = (context.applicationContext as PawllpaperApplication).container
    val repository = container.wallpapers
    val configuration = container.configuration
    val settings by configuration.configuration.collectAsStateWithLifecycle()
    val controlsReady by configuration.loaded.collectAsStateWithLifecycle()
    val libraryViewModel: LibraryViewModel = viewModel(factory = remember(repository) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = LibraryViewModel(repository, container.transfers) as T
        }
    })
    val devicesModel: DevicesViewModel = viewModel(factory = remember(repository) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                DevicesViewModel(repository, context.applicationContext, container.transfers) as T
        }
    })
    val projectTransfer by devicesModel.state.collectAsStateWithLifecycle()
    val rawLibrary by libraryViewModel.library.collectAsStateWithLifecycle()
    val library = remember(rawLibrary, settings.library) { rawLibrary.copy(wallpapers = rawLibrary.wallpapers.map { wallpaper -> settings.library[wallpaper.id.value]?.title?.let { wallpaper.copy(title = it) } ?: wallpaper }) }
    var scheduleTargets by remember { mutableStateOf(emptyMap<ScheduleScreen, String>()) }
    var rotations by remember { mutableStateOf(emptyList<ActiveRotation>()) }
    val progress by libraryViewModel.progress.collectAsStateWithLifecycle()
    val applyController = remember { WallpaperApplyController(context) }
    val coroutineScope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val download = remember(coroutineScope) { UpdateDownload(coroutineScope, container.transfers) }
    var transferTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var showActivity by rememberSaveable { mutableStateOf(false) }
    val portable = remember(repository) { PortableBackup(context, repository) }
    var portableReviewUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var portableReview by remember { mutableStateOf<PortableSummary?>(null) }
    var portableProgress by remember { mutableStateOf<Float?>(null) }
    var portableJob by remember { mutableStateOf<Job?>(null) }
    var portableMissing by remember { mutableStateOf<List<String>>(emptyList()) }
    var sharing by remember { mutableStateOf(false) }
    var selectionHeight by remember { mutableStateOf(0.dp) }
    var bulkLibraryBusy by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var preparingWallpaper by remember { mutableStateOf(false) }
    var pendingWallpaperComponent by rememberSaveable { mutableStateOf<String?>(null) }
    var wallpaperError by remember { mutableStateOf<String?>(null) }
    val wallpaperPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val component = pendingWallpaperComponent?.let(ComponentName::unflattenFromString)
        applyController.finish(component)
        dev.pawllpaper.feature.livewallpaper.BootWallpaper.reconcile(context)
        pendingWallpaperComponent = null
        val applied = result.resultCode == Activity.RESULT_OK || (component != null && applyController.isApplied(component))
        coroutineScope.launch { snackbar.showSnackbar(resources.getString(if (applied) R.string.wallpaper_applied else R.string.wallpaper_unchanged)) }
    }
    DisposableEffect(applyController, context) {
        onDispose { if ((context as? Activity)?.isFinishing == true) applyController.finish(pendingWallpaperComponent?.let(ComponentName::unflattenFromString)) }
    }
    fun applyWallpaper(prepare: suspend () -> Intent) {
        if (deleting || preparingWallpaper || pendingWallpaperComponent != null) return
        preparingWallpaper = true; wallpaperError = null
        coroutineScope.launch {
            try {
                val intent = prepare()
                @Suppress("DEPRECATION")
                val component = intent.getParcelableExtra<ComponentName>(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT)
                pendingWallpaperComponent = component?.flattenToString()
                wallpaperPicker.launch(intent)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { applyController.finish(pendingWallpaperComponent?.let(ComponentName::unflattenFromString)); pendingWallpaperComponent = null; wallpaperError = resources.getString(R.string.wallpaper_apply_error); snackbar.showSnackbar(wallpaperError!!) }
            finally { preparingWallpaper = false }
        }
    }
    fun nextWallpaper() {
        coroutineScope.launch {
            val advanced = try { applyController.next() } catch (_: RuntimeException) { false }
            rotations = try { applyController.rotations() } catch (_: RuntimeException) { emptyList() }
            snackbar.showSnackbar(resources.getString(if (advanced) R.string.rotation_advanced else R.string.rotation_not_active))
        }
    }
    LaunchedEffect(configuration) {
        try { configuration.load() } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { snackbar.showSnackbar(resources.getString(R.string.configuration_error)) }
    }
    var exportItemId by rememberSaveable { mutableStateOf<String?>(null) }
    var exportTitle by rememberSaveable { mutableStateOf("") }
    val exportStatus by libraryViewModel.exportStatus.collectAsStateWithLifecycle()
    val exporting = exportStatus == "busy"
    val projectExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val id = exportItemId; exportItemId = null
        if (uri != null && id != null) libraryViewModel.export(id, exportTitle, uri)
    }
    LaunchedEffect(exportStatus) {
        when (exportStatus) {
            "complete" -> snackbar.showSnackbar(resources.getString(R.string.project_exported))
            "failed" -> snackbar.showSnackbar(resources.getString(R.string.project_export_failed))
            "cancelled" -> snackbar.showSnackbar(resources.getString(R.string.project_export_cancelled))
        }
        if (exportStatus != "busy") libraryViewModel.dismissExport()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { libraryViewModel.import(it) }
    val retryZip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { devicesModel.import(it, false) }
    }
    val retryFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { devicesModel.import(it, true) }
    }
    val preferences = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("appearance", 0)
    var system by remember { mutableStateOf(preferences.getBoolean("system", true)) }
    var dark by remember { mutableStateOf(preferences.getBoolean("dark", false)) }
    var dynamic by remember { mutableStateOf(preferences.getBoolean("dynamic", Build.VERSION.SDK_INT >= 31)) }
    var options by remember { mutableStateOf(AppearancePreferences(
        startFade = preferences.getBoolean("startFade", true), autoplay = preferences.getBoolean("autoplay", true),
        smarty = preferences.getBoolean("smarty", false),
        inlinePreviews = preferences.getBoolean("inlinePreviews", true),
        preload = preferences.getBoolean("preload", true), scanLimit = preferences.getInt("scanLimit", 24),
        tileTarget = preferences.getString("tileTarget", "Both") ?: "Both", compact = preferences.getBoolean("compact", false))) }
    val appearance = options.copy(system = system, dark = dark, dynamic = dynamic)
    var settingsPage by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    var destination by rememberSaveable { mutableStateOf(Destination.Library.name) }
    val setupPreferences = remember(context) { context.getSharedPreferences("first_setup", 0) }
    var setupPending by rememberSaveable { mutableStateOf(!setupPreferences.getBoolean("complete", false)) }
    val launchedNormally = shortcutAction == null || shortcutAction == Intent.ACTION_MAIN
    val showIntro = setupPending && launchedNormally && library.loading
    var showSetup by rememberSaveable { mutableStateOf(false) }
    var batterySaverStill by remember { mutableStateOf(WallpaperPowerPolicy.enabled(context)) }
    fun restoreAppearance(restored: AppearancePreferences) {
        val changedFade = options.startFade != restored.startFade
        options = restored
        preferences.edit {
            putBoolean("startFade", restored.startFade)
            putBoolean("autoplay", restored.autoplay)
            putBoolean("smarty", restored.smarty)
            putBoolean("inlinePreviews", restored.inlinePreviews)
            putBoolean("preload", restored.preload)
            putBoolean("compact", restored.compact)
            putInt("scanLimit", restored.scanLimit)
            putString("tileTarget", restored.tileTarget)
            putBoolean("system", restored.system)
            putBoolean("dark", restored.dark)
            putBoolean("dynamic", restored.dynamic)
        }
        if (changedFade) dev.pawllpaper.feature.livewallpaper.BootWallpaper.reconcile(context)
        system = restored.system
        dark = restored.dark
        dynamic = restored.dynamic
    }

    fun restoreBatterySaver(enabled: Boolean) {
        batterySaverStill = enabled
        WallpaperPowerPolicy.setEnabled(context, enabled)
    }

    suspend fun reviewPortable(uri: Uri): Boolean {
        val summary = portable.inspect(uri) ?: return false
        portableReview = summary
        portableReviewUri = uri
        return true
    }

    LaunchedEffect(portableReviewUri) {
        val uri = portableReviewUri
        if (uri != null && portableReview == null) {
            try {
                if (!reviewPortable(uri)) portableReviewUri = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                portableReviewUri = null
                snackbar.showSnackbar(resources.getString(R.string.shared_backup_invalid))
            }
        }
    }

    fun restorePortable(uri: Uri, summary: PortableSummary) {
        if (portableJob?.isActive == true) return
        portableReviewUri = null
        portableReview = null
        portableProgress = 0f
        val activity = container.transfers.start(TransferKind.Backup, listOf(uri.toString()))
        portableJob = coroutineScope.launch {
            val result: PortableRestoreResult
            var restoredAppearance: AppearancePreferences? = null
            var restoredBattery: Boolean? = null
            try {
                result = portable.restore(uri, summary, progress = { done, total ->
                    portableProgress = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
                }) {
                    if (it.archive == PawsBackup.Settings) {
                        val battery = org.json.JSONObject(it.json).opt("batterySaverStill")
                        require(battery == null || battery is Boolean)
                        restoredAppearance = configuration.restore(it.json)
                        restoredBattery = battery
                    } else configuration.restorePortablePlaylists(it.json)
                }
                restoredAppearance?.let(::restoreAppearance)
                restoredBattery?.let(::restoreBatterySaver)
                container.transfers.finish(activity, TransferResult.Complete,
                    resources.getString(R.string.portable_restore_result, result.added, result.reused))
                val config = dev.pawllpaper.core.storage.ConfigurationRepository.decode(summary.json)
                portableMissing = result.missing.map { config.library[it]?.title ?: it.take(12) }
            } catch (cancelled: CancellationException) {
                container.transfers.finish(activity, TransferResult.Cancelled)
                throw cancelled
            } catch (_: Exception) {
                container.transfers.finish(activity, TransferResult.Failed)
                coroutineScope.launch { snackbar.showSnackbar(resources.getString(R.string.shared_backup_invalid)) }
                return@launch
            } finally {
                portableProgress = null
            }
            snackbar.showSnackbar(resources.getString(R.string.portable_restore_result, result.added, result.reused))
        }
    }

    val portablePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) coroutineScope.launch {
            try {
                if (reviewPortable(uri)) showActivity = false
                else snackbar.showSnackbar(resources.getString(R.string.shared_backup_invalid))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                snackbar.showSnackbar(resources.getString(R.string.shared_backup_invalid))
            }
        }
    }

    fun portableOptions(archive: PawsBackup, media: List<Wallpaper>): PortableBackupOptions {
        val ids = media.mapTo(linkedSetOf()) { it.id.value }
        suspend fun json(): String = if (archive == PawsBackup.Settings) org.json.JSONObject(
            configuration.export(appearance)
        ).put("batterySaverStill", batterySaverStill).toString() else configuration.exportPortablePlaylists(ids)
        return PortableBackupOptions(
            bytes = media.sumOf { it.sizeBytes },
            write = { output, progress -> portable.write(output, archive, json(), ids, progress) },
            share = {
                shareExport(context, archive.fileName.replace(".paws", "-with-wallpapers.paws"), PawsBackup.MIME_TYPE) { file ->
                    file.outputStream().use { portable.write(it, archive, json(), ids) }
                }
            },
            onRestore = ::reviewPortable,
        )
    }

    fun completeSetup() {
        showSetup = false
        setupPending = false
        setupPreferences.edit { putBoolean("complete", true) }
    }
    LaunchedEffect(library.loading, library.loadFailed, library.wallpapers.isEmpty(), shortcutAction, showIntro) {
        if (setupPending && !library.loading && !library.loadFailed) {
            if (library.wallpapers.isNotEmpty()) completeSetup()
            else if (launchedNormally && !showIntro) showSetup = true
        }
    }
    val selected = Destination.valueOf(destination)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, devicesModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) devicesModel.disconnect()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(selected, settingsPage, lifecycle) {
        if (selected == Destination.Playlists || (selected == Destination.Settings && settingsPage == SettingsPage.Tiles)) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                rotations = try { applyController.rotations() } catch (_: RuntimeException) { emptyList() }
                if (selected == Destination.Playlists) scheduleTargets = try { applyController.scheduleTargets() } catch (_: RuntimeException) { emptyMap() }
                delay(2000)
            }
        }
    }
    val stateHolder = rememberSaveableStateHolder()
    var handledShortcut by rememberSaveable { mutableLongStateOf(Long.MIN_VALUE) }
    LaunchedEffect(shortcutAction, shortcutRequest) {
        if (handledShortcut != shortcutRequest) {
            handledShortcut = shortcutRequest
            when (shortcutAction) {
                "dev.pawllpaper.action.NEXT" -> nextWallpaper()
                "dev.pawllpaper.action.LAST" -> applyWallpaper { applyController.prepareLast() }
                "dev.pawllpaper.action.PLAYLISTS" -> {
                    settingsPage = null
                    destination = Destination.Playlists.name
                }
                android.service.quicksettings.TileService.ACTION_QS_TILE_PREFERENCES -> {
                    destination = Destination.Settings.name
                    settingsPage = SettingsPage.Tiles
                }
                "dev.pawllpaper.action.IMPORT" -> {
                    destination = Destination.Library.name
                    picker.launch(arrayOf("image/*", "video/*"))
                }
            }
        }
    }

    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun navigateTo(target: Destination) {
        settingsPage = null
        if (selected == target) return
        focusManager.clearFocus()
        keyboard?.hide()
        destination = target.name
    }

    BackHandler(selected != Destination.Library) {
        if (selected == Destination.Settings && settingsPage != null) settingsPage = null
        else navigateTo(Destination.Library)
    }
    val darkTheme = if (system) isSystemInDarkTheme() else dark
    val view = LocalView.current
    SideEffect {
        (context as? Activity)?.window?.let { window ->
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }
    PawllpaperTheme(dark = darkTheme, dynamicColor = dynamic) {
        if (showActivity) TransferActivityDialog(
            libraryViewModel, devicesModel, download, container.transfers,
            backupProgress = portableProgress,
            onCancelBackup = { portableJob?.cancel() },
            onOpenLibrary = { id ->
                transferTarget = id
                showActivity = false
                navigateTo(Destination.Library)
            },
            onRetry = { record ->
                val uris = record.sources.map(Uri::parse)
                val hasAccess = uris.isNotEmpty() && uris.all { uri ->
                    context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission } ||
                        context.checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
                            Intent.FLAG_GRANT_READ_URI_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED
                }
                when (record.kind) {
                    TransferKind.Media -> if (hasAccess) libraryViewModel.import(uris)
                        else picker.launch(arrayOf("image/*", "video/*"))
                    TransferKind.Project -> if (hasAccess) devicesModel.import(uris.first(), false)
                        else retryZip.launch(arrayOf("application/zip", "application/x-zip-compressed"))
                    TransferKind.Folder -> if (hasAccess) devicesModel.import(uris.first(), true) else retryFolder.launch(null)
                    TransferKind.Retained -> record.sources.firstOrNull()?.let(devicesModel::reimportRetained)
                    TransferKind.Desktop -> {
                        showActivity = false
                        navigateTo(Destination.Devices)
                    }
                    TransferKind.Backup -> if (hasAccess) coroutineScope.launch {
                        try {
                            if (reviewPortable(uris.first())) showActivity = false
                            else portablePicker.launch(arrayOf("*/*"))
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            portablePicker.launch(arrayOf("*/*"))
                        }
                    } else portablePicker.launch(arrayOf("*/*"))
                    TransferKind.Update -> download.retry(GitHubUpdates(context.applicationContext, BuildConfig.UPDATE_REPOSITORY))
                }
            },
        ) { showActivity = false }
        val pendingPortable = portableReview
        val pendingPortableUri = portableReviewUri
        if (pendingPortable != null && pendingPortableUri != null) {
            PortableReviewDialog(pendingPortable, enabled = portableProgress == null, onDismiss = {
                portableReviewUri = null
                portableReview = null
            }, onRestore = {
                restorePortable(pendingPortableUri, pendingPortable)
                showActivity = true
            })
        }
        if (portableMissing.isNotEmpty() && !showActivity) MissingBackupMediaDialog(
            portableMissing, onDismiss = { portableMissing = emptyList() },
            onImport = {
                portableMissing = emptyList()
                destination = Destination.Library.name
                picker.launch(arrayOf("image/*", "video/*"))
            },
            onImportProject = {
                portableMissing = emptyList()
                destination = Destination.Devices.name
                retryZip.launch(arrayOf("application/zip", "application/x-zip-compressed"))
            },
        )
        if (sharedUris.isNotEmpty()) {
            val archiveUri = sharedUris.first()
            val isArchive = sharedType?.startsWith("application/") == true
            val isProjectZip = sharedType in listOf("application/zip", "application/x-zip-compressed")
            var inspected by remember(sharedUris, sharedType, shortcutRequest) { mutableStateOf(!isArchive) }
            var backup by remember(sharedUris, sharedType, shortcutRequest) { mutableStateOf<SharedRestore?>(null) }
            var invalid by remember(sharedUris, sharedType, shortcutRequest) { mutableStateOf(false) }

            LaunchedEffect(sharedUris, sharedType, shortcutRequest) {
                if (isArchive) {
                    try {
                        if (reviewPortable(archiveUri)) {
                            onShareConsumed()
                            return@LaunchedEffect
                        }
                        backup = inspectSharedBackup(context, archiveUri)
                        invalid = backup == null && !isProjectZip
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        invalid = true
                    }
                    inspected = true
                }
            }

            val reviewed = backup
            AlertDialog(
                onDismissRequest = onShareConsumed,
                title = { Text(stringResource(if (reviewed == null) R.string.shared_import_title else R.string.shared_restore_title)) },
                text = {
                    when {
                        !inspected -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        invalid -> Text(stringResource(R.string.shared_backup_invalid))
                        reviewed?.archive == PawsBackup.Settings -> Text(stringResource(
                            R.string.shared_restore_settings, reviewed.playlists, reviewed.controls, reviewed.libraryEntries,
                        ))
                        reviewed != null -> Text(stringResource(R.string.shared_restore_playlists, reviewed.playlists))
                        else -> Text(stringResource(if (isProjectZip) R.string.shared_project_body else R.string.shared_import_body))
                    }
                },
                dismissButton = { TextButton(onClick = onShareConsumed) { Text(stringResource(android.R.string.cancel)) } },
                confirmButton = {
                    if (inspected && !invalid) Button(
                        enabled = reviewed != null || if (isProjectZip) !projectTransfer.busy else !progress.busy,
                        onClick = {
                            onShareConsumed()
                            when {
                                reviewed != null -> coroutineScope.launch {
                                    val message = try {
                                        if (reviewed.archive == PawsBackup.Settings) {
                                            restoreAppearance(configuration.restore(reviewed.json))
                                            reviewed.batterySaverStill?.let(::restoreBatterySaver)
                                        } else configuration.restorePlaylists(reviewed.json)
                                        R.string.shared_backup_restored
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        R.string.shared_backup_invalid
                                    }
                                    snackbar.showSnackbar(resources.getString(message))
                                }
                                isProjectZip -> {
                                    devicesModel.import(archiveUri, folder = false)
                                    showActivity = true
                                }
                                else -> {
                                    destination = Destination.Library.name
                                    libraryViewModel.import(sharedUris)
                                }
                            }
                        },
                    ) { Text(stringResource(if (reviewed == null) R.string.shared_import_action else R.string.shared_restore_action)) }
                },
            )
        }

        if (showIntro) {
            FirstLaunchAnimation()
            return@PawllpaperTheme
        }
        if (showSetup) {
            FirstSetup(
                onImport = { completeSetup(); destination = Destination.Library.name; picker.launch(arrayOf("image/*", "video/*")) },
                onDevices = { completeSetup(); destination = Destination.Devices.name },
                onSkip = ::completeSetup,
            )
            return@PawllpaperTheme
        }
        Surface(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val width = maxWidth.value.toInt()
                val compact = width < 600
                Row(Modifier.fillMaxSize()) {
                    if (!compact) NavigationRail(Modifier.fillMaxHeight().windowInsetsPadding(WindowInsets.statusBars)) {
                        Destination.entries.forEach { item ->
                            NavigationRailItem(selected = selected == item, onClick = { navigateTo(item) },
                                icon = { Icon(painterResource(item.icon), contentDescription = null) },
                                label = { Text(stringResource(item.label)) })
                        }
                    }
                    Scaffold(
                        modifier = Modifier.weight(1f),
                        snackbarHost = { SnackbarHost(snackbar, Modifier.padding(bottom = selectionHeight)) },
                        topBar = { TopAppBar(
                            navigationIcon = {
                                if (selected == Destination.Settings && settingsPage != null) {
                                    IconButton(onClick = { settingsPage = null }) {
                                        Icon(painterResource(dev.pawllpaper.feature.settings.R.drawable.ic_settings_back),
                                            stringResource(dev.pawllpaper.feature.settings.R.string.back))
                                    }
                                }
                            },
                            title = {
                                if (selected == Destination.Library) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    BrandMark(Modifier.size(32.dp))
                                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium)
                                } else {
                                    val title = if (selected == Destination.Settings) settingsPage?.title ?: selected.label else selected.label
                                    Text(stringResource(title), style = MaterialTheme.typography.titleLarge)
                                }
                            },
                            actions = {
                                IconButton(onClick = { showActivity = true }) {
                                    Icon(painterResource(R.drawable.ic_transfer_activity), stringResource(R.string.activity_title))
                                }
                                if (exporting) TextButton(onClick = libraryViewModel::cancelExport) {
                                CircularProgressIndicator(Modifier.size(18.dp),strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.cancel_export))
                            } },
                            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                        ) },
                        bottomBar = {
                            if (compact) NavigationBar {
                                Destination.entries.forEach { item ->
                                    NavigationBarItem(selected = selected == item, onClick = { navigateTo(item) },
                                        icon = { Icon(painterResource(item.icon), contentDescription = null) },
                                        label = { Text(stringResource(item.label)) })
                                }
                            }
                        },
                    ) { padding ->
                        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
                            stateHolder.SaveableStateProvider(destination) {
                            Box(Modifier.fillMaxSize().destinationEnter(destination)) {
                                when (selected) {
                                    Destination.Library -> {
                                        LibraryScreen(width, LibraryCopy(
                                        stringResource(R.string.search), listOf(R.string.all, R.string.images, R.string.video, R.string.scenes).map { stringResource(it) },
                                        stringResource(R.string.empty_library), stringResource(R.string.empty_library_body),
                                        stringResource(R.string.search_empty), stringResource(R.string.search_empty_body), stringResource(R.string.clear_filters),
                                        stringResource(R.string.preview_title), stringResource(R.string.preview_body),
                                        stringResource(R.string.properties_title), stringResource(R.string.properties_body)),
                                        library, progress, onImport = { picker.launch(arrayOf("image/*", "video/*")) }, onRetry = libraryViewModel::retry,
                                        applying = deleting || preparingWallpaper || pendingWallpaperComponent != null, applyError = wallpaperError,
                                        controls = settings.controls, controlsReady = controlsReady,
                                        libraryPreferences = settings.library, appearance = appearance,
                                        openWallpaperId = transferTarget, onOpened = { transferTarget = null },
                                        onDelete = { wallpaper -> if (!deleting) coroutineScope.launch {
                                            deleting = true
                                            try { applyController.deleteUnused(wallpaper.id.value) { repository.delete(wallpaper.id.value) }; snackbar.showSnackbar(resources.getString(R.string.wallpaper_deleted)) }
                                            catch (cancelled: CancellationException) { throw cancelled }
                                            catch (_: WallpaperInUseException) { snackbar.showSnackbar(resources.getString(R.string.wallpaper_delete_in_use)) }
                                            catch (_: Exception) { snackbar.showSnackbar(resources.getString(R.string.wallpaper_delete_error)) }
                                            finally { deleting = false }
                                        } },
                                        onShare = { wallpaper ->
                                            if (!sharing) coroutineScope.launch {
                                                sharing = true
                                                try {
                                                    if (wallpaper.id.value.startsWith("project-")) {
                                                        shareExport(context, shareName(wallpaper.title) + ".zip", "application/zip") { file ->
                                                            repository.exportProject(wallpaper.id.value, Uri.fromFile(file), wallpaper.title)
                                                        }
                                                    } else shareMedia(context, wallpaper)
                                                } catch (cancelled: CancellationException) {
                                                    throw cancelled
                                                } catch (_: Exception) {
                                                    snackbar.showSnackbar(resources.getString(R.string.share_error))
                                                } finally {
                                                    sharing = false
                                                }
                                            }
                                        },
                                        onExport = { wallpaper -> if (!exporting) { exportItemId = wallpaper.id.value; exportTitle = wallpaper.title; projectExport.launch(wallpaper.title.replace(Regex("[^\\p{L}\\p{N} ._-]"),"_").take(100) + ".zip") } },
                                        playlists = settings.playlists,
                                        bulkBusy = bulkLibraryBusy || deleting,
                                        onToolbarHeight = { selectionHeight = it },
                                        onBulkAction = { wallpapers, action, onComplete ->
                                            if (!bulkLibraryBusy) {
                                                bulkLibraryBusy = true
                                                coroutineScope.launch {
                                                    val ids = wallpapers.map { it.id.value }
                                                    var undo: (suspend () -> Unit)? = null
                                                    val message = try {
                                                        when (action) {
                                                            LibraryBatchAction.Delete -> {
                                                                var protected = 0
                                                                var failed = 0
                                                                for (id in ids) {
                                                                    try {
                                                                        applyController.deleteUnused(id) { repository.delete(id) }
                                                                    } catch (cancelled: CancellationException) {
                                                                        throw cancelled
                                                                    } catch (_: WallpaperInUseException) {
                                                                        protected++
                                                                    } catch (_: Exception) {
                                                                        failed++
                                                                    }
                                                                }
                                                                resources.getString(R.string.bulk_delete_result, ids.size - protected - failed, protected, failed)
                                                            }
                                                            is LibraryBatchAction.Favorite -> {
                                                                val changed = configuration.setLibraryFlag(ids, LibraryFlag.Favorite, action.value).size
                                                                resources.getQuantityString(if (action.value) R.plurals.bulk_favorited else R.plurals.bulk_unfavorited,
                                                                    changed, changed)
                                                            }
                                                            is LibraryBatchAction.Archive -> {
                                                                val previous = configuration.setLibraryFlag(ids, LibraryFlag.Archived, action.value)
                                                                if (previous.isNotEmpty()) undo = { configuration.undoArchive(previous, action.value) }
                                                                resources.getQuantityString(if (action.value) R.plurals.bulk_archived else R.plurals.bulk_unarchived,
                                                                    previous.size, previous.size)
                                                            }
                                                            is LibraryBatchAction.AddToPlaylist -> {
                                                                val eligible = wallpapers.filter { it.canJoinManualPlaylist() }.map { it.id.value }
                                                                val result = configuration.addToManualPlaylist(action.playlistId, action.title, eligible)
                                                                resources.getString(R.string.bulk_playlist_result,
                                                                    result.added, result.alreadyPresent, result.full + (ids.size - eligible.size))
                                                            }
                                                        }.also { onComplete() }
                                                    } catch (cancelled: CancellationException) {
                                                        throw cancelled
                                                    } catch (_: Exception) {
                                                        resources.getString(R.string.configuration_error)
                                                    } finally {
                                                        bulkLibraryBusy = false
                                                    }
                                                    val restore = undo
                                                    if (restore == null) snackbar.showSnackbar(message)
                                                    else if (snackbar.showSnackbar(message, actionLabel = resources.getString(R.string.undo)) == SnackbarResult.ActionPerformed) {
                                                        try {
                                                            restore()
                                                        } catch (cancelled: CancellationException) {
                                                            throw cancelled
                                                        } catch (_: Exception) {
                                                            snackbar.showSnackbar(resources.getString(R.string.configuration_error))
                                                        }
                                                    }
                                                }
                                            }
                                        },
                                        onLibraryPreferences = { wallpaper, preferences -> coroutineScope.launch {
                                            try {
                                                val old = settings.library[wallpaper.id.value] ?: WallpaperPreferences()
                                                configuration.saveLibraryPreferences(wallpaper.id.value, preferences)
                                                if (old.archived != preferences.archived) {
                                                    val result = snackbar.showSnackbar(resources.getString(if (preferences.archived) R.string.wallpaper_archived else R.string.wallpaper_restored), actionLabel = resources.getString(R.string.undo))
                                                    if (result == SnackbarResult.ActionPerformed) configuration.saveLibraryPreferences(wallpaper.id.value, preferences.copy(archived = old.archived))
                                                }
                                            }
                                            catch (cancelled: CancellationException) { throw cancelled }
                                            catch (_: Exception) { snackbar.showSnackbar(resources.getString(R.string.configuration_error)) }
                                        } },
                                        onApplyControls = { wallpaper, controls -> applyWallpaper { configuration.saveControls(wallpaper.id.value, controls); applyController.prepare(wallpaper, controls.scale, controls.speed, controls.dim, controls.placement) } },
                                        onSaveControls = { wallpaper, controls ->
                                            coroutineScope.launch {
                                                try {
                                                    configuration.saveControls(wallpaper.id.value, controls)
                                                    applyController.updateRotationControls(wallpaper.id.value, controls) { rotation ->
                                                        settings.playlists.find { it.id == rotation.playlistId }?.entryControls?.containsKey(wallpaper.id.value) != true
                                                    }
                                                    snackbar.showSnackbar(resources.getString(R.string.controls_saved))
                                                }
                                                catch (cancelled: CancellationException) { throw cancelled }
                                                catch (_: Exception) { snackbar.showSnackbar(resources.getString(R.string.configuration_error)) }
                                            }
                                        },
                                        onSetWallpaper = { wallpaper, scale, speed -> applyWallpaper { applyController.prepare(wallpaper, scale, speed) } })
                                    }
                                    Destination.Devices -> {
                                        DevicesScreen(stringResource(R.string.no_devices), devicesModel) { id ->
                                            transferTarget = id?.takeIf { key -> library.wallpapers.any { it.id.value == key } }
                                            navigateTo(Destination.Library)
                                        }
                                    }
                                    Destination.Playlists -> {
                                        val playlistsModel: PlaylistsViewModel = viewModel(factory = remember(configuration) {
                                            object : ViewModelProvider.Factory {
                                                @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T = PlaylistsViewModel(configuration) as T
                                            }
                                        })
                                        PlaylistsScreen(playlistsModel, library.wallpapers, preparingWallpaper || pendingWallpaperComponent != null, wallpaperError,
                                            onApply = { playlist -> applyWallpaper {
                                                val media = library.wallpapers
                                                val orientations = if (playlist.smart?.orientation?.let { it != MediaOrientation.Any } == true)
                                                    smartOrientations(media) else emptyMap()
                                                val rotation = PlaylistCatalog(settings, media, orientations)
                                                    .rotation(playlist.id, System.currentTimeMillis()) ?: error("No playable wallpapers")
                                                if (playlist.smart != null) applyController.prepareManaged(rotation, playlist.id)
                                                else applyController.prepareRotation(rotation.items, playlist.intervalSeconds, false,
                                                    playlist.fade, playlist.trigger, playlist.id)
                                            } }, onNext = ::nextWallpaper, onLibrary = { destination = Destination.Library.name },
                                            scanLimit = if (appearance.smarty) appearance.scanLimit else 0,
                                            onDeleted = { deletion ->
                                                coroutineScope.launch {
                                                    val action = snackbar.showSnackbar(resources.getString(R.string.playlist_removed),
                                                        actionLabel = resources.getString(R.string.undo), duration = SnackbarDuration.Long)
                                                    if (action == SnackbarResult.ActionPerformed) {
                                                        try { configuration.undoDelete(deletion) }
                                                        catch (cancelled: CancellationException) { throw cancelled }
                                                        catch (_: Exception) { snackbar.showSnackbar(resources.getString(R.string.configuration_error)) }
                                                    }
                                                }
                                            },
                                            scheduleTargets = scheduleTargets,
                                            onApplySchedule = { target, schedule ->
                                                applyWallpaper {
                                                    val media = library.wallpapers
                                                    val catalog = PlaylistCatalog(settings, media, smartOrientations(media))
                                                    val now = System.currentTimeMillis()
                                                    val period = schedule.at(now)
                                                    val initial = listOf(period.playlistId, schedule.fallbackPlaylist, schedule.dayPlaylist, schedule.nightPlaylist)
                                                        .firstNotNullOfOrNull { catalog.rotation(it, now) } ?: error("No playable wallpapers")
                                                    applyController.prepareSchedule(initial, target)
                                                }
                                            },
                                            activeRotations = rotations,
                                            onStepScreen = { slot, direction -> coroutineScope.launch {
                                                try { applyController.next(direction, slot); rotations = applyController.rotations() }
                                                catch (_: RuntimeException) { snackbar.showSnackbar(resources.getString(R.string.rotation_control_error)) }
                                            } },
                                            onPauseScreen = { slot, paused -> coroutineScope.launch {
                                                try { applyController.pauseRotation(paused, slot); rotations = applyController.rotations() }
                                                catch (_: RuntimeException) { snackbar.showSnackbar(resources.getString(R.string.rotation_control_error)) }
                                            } },
                                            backup = {
                                                val media = library.wallpapers
                                                val orientations by produceState(emptyMap<String, MediaOrientation>(), media, settings.playlists) {
                                                    if (settings.playlists.any { it.smart?.orientation?.let { mode -> mode != MediaOrientation.Any } == true }) {
                                                        value = smartOrientations(media)
                                                    }
                                                }
                                                val ids = remember(media, orientations, settings) {
                                                    val now = System.currentTimeMillis()
                                                    val catalog = PlaylistCatalog(settings, media, orientations)
                                                    settings.playlists.flatMap { playlist ->
                                                        if (playlist.smart == null) playlist.wallpaperIds
                                                        else catalog.rotation(playlist.id, now)?.items.orEmpty().map { it.id }
                                                    }.toSet()
                                                }
                                                PlaylistBackup(configuration, shareBackup = { archive, json ->
                                                    shareExport(context, archive.fileName, PawsBackup.MIME_TYPE) { file ->
                                                        file.outputStream().use { archive.write(it, json) }
                                                    }
                                                }, portable = portableOptions(PawsBackup.Playlists, media.filter { it.id.value in ids }))
                                            },
                                            entryEditor = { wallpaper, initial, reset, close, save ->
                                                WallpaperAdjustDialog(
                                                    wallpaper, initial, saving = false,
                                                    onDismiss = close, onSave = save,
                                                    onResetToLibrary = reset, playlistEntry = true,
                                                )
                                            },
                                            onPlaylistSaved = { updated, previous ->
                                                coroutineScope.launch {
                                                    try {
                                                        val before = previous?.entryControls.orEmpty()
                                                        val changed = before.keys + updated.entryControls.keys
                                                        for (id in changed.filter { before[it] != updated.entryControls[it] }) {
                                                            val effective = updated.entryControls[id] ?: settings.controls[id] ?: WallpaperControls()
                                                            applyController.updateRotationControls(id, effective) { it.playlistId == updated.id }
                                                        }
                                                    } catch (cancelled: CancellationException) {
                                                        throw cancelled
                                                    } catch (_: Exception) {
                                                        snackbar.showSnackbar(resources.getString(R.string.configuration_error))
                                                    }
                                                }
                                            },
                                        )
                                    }
                                    Destination.Settings -> SettingsScreen(system, dark, dynamic,
                                        onSystem = { system = it; preferences.edit { putBoolean("system", it) } },
                                        onDark = { dark = it; preferences.edit { putBoolean("dark", it) } },
                                        onDynamic = { dynamic = it; preferences.edit { putBoolean("dynamic", it) } },
                                        page = settingsPage, open = { settingsPage = it },
                                        version = BuildConfig.VERSION_NAME,
                                        appearance = stringResource(R.string.appearance),
                                        wallpaperColors = stringResource(R.string.dynamic_color),
                                        setupLabel = stringResource(R.string.settings_setup), setup = { showSetup = true },
                                        supportsDynamic = Build.VERSION.SDK_INT >= 31) { page ->
                                        when (page) {
                                            SettingsPage.Playback -> {
                                                SectionCard(stringResource(R.string.settings_wallpaper_behavior)) {
                                                    Option(R.string.settings_battery_saver, batterySaverStill) {
                                                        batterySaverStill = it
                                                        WallpaperPowerPolicy.setEnabled(context, it)
                                                    }
                                                    Text(stringResource(R.string.settings_battery_saver_description),
                                                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                                StartupSettings(appearance, ::restoreAppearance) {
                                                    applyWallpaper { applyController.prepareLast() }
                                                }
                                            }
                                            SettingsPage.Gallery -> GallerySettings(appearance, ::restoreAppearance)
                                            SettingsPage.Tiles -> TileSettings(appearance, ::restoreAppearance, rotations) {
                                                navigateTo(Destination.Playlists)
                                            }
                                            SettingsPage.Storage -> StorageSettings(library.wallpapers.size, devicesModel,
                                                onReimport = { showActivity = true }) { navigateTo(Destination.Library) }
                                            SettingsPage.Backups -> BackupSettings(
                                                configuration, appearance, batterySaverStill,
                                                shareBackup = { archive, json ->
                                                    shareExport(context, archive.fileName, PawsBackup.MIME_TYPE) { file ->
                                                        file.outputStream().use { archive.write(it, json) }
                                                    }
                                                },
                                                portable = portableOptions(PawsBackup.Settings, library.wallpapers),
                                                onBatterySaverRestored = ::restoreBatterySaver,
                                                onRestored = ::restoreAppearance,
                                            )
                                            SettingsPage.Updates -> UpdateSettings(download)
                                            SettingsPage.Help -> {
                                                HelpSettings(library.wallpapers.size, settings.playlists.size, container.transfers)
                                                ShortcutHelp()
                                            }
                                        }
                                    }
                                }
                            }
                            }
                        }
                    }
                }
            }
        }
    }
}
