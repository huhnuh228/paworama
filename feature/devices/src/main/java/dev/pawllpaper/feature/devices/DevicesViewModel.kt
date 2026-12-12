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

data class ProjectTransferState(val busy: Boolean = false, val progress: ProjectImportProgress = ProjectImportProgress(), val result: ImportResult? = null, val cancelled: Boolean = false)
class DevicesViewModel(private val repository: WallpaperRepository, context: Context) : ViewModel() {
    private val context = context.applicationContext
    private val connections = DesktopConnectionStore(this.context)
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
    private val receiver: DesktopReceiver = DesktopReceiver(this.context, repository,
        { title, done, total -> _connection.update { it.copy(transferTitle = title, received = done, total = total) } },
        { _lastReceived.value = it; _connection.update { it.copy(transferTitle = "", received = 0, total = 0) } })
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
            try {
                val saved = withContext(Dispatchers.IO) { if (pairAgain) { connections.forget(endpoint); null } else connections.read(endpoint) }
                val actualPin = pin.ifBlank { saved?.first.orEmpty() }
                val display = context.resources.displayMetrics
                client.connect(host, port, connections.uuid, actualPin, "Paworama ${Build.MODEL}", display.widthPixels, display.heightPixels,
                    saved?.second, { key ->
                        connections.save(endpoint, actualPin, key)
                        _connection.value = DesktopConnectionState(connected = true, host = host)
                    }, receiver)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { _connection.update { it.copy(error = when (error) {
                is DesktopKeyChangedException -> "Desktop identity changed. Choose Pair again to trust its new key."
                is DesktopAuthException -> "Pairing was rejected. Check the PIN in the desktop Mobile Devices dialog."
                is IllegalArgumentException -> "Enter a local IP address, port and four-digit desktop PIN."
                else -> "Desktop connection ended. Check that both devices are on the same network and try again."
            }) } }
            finally { client.close(); session = null; _connection.update { it.copy(connecting = false, connected = false, transferTitle = "", received = 0, total = 0) } }
        }
    }
    fun disconnect() { session?.close(); connectionJob?.cancel(); discoveryJob?.cancel() }
    fun export(id: String, uri: Uri) { viewModelScope.launch(Dispatchers.IO) {
        try { context.contentResolver.openOutputStream(uri)?.use { out -> receiver.source(id).inputStream().use { it.copyTo(out) } } ?: error("Cannot open destination") }
        catch (_: Exception) { _connection.update { it.copy(error = "Could not save this package. Choose another destination.") } }
    } }
    override fun onCleared() { disconnect(); super.onCleared() }
    private val _state = MutableStateFlow(ProjectTransferState())
    val state = _state.asStateFlow()
    private var job: Job? = null
    fun import(uri: Uri, folder: Boolean) {
        if (_state.value.busy) return
        _state.value = ProjectTransferState(busy = true)
        job = viewModelScope.launch {
            try {
                val result = repository.importProject(uri, folder) { progress -> _state.update { it.copy(progress = progress) } }
                _state.update { it.copy(busy = false, result = result) }
            } catch (cancelled: CancellationException) {
                _state.update { it.copy(busy = false, cancelled = true) }; throw cancelled
            } catch (_: Exception) { _state.update { it.copy(busy = false, result = ImportResult.Failed) } }
        }
    }
    fun cancel() { job?.cancel() }
}

data class DesktopConnectionState(val connecting: Boolean = false, val connected: Boolean = false, val host: String = "", val error: String? = null,
    val transferTitle: String = "", val received: Long = 0, val total: Long = 0)
