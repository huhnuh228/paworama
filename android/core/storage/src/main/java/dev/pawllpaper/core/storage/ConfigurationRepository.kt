package dev.pawllpaper.core.storage

import android.content.Context
import android.util.AtomicFile
import dev.pawllpaper.core.model.*
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.*

enum class LibraryFlag { Favorite, Archived }

data class PlaylistAddition(val added: Int, val alreadyPresent: Int, val full: Int)

class ConfigurationRepository(context: Context, file: File = File(context.filesDir, "configuration.json")) {
    private val atomic = AtomicFile(file)
    private val mutex = Mutex()
    private val _configuration = MutableStateFlow(UserConfiguration())
    val configuration = _configuration.asStateFlow()
    private val _loaded = MutableStateFlow(false)
    val loaded = _loaded.asStateFlow()
    private var loadFailure: Exception? = null
    suspend fun load() = withContext(Dispatchers.IO) { mutex.withLock { loadLocked() } }
    private fun loadLocked() {
        if (_loaded.value) { loadFailure?.let { throw it }; return }
        try {
            if (atomic.baseFile.exists()) {
                val bytes = atomic.openRead().use { input -> input.readBytesLimited() }
                _configuration.value = decode(bytes.toString(Charsets.UTF_8))
            }
        } catch (error: Exception) { loadFailure = error; throw error }
        finally { _loaded.value = true }
    }
    private fun java.io.InputStream.readBytesLimited(): ByteArray {
        val out = java.io.ByteArrayOutputStream(); val buffer = ByteArray(8192)
        while (true) { val count = read(buffer); if (count < 0) break; require(out.size() + count <= 2 * 1024 * 1024); out.write(buffer, 0, count) }
        return out.toByteArray()
    }
    private fun publishLocked(next: UserConfiguration) {
        val bytes = encode(next).toByteArray(Charsets.UTF_8)
        decode(bytes.toString(Charsets.UTF_8))
        val stream = atomic.startWrite()
        try { stream.write(bytes); atomic.finishWrite(stream) } catch (error: Throwable) { atomic.failWrite(stream); throw error }
        _configuration.value = next
    }
    private suspend fun update(change: (UserConfiguration) -> UserConfiguration) = withContext(Dispatchers.IO) {
        mutex.withLock { loadLocked(); publishLocked(change(_configuration.value)) }
    }
    suspend fun savePlaylist(playlist: WallpaperPlaylist, schedules: Map<ScheduleScreen, DayNightSchedule> = emptyMap()) =
        update { old ->
            old.copy(playlists = old.playlists.filterNot { it.id == playlist.id } + playlist,
                schedules = old.schedules + schedules)
        }

    suspend fun saveSchedule(screen: ScheduleScreen, schedule: DayNightSchedule?) =
        update { it.copy(schedules = if (schedule == null) it.schedules - screen else it.schedules + (screen to schedule)) }

    data class DeletedPlaylist(
        val playlist: WallpaperPlaylist,
        val index: Int,
        val before: Map<ScheduleScreen, DayNightSchedule>,
        val after: Map<ScheduleScreen, DayNightSchedule>,
    )

    suspend fun undoDelete(deletion: DeletedPlaylist) = update { current ->
        if (current.playlists.any { it.id == deletion.playlist.id }) return@update current
        val playlists = current.playlists.toMutableList()
        playlists.add(deletion.index.coerceAtMost(playlists.size), deletion.playlist)
        val unchanged = deletion.before.filter { (screen, schedule) ->
            schedule != deletion.after[screen] && current.schedules[screen] == deletion.after[screen]
        }
        current.copy(playlists = playlists, schedules = current.schedules + unchanged)
    }

    suspend fun deletePlaylist(id: String): DeletedPlaylist? {
        var deleted: DeletedPlaylist? = null
        update { old ->
            val index = old.playlists.indexOfFirst { it.id == id }
            if (index < 0) return@update old
            val schedules = old.schedules.withoutPlaylist(id)
            deleted = DeletedPlaylist(old.playlists[index], index, old.schedules, schedules)
            old.copy(playlists = old.playlists.filterNot { it.id == id }, schedules = schedules)
        }
        return deleted
    }

    private fun Map<ScheduleScreen, DayNightSchedule>.withoutPlaylist(id: String): Map<ScheduleScreen, DayNightSchedule> {
        return mapNotNull { (screen, schedule) ->
            if (id !in listOf(schedule.dayPlaylist, schedule.nightPlaylist, schedule.fallbackPlaylist)) {
                screen to schedule
            } else {
                val remaining = schedule.copy(
                    dayPlaylist = schedule.dayPlaylist?.takeUnless { it == id },
                    nightPlaylist = schedule.nightPlaylist?.takeUnless { it == id },
                    fallbackPlaylist = schedule.fallbackPlaylist?.takeUnless { it == id },
                )
                (screen to remaining).takeIf { listOf(remaining.dayPlaylist, remaining.nightPlaylist, remaining.fallbackPlaylist).any { it != null } }
            }
        }.toMap()
    }
    suspend fun saveControls(id: String, controls: WallpaperControls) = update { it.copy(controls = it.controls + (id to controls)) }
    suspend fun saveLibraryPreferences(id: String, preferences: WallpaperPreferences) = update { it.copy(library = it.library + (id to preferences)) }
    suspend fun setLibraryFlag(ids: List<String>, flag: LibraryFlag, value: Boolean): Map<String, Boolean> {
        val previous = mutableMapOf<String, Boolean>()
        update { old ->
            val library = old.library.toMutableMap()
            for (id in ids.distinct()) {
                val current = library[id] ?: WallpaperPreferences()
                val original = if (flag == LibraryFlag.Favorite) current.favorite else current.archived
                if (original != value) {
                    previous[id] = original
                    library[id] = if (flag == LibraryFlag.Favorite) current.copy(favorite = value)
                        else current.copy(archived = value)
                }
            }
            old.copy(library = library)
        }
        return previous
    }

    suspend fun undoArchive(previous: Map<String, Boolean>, expected: Boolean) = update { old ->
        val library = old.library.toMutableMap()
        for ((id, archived) in previous) {
            val current = library[id] ?: continue
            if (current.archived == expected) library[id] = current.copy(archived = archived)
        }
        old.copy(library = library)
    }

    suspend fun addToManualPlaylist(id: String?, title: String, wallpaperIds: List<String>): PlaylistAddition {
        val selected = wallpaperIds.distinct()
        require(selected.isNotEmpty())
        var result = PlaylistAddition(0, 0, 0)
        update { old ->
            val existing = id?.let { key -> old.playlists.firstOrNull { it.id == key } ?: error("Playlist unavailable") }
            require(existing?.smart == null)
            val playlist = existing ?: WallpaperPlaylist(java.util.UUID.randomUUID().toString(), title.trim(), emptyList())
            val additions = selected.filterNot(playlist.wallpaperIds::contains)
            val accepted = additions.take((200 - playlist.wallpaperIds.size).coerceAtLeast(0))
            result = PlaylistAddition(accepted.size, selected.size - additions.size, additions.size - accepted.size)
            val updated = playlist.copy(wallpaperIds = playlist.wallpaperIds + accepted)
            val playlists = if (existing == null) old.playlists + updated else old.playlists.map { if (it.id == id) updated else it }
            old.copy(playlists = playlists)
        }
        return result
    }

    suspend fun export(appearance: AppearancePreferences): String { load(); return withContext(Dispatchers.IO) { encode(_configuration.value.copy(appearance = appearance)) } }
    suspend fun exportPlaylists(): String {
        load()
        return withContext(Dispatchers.IO) {
            encode(UserConfiguration(playlists = _configuration.value.playlists))
        }
    }

    suspend fun exportPortablePlaylists(mediaIds: Set<String>): String {
        load()
        return withContext(Dispatchers.IO) {
            val current = _configuration.value
            val references = current.playlists.flatMap { it.wallpaperIds + it.entryControls.keys }.toSet() + mediaIds
            encode(UserConfiguration(playlists = current.playlists,
                controls = current.controls.filterKeys { it in references },
                library = current.library.filterKeys { it in references }))
        }
    }

    suspend fun restorePlaylists(json: String) = restorePlaylistBackup(json, portable = false)

    suspend fun restorePortablePlaylists(json: String) = restorePlaylistBackup(json, portable = true)

    private suspend fun restorePlaylistBackup(json: String, portable: Boolean) {
        val incoming = withContext(Dispatchers.IO) { decode(json) }
        update { old ->
            val incomingIds = incoming.playlists.mapTo(HashSet()) { it.id }
            val merged = old.copy(playlists = old.playlists.filterNot { it.id in incomingIds } + incoming.playlists)
            if (portable) merged.copy(controls = merged.controls + incoming.controls, library = merged.library + incoming.library)
            else merged
        }
    }

    suspend fun restore(json: String): AppearancePreferences {
        val incoming = withContext(Dispatchers.IO) { decode(json) }
        withContext(Dispatchers.IO) {
            mutex.withLock {
                try { loadLocked() } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    if (atomic.baseFile.exists()) atomic.baseFile.copyTo(File(atomic.baseFile.path + ".recovery-${System.currentTimeMillis()}"))
                }
                val old = if (loadFailure == null) _configuration.value else UserConfiguration()
                publishLocked(old.copy(playlists = old.playlists.filterNot { p -> incoming.playlists.any { it.id == p.id } } + incoming.playlists,
                    controls = old.controls + incoming.controls, appearance = incoming.appearance, library = old.library + incoming.library, schedules = old.schedules + incoming.schedules))
                loadFailure = null; _loaded.value = true
            }
        }
        return incoming.appearance
    }
    companion object {
        fun encodeWallpaperControls(values: Map<String, WallpaperControls>): JSONObject = JSONObject().apply {
            values.forEach { (id, c) -> put(id, JSONObject().put("scale", c.scale.name).put("speed", c.speed.toDouble())
                .put("previewMuted", c.previewMuted).put("previewLoop", c.previewLoop).put("dim", c.dim.toDouble())
                .put("zoom", c.placement.zoom.toDouble()).put("horizontal", c.placement.horizontal.toDouble())
                .put("vertical", c.placement.vertical.toDouble())
                .put("scroll", c.placement.scroll).put("mirror", c.placement.mirror)
                .put("travel", c.placement.travel.toDouble())
                .put("saturation", c.placement.saturation.toDouble()).put("contrast", c.placement.contrast.toDouble())
                .put("warmth", c.placement.warmth.toDouble())) }
        }

        fun decodeWallpaperControls(entries: JSONObject): Map<String, WallpaperControls> {
            require(entries.length() <= 5000)
            return entries.keys().asSequence().associateWith { key ->
                require(key.isNotBlank() && key.length <= 200 && key.none { it.isISOControl() || it == '/' || it == '\\' })
                val c = entries.getJSONObject(key)
                val speed = c.getDouble("speed").toFloat()
                require(speed.isFinite() && speed in 0.5f..2f)
                val dim = c.optDouble("dim", 0.0).toFloat()
                require(dim.isFinite() && dim in 0f..0.6f)
                require(c.get("previewMuted") is Boolean && c.get("previewLoop") is Boolean)
                WallpaperControls(WallpaperScale.valueOf(c.getString("scale")), speed, c.getBoolean("previewMuted"), c.getBoolean("previewLoop"), dim,
                    WallpaperPlacement(c.optDouble("zoom", 1.0).toFloat(), c.optDouble("horizontal", 0.5).toFloat(), c.optDouble("vertical", 0.5).toFloat(),
                    c.optBoolean("scroll"), c.optDouble("saturation", 1.0).toFloat(), c.optDouble("contrast", 1.0).toFloat(),
                    c.optDouble("warmth", 0.0).toFloat(), c.optBoolean("mirror"),
                    c.optDouble("travel", 1.0).toFloat().coerceIn(.05f, 1f)))
            }
        }

        fun encode(value: UserConfiguration): String {
            val playlists = JSONArray()
            value.playlists.forEach { p -> playlists.put(JSONObject().put("id", p.id).put("title", p.title).put("items", JSONArray(p.wallpaperIds))
                .put("intervalSeconds", p.intervalSeconds).put("shuffle", p.shuffle).put("fade", p.fade).put("trigger", p.trigger.name)
                .put("entryControls", encodeWallpaperControls(p.entryControls)).put("shuffleSeed", p.shuffleSeed)
                .put("smart", p.smart?.let { JSONObject().put("favorites", it.favorites).put("tag", it.tag)
                    .put("kind", it.kind?.name).put("orientation", it.orientation.name).put("recent", it.recent) })) }
            val controls = encodeWallpaperControls(value.controls)
            val library = JSONObject()
            value.library.forEach { (id, p) -> library.put(id, JSONObject().put("title", p.title ?: JSONObject.NULL).put("favorite", p.favorite).put("archived", p.archived).put("tags", JSONArray(p.tags.toList())).put("stillMs", p.stillMs)) }
            val schedules = JSONObject()
            value.schedules.forEach { (screen, schedule) ->
                schedules.put(screen.name, JSONObject().put("dayMinute", schedule.dayMinute).put("nightMinute", schedule.nightMinute)
                    .put("day", schedule.dayPlaylist).put("night", schedule.nightPlaylist).put("fallback", schedule.fallbackPlaylist))
            }
            return JSONObject().put("schedules", schedules).put("library", library).put("format", "pawllpaper-settings").put("version", 1).put("playlists", playlists).put("controls", controls)
                .put("appearance", JSONObject().put("system", value.appearance.system).put("dark", value.appearance.dark).put("dynamic", value.appearance.dynamic)
                    .put("startFade", value.appearance.startFade).put("autoplay", value.appearance.autoplay)
                    .put("preload", value.appearance.preload).put("scanLimit", value.appearance.scanLimit)
                    .put("tileTarget", value.appearance.tileTarget).put("compact", value.appearance.compact).put("inlinePreviews", value.appearance.inlinePreviews).put("smarty", value.appearance.smarty)).toString()
        }
        fun decode(json: String): UserConfiguration {
            require(json.toByteArray(Charsets.UTF_8).size <= 2 * 1024 * 1024)
            val root = JSONObject(json)
            require(root.getString("format") == "pawllpaper-settings" && root.getInt("version") == 1)
            fun id(value: String): String = value.also { require(it.isNotBlank() && it.length <= 200 && it.none { c -> c.isISOControl() || c == '/' || c == '\\' }) }
            fun boolean(obj: JSONObject, key: String): Boolean { require(obj.get(key) is Boolean); return obj.getBoolean(key) }
            val list = root.getJSONArray("playlists"); require(list.length() <= 100)
            val playlists = (0 until list.length()).map { index ->
                val p = list.getJSONObject(index); val items = p.getJSONArray("items"); require(items.length() in (if (p.has("smart")) 0 else 1)..200)
                val ids = (0 until items.length()).map { id(items.getString(it)) }; require(ids.distinct().size == ids.size)
                val title = p.getString("title"); require(title.isNotBlank() && title.length <= 120)
                val seconds = p.getInt("intervalSeconds"); require(seconds in 10..86400)
                WallpaperPlaylist(id(p.getString("id")), title, ids, seconds, boolean(p, "shuffle"),
                    if (p.has("fade")) boolean(p, "fade") else false,
                    RotationTrigger.valueOf(p.optString("trigger", RotationTrigger.Interval.name)),
                    p.optJSONObject("entryControls")?.let(::decodeWallpaperControls).orEmpty().filterKeys { p.has("smart") || it in ids },
                    p.optJSONObject("smart")?.let { smart ->
                        val tag = smart.optString("tag"); require(tag.length <= 32)
                        SmartPlaylistRules(boolean(smart, "favorites"), tag,
                            smart.optString("kind").takeIf(String::isNotBlank)?.let(WallpaperKind::valueOf),
                            MediaOrientation.valueOf(smart.getString("orientation")), boolean(smart, "recent"))
                    }, p.optInt("shuffleSeed"))
            }; require(playlists.map { it.id }.distinct().size == playlists.size)
            val controls = decodeWallpaperControls(root.getJSONObject("controls"))
            val metadata = if (root.has("library")) root.getJSONObject("library") else JSONObject(); require(metadata.length() <= 5000)
            val library = metadata.keys().asSequence().associate { key ->
                val entry = metadata.getJSONObject(key)
                val title = if (entry.isNull("title")) null else entry.getString("title").also { require(it.isNotBlank() && it.length <= 120) }
                val tags = entry.optJSONArray("tags") ?: JSONArray()
                require(tags.length() <= 20)
                id(key) to WallpaperPreferences(title, boolean(entry, "favorite"), boolean(entry, "archived"),
                    (0 until tags.length()).map { tags.getString(it).also { tag -> require(tag.isNotBlank() && tag.length <= 32) } }.toSet(),
                    if (entry.has("stillMs")) entry.getLong("stillMs").also { require(it in 0..Long.MAX_VALUE / 1000) } else null)
            }
            val a = root.getJSONObject("appearance")
            val scheduleJson = root.optJSONObject("schedules") ?: JSONObject()
            val schedules = ScheduleScreen.entries.mapNotNull { screen ->
                scheduleJson.optJSONObject(screen.name)?.let { schedule ->
                    fun ref(key: String) = schedule.optString(key).takeIf(String::isNotBlank)?.let(::id)
                    screen to DayNightSchedule(schedule.getInt("dayMinute"), schedule.getInt("nightMinute"),
                        ref("day"), ref("night"), ref("fallback"))
                }
            }.toMap()
            return UserConfiguration(playlists, controls, AppearancePreferences(boolean(a, "system"), boolean(a, "dark"), boolean(a, "dynamic"),
                a.optBoolean("startFade", true), a.optBoolean("autoplay", true), a.optBoolean("preload", true),
                a.optInt("scanLimit", 24).takeIf { it in listOf(12, 24, 48, 96) } ?: 24,
                a.optString("tileTarget").takeIf { it in listOf("Home", "Lock", "Both") } ?: "Both",
                a.optBoolean("compact", false), a.optBoolean("inlinePreviews", true), a.optBoolean("smarty", false)), library, schedules)
        }
    }
}
