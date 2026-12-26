package dev.pawllpaper.app

import android.app.Application
import dev.pawllpaper.core.model.MediaOrientation
import dev.pawllpaper.core.storage.smartOrientations
import dev.pawllpaper.feature.livewallpaper.ManagedPlaylistSource
import dev.pawllpaper.feature.livewallpaper.PlaylistCatalog
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart
import dev.pawllpaper.core.engine.EngineBridge
import dev.pawllpaper.core.engine.StubEngineBridge

class AppContainer(context: android.content.Context) {
    val configuration by lazy { dev.pawllpaper.core.storage.ConfigurationRepository(context) }
    val transfers by lazy { dev.pawllpaper.core.storage.TransferHistory(context) }
    val wallpapers by lazy { dev.pawllpaper.core.storage.WallpaperRepository.create(context) }
    val engine: EngineBridge by lazy { StubEngineBridge() }
}
class PawllpaperApplication : Application(), ManagedPlaylistSource {
    override val stillFrames by lazy {
        container.configuration.configuration.map { config ->
            config.library.mapNotNull { (id, value) -> value.stillMs?.let { id to it } }.toMap()
        }.distinctUntilChanged().onStart { container.configuration.load() }
    }
    override val playlistCatalog by lazy {
        combine(container.configuration.configuration, container.wallpapers.wallpapers) { config, media ->
            val orientations = if (config.playlists.any { rules ->
                rules.smart?.orientation?.let { it != MediaOrientation.Any } == true
            }) smartOrientations(media) else emptyMap()
            PlaylistCatalog(config, media, orientations)
        }.onStart { runCatching { container.configuration.load() } }
    }
    val container by lazy { AppContainer(this) }
}
