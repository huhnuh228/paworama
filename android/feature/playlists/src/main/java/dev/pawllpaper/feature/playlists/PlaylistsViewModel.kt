package dev.pawllpaper.feature.playlists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.pawllpaper.core.model.*
import dev.pawllpaper.core.storage.ConfigurationRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class PlaylistsViewModel(private val repository: ConfigurationRepository) : ViewModel() {
    val configuration = repository.configuration
    val loaded = repository.loaded
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _error = MutableStateFlow(false)
    val error = _error.asStateFlow()
    init { load() }
    fun load() { viewModelScope.launch { try { repository.load(); _error.value = false } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { _error.value = true } } }
    fun save(
        playlist: WallpaperPlaylist,
        schedules: Map<ScheduleScreen, DayNightSchedule> = emptyMap(),
        onSaved: () -> Unit,
    ) = mutate { repository.savePlaylist(playlist, schedules); onSaved() }
    fun delete(id: String, onDeleted: (ConfigurationRepository.DeletedPlaylist) -> Unit) = mutate {
        repository.deletePlaylist(id)?.let(onDeleted)
    }
    private fun mutate(block: suspend () -> Unit) {
        if (_busy.value) return
        _busy.value = true; _error.value = false
        viewModelScope.launch {
            try { block() } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { _error.value = true }
            finally { _busy.value = false }
        }
    }
}
