package dev.pawllpaper.core.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class TransferKind { Media, Project, Folder, Retained, Desktop, Update, Backup }
enum class TransferResult { Running, Complete, Failed, Cancelled, Interrupted }

data class TransferRecord(
    val id: String,
    val kind: TransferKind,
    val timestamp: Long,
    val result: TransferResult,
    val sources: List<String>,
    val detail: String,
    val wallpaperId: String? = null,
)

class TransferHistory(context: Context) {
    private val app = context.applicationContext
    private val preferences = app.getSharedPreferences("transfer-history", Context.MODE_PRIVATE)
    private val _records = MutableStateFlow(read())
    val records = _records.asStateFlow()

    init {
        if (_records.value.any { it.result == TransferResult.Running }) {
            publish(_records.value.map {
                if (it.result == TransferResult.Running) it.copy(result = TransferResult.Interrupted) else it
            })
        }
    }

    @Synchronized
    fun start(kind: TransferKind, sources: List<String> = emptyList(), detail: String = ""): String {
        if (kind in setOf(TransferKind.Media, TransferKind.Project, TransferKind.Folder, TransferKind.Backup)) {
            sources.forEach { raw ->
                val uri = Uri.parse(raw)
                if (uri.scheme == "content") runCatching {
                    app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
        }
        val record = TransferRecord(UUID.randomUUID().toString(), kind, System.currentTimeMillis(),
            TransferResult.Running, sources, detail)
        publish(listOf(record) + _records.value)
        return record.id
    }

    @Synchronized
    fun finish(id: String?, result: TransferResult, detail: String? = null, wallpaperId: String? = null) {
        if (id == null) return
        publish(_records.value.map {
            if (it.id == id && it.result == TransferResult.Running) it.copy(result = result, wallpaperId = wallpaperId, detail = detail ?: it.detail) else it
        })
    }

    private fun publish(entries: List<TransferRecord>) {
        val retained = entries.take(40)
        val references = retained.flatMap { it.sources }.toSet()
        val expired = entries.drop(40).flatMap { it.sources }.toSet() - references
        expired.forEach { raw ->
            val uri = Uri.parse(raw)
            if (uri.scheme == "content") runCatching {
                app.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        val array = JSONArray()
        retained.forEach {
            array.put(JSONObject().put("id", it.id).put("kind", it.kind.name).put("time", it.timestamp)
                .put("result", it.result.name).put("sources", JSONArray(it.sources)).put("detail", it.detail).put("wallpaperId", it.wallpaperId))
        }
        preferences.edit().putString("records", array.toString()).apply()
        _records.value = retained
    }

    private fun read(): List<TransferRecord> = runCatching {
        val array = JSONArray(preferences.getString("records", "[]"))
        List(minOf(array.length(), 40)) { index ->
            val item = array.getJSONObject(index)
            val sources = item.getJSONArray("sources")
            TransferRecord(item.getString("id"), TransferKind.valueOf(item.getString("kind")),
                item.getLong("time"), TransferResult.valueOf(item.getString("result")),
                List(sources.length()) { sources.getString(it) }, item.optString("detail"),
                item.optString("wallpaperId").ifBlank { null })
        }
    }.getOrDefault(emptyList())
}
