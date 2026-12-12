package dev.pawllpaper.core.engine

interface EngineBridge {
    val supportsScenes: Boolean
}
class StubEngineBridge : EngineBridge {
    override val supportsScenes = false
}
