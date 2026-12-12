package dev.pawllpaper.app

import dev.pawllpaper.feature.livewallpaper.WallpaperPowerPolicy
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import dev.pawllpaper.ui.designsystem.SectionCard
import android.os.Build
import android.os.Bundle
import android.app.Activity
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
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
import dev.pawllpaper.feature.library.WallpaperAdjustDialog
import dev.pawllpaper.feature.devices.DevicesScreen
import dev.pawllpaper.feature.devices.DevicesViewModel
import dev.pawllpaper.feature.playlists.PlaylistsScreen
import dev.pawllpaper.feature.settings.SettingsScreen
import dev.pawllpaper.ui.designsystem.PawllpaperTheme
import dev.pawllpaper.ui.designsystem.BrandMark
import dev.pawllpaper.ui.designsystem.destinationEnter

class MainActivity : ComponentActivity() {
    private var shortcutAction by mutableStateOf<String?>(null)
    private var shortcutRequest by mutableLongStateOf(0)
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); shortcutAction = intent.action; shortcutRequest = System.nanoTime() }
    override fun onSaveInstanceState(outState: Bundle) { outState.putLong("shortcut-request", shortcutRequest); super.onSaveInstanceState(outState) }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        shortcutAction = intent.action; shortcutRequest = savedInstanceState?.getLong("shortcut-request") ?: System.nanoTime()
        enableEdgeToEdge()
        setContent { PawllpaperApp(shortcutAction, shortcutRequest) }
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
fun PawllpaperApp(shortcutAction: String? = null, shortcutRequest: Long = 0) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val resources by rememberUpdatedState(LocalResources.current)
    val container = (context.applicationContext as PawllpaperApplication).container
    val repository = container.wallpapers
    val configuration = container.configuration
    val settings by configuration.configuration.collectAsStateWithLifecycle()
    val controlsReady by configuration.loaded.collectAsStateWithLifecycle()
    var adjustingWallpaperId by rememberSaveable { mutableStateOf<String?>(null) }
    var savingPlaylistControls by remember { mutableStateOf(false) }
    val libraryViewModel: LibraryViewModel = viewModel(factory = remember(repository) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = LibraryViewModel(repository) as T
        }
    })
    val rawLibrary by libraryViewModel.library.collectAsStateWithLifecycle()
    val library = remember(rawLibrary, settings.library) { rawLibrary.copy(wallpapers = rawLibrary.wallpapers.map { wallpaper -> settings.library[wallpaper.id.value]?.title?.let { wallpaper.copy(title = it) } ?: wallpaper }) }
    var rotations by remember { mutableStateOf(emptyList<ActiveRotation>()) }
    val progress by libraryViewModel.progress.collectAsStateWithLifecycle()
    val applyController = remember { WallpaperApplyController(context) }
    val coroutineScope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var deleting by remember { mutableStateOf(false) }
    var preparingWallpaper by remember { mutableStateOf(false) }
    var pendingWallpaperComponent by rememberSaveable { mutableStateOf<String?>(null) }
    var wallpaperError by remember { mutableStateOf<String?>(null) }
    val wallpaperPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val component = pendingWallpaperComponent?.let(ComponentName::unflattenFromString)
        applyController.finish(component)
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
    val preferences = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("appearance", 0)
    var system by remember { mutableStateOf(preferences.getBoolean("system", true)) }
    var dark by remember { mutableStateOf(preferences.getBoolean("dark", false)) }
    var dynamic by remember { mutableStateOf(preferences.getBoolean("dynamic", false)) }
    var destination by rememberSaveable { mutableStateOf(Destination.Library.name) }
    val setupPreferences = remember(context) { context.getSharedPreferences("first_setup", 0) }
    var setupPending by rememberSaveable { mutableStateOf(!setupPreferences.getBoolean("complete", false)) }
    var introPending by rememberSaveable { mutableStateOf(!setupPreferences.getBoolean("intro_seen", false)) }
    val launchedNormally = shortcutAction == null || shortcutAction == Intent.ACTION_MAIN
    val showIntro = introPending && launchedNormally
    var showSetup by rememberSaveable { mutableStateOf(false) }
    var batterySaverStill by remember { mutableStateOf(WallpaperPowerPolicy.enabled(context)) }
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
    LaunchedEffect(selected, lifecycle) {
        if (selected == Destination.Playlists) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                rotations = try { applyController.rotations() } catch (_: RuntimeException) { emptyList() }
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
                "dev.pawllpaper.action.PLAYLISTS" -> destination = Destination.Playlists.name
            }
        }
    }

    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun navigateTo(target: Destination) {
        if (selected == target) return
        focusManager.clearFocus()
        keyboard?.hide()
        destination = target.name
    }

    BackHandler(selected != Destination.Library) { navigateTo(Destination.Library) }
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
        if (showIntro) {
            FirstLaunchAnimation {
                setupPreferences.edit { putBoolean("intro_seen", true) }
                introPending = false
            }
            return@PawllpaperTheme
        }
        if (showSetup) FirstSetup(
            onImport = { completeSetup(); destination = Destination.Library.name; picker.launch(arrayOf("image/*", "video/*")) },
            onDevices = { completeSetup(); destination = Destination.Devices.name },
            onSkip = ::completeSetup,
        )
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
                        snackbarHost = { SnackbarHost(snackbar) },
                        topBar = { TopAppBar(
                            title = {
                                if (selected == Destination.Library) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    BrandMark(Modifier.size(32.dp))
                                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium)
                                } else Text(stringResource(selected.label), style = MaterialTheme.typography.titleLarge)
                            },
                            actions = { if (exporting) TextButton(onClick = libraryViewModel::cancelExport) {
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
                                        libraryPreferences = settings.library,
                                        onDelete = { wallpaper -> if (!deleting) coroutineScope.launch {
                                            deleting = true
                                            try { applyController.deleteUnused(wallpaper.id.value) { repository.delete(wallpaper.id.value) }; snackbar.showSnackbar(resources.getString(R.string.wallpaper_deleted)) }
                                            catch (cancelled: CancellationException) { throw cancelled }
                                            catch (_: WallpaperInUseException) { snackbar.showSnackbar(resources.getString(R.string.wallpaper_delete_in_use)) }
                                            catch (_: Exception) { snackbar.showSnackbar(resources.getString(R.string.wallpaper_delete_error)) }
                                            finally { deleting = false }
                                        } },
                                        onExport = { wallpaper -> if (!exporting) { exportItemId = wallpaper.id.value; exportTitle = wallpaper.title; projectExport.launch(wallpaper.title.replace(Regex("[^\\p{L}\\p{N} ._-]"),"_").take(100) + ".zip") } },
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
                                                    applyController.updateRotationControls(wallpaper.id.value, controls)
                                                    snackbar.showSnackbar(resources.getString(R.string.controls_saved))
                                                }
                                                catch (cancelled: CancellationException) { throw cancelled }
                                                catch (_: Exception) { snackbar.showSnackbar(resources.getString(R.string.configuration_error)) }
                                            }
                                        },
                                        onSetWallpaper = { wallpaper, scale, speed -> applyWallpaper { applyController.prepare(wallpaper, scale, speed) } })
                                    }
                                    Destination.Devices -> {
                                        val devicesModel: DevicesViewModel = viewModel(factory = remember(repository) {
                                            object : ViewModelProvider.Factory {
                                                @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T = DevicesViewModel(repository, context.applicationContext) as T
                                            }
                                        })
                                        DevicesScreen(stringResource(R.string.no_devices), devicesModel) { destination = Destination.Library.name }
                                    }
                                    Destination.Playlists -> {
                                        val playlistsModel: PlaylistsViewModel = viewModel(factory = remember(configuration) {
                                            object : ViewModelProvider.Factory {
                                                @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T = PlaylistsViewModel(configuration) as T
                                            }
                                        })
                                        PlaylistsScreen(playlistsModel, library.wallpapers, preparingWallpaper || pendingWallpaperComponent != null, wallpaperError,
                                            onApply = { playlist -> applyWallpaper {
                                                val items = playlist.wallpaperIds.map { id ->
                                                    val wallpaper = library.wallpapers.first { it.id.value == id }
                                                    val control = settings.controls[id] ?: WallpaperControls()
                                                    LiveWallpaperSpec(id, wallpaper.title, wallpaper.kind, wallpaper.filePath, wallpaper.thumbnailPath, control.scale, control.speed, control.dim, control.placement)
                                                }
                                                applyController.prepareRotation(items, playlist.intervalSeconds, playlist.shuffle, playlist.fade, playlist.trigger)
                                            } }, onNext = ::nextWallpaper, onLibrary = { destination = Destination.Library.name },
                                            activeRotations = rotations,
                                            onPrevious = { coroutineScope.launch {
                                                try { applyController.next(-1); rotations = applyController.rotations() }
                                                catch (_: RuntimeException) { snackbar.showSnackbar(resources.getString(R.string.rotation_control_error)) }
                                            } },
                                            onPause = { paused -> coroutineScope.launch {
                                                try { applyController.pauseRotation(paused); rotations = applyController.rotations() }
                                                catch (_: RuntimeException) { snackbar.showSnackbar(resources.getString(R.string.rotation_control_error)) }
                                            } },
                                            backup = { PlaylistBackup(configuration) },
                                            onAdjustWallpaper = { adjustingWallpaperId = it.id.value },

                                        )
                                        library.wallpapers.find { it.id.value == adjustingWallpaperId }?.let { wallpaper ->
                                            WallpaperAdjustDialog(
                                                wallpaper = wallpaper,
                                                initial = settings.controls[wallpaper.id.value] ?: WallpaperControls(),
                                                saving = savingPlaylistControls,
                                                onDismiss = { if (!savingPlaylistControls) adjustingWallpaperId = null },
                                                onSave = { controls ->
                                                    savingPlaylistControls = true
                                                    coroutineScope.launch {
                                                        try {
                                                            configuration.saveControls(wallpaper.id.value, controls)
                                                            applyController.updateRotationControls(wallpaper.id.value, controls)
                                                            adjustingWallpaperId = null
                                                            savingPlaylistControls = false
                                                            snackbar.showSnackbar(resources.getString(R.string.controls_saved))
                                                        } catch (cancelled: CancellationException) {
                                                            throw cancelled
                                                        } catch (_: Exception) {
                                                            adjustingWallpaperId = null
                                                            savingPlaylistControls = false
                                                            snackbar.showSnackbar(resources.getString(R.string.configuration_error))
                                                        } finally {
                                                            savingPlaylistControls = false
                                                        }
                                                    }
                                                },
                                            )
                                        }
                                    }
                                    Destination.Settings -> SettingsScreen(system, dark, dynamic,
                                        onSystem = { system = it; preferences.edit { putBoolean("system", it) } },
                                        onDark = { dark = it; preferences.edit { putBoolean("dark", it) } },
                                        onDynamic = { dynamic = it; preferences.edit { putBoolean("dynamic", it) } },
                                        labels = listOf(R.string.appearance, R.string.follow_system, R.string.dark_theme, R.string.dynamic_color, R.string.dynamic_color_body, R.string.foundation, R.string.foundation_body).map { stringResource(it) },
                                        supportsDynamic = Build.VERSION.SDK_INT >= 31) {
                                            SectionCard(stringResource(R.string.settings_wallpaper_behavior)) {
                                                ListItem(
                                                    headlineContent = { Text(stringResource(R.string.settings_battery_saver)) },
                                                    supportingContent = { Text(stringResource(R.string.settings_battery_saver_description)) },
                                                    trailingContent = { Switch(batterySaverStill, onCheckedChange = null) },
                                                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                                                    modifier = Modifier.toggleable(batterySaverStill, role = Role.Switch) {
                                                        batterySaverStill = it
                                                        WallpaperPowerPolicy.setEnabled(context, it)
                                                    },
                                                )
                                            }
                                            BackupSettings(
                                                configuration, AppearancePreferences(system, dark, dynamic), batterySaverStill,
                                                onBatterySaverRestored = {
                                                    batterySaverStill = it
                                                    WallpaperPowerPolicy.setEnabled(context, it)
                                                },
                                            ) { restored ->
                                                preferences.edit {
                                                    putBoolean("system", restored.system)
                                                    putBoolean("dark", restored.dark)
                                                    putBoolean("dynamic", restored.dynamic)
                                                }
                                                system = restored.system; dark = restored.dark; dynamic = restored.dynamic
                                            }
                                            UpdateSettings()
                                            TextButton(onClick = { showSetup = true }) { Text(stringResource(R.string.settings_setup)) }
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
