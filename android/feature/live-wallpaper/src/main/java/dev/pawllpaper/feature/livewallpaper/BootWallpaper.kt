package dev.pawllpaper.feature.livewallpaper

import android.app.WallpaperManager
import android.content.Context
import android.os.Build
import android.os.UserManager
import android.util.AtomicFile
import dev.pawllpaper.core.model.*
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

object BootWallpaper {
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    fun reconcile(context: Context) {
        val app = context.applicationContext
        scope.launch {
            try { refresh(app) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { android.util.Log.w("PaworamaBoot", "Startup copy unavailable") }
        }
    }
    private fun storage(context: Context) = context.createDeviceProtectedStorageContext()
    private fun prefs(context: Context) = storage(context).getSharedPreferences("boot_wallpaper", 0)
    private fun folder(context: Context) = File(storage(context).noBackupFilesDir, "wallpaper")
    fun bytes(context: Context) = folder(context).listFiles().orEmpty().sumOf { it.length() }
    fun fade(context: Context) = prefs(context).getBoolean("fade", true)
    fun enabled(context: Context) = prefs(context).getBoolean("enabled", false)
    fun unlocked(context: Context) = context.getSystemService(UserManager::class.java).isUserUnlocked
    fun ready(context: Context) = (0..2).any { read(context, it) != null }

    fun read(context: Context, slot: Int): LiveWallpaperSpec? {
        if (!enabled(context)) return null
        return runCatching {
            val item = JSONObject(prefs(context).getString("slot$slot", null) ?: return null)
            val id = item.getString("id")
            require(id.matches(Regex("[a-f0-9]{64}")))
            val file = File(folder(context), id)
            require(file.isFile && file.length() == item.getLong("size"))
            LiveWallpaperSpec(id, "", WallpaperKind.valueOf(item.getString("kind")), file.path, "",
                WallpaperScale.valueOf(item.getString("scale")), item.getDouble("speed").toFloat(),
                item.getDouble("dim").toFloat(), WallpaperPlacement(item.getDouble("zoom").toFloat(),
                    item.getDouble("x").toFloat(), item.getDouble("y").toFloat(),
                    item.optBoolean("scroll"), item.optDouble("saturation", 1.0).toFloat(), item.optDouble("contrast", 1.0).toFloat(),
                    item.optDouble("warmth", 0.0).toFloat(), item.optBoolean("mirror"),
                    item.optDouble("travel", 1.0).toFloat().coerceIn(.05f, 1f)))
        }.getOrNull()
    }

    suspend fun configure(context: Context, enable: Boolean) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!enable) {
                check(prefs(context).edit().clear().commit())
                check(folder(context).deleteRecursively())
            } else {
                try { sync(context) }
                catch (failure: Exception) {
                    if (!enabled(context)) folder(context).deleteRecursively()
                    throw failure
                }
            }
        }
    }

    suspend fun refresh(context: Context) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (enabled(context) && unlocked(context)) sync(context)
        }
    }

    private suspend fun sync(context: Context) {
        check(unlocked(context))
        val manager = WallpaperManager.getInstance(context)
        val active = if (Build.VERSION.SDK_INT >= 34) {
            listOf(WallpaperManager.FLAG_SYSTEM, WallpaperManager.FLAG_LOCK).mapNotNull { manager.getWallpaperInfo(it)?.component }
        } else listOfNotNull(manager.wallpaperInfo?.component)
        val controller = WallpaperApplyController(context)
        val store = WallpaperSelectionStore(context)
        val dir = folder(context).apply { mkdirs() }
        val editor = prefs(context).edit().clear().putBoolean("enabled", true)
            .putBoolean("fade", context.getSharedPreferences("appearance", 0).getBoolean("startFade", true))
        val keep = mutableSetOf<String>()
        val now = System.currentTimeMillis()
        for (slot in 0..2) {
            if (controller.component(slot) !in active) continue
            val rotation = store.rotation(slot)
            val time = store.pausedAt(slot) ?: WallpaperPowerPolicy.holdTime(context, now) ?: store.timing(slot)?.heldAt ?: now
            val spec = rotation?.items?.get(rotation.indexAt(time, store.offset(slot))) ?: store.read(slot) ?: continue
            val source = File(spec.filePath)
            if (!source.isFile) continue
            val id = java.security.MessageDigest.getInstance("SHA-256").digest(spec.id.toByteArray()).joinToString("") { "%02x".format(it) }
            val file = File(dir, id)
            if (!file.isFile || file.length() != source.length()) {
                check(dir.usableSpace > source.length() + 16L * 1024 * 1024)
                val target = AtomicFile(file)
                val stream = target.startWrite()
                try {
                    source.inputStream().use { input ->
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            stream.write(buffer, 0, n)
                        }
                    }
                    target.finishWrite(stream)
                } catch (error: Throwable) {
                    target.failWrite(stream)
                    throw error
                }
                check(file.length() == source.length())
            }
            keep.add(id)
            editor.putString("slot$slot", JSONObject().put("id", id).put("size", file.length())
                .put("kind", spec.kind.name).put("scale", spec.scale.name).put("speed", spec.speed.toDouble())
                .put("dim", spec.dim.toDouble()).put("zoom", spec.placement.zoom.toDouble())
                .put("x", spec.placement.horizontal.toDouble()).put("y", spec.placement.vertical.toDouble())
                .put("scroll", spec.placement.scroll).put("mirror", spec.placement.mirror)
                .put("travel", spec.placement.travel.toDouble())
                .put("saturation", spec.placement.saturation.toDouble()).put("contrast", spec.placement.contrast.toDouble())
                .put("warmth", spec.placement.warmth.toDouble()).toString())
        }
        check(editor.commit())
        dir.listFiles()?.filter { it.name !in keep }?.forEach { it.delete() }
    }
}
