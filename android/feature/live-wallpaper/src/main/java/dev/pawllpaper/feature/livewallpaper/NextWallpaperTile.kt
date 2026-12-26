package dev.pawllpaper.feature.livewallpaper

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.os.Build
import android.os.PowerManager
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.pawllpaper.core.model.ActiveRotation
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class NextWallpaperTile : RotationTile(TileAction.Next)
class PreviousWallpaperTile : RotationTile(TileAction.Previous)
class PauseWallpaperTile : RotationTile(TileAction.Pause)
class ShuffleWallpaperTile : RotationTile(TileAction.Shuffle)

enum class TileAction(val service: Class<out RotationTile>, val text: Int, val image: Int, val hint: Int) {
    Next(NextWallpaperTile::class.java, R.string.next_wallpaper_tile, R.drawable.ic_next_wallpaper, R.string.tile_next_hint),
    Previous(PreviousWallpaperTile::class.java, R.string.previous_tile, R.drawable.ic_previous, R.string.tile_previous_hint),
    Pause(PauseWallpaperTile::class.java, R.string.pause_tile, R.drawable.ic_pause, R.string.tile_pause_hint),
    Shuffle(ShuffleWallpaperTile::class.java, R.string.shuffle_tile, R.drawable.ic_shuffle, R.string.tile_shuffle_hint),
}

fun List<ActiveRotation>.forTarget(target: String) = filter {
    target == "Both" || it.shared || it.screen?.name == target || Build.VERSION.SDK_INT < 34
}

abstract class RotationTile(private val action: TileAction) : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller by lazy { WallpaperApplyController(this) }
    private var listening = false
    private var refreshJob: Job? = null
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }

    override fun onStartListening() {
        super.onStartListening()
        if (!listening) {
            val filter = IntentFilter(WallpaperSelectionStore.ACTION_ROTATION_CHANGED).apply {
                @Suppress("DEPRECATION")
                addAction(Intent.ACTION_WALLPAPER_CHANGED)
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
                addAction(WallpaperPowerPolicy.Changed)
            }
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, RECEIVER_NOT_EXPORTED)
            else @Suppress("DEPRECATION") registerReceiver(receiver, filter)
            listening = true
        }
        refresh()
    }

    override fun onStopListening() {
        if (listening) unregisterReceiver(receiver)
        listening = false
        nextRefresh?.cancel()
        refreshJob?.cancel()
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { refresh(true) } else refresh(true)
    }

    private fun refresh(click: Boolean = false) {
        nextRefresh?.cancel()
        refreshJob?.cancel()
        val job = scope.launch {
            try {
                actions.withLock {
                    if (!BootWallpaper.unlocked(this@RotationTile)) {
                        render(emptyList())
                        return@withLock
                    }
                    val target = getSharedPreferences("appearance", 0).getString("tileTarget", "Both") ?: "Both"
                    suspend fun rotations() = controller.rotations().forTarget(target)
                        .filter { action == TileAction.Pause || it.count > 1 }
                    val items = rotations()
                    if (click && items.isEmpty()) {
                        openPlaylists()
                        return@withLock
                    }
                    if (click) {
                        val slot = items.singleOrNull()?.slot
                        when (action) {
                            TileAction.Pause -> controller.pauseRotation(items.any { !it.paused }, slot)
                            TileAction.Next -> controller.next(1, slot)
                            TileAction.Previous -> controller.next(-1, slot)
                            TileAction.Shuffle -> controller.shuffleOnce(slot)
                        }
                    }
                    val updated = if (click) rotations() else items
                    render(updated)
                    if (listening) {
                        updated.mapNotNull { it.nextChangeAt }.minOrNull()?.let { at ->
                            scheduleRefresh(at)
                        }
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { render(emptyList()) }
        }
        if (!click) refreshJob = job
    }

    private var nextRefresh: Job? = null

    private fun scheduleRefresh(at: Long) {
        nextRefresh?.cancel()
        nextRefresh = scope.launch {
            delay((at - System.currentTimeMillis() + 100L).coerceAtLeast(1000L))
            if (listening) refresh()
        }
    }

    private fun openPlaylists() {
        val intent = packageManager.getLaunchIntentForPackage(packageName) ?: return
        intent.action = "dev.pawllpaper.action.PLAYLISTS"
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (Build.VERSION.SDK_INT >= 34) {
            val pending = android.app.PendingIntent.getActivity(this, 0, intent,
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun render(items: List<ActiveRotation>) {
        if (!listening) return
        val paused = items.isNotEmpty() && items.all { it.paused }
        val resume = action == TileAction.Pause && paused
        val detail = when {
            items.isEmpty() -> getString(R.string.tile_choose)
            items.all { it.batteryHold } -> getString(R.string.tile_saving)
            paused && action != TileAction.Pause -> getString(R.string.tile_paused)
            items.size > 1 -> getString(R.string.both_screens)
            else -> items.first().let {
                if (it.screen == null || it.shared) getString(R.string.tile_position, it.index + 1, it.count)
                else getString(R.string.tile_screen_position, it.screen?.name, it.index + 1, it.count)
            }
        }
        qsTile?.apply {
            label = getString(if (resume) R.string.resume_tile else action.text)
            icon = Icon.createWithResource(this@RotationTile, if (resume) R.drawable.ic_play else action.image)
            state = if (action == TileAction.Pause && items.any { !it.paused && !it.batteryHold }) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            if (Build.VERSION.SDK_INT >= 29) subtitle = detail
            contentDescription = "$label, $detail"
            updateTile()
        }
    }

    private companion object { val actions = Mutex() }
}
