package dev.pawllpaper.feature.livewallpaper

import android.content.*
import android.os.*
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import dev.pawllpaper.core.engine.WallpaperSurfaceRenderer
import dev.pawllpaper.core.model.*
import java.io.File

abstract class PawllpaperWallpaperService : WallpaperService() {
    abstract val slot: Int
    override fun onCreateEngine(): Engine = WallpaperEngine()
    private inner class WallpaperEngine : Engine() {
        private val store = WallpaperSelectionStore(this@PawllpaperWallpaperService)
        private var registered = false
        private val renderer = WallpaperSurfaceRenderer(this@PawllpaperWallpaperService)
        private val handler = Handler(Looper.getMainLooper())
        private var surface: SurfaceHolder? = null
        private var width = 0
        private var height = 0
        private var current: LiveWallpaperSpec? = null
        private val interactive get() = getSystemService(PowerManager::class.java)?.isInteractive != false
        private val tick = Runnable { update(false) }
        private val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (isPreview) return
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        store.onScreenState(slot, awake = false, hold = false)
                        suspendRendering()
                    }
                    Intent.ACTION_SCREEN_ON -> wake()
                    else -> update(false)
                }
            }
        }
        override fun onCreate(holder: SurfaceHolder) {
            super.onCreate(holder); WallpaperSlots.opened(slot); registered = true
            if (!isPreview) store.markServing(slot)
            setTouchEventsEnabled(false); setOffsetNotificationsEnabled(false)
            val filter = IntentFilter(WallpaperSelectionStore.ACTION_ROTATION_CHANGED).apply {
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
                addAction(WallpaperPowerPolicy.Changed)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else { @Suppress("DEPRECATION") registerReceiver(receiver, filter) }
        }
        private fun update(force: Boolean) {
            handler.removeCallbacks(tick)
            val holder = surface ?: return
            val showWallpaper = isVisible && (isPreview || interactive)
            if (!showWallpaper) renderer.setVisible(false)
            val pausedAt = store.pausedAt(slot)
            val wallClock = System.currentTimeMillis()
            val batteryHoldTime = if (isPreview) null
                else WallpaperPowerPolicy.holdTime(this@PawllpaperWallpaperService, wallClock)
            val saving = batteryHoldTime != null
            val now = pausedAt ?: batteryHoldTime ?: wallClock
            val timeline = store.rotation(slot)
            val selected = if (timeline != null) timeline.items[timeline.indexAt(now, store.offset(slot))] else store.read(slot)
            val selection = if (saving && selected != null &&
                (selected.kind == WallpaperKind.Video || selected.kind == WallpaperKind.Gif) &&
                selected.thumbnailPath.isNotEmpty() && File(selected.thumbnailPath).isFile
            ) selected.copy(kind = WallpaperKind.Image, filePath = selected.thumbnailPath) else selected
            if (force || selection != current) {
                val fade = !force && !saving && showWallpaper && current != null && timeline?.fade == true &&
                    current?.id != selection?.id
                current = selection
                if (fade) renderer.transitionTo(selection) else renderer.attach(holder, width, height, selection)
            }
            renderer.setVisible(showWallpaper)
            if (showWallpaper && !saving && pausedAt == null &&
                timeline?.trigger == RotationTrigger.Interval && timeline.items.size > 1
            ) {
                handler.postDelayed(tick, timeline.delayUntilNext(now))
            }
        }
        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            surface = holder; this.width = width; this.height = height; update(true)
        }
        override fun onVisibilityChanged(visible: Boolean) {
            if (!visible) {
                suspendRendering()
            } else if (isPreview) {
                update(false)
            } else {
                store.markServing(slot)
                if (interactive) wake() else suspendRendering()
            }
        }

        private fun wake() {
            store.onScreenState(slot, awake = true, hold = WallpaperPowerPolicy.active(this@PawllpaperWallpaperService))
            update(false)
        }

        private fun suspendRendering() {
            handler.removeCallbacks(tick)
            renderer.setVisible(false)
        }
        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder) { renderer.redraw() }
        override fun onSurfaceDestroyed(holder: SurfaceHolder) { handler.removeCallbacks(tick); surface = null; renderer.detach(); super.onSurfaceDestroyed(holder) }
        override fun onDestroy() {
            handler.removeCallbacks(tick); unregisterReceiver(receiver); renderer.close()
            if (registered) { WallpaperSlots.closed(slot); registered = false }
            super.onDestroy()
        }
    }
}
class PawllpaperServiceA : PawllpaperWallpaperService() { override val slot = 0 }
class PawllpaperServiceB : PawllpaperWallpaperService() { override val slot = 1 }
class PawllpaperServiceC : PawllpaperWallpaperService() { override val slot = 2 }
