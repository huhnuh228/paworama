package dev.pawllpaper.feature.devices

import android.net.Uri
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import dev.pawllpaper.core.network.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.pawllpaper.core.storage.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class DesktopTransferActivity(val title: String, val received: Long, val total: Long, val status: Status) {
    enum class Status { Receiving, Complete, Cancelled, Failed }
}

data class ProjectTransferState(val busy: Boolean = false, val progress: ProjectImportProgress = ProjectImportProgress(), val result: ImportResult? = null, val cancelled: Boolean = false, val wallpaperId: String? = null)
class DevicesViewModel(private val repository: WallpaperRepository, context: Context, private val history: TransferHistory? = null) : ViewModel() {
    private val context = context.applicationContext
    private val packages = RetainedPackages(this.context)
    private val connections = DesktopConnectionStore(this.context)
    private val _remembered = MutableStateFlow<List<RememberedDesktop>>(emptyList())
    val remembered = _remembered.asStateFlow()

    init { viewModelScope.launch(Dispatchers.IO) { _remembered.value = connections.remembered() } }

    fun forget(desktop: RememberedDesktop) {
        if (_connection.value.connecting || _connection.value.connected) return
        viewModelScope.launch(Dispatchers.IO) {
            connections.forget(desktop.endpoint)
            _remembered.value = connections.remembered()
        }
    }

    private val _peers = MutableStateFlow<List<DesktopPeer>>(emptyList())
    val peers = _peers.asStateFlow()
    private val _connection = MutableStateFlow(DesktopConnectionState())
    val connection = _connection.asStateFlow()
    private val _lastReceived = MutableStateFlow<ReceivedPackage?>(null)
    val lastReceived = _lastReceived.asStateFlow()
    private var session: DesktopSession? = null
    private var connectionJob: Job? = null
    private var discoveryJob: Job? = null
    private val _discovering = MutableStateFlow(false)
    val discovering = _discovering.asStateFlow()
    private val _transfer = MutableStateFlow<DesktopTransferActivity?>(null)
    val transfer = _transfer.asStateFlow()
    private var desktopActivity: String? = null
    private val receiver: DesktopReceiver = DesktopReceiver(this.context, repository,
        { title, done, total ->
            if (done == 0L) {
                history?.finish(desktopActivity, TransferResult.Interrupted)
                desktopActivity = history?.start(TransferKind.Desktop, detail = title)
            }
            _transfer.value = DesktopTransferActivity(title, done, total, DesktopTransferActivity.Status.Receiving)
            _connection.update { it.copy(transferTitle = title, received = done, total = total) }
        },
        {
            _lastReceived.value = it
            history?.finish(desktopActivity, TransferResult.Complete, wallpaperId = it.projectId)
            _transfer.value = DesktopTransferActivity(it.title, it.bytes, it.bytes, DesktopTransferActivity.Status.Complete)
            _connection.update { it.copy(transferTitle = "", received = 0, total = 0) }
        },
        {
            finishTransfer(DesktopTransferActivity.Status.Cancelled)
            _connection.update { it.copy(transferTitle = "", received = 0, total = 0) }
        })
    fun discover() {
        discoveryJob?.cancel(); _peers.value = emptyList()
        discoveryJob = viewModelScope.launch {
            _discovering.value = true
            val wifi = context.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val lock = wifi.createMulticastLock("pawllpaper-discovery").apply { setReferenceCounted(false) }
            try {
                lock.acquire()
                withTimeout(15_000) { DesktopDiscovery.listen { peer -> _peers.update { (it.filterNot { old -> old.guid == peer.guid } + peer).take(30) } } }
            } catch (_: TimeoutCancellationException) { }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { _connection.update { it.copy(error = "Discovery unavailable. Enter the desktop IP address instead.") } }
            finally { _discovering.value = false; if (lock.isHeld) lock.release() }
        }
    }
    fun connect(host: String, port: Int, pin: String, pairAgain: Boolean = false) {
        if (_connection.value.connecting || _connection.value.connected) return
        val endpoint = "$host:$port"
        connectionJob = viewModelScope.launch {
            _connection.value = DesktopConnectionState(connecting = true, host = host)
            val client = DesktopSession(); session = client
            val previousReceipt = _lastReceived.value?.id
            try {
                val saved = withContext(Dispatchers.IO) { if (pairAgain) null else connections.read(endpoint) }
                val actualPin = pin.ifBlank { saved?.first.orEmpty() }
                val display = context.resources.displayMetrics
                client.connect(host, port, connections.uuid, actualPin, "Paworama ${Build.MODEL}", display.widthPixels, display.heightPixels,
                    saved?.second, { key ->
                        connections.save(endpoint, actualPin, key)
                        _remembered.value = connections.remembered()
                        _connection.value = DesktopConnectionState(connected = true, host = host)
                    }, receiver)
            } catch (cancelled: CancellationException) {
                finishTransfer(DesktopTransferActivity.Status.Cancelled)
                throw cancelled
            }
            catch (error: Exception) { _connection.update { it.copy(error = when (error) {
                is DesktopSessionClosedException -> {
                    val completed = _lastReceived.value?.id?.let { it != previousReceipt } == true && it.total == 0L
                    if (completed) null else "Desktop connection ended before a transfer completed."
                }
                is DesktopKeyChangedException -> "Desktop identity changed. Choose Pair again to trust its new key."
                is DesktopAuthException -> "Pairing was rejected. Check the desktop PIN. For the Paworama helper, start a new session if its code expired or was used."
                is IllegalArgumentException -> "Enter a local IP address, port and four-digit desktop PIN."
                else -> "Desktop connection ended. Check that both devices are on the same network and try again."
            }) } }
            finally { finishTransfer(DesktopTransferActivity.Status.Failed); client.close(); session = null; _connection.update { it.copy(connecting = false, connected = false, transferTitle = "", received = 0, total = 0) } }
        }
    }
    private fun finishTransfer(status: DesktopTransferActivity.Status) {
        history?.finish(desktopActivity, if (status == DesktopTransferActivity.Status.Cancelled) TransferResult.Cancelled else TransferResult.Failed)
        _transfer.update { transfer ->
            if (transfer?.status == DesktopTransferActivity.Status.Receiving) transfer.copy(status = status) else transfer
        }
    }

    fun disconnect() {
        finishTransfer(DesktopTransferActivity.Status.Cancelled)
        connectionJob?.cancel()
        session?.close()
        discoveryJob?.cancel()
    }
    fun export(id: String, uri: Uri) = viewModelScope.launch {
        try {
            saveRetainedPackage(id, uri)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            _connection.update { it.copy(error = "Could not save this package. Choose another destination.") }
        }
    }

    data class RetainedPackageReview(val item: ReceivedPackage, val hasLibraryCopy: Boolean?)

    suspend fun reviewRetainedPackages(): List<RetainedPackageReview> =
        withContext(Dispatchers.IO) { packages.list() }.map { item ->
            val linked = item.projectId?.let { id ->
                var exists = false
                repository.withExistingProject(id) { exists = true }
                exists
            }
            RetainedPackageReview(item, linked)
        }

    suspend fun removeRetainedPackage(id: String) {
        withContext(Dispatchers.IO) { packages.remove(id) }
        _lastReceived.update { it?.takeUnless { receipt -> receipt.id == id } }
    }

    suspend fun clearExpiredCopies() {
        for (item in withContext(Dispatchers.IO) { packages.expiredCopies(System.currentTimeMillis()) }) {
            repository.withExistingProject(checkNotNull(item.projectId)) {
                if (packages.source(item.id).isFile) packages.remove(item.id)
            }
        }
    }

    suspend fun cleanupEligibleBytes(): Long {
        var bytes = 0L
        for (item in withContext(Dispatchers.IO) { packages.expiredCopies(System.currentTimeMillis()) }) {
            repository.withExistingProject(checkNotNull(item.projectId)) { bytes += item.bytes }
        }
        return bytes
    }

    fun reimportRetained(id: String) = importProject(Uri.fromFile(packages.source(id)), folder = false, retainedId = id)

    suspend fun saveRetainedPackage(id: String, uri: Uri) = withContext(Dispatchers.IO) {
        packages.source(id).inputStream().use { input ->
            val output = context.contentResolver.openOutputStream(uri, "wt") ?: error("Cannot open destination")
            output.use { input.copyTo(it) }
        }
        Unit
    }

    override fun onCleared() { disconnect(); super.onCleared() }
    private val _state = MutableStateFlow(ProjectTransferState())
    val state = _state.asStateFlow()
    private var job: Job? = null
    fun import(uri: Uri, folder: Boolean) = importProject(uri, folder)

    private fun importProject(uri: Uri, folder: Boolean, retainedId: String? = null) {
        if (_state.value.busy) return
        _state.value = ProjectTransferState(busy = true)
        val kind = when {
            retainedId != null -> TransferKind.Retained
            folder -> TransferKind.Folder
            else -> TransferKind.Project
        }
        val activity = history?.start(kind, listOf(retainedId ?: uri.toString()))
        job = viewModelScope.launch {
            try {
                var wallpaperId: String? = null
                val result = repository.importProjectWithId(uri, folder, { progress ->
                    _state.update { it.copy(progress = progress) }
                }) { projectId ->
                    wallpaperId = projectId
                    if (retainedId != null) runCatching { packages.link(retainedId, projectId) }
                }
                history?.finish(activity, if (result == ImportResult.Added || result == ImportResult.Duplicate) TransferResult.Complete else TransferResult.Failed, wallpaperId = wallpaperId)
                _state.update { it.copy(busy = false, result = result, wallpaperId = wallpaperId) }
            } catch (cancelled: CancellationException) {
                history?.finish(activity, TransferResult.Cancelled)
                _state.update { it.copy(busy = false, cancelled = true) }; throw cancelled
            } catch (_: Exception) { _state.update { it.copy(busy = false, result = ImportResult.Failed) } }
        }
    }
    fun cancel() { job?.cancel() }
}

data class DesktopConnectionState(val connecting: Boolean = false, val connected: Boolean = false, val host: String = "", val error: String? = null,
    val transferTitle: String = "", val received: Long = 0, val total: Long = 0)
