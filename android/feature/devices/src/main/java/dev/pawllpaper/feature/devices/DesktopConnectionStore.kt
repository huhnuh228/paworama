package dev.pawllpaper.feature.devices

import android.content.Context
import android.security.keystore.*
import android.util.Base64
import java.security.KeyStore
import java.util.UUID
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

data class RememberedDesktop(val host: String, val port: Int) {
    val endpoint: String get() = "$host:$port"
}

internal class DesktopConnectionStore(context: Context) {
    private val preferences = context.getSharedPreferences("desktop-pairings", Context.MODE_PRIVATE)
    val uuid: String = preferences.getString("uuid", null) ?: UUID.randomUUID().toString().also { preferences.edit().putString("uuid", it).apply() }
    private fun key(): javax.crypto.SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (store.getKey("pawllpaper-desktop", null) as? javax.crypto.SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("pawllpaper-desktop", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun read(endpoint: String): Pair<String, ByteArray>? = try {
        preferences.getString(endpoint, null)?.let {
            val bytes = Base64.decode(it, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12))); updateAAD(endpoint.toByteArray()) }
            val json = JSONObject(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
            json.getString("pin") to Base64.decode(json.getString("key"), Base64.NO_WRAP)
        }
    } catch (_: Exception) { null }
    fun save(endpoint: String, pin: String, publicKey: ByteArray) {
        val json = JSONObject().put("pin", pin).put("key", Base64.encodeToString(publicKey, Base64.NO_WRAP)).toString().toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()); updateAAD(endpoint.toByteArray()) }
        preferences.edit().putString(endpoint, Base64.encodeToString(cipher.iv + cipher.doFinal(json), Base64.NO_WRAP)).apply()
    }
    fun remembered(): List<RememberedDesktop> = preferences.all.keys.asSequence()
        .filter { it != "uuid" }
        .mapNotNull { endpoint ->
            val port = endpoint.substringAfterLast(':').toIntOrNull()?.takeIf { it in 1..65535 }
                ?: return@mapNotNull null
            val host = endpoint.substringBeforeLast(':')
            if (host.isBlank() || read(endpoint) == null) null else RememberedDesktop(host, port)
        }.sortedWith(compareBy(RememberedDesktop::host, RememberedDesktop::port)).toList()

    fun forget(endpoint: String) { preferences.edit().remove(endpoint).apply() }
}
