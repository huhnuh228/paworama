package dev.pawllpaper.core.engine

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.net.Uri
import android.os.PowerManager
import androidx.media3.common.*
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.resume

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object PreviewCopies {
    private val lock = Mutex()
    private val backgroundExport = java.util.concurrent.atomic.AtomicReference<Job?>()
    private val process = android.os.Process.myPid()
    private val workers = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private class Conversion(val result: Deferred<String>, var viewers: Int = 0)
    private val conversions = mutableMapOf<String, Conversion>()

    private suspend fun shared(key: String, convert: suspend () -> String): String {
        val job = synchronized(conversions) {
            conversions.getOrPut(key) { Conversion(workers.async { convert() }) }.also { it.viewers++ }
        }
        try {
            return job.result.await()
        } finally {
            val idle = synchronized(conversions) { --job.viewers == 0 }
            if (idle) workers.launch {
                // Let Details take over the thumbnail export during navigation.
                if (!job.result.isCompleted) delay(1500)
                synchronized(conversions) {
                    if (job.viewers == 0 && conversions[key] === job) {
                        conversions.remove(key)
                        job.result.cancel()
                    }
                }
            }
        }
    }

    private const val budget = 256L * 1024 * 1024
    fun folder(context: Context) = File(context.cacheDir, "preview-video")

    fun canPrepareRecovery(context: Context): Boolean {
        if (context.getSystemService(PowerManager::class.java).isPowerSaveMode) return false
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        val status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        return battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0 &&
            (status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
    }

    fun recoveryFolder(context: Context) = File(context.noBackupFilesDir, "wallpaper-recovery")

    suspend fun resolve(context: Context, path: String, meta: VideoMetadata?, create: Boolean, onStream: ((String) -> Unit)? = null) =
        copy(context, path, meta, create, false, onStream)

    suspend fun recovery(context: Context, path: String, meta: VideoMetadata?, create: Boolean) =
        copy(context, path, meta, create, true, null)

    private suspend fun copy(context: Context, path: String, meta: VideoMetadata?, create: Boolean,
        recovery: Boolean, onStream: ((String) -> Unit)?): String =
        withContext(Dispatchers.IO) {
            if (meta == null || meta.width.toLong() * meta.height <= 3200L * 1800) return@withContext path
            val file = File(path)
            val key = (if (recovery) "recovery2560:" else "v3:") + path + ":" + file.length() + ":" + file.lastModified()
            val name = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
            val dir = if (recovery) recoveryFolder(context) else folder(context)
            val copy = File(dir, "$name.mp4")
            if (recovery && !copy.exists()) {
                val legacy = File(folder(context), copy.name)
                if (legacy.isFile) {
                    dir.mkdirs()
                    if (!legacy.renameTo(copy) && legacy.isFile) return@withContext legacy.path
                }
            }
            if (copy.length() > 0) {
                copy.setLastModified(System.currentTimeMillis())
                return@withContext copy.path
            }
            val app = context.applicationContext
            if (!create || meta.durationMs !in 1..180000 || app.getSystemService(PowerManager::class.java).isPowerSaveMode)
                return@withContext path
            val stream = File(dir, "$name.$process.stream")
            val watch = if (onStream != null) launch {
                while (stream.length() < 8192) delay(30)
                withContext(Dispatchers.Main) { onStream(stream.path) }
            } else null
            try {
                val convert: suspend () -> String = {
                    lock.withLock {
                        if (copy.length() > 0) return@withLock copy.path
                        if (app.getSystemService(PowerManager::class.java).isPowerSaveMode) return@withLock path
                        if (recovery && !canPrepareRecovery(app)) return@withLock path
                        dir.mkdirs()
                        if (dir.usableSpace < budget * 2) return@withLock path
                        val temp = File(dir, "$name.partial.mp4")
                        temp.delete()
                        stream.delete()
                        try {
                            val started = android.os.SystemClock.elapsedRealtime()
                            val ok = withTimeoutOrNull(90000) { export(app, file, temp, meta, if (recovery) null else stream) }
                            android.util.Log.d("PawPreview", (if (recovery) "recovery " else "export ") + meta.width + " ms=" + (android.os.SystemClock.elapsedRealtime() - started) + " bytes=" + temp.length() + " ok=" + ok)
                            if (ok != true || temp.length() !in 1..budget) return@withLock path
                            var remaining = budget - temp.length()
                            val entries = recoveryFolder(app).listFiles().orEmpty().toList() + folder(app).listFiles().orEmpty().toList()
                            entries.filter { it != temp && it != stream }.sortedByDescending { it.lastModified() }.forEach {
                                if (it.length() > remaining) it.delete() else remaining -= it.length()
                            }
                            if (temp.renameTo(copy)) copy.path else path
                        } finally { temp.delete(); stream.delete() }
                    }
                }
                if (!recovery) {
                    backgroundExport.get()?.cancel()
                    shared(name, convert)
                } else {
                    val job = currentCoroutineContext().job
                    if (!backgroundExport.compareAndSet(null, job)) return@withContext path
                    try { convert() } finally { backgroundExport.compareAndSet(job, null) }
                }
            } finally { watch?.cancel() }
        }

    private suspend fun export(context: Context, input: File, output: File, meta: VideoMetadata, stream: File?) =
        withContext(Dispatchers.Main.immediate) {
            val recovery = stream == null
            WallpaperSurfaceRenderer.releaseHiddenPlayers()
            val effects = mutableListOf<Effect>()
            if (recovery) {
                val ratio = 2560.0 / maxOf(meta.width, meta.height)
                fun scaled(value: Int) = (value * ratio / 2 + .5).toInt().coerceAtLeast(1) * 2
                effects.add(Presentation.createForWidthAndHeight(scaled(meta.width), scaled(meta.height), Presentation.LAYOUT_STRETCH_TO_FIT))
            } else {
                val height = (meta.height * 960.0 / maxOf(meta.width, meta.height)).toInt().coerceAtLeast(2)
                effects.add(Presentation.createForHeight(height - height % 2))
            }
            val fps = meta.frameRate ?: 0f
            if (fps >= 48f) effects.add(FrameDropEffect.createSimpleFrameDropEffect(fps, 24f))
            else if (fps > 30f) effects.add(FrameDropEffect.createDefaultFrameDropEffect(24f))
            val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(input)))
                .setRemoveAudio(recovery).setEffects(Effects(emptyList(), effects)).build()
            var transformer: Transformer? = null
            try {
                suspendCancellableCoroutine<Boolean> { result ->
                    val encoder = DefaultEncoderFactory.Builder(context).setRequestedVideoEncoderSettings(
                        VideoEncoderSettings.Builder().setBitrate(if (recovery) 10_000_000 else 2_800_000).setiFrameIntervalSeconds(.25f).build()).build()
                    transformer = Transformer.Builder(context).apply { if (stream != null) setMuxerFactory(PreviewMuxerFactory(stream)) }.setEncoderFactory(encoder).setVideoMimeType(MimeTypes.VIDEO_H264)
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                if (result.isActive) result.resume(true)
                            }
                            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                if (recovery) android.util.Log.w("PawPreview", "Recovery export failed", exportException)
                                if (result.isActive) result.resume(false)
                            }
                        }).build()
                    transformer.start(item, output.path)
                }
            } catch (e: CancellationException) {
                transformer?.cancel()
                throw e
            } catch (_: RuntimeException) { false }
        }
}
