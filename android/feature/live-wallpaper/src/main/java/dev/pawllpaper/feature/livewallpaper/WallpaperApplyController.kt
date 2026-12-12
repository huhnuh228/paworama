package dev.pawllpaper.feature.livewallpaper

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import dev.pawllpaper.core.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock

class WallpaperInUseException : IllegalStateException("Wallpaper is in use")

class WallpaperApplyController(context: Context, private val store: WallpaperSelectionStore = WallpaperSelectionStore(context), private val activeSource: (() -> Set<ComponentName>)? = null) {
    private val context = context.applicationContext
    private val manager = WallpaperManager.getInstance(this.context)
    private val classes = listOf(PawllpaperServiceA::class.java, PawllpaperServiceB::class.java, PawllpaperServiceC::class.java)
    fun component(slot: Int) = ComponentName(context, classes[slot])
    private fun activeComponents(): Set<ComponentName> = activeSource?.invoke() ?: buildSet {
        if (Build.VERSION.SDK_INT >= 34) {
            manager.getWallpaperInfo(WallpaperManager.FLAG_SYSTEM)?.component?.let { add(it) }
            manager.getWallpaperInfo(WallpaperManager.FLAG_LOCK)?.component?.let { add(it) }
        } else {
            store.lastServing()?.let { add(component(it)) }
        }
    }
    suspend fun prepare(wallpaper: Wallpaper, scale: WallpaperScale, speed: Float, dim: Float = 0f, placement: WallpaperPlacement = WallpaperPlacement()): Intent = reserve { slot ->
        store.stage(slot, LiveWallpaperSpec(wallpaper.id.value, wallpaper.title, wallpaper.kind, wallpaper.filePath, wallpaper.thumbnailPath, scale, speed, dim, placement))
    }
    suspend fun prepareRotation(items: List<LiveWallpaperSpec>, intervalSeconds: Int, shuffle: Boolean,
        fade: Boolean = false, trigger: RotationTrigger = RotationTrigger.Interval): Intent {
        require(items.size in 1..200 && intervalSeconds in 10..86400)
        val ordered = if (shuffle) items.shuffled() else items.toList()
        return reserve { slot -> store.stageRotation(slot, WallpaperRotation(ordered, intervalSeconds * 1000L, System.currentTimeMillis(), fade, trigger)) }
    }
    suspend fun prepareLast(): Intent {
        val snapshot = withContext(Dispatchers.IO) {
            val previous = store.lastServing() ?: error("No applied wallpaper yet")
            store.rotation(previous) to store.read(previous)
        }
        return reserve { slot ->
            val rotation = snapshot.first
            if (rotation != null) store.stageRotation(slot, rotation.copy(startedAt = System.currentTimeMillis()))
            else store.stage(slot, snapshot.second ?: error("Last wallpaper is unavailable"))
        }
    }
    private suspend fun reserve(stage: (Int) -> Unit): Intent {
        val reserved = java.util.concurrent.atomic.AtomicInteger(-1)
        try {
            return withContext(Dispatchers.IO) { WallpaperSlots.assets.withLock {
                check(manager.isWallpaperSupported && manager.isSetWallpaperAllowed)
                val active = activeComponents()
                val slot = WallpaperSlots.reserve((0..2).filter { component(it) in active }.toSet(), stage)
                reserved.set(slot)
                Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                    .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, component(slot))
            } }
        } catch (error: Throwable) {
            reserved.get().takeIf { it >= 0 }?.let(WallpaperSlots::finish)
            throw error
        }
    }
    suspend fun next(direction: Int = 1): Boolean = withContext(Dispatchers.IO) {
        val active = activeComponents()
        val changed = store.advance((0..2).filter { component(it) in active }.toSet(), direction)
        if (changed) context.sendBroadcast(Intent(WallpaperSelectionStore.ACTION_ROTATION_CHANGED).setPackage(context.packageName))
        changed
    }
    suspend fun updateRotationControls(id: String, controls: WallpaperControls) = withContext(Dispatchers.IO) {
        WallpaperSlots.assets.withLock {
            val active = activeComponents()
            val slots = (0..2).filter { component(it) in active }.toSet()
            if (store.updateRotationControls(slots, id, controls)) {
                context.sendBroadcast(Intent(WallpaperSelectionStore.ACTION_ROTATION_CHANGED).setPackage(context.packageName))
            }
        }
    }

    suspend fun rotations(): List<ActiveRotation> = withContext(Dispatchers.IO) {
        val active = activeComponents()
        val now = System.currentTimeMillis()
        val batteryHold = WallpaperPowerPolicy.holdTime(context, now)
        (0..2).filter { component(it) in active }.mapNotNull { slot -> store.rotation(slot)?.let { timeline ->
            val paused = store.pausedAt(slot)
            val index = timeline.indexAt(paused ?: batteryHold ?: now, store.offset(slot))
            ActiveRotation(slot, timeline.items[index].title, index, timeline.items.size, paused != null, (timeline.intervalMillis / 1000).toInt(), batteryHold != null, timeline.trigger)
        } }
    }
    suspend fun pauseRotation(paused: Boolean): Boolean = withContext(Dispatchers.IO) {
        val active = activeComponents()
        val changed = store.setPaused((0..2).filter { component(it) in active }.toSet(), paused)
        if (changed) context.sendBroadcast(Intent(WallpaperSelectionStore.ACTION_ROTATION_CHANGED).setPackage(context.packageName))
        changed
    }
    suspend fun deleteUnused(id: String, delete: suspend () -> Unit) = withContext(Dispatchers.IO) {
        WallpaperSlots.assets.withLock {
            val active = activeComponents()
            val protected = WallpaperSlots.occupied() + (0..2).filter { component(it) in active }
            if (protected.any { slot -> store.read(slot)?.id == id || store.rotation(slot)?.items?.any { it.id == id } == true }) throw WallpaperInUseException()
            delete()
        }
    }
    fun finish(component: ComponentName?) { (0..2).find { component(it) == component }?.let(WallpaperSlots::finish) }
    fun isApplied(component: ComponentName): Boolean = try { component in activeComponents() } catch (_: RuntimeException) { false }
}
