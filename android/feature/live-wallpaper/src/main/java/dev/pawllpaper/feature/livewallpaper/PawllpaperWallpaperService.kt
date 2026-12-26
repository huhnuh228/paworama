package dev.pawllpaper.feature.livewallpaper

import android.content.*
import android.app.WallpaperManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.catch
import android.os.*
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import dev.pawllpaper.core.engine.PreviewCopies
import dev.pawllpaper.core.engine.readVideoMetadata
import dev.pawllpaper.core.engine.WallpaperSurfaceRenderer
import dev.pawllpaper.core.model.*

abstract class PawllpaperWallpaperService : WallpaperService() {
    abstract val slot: Int
    private val engines = mutableSetOf<WallpaperEngine>()
    override fun onCreateEngine(): Engine = WallpaperEngine()

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) engines.forEach { it.trimHidden() }
    }

    private data class CompletionEntry(val playlist: String?, val period: String?, val offset: Int)
    private inner class WallpaperEngine : Engine() {
        private val store by lazy { WallpaperSelectionStore(this@PawllpaperWallpaperService) }
        private var unlocked = false
        private var bootSpec: LiveWallpaperSpec? = null
        private var snapshot: Job? = null
        private var recovery: Job? = null
        private var retryAt = 0L

        private fun prepareRecovery() {
            val video = current ?: return
            if (isPreview || !unlocked || (isVisible && interactive) || currentStill || video.kind != WallpaperKind.Video ||
                recovery?.isActive == true || SystemClock.elapsedRealtime() < retryAt ||
                !PreviewCopies.canPrepareRecovery(applicationContext)) return
            recovery = scope.launch {
                if (interactive) delay(3000)
                android.util.Log.d("PawPreview", "Recovery check interactive=$interactive visible=$isVisible charging=" +
                    getSystemService(BatteryManager::class.java).isCharging)
                if ((isVisible && interactive) || current != video || !PreviewCopies.canPrepareRecovery(applicationContext)) return@launch
                val path = video.filePath
                try {
                    retryAt = SystemClock.elapsedRealtime() + 60_000
                    val meta = readVideoMetadata(path) ?: return@launch
                    if (meta.width.toLong() * meta.height <= 3200L * 1800 || meta.durationMs !in 1..180000) {
                        retryAt = Long.MAX_VALUE
                        return@launch
                    }
                    android.util.Log.d("PawPreview", "Checking wallpaper recovery cache, library preload=" +
                        getSharedPreferences("appearance", 0).getBoolean("preload", true))
                    if (PreviewCopies.recovery(applicationContext, path, meta, create = true) != path) {
                        retryAt = SystemClock.elapsedRealtime() + 300_000
                    }
                } catch (cancelled: CancellationException) {
                    if (current == video) retryAt = 0
                    throw cancelled
                } catch (error: Exception) {
                    android.util.Log.w("PawPreview", "Recovery copy unavailable", error)
                }
            }
        }
        private var stillTimes = emptyMap<String, Long>()
        private var currentTime: Long? = null
        private var initial = true
        private var registered = false
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private var catalog: PlaylistCatalog? = null
        private var heldAt: Long? = null
        private val renderer = WallpaperSurfaceRenderer(this@PawllpaperWallpaperService)
        private val handler = Handler(Looper.getMainLooper())
        private var surface: SurfaceHolder? = null
        private var width = 0
        private var height = 0
        private var current: LiveWallpaperSpec? = null
        private var currentStill = false
        private var completionEntry: CompletionEntry? = null
        private var lastTick: Long? = null
        private var elapsed = 0L
        private var position = -1L
        private var stalled = 0L
        private val interactive get() = getSystemService(PowerManager::class.java)?.isInteractive != false
        private var nextCatalogCheck = 0L
        private val tick = Runnable { update(false, timer = true) }
        private val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_USER_UNLOCKED) {
                    if (BootWallpaper.unlocked(this@PawllpaperWallpaperService)) startUnlocked()
                    return
                }
                if (isPreview) return
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        android.util.Log.d("PawPreview", "Screen off, recovery active=" + recovery?.isActive + " unlocked=$unlocked")
                        if (unlocked) store.onScreenState(slot, awake = false, hold = false)
                        suspendRendering()
                    }
                    Intent.ACTION_SCREEN_ON -> wake()
                    BatteryManager.ACTION_CHARGING, Intent.ACTION_POWER_CONNECTED -> prepareRecovery()
                    BatteryManager.ACTION_DISCHARGING, Intent.ACTION_POWER_DISCONNECTED -> { recovery?.cancel(); retryAt = 0 }
                    Intent.ACTION_WALLPAPER_CHANGED -> if (unlocked) refreshBootCopy()
                    else -> update(false)
                }
            }
        }
        override fun onCreate(holder: SurfaceHolder) {
            super.onCreate(holder)
            engines.add(this)

            renderer.onVideoEnded = { id -> if (id == current?.id) update(false) }
            setTouchEventsEnabled(false); setOffsetNotificationsEnabled(true)
            val filter = IntentFilter(WallpaperSelectionStore.ACTION_ROTATION_CHANGED).apply {
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
                addAction(WallpaperPowerPolicy.Changed)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(BatteryManager.ACTION_CHARGING)
                addAction(BatteryManager.ACTION_DISCHARGING)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_UNLOCKED)
                addAction(Intent.ACTION_WALLPAPER_CHANGED)
            }
            if (Build.VERSION.SDK_INT >= 33) applicationContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else { @Suppress("DEPRECATION") applicationContext.registerReceiver(receiver, filter) }
            WallpaperSlots.opened(slot)
            registered = true
            if (BootWallpaper.unlocked(this@PawllpaperWallpaperService)) startUnlocked()
            else {
                bootSpec = BootWallpaper.read(this@PawllpaperWallpaperService, slot)
                if (bootSpec != null) scope.launch {
                    renderer.state.collect { state ->
                        if (!unlocked && state == dev.pawllpaper.core.engine.WallpaperRenderState.Ready) {
                            android.util.Log.i("PaworamaBoot", "Pre-unlock first frame rendered")
                            if (bootSpec?.kind == WallpaperKind.Video) {
                                val position = renderer.playbackPosition
                                delay(850)
                                if (!unlocked && renderer.playbackPosition != position) {
                                    android.util.Log.i("PaworamaBoot", "Pre-unlock video playback advanced")
                                }
                            }
                        }
                    }
                }
            }
        }

        private fun refreshBootCopy() {
            if (isPreview || !BootWallpaper.enabled(this@PawllpaperWallpaperService)) return
            snapshot?.cancel()
            snapshot = scope.launch {
                try { BootWallpaper.refresh(this@PawllpaperWallpaperService) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { android.util.Log.w("PaworamaBoot", "Unable to refresh boot copy") }
            }
        }

        private fun startUnlocked() {
            if (unlocked) return
            unlocked = true
            bootSpec = null
            if (!isPreview) store.markServing(slot)
            (application as? ManagedPlaylistSource)?.let { source ->
                scope.launch {
                    source.stillFrames.catch { }.collect {
                        stillTimes = it
                        if (currentStill) update(false)
                    }
                }
            }
            update(true)
            if (store.managed(slot) != null) {
                (application as? ManagedPlaylistSource)?.let { source ->
                    scope.launch {
                        source.playlistCatalog.catch { }.collect {
                            catalog = it
                            update(false)
                        }
                    }
                }
            }
        }
        override fun onWallpaperFlagsChanged(which: Int) {
            super.onWallpaperFlagsChanged(which)
            update(false)
        }

        private fun scheduleScreen(managed: String): ScheduleScreen {
            if (isPreview) return if (managed == "schedule:Lock") ScheduleScreen.Lock else ScheduleScreen.Home
            return if (Build.VERSION.SDK_INT >= 34 && wallpaperFlags == WallpaperManager.FLAG_LOCK) ScheduleScreen.Lock
                else ScheduleScreen.Home
        }

        private fun refreshManaged(now: Long, paused: Boolean): Long? {
            val managed = store.managed(slot)
            if (managed == null) {
                heldAt = null
                return null
            }
            val source = catalog ?: return null
            val previous = store.rotation(slot)
            if (managed.startsWith("smart:")) {
                if (!paused) {
                    val id = managed.removePrefix("smart:")
                    val next = source.rotation(id, now, previous)
                    if (next != null) {
                        store.refreshManaged(slot, next, managed)
                        heldAt = null
                    } else if (heldAt == null) heldAt = now
                }
                if (!isPreview) store.recordTiming(slot, WallpaperSelectionStore.ManagedTiming(heldAt, null))
                return 60_000L
            }
            val target = scheduleScreen(managed)
            val schedule = source.config.schedules[target]
            val period = schedule?.at(now)
            val upcoming = if (!paused && schedule != null && period != null) {
                val following = schedule.at(period.end)
                source.rotation(following.playlistId, period.end, previous)
                    ?: source.rotation(schedule.fallbackPlaylist, period.end, previous)
            } else null
            if (!paused) {
                val next = source.rotation(period?.playlistId, now, previous)
                    ?: source.rotation(schedule?.fallbackPlaylist, now, previous)
                if (next == null || period == null) {
                    if (heldAt == null) heldAt = now
                } else {
                    val key = if (upcoming?.playlistId == next.playlistId) "${target.name}:all-day" else "${target.name}:${period.start}"
                    val anchor = if (next.trigger == RotationTrigger.Interval) period.start else now
                    store.refreshManaged(slot, next.copy(startedAt = anchor), key)
                    heldAt = null
                }
            }
            if (!isPreview) {
                val transition = upcoming?.takeIf { it.playlistId != store.rotation(slot)?.playlistId }
                store.recordTiming(slot, WallpaperSelectionStore.ManagedTiming(
                    heldAt, period?.end?.takeIf { transition != null }, transition?.items?.firstOrNull()?.title,
                ))
            }
            return period?.let { (it.end - now).coerceIn(1L, 60_000L) } ?: 60_000L
        }

        private fun update(force: Boolean, timer: Boolean = false) {
            handler.removeCallbacks(tick)
            val holder = surface ?: return
            val showWallpaper = isVisible && (isPreview || interactive)
            val keepPaused = !showWallpaper && !isPreview && !force && interactive && !currentStill &&
                getSystemService(PowerManager::class.java)?.isPowerSaveMode != true
            if (!showWallpaper) renderer.setVisible(false, keepPaused)
            if (!unlocked) {
                val boot = bootSpec
                if (boot != null) {
                    if (force || current != boot) {
                        current = boot
                        renderer.attach(holder, width, height, boot, fadeIn = BootWallpaper.fade(this@PawllpaperWallpaperService))
                    }
                    if (showWallpaper) renderer.setVisible(true)
                } else if (showWallpaper && holder.surface.isValid) {
                    runCatching { holder.lockCanvas()?.let { canvas ->
                        try { canvas.drawColor(android.graphics.Color.BLACK) } finally { holder.unlockCanvasAndPost(canvas) }
                    } }
                }
                return
            }
            val pausedAt = store.pausedAt(slot)
            val wallClock = System.currentTimeMillis()
            val batteryHoldTime = if (isPreview) null
                else WallpaperPowerPolicy.holdTime(this@PawllpaperWallpaperService, wallClock)
            val saving = batteryHoldTime != null
            var nextTick = if (timer && wallClock < nextCatalogCheck && nextCatalogCheck - wallClock <= 60_000L) {
                nextCatalogCheck - wallClock
            } else {
                refreshManaged(wallClock, pausedAt != null || saving).also {
                    nextCatalogCheck = if (it == null) 0L else wallClock + it
                }
            }
            val now = pausedAt ?: batteryHoldTime ?: heldAt ?: wallClock
            val timeline = store.rotation(slot)
            val selected = if (timeline != null) timeline.items[timeline.indexAt(now, store.offset(slot))] else store.read(slot)
            val completion = timeline?.trigger == RotationTrigger.VideoEnd && timeline.items.size > 1
            renderer.configurePlayback(once = completion, paused = completion && (pausedAt != null || heldAt != null))
            val still = saving && (selected?.kind == WallpaperKind.Video || selected?.kind == WallpaperKind.Gif)
            val time = if (still) stillTimes[selected?.id] else null
            if (force || selected != current || still != currentStill || time != currentTime) {
                if (selected != current || initial) refreshBootCopy()
                currentTime = time
                val fade = !force && !saving && showWallpaper && current != null && timeline?.fade == true &&
                    current?.id != selected?.id
                if (current?.filePath != selected?.filePath || still) {
                    recovery?.cancel()
                    retryAt = 0
                }
                current = selected
                currentStill = still
                if (fade) renderer.transitionTo(selected) else renderer.attach(holder, width, height, selected, still,
                    fadeIn = initial && !isPreview && !saving && getSharedPreferences("appearance", 0).getBoolean("startFade", true),
                    stillTime = time)
                if (showWallpaper) initial = false
            }
            if (showWallpaper) renderer.setVisible(true) else prepareRecovery()
            if (completion && timeline != null && selected != null) {
                val entry = CompletionEntry(timeline.playlistId, store.managedPeriod(slot), store.offset(slot))
                if (completionEntry != entry) {
                    elapsed = 0L
                    position = -1L
                    stalled = 0L
                    lastTick = null
                }
                completionEntry = entry
                if (showWallpaper && !saving && pausedAt == null && heldAt == null) {
                    val tickTime = SystemClock.elapsedRealtime()
                    val step = lastTick?.let { (tickTime - it).coerceIn(0L, 3_000L) } ?: 0L
                    lastTick = tickTime
                    val video = selected.kind == WallpaperKind.Video
                    val finished = if (video) {
                        val value = renderer.playbackPosition
                        stalled = if (value > position) 0L else stalled + step
                        position = value
                        renderer.playbackEnded(selected.id) || stalled >= 30_000L
                    } else {
                        elapsed += step
                        elapsed >= timeline.intervalMillis
                    }
                    if (finished && store.advanceOnCompletion(slot, timeline.startedAt, entry.offset)) {
                        update(false)
                        return
                    }
                    // Video completion comes from the player. Poll only to detect a stalled decoder.
                    val checkIn = if (video) 2_000L else (timeline.intervalMillis - elapsed).coerceIn(1L, 2_000L)
                    nextTick = minOf(nextTick ?: Long.MAX_VALUE, checkIn)
                } else lastTick = null
            } else {
                completionEntry = null
                lastTick = null
            }
            if (showWallpaper && !saving && pausedAt == null && heldAt == null &&
                timeline?.trigger == RotationTrigger.Interval && timeline.items.size > 1
            ) {
                nextTick = minOf(nextTick ?: Long.MAX_VALUE, timeline.delayUntilNext(now))
            }
            if (showWallpaper) nextTick?.let { handler.postDelayed(tick, it) }
        }
        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            val changed = surface !== holder || holder.isCreating || this.width != width || this.height != height
            surface = holder
            this.width = width
            this.height = height
            update(changed)
        }
        override fun onOffsetsChanged(xOffset: Float, yOffset: Float, xOffsetStep: Float, yOffsetStep: Float,
            xPixelOffset: Int, yPixelOffset: Int) {
            if (isPreview || !xOffset.isFinite() || xOffsetStep <= 0f) return
            val offset = xOffset.coerceIn(0f, 1f)
            val settled = kotlin.math.round(offset / xOffsetStep) * xOffsetStep
            renderer.setPage(if (kotlin.math.abs(offset - settled) < .0002f) settled.coerceIn(0f, 1f) else offset)
        }

        override fun onZoomChanged(zoom: Float) {
            if (zoom < lastZoom && !isPreview && !isVisible && interactive) renderer.anticipateHome()
            lastZoom = zoom
        }
        private var lastZoom = 0f

        override fun onVisibilityChanged(visible: Boolean) {
            if (visible && interactive) recovery?.cancel()
            if (!visible) {
                suspendRendering(!isPreview && interactive && !currentStill)
            } else if (isPreview) {
                update(false)
            } else {
                if (interactive) renderer.anticipateHome()
                if (unlocked) store.markServing(slot)
                if (interactive) wake() else suspendRendering()
            }
        }

        private fun wake() {
            if (isVisible && interactive) recovery?.cancel()
            if (!unlocked && BootWallpaper.unlocked(this@PawllpaperWallpaperService)) startUnlocked()
            if (unlocked) store.onScreenState(slot, awake = true, hold = WallpaperPowerPolicy.active(this@PawllpaperWallpaperService))
            update(false)
        }

        private fun suspendRendering(transition: Boolean = false) {
            lastTick = null
            handler.removeCallbacks(tick)
            renderer.setVisible(false, transition)
            prepareRecovery()
        }
        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder) { renderer.redraw() }
        override fun onSurfaceDestroyed(holder: SurfaceHolder) { handler.removeCallbacks(tick); lastTick = null; surface = null; renderer.detach(); super.onSurfaceDestroyed(holder) }
        fun trimHidden() { recovery?.cancel(); renderer.releaseHidden() }

        override fun onDestroy() {
            engines.remove(this)
            handler.removeCallbacks(tick); scope.cancel(); renderer.close()
            if (!isPreview && unlocked) {
                store.clearTiming(slot)
                BootWallpaper.reconcile(applicationContext)
            }
            if (registered) {
                applicationContext.unregisterReceiver(receiver)
                WallpaperSlots.closed(slot)
                registered = false
            }
            super.onDestroy()
        }
    }
}
class PawllpaperServiceA : PawllpaperWallpaperService() { override val slot = 0 }
class PawllpaperServiceB : PawllpaperWallpaperService() { override val slot = 1 }
class PawllpaperServiceC : PawllpaperWallpaperService() { override val slot = 2 }
