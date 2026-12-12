package dev.pawllpaper.feature.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.pawllpaper.core.model.Wallpaper
import dev.pawllpaper.core.storage.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job

data class ImportProgress(val completed: Int = 0, val total: Int = 0, val added: Int = 0, val duplicates: Int = 0, val failed: Int = 0, val busy: Boolean = false)
data class LibraryState(val wallpapers: List<Wallpaper> = emptyList(), val loading: Boolean = true, val loadFailed: Boolean = false)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LibraryViewModel(private val repository: WallpaperRepository) : ViewModel() {
    private val reload = MutableStateFlow(0)
    fun retry() { reload.update { it + 1 } }
    val library = reload.flatMapLatest { repository.wallpapers.map { LibraryState(it, loading = false) }
        .onStart { emit(LibraryState()) }
        .catch { emit(LibraryState(loading = false, loadFailed = true)) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryState())
    private val _progress = MutableStateFlow(ImportProgress())
    val progress = _progress.asStateFlow()

    private val _export = MutableStateFlow<String?>(null)
    val exportStatus = _export.asStateFlow()
    private var exportJob: Job? = null
    fun export(id: String, title: String, uri: Uri) {
        if (exportJob?.isActive == true) return
        _export.value = "busy"
        exportJob = viewModelScope.launch {
            try { repository.exportProject(id,uri,title); _export.value = "complete" }
            catch (cancelled: CancellationException) { _export.value = "cancelled"; throw cancelled }
            catch (_: Exception) { _export.value = "failed" }
        }
    }
    fun cancelExport() { exportJob?.cancel() }
    fun dismissExport() { if (_export.value != "busy") _export.value = null }

    fun import(uris: List<Uri>) {
        if (uris.isEmpty() || _progress.value.busy) return
        _progress.value = ImportProgress(total = uris.size, busy = true)
        viewModelScope.launch {
            try {
                for (uri in uris) {
                    val result = repository.import(uri)
                    _progress.update { it.copy(completed = it.completed + 1,
                        added = it.added + if (result == ImportResult.Added) 1 else 0,
                        duplicates = it.duplicates + if (result == ImportResult.Duplicate) 1 else 0,
                        failed = it.failed + if (result == ImportResult.Failed || result == ImportResult.Unsupported) 1 else 0) }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            finally { _progress.update { it.copy(busy = false) } }
        }
    }
}
