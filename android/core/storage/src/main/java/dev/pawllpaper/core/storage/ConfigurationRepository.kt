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
    suspend fun savePlaylist(playlist: WallpaperPlaylist) = update { it.copy(playlists = it.playlists.filterNot { old -> old.id == playlist.id } + playlist) }
    suspend fun deletePlaylist(id: String) = update { it.copy(playlists = it.playlists.filterNot { old -> old.id == id }) }
    suspend fun saveControls(id: String, controls: WallpaperControls) = update { it.copy(controls = it.controls + (id to controls)) }
    suspend fun saveLibraryPreferences(id: String, preferences: WallpaperPreferences) = update { it.copy(library = it.library + (id to preferences)) }
    suspend fun export(appearance: AppearancePreferences): String { load(); return withContext(Dispatchers.IO) { encode(_configuration.value.copy(appearance = appearance)) } }
    suspend fun exportPlaylists(): String {
        load()
        return withContext(Dispatchers.IO) {
            encode(UserConfiguration(playlists = _configuration.value.playlists))
        }
    }

    suspend fun restorePlaylists(json: String) {
        val playlists = withContext(Dispatchers.IO) { decode(json).playlists }
        update { old ->
            val incomingIds = playlists.mapTo(HashSet()) { it.id }
            old.copy(playlists = old.playlists.filterNot { it.id in incomingIds } + playlists)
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
                    controls = old.controls + incoming.controls, appearance = incoming.appearance, library = old.library + incoming.library))
                loadFailure = null; _loaded.value = true
            }
        }
        return incoming.appearance
    }
    companion object {
        fun encode(value: UserConfiguration): String {
            val playlists = JSONArray()
            value.playlists.forEach { p -> playlists.put(JSONObject().put("id", p.id).put("title", p.title).put("items", JSONArray(p.wallpaperIds))
                .put("intervalSeconds", p.intervalSeconds).put("shuffle", p.shuffle).put("fade", p.fade).put("trigger", p.trigger.name)) }
            val controls = JSONObject()
            value.controls.forEach { (id, c) -> controls.put(id, JSONObject().put("scale", c.scale.name).put("speed", c.speed.toDouble())
                .put("previewMuted", c.previewMuted).put("previewLoop", c.previewLoop).put("dim", c.dim.toDouble()).put("zoom", c.placement.zoom.toDouble()).put("horizontal", c.placement.horizontal.toDouble()).put("vertical", c.placement.vertical.toDouble())) }
            val library = JSONObject()
            value.library.forEach { (id, p) -> library.put(id, JSONObject().put("title", p.title ?: JSONObject.NULL).put("favorite", p.favorite).put("archived", p.archived)) }
            return JSONObject().put("library", library).put("format", "pawllpaper-settings").put("version", 1).put("playlists", playlists).put("controls", controls)
                .put("appearance", JSONObject().put("system", value.appearance.system).put("dark", value.appearance.dark).put("dynamic", value.appearance.dynamic)).toString()
        }
        fun decode(json: String): UserConfiguration {
            require(json.toByteArray(Charsets.UTF_8).size <= 2 * 1024 * 1024)
            val root = JSONObject(json)
            require(root.getString("format") == "pawllpaper-settings" && root.getInt("version") == 1)
            fun id(value: String): String = value.also { require(it.isNotBlank() && it.length <= 200 && it.none { c -> c.isISOControl() || c == '/' || c == '\\' }) }
            fun boolean(obj: JSONObject, key: String): Boolean { require(obj.get(key) is Boolean); return obj.getBoolean(key) }
            val list = root.getJSONArray("playlists"); require(list.length() <= 100)
            val playlists = (0 until list.length()).map { index ->
                val p = list.getJSONObject(index); val items = p.getJSONArray("items"); require(items.length() in 1..200)
                val ids = (0 until items.length()).map { id(items.getString(it)) }; require(ids.distinct().size == ids.size)
                val title = p.getString("title"); require(title.isNotBlank() && title.length <= 120)
                val seconds = p.getInt("intervalSeconds"); require(seconds in 10..86400)
                WallpaperPlaylist(id(p.getString("id")), title, ids, seconds, boolean(p, "shuffle"),
                    if (p.has("fade")) boolean(p, "fade") else false,
                    RotationTrigger.valueOf(p.optString("trigger", RotationTrigger.Interval.name)))
            }; require(playlists.map { it.id }.distinct().size == playlists.size)
            val entries = root.getJSONObject("controls"); require(entries.length() <= 5000)
            val controls = entries.keys().asSequence().associate { key ->
                val c = entries.getJSONObject(key); val speed = c.getDouble("speed").toFloat(); require(speed.isFinite() && speed in 0.5f..2f)
                val dim = c.optDouble("dim", 0.0).toFloat(); require(dim.isFinite() && dim in 0f..0.6f)
                id(key) to WallpaperControls(WallpaperScale.valueOf(c.getString("scale")), speed, boolean(c, "previewMuted"), boolean(c, "previewLoop"), dim, WallpaperPlacement(c.optDouble("zoom",1.0).toFloat(),c.optDouble("horizontal",0.5).toFloat(),c.optDouble("vertical",0.5).toFloat()))
            }
            val metadata = if (root.has("library")) root.getJSONObject("library") else JSONObject(); require(metadata.length() <= 5000)
            val library = metadata.keys().asSequence().associate { key ->
                val entry = metadata.getJSONObject(key)
                val title = if (entry.isNull("title")) null else entry.getString("title").also { require(it.isNotBlank() && it.length <= 120) }
                id(key) to WallpaperPreferences(title, boolean(entry, "favorite"), boolean(entry, "archived"))
            }
            val a = root.getJSONObject("appearance")
            return UserConfiguration(playlists, controls, AppearancePreferences(boolean(a, "system"), boolean(a, "dark"), boolean(a, "dynamic")), library)
        }
    }
}
