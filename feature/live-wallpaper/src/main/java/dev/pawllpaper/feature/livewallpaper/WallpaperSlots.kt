package dev.pawllpaper.feature.livewallpaper

internal object WallpaperSlots {
    val assets = kotlinx.coroutines.sync.Mutex()
    @Synchronized fun occupied(): Set<Int> = pending.toSet() + engines.keys
    private val pending = mutableSetOf<Int>()
    private val engines = mutableMapOf<Int, Int>()
    @Synchronized fun reserve(active: Set<Int>, write: (Int) -> Unit): Int {
        val slot = (0..2).firstOrNull { it !in active && it !in pending && (engines[it] ?: 0) == 0 }
            ?: error("Close the existing wallpaper preview before opening another")
        write(slot)
        pending += slot
        return slot
    }
    @Synchronized fun finish(slot: Int) { pending -= slot }
    @Synchronized fun opened(slot: Int) { engines[slot] = (engines[slot] ?: 0) + 1 }
    @Synchronized fun closed(slot: Int) { val count = (engines[slot] ?: 1) - 1; if (count <= 0) engines.remove(slot) else engines[slot] = count }
}
