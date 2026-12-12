package dev.pawllpaper.app

import android.app.Application
import dev.pawllpaper.core.engine.EngineBridge
import dev.pawllpaper.core.engine.StubEngineBridge

class AppContainer(context: android.content.Context) {
    val configuration by lazy { dev.pawllpaper.core.storage.ConfigurationRepository(context) }
    val wallpapers by lazy { dev.pawllpaper.core.storage.WallpaperRepository.create(context) }
    val engine: EngineBridge by lazy { StubEngineBridge() }
}
class PawllpaperApplication : Application() {
    val container by lazy { AppContainer(this) }
}
