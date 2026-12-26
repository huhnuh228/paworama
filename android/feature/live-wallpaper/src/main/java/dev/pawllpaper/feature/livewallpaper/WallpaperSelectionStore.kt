package dev.pawllpaper.feature.livewallpaper

import android.content.Context
import dev.pawllpaper.core.model.*
import org.json.*
import java.io.File

class WallpaperSelectionStore(context: Context, preferencesName: String = "live_wallpaper") {
    private val preferences = context.applicationContext.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    private fun validate(spec: LiveWallpaperSpec) {
        require(spec.kind in setOf(WallpaperKind.Image, WallpaperKind.Video, WallpaperKind.Gif))
        require(File(spec.filePath).isFile && File(spec.filePath).canRead())
        require(spec.dim.isFinite() && spec.dim in 0f..0.6f)
        require(spec.speed.isFinite() && spec.speed in 0.5f..2f)
    }
    private fun encode(spec: LiveWallpaperSpec) = JSONObject().put("id", spec.id).put("title", spec.title).put("kind", spec.kind.name)
        .put("file", spec.filePath).put("thumbnail", spec.thumbnailPath).put("scale", spec.scale.name).put("speed", spec.speed.toDouble()).put("dim", spec.dim.toDouble()).put("zoom",spec.placement.zoom.toDouble()).put("horizontal",spec.placement.horizontal.toDouble()).put("vertical",spec.placement.vertical.toDouble())
                .put("scroll", spec.placement.scroll).put("mirror", spec.placement.mirror)
                .put("travel", spec.placement.travel.toDouble())
                .put("saturation", spec.placement.saturation.toDouble()).put("contrast", spec.placement.contrast.toDouble())
                .put("warmth", spec.placement.warmth.toDouble())
    private fun decode(json: JSONObject) = LiveWallpaperSpec(json.getString("id"), json.getString("title"), WallpaperKind.valueOf(json.getString("kind")),
        json.getString("file"), json.optString("thumbnail"), WallpaperScale.valueOf(json.optString("scale", "Fill")), json.optDouble("speed", 1.0).toFloat().coerceIn(0.5f, 2f), json.optDouble("dim", 0.0).toFloat().takeIf { it.isFinite() }?.coerceIn(0f, 0.6f) ?: 0f, WallpaperPlacement(json.optDouble("zoom",1.0).toFloat(),json.optDouble("horizontal",0.5).toFloat(),json.optDouble("vertical",0.5).toFloat(),
                    json.optBoolean("scroll"), json.optDouble("saturation", 1.0).toFloat(), json.optDouble("contrast", 1.0).toFloat(),
                    json.optDouble("warmth", 0.0).toFloat(), json.optBoolean("mirror"),
                    json.optDouble("travel", 1.0).toFloat().coerceIn(.05f, 1f)))
    fun stage(slot: Int, spec: LiveWallpaperSpec) {
        require(slot in 0..2); validate(spec)
        check(preferences.edit().putString("slot_$slot", encode(spec).toString()).remove("rotation_$slot").remove("offset_$slot").remove("paused_$slot").remove("sleep_$slot").remove("managed_$slot").remove("period_$slot").commit())
    }
    fun stageRotation(slot: Int, rotation: WallpaperRotation, managed: String? = null) {
        require(slot in 0..2)
        rotation.items.forEach(::validate)
        val editor = preferences.edit()
        writeRotation(editor, slot, rotation)
        check(editor.putInt("offset_$slot", 0).remove("paused_$slot").remove("sleep_$slot")
            .putString("managed_$slot", managed).remove("period_$slot").commit())
    }

    private fun writeRotation(editor: android.content.SharedPreferences.Editor, slot: Int, rotation: WallpaperRotation) {
        val json = JSONObject().put("items", JSONArray().also { a -> rotation.items.forEach { a.put(encode(it)) } })
            .put("interval", rotation.intervalMillis).put("startedAt", rotation.startedAt)
            .put("fade", rotation.fade).put("trigger", rotation.trigger.name).put("playlistId", rotation.playlistId)
        editor.putString("slot_$slot", encode(rotation.items.first()).toString()).putString("rotation_$slot", json.toString())
    }

    fun managed(slot: Int): String? = preferences.getString("managed_$slot", null)

    fun managedPeriod(slot: Int): String? = preferences.getString("period_$slot", null)

    fun refreshManaged(slot: Int, rotation: WallpaperRotation, period: String): Unit = synchronized(preferences) {
        if (managed(slot) == null) return@synchronized
        val old = rotation(slot)
        val samePeriod = preferences.getString("period_$slot", null) == period
        val preserve = samePeriod && old != null && old.playlistId == rotation.playlistId &&
            old.items.map { it.id } == rotation.items.map { it.id } &&
            old.trigger == rotation.trigger && old.intervalMillis == rotation.intervalMillis
        val next = if (preserve) rotation.copy(startedAt = old.startedAt) else rotation
        if (samePeriod && next == old) return@synchronized
        val editor = preferences.edit().putString("period_$slot", period)
        writeRotation(editor, slot, next)
        if (!preserve) {
            editor.putInt("offset_$slot", 0).remove("sleep_$slot")
            if (pausedAt(slot) != null) editor.putLong("paused_$slot", System.currentTimeMillis())
        }
        check(editor.commit())
    }

    fun read(slot: Int): LiveWallpaperSpec? = try { preferences.getString("slot_$slot", null)?.let { decode(JSONObject(it)) } } catch (_: Exception) { null }
    private val rotations = mutableMapOf<Int, Pair<String, WallpaperRotation>>()

    fun rotation(slot: Int): WallpaperRotation? = synchronized(preferences) {
        val raw = preferences.getString("rotation_$slot", null)
        if (raw == null) {
            rotations.remove(slot)
            return@synchronized null
        }
        rotations[slot]?.let { (saved, rotation) -> if (saved == raw) return@synchronized rotation }
        try {
            val json = JSONObject(raw)
            val items = json.getJSONArray("items")
            require(items.length() in 1..200)
            val rotation = WallpaperRotation(List(items.length()) { decode(items.getJSONObject(it)) },
                json.getLong("interval"), json.getLong("startedAt"), json.optBoolean("fade"),
                RotationTrigger.valueOf(json.optString("trigger", RotationTrigger.Interval.name)),
                json.optString("playlistId").ifBlank { null })
            rotations[slot] = raw to rotation
            rotation
        } catch (_: Exception) { null }
    }

    fun onScreenState(slot: Int, awake: Boolean, hold: Boolean): Unit = synchronized(preferences) {
        val timeline = rotation(slot) ?: return@synchronized
        if (timeline.trigger != RotationTrigger.ScreenWake || timeline.items.size < 2) return@synchronized
        val key = "sleep_$slot"
        val sleeping = preferences.getBoolean(key, false)
        if (awake != sleeping) return@synchronized
        val editor = preferences.edit().putBoolean(key, !awake)
        if (awake && !hold && pausedAt(slot) == null) {
            editor.putInt("offset_$slot", (offset(slot) + 1) % timeline.items.size)
        }
        check(editor.commit())
    }

    fun updateRotationControls(slots: Set<Int>, id: String, controls: WallpaperControls, include: (WallpaperRotation) -> Boolean = { true }): Boolean = synchronized(preferences) {
        val editor = preferences.edit()
        var changed = false
        for (slot in slots) {
            val rotation = rotation(slot)?.takeIf(include) ?: continue
            val items = rotation.items.map { item ->
                if (item.id == id) item.copy(
                    scale = controls.scale,
                    speed = controls.speed,
                    dim = controls.dim,
                    placement = controls.placement,
                ) else item
            }
            if (items == rotation.items) continue
            val json = JSONObject(preferences.getString("rotation_$slot", null)!!)
            json.put("items", JSONArray().apply { items.forEach { put(encode(it)) } })
            editor.putString("rotation_$slot", json.toString())
                .putString("slot_$slot", encode(items.first()).toString())
            changed = true
        }
        if (changed) check(editor.commit())
        changed
    }

    fun advanceOnCompletion(slot: Int, expectedStart: Long, expectedOffset: Int): Boolean = synchronized(preferences) {
        val rotation = rotation(slot) ?: return@synchronized false
        if (rotation.startedAt != expectedStart || rotation.trigger != RotationTrigger.VideoEnd ||
            rotation.items.size < 2 || pausedAt(slot) != null || offset(slot) != expectedOffset) return@synchronized false
        advance(setOf(slot))
    }

    fun offset(slot: Int): Int = preferences.getInt("offset_$slot", 0)
    fun pausedAt(slot: Int): Long? = preferences.getLong("paused_$slot", -1L).takeIf { it >= 0 }
    fun advance(slots: Set<Int>, direction: Int = 1): Boolean {
        require(direction == 1 || direction == -1)
        return move(slots) { direction }
    }

    fun shuffleOnce(slots: Set<Int>): Boolean = move(slots) { count -> kotlin.random.Random.nextInt(1, count) }

    private fun move(slots: Set<Int>, step: (Int) -> Int): Boolean = synchronized(preferences) {
        val editor = preferences.edit(); var changed = false
        slots.forEach { slot -> rotation(slot)?.takeIf { it.items.size > 1 }?.let {
            editor.putInt("offset_$slot", Math.floorMod(offset(slot) + step(it.items.size), it.items.size)); changed = true
        } }
        if (changed) check(editor.commit())
        changed
    }
    fun setPaused(slots: Set<Int>, paused: Boolean, now: Long = System.currentTimeMillis()): Boolean = synchronized(preferences) {
        val editor = preferences.edit(); var changed = false
        slots.forEach { slot -> rotation(slot)?.let { timeline ->
            val previous = pausedAt(slot)
            if (paused && previous == null) { editor.putLong("paused_$slot", now.coerceAtLeast(timeline.startedAt)); changed = true }
            else if (!paused && previous != null) {
                val json = JSONObject(preferences.getString("rotation_$slot", null)!!)
                json.put("startedAt", timeline.startedAt + (now - previous).coerceAtLeast(0))
                editor.putString("rotation_$slot", json.toString()).remove("paused_$slot"); changed = true
            }
        } }
        if (changed) check(editor.commit())
        changed
    }
    fun markServing(slot: Int) { preferences.edit().putInt("last_serving", slot).apply() }
    fun lastServing(): Int? = preferences.getInt("last_serving", -1).takeIf { it in 0..2 }
    data class ManagedTiming(val heldAt: Long?, val nextBoundary: Long?, val nextTitle: String? = null)

    fun recordTiming(slot: Int, timing: ManagedTiming) { timingBySlot[slot] = timing }
    fun clearTiming(slot: Int) { timingBySlot.remove(slot) }
    fun timing(slot: Int): ManagedTiming? = if (managed(slot) != null) timingBySlot[slot] else null

    companion object {
        const val ACTION_ROTATION_CHANGED = "dev.pawllpaper.action.ROTATION_CHANGED"
        private val timingBySlot = java.util.concurrent.ConcurrentHashMap<Int, ManagedTiming>()
    }
}
