package dev.pawllpaper.core.network

import java.io.*
import java.math.BigInteger
import java.net.*
import java.security.*
import java.security.spec.*
import javax.crypto.*
import javax.crypto.spec.*
import kotlinx.coroutines.*
import org.json.JSONObject

data class DesktopPeer(val host: String, val port: Int, val name: String, val guid: String, val version: Int)
object DesktopDiscovery {
    fun parse(message: String, host: String): DesktopPeer? {
        val parts = message.trim().split(':')
        if (parts.size != 5 || parts[0] != "WallpaperEngine/Ping") return null
        val port = parts[1].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        val version = parts[3].toIntOrNull()?.takeIf { it == 4 } ?: return null
        if (parts[2].isBlank() || parts[4].isBlank() || parts[4].length > 128) return null
        return DesktopPeer(host, port, parts[2].trim().take(100), parts[4], version)
    }
    suspend fun listen(onPeer: (DesktopPeer) -> Unit): Unit = withContext(Dispatchers.IO) {
        @Suppress("DEPRECATION")
        MulticastSocket(null).use { socket ->
            socket.reuseAddress = true; socket.bind(InetSocketAddress(7884)); socket.soTimeout = 1000
            @Suppress("DEPRECATION")
            socket.joinGroup(InetAddress.getByName("239.100.0.1"))
            while (currentCoroutineContext().isActive) {
                val packet = DatagramPacket(ByteArray(512), 512)
                try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
                parse(String(packet.data, 0, packet.length, Charsets.UTF_8), packet.address.hostAddress.orEmpty())?.let(onPeer)
            }
        }
    }
}

class DesktopAuthException(val status: String) : IOException("Desktop rejected pairing")
class DesktopSessionClosedException : EOFException("Desktop closed the connection")
class DesktopKeyChangedException : IOException("Desktop identity changed. Pair again to trust the new key.")
interface DesktopTransferSink {
    fun start(file: String, title: String, size: Long)
    suspend fun data(bytes: ByteArray)
    fun cancel()
    fun cancelFromDesktop() = cancel()
}

class DesktopSession : Closeable {
    @Volatile private var socket: Socket? = null
    private var handshakeDeadline = Long.MAX_VALUE
    override fun close() { try { socket?.close() } catch (_: IOException) { } }
    suspend fun connect(host: String, port: Int, uuid: String, pin: String, name: String, width: Int, height: Int,
        trustedPublicKey: ByteArray?, onAuthenticated: (ByteArray) -> Unit, sink: DesktopTransferSink) = withContext(Dispatchers.IO) {
        require(port in 1..65535 && pin.matches(Regex("[0-9]{4}")))
        val address = InetAddress.getByName(host)
        require(address.isSiteLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress) { "Use a local network address" }
        handshakeDeadline = android.os.SystemClock.elapsedRealtime() + 20_000
        val transport = Socket(); socket = transport
        try {
            transport.connect(InetSocketAddress(address, port), 7000)
            transport.soTimeout = 1000; transport.tcpNoDelay = true
            val input = DataInputStream(BufferedInputStream(transport.getInputStream()))
            val output = DataOutputStream(BufferedOutputStream(transport.getOutputStream()))
            val exponent = BigInteger(1, readFrame(input, 4096))
            val modulus = BigInteger(1, readFrame(input, 4096))
            require(modulus.bitLength() in 1024..8192 && exponent.signum() > 0)
            val publicKey = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(modulus, exponent))
            val pairedKey = trustedPublicKey?.let { KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(it)) } ?: publicKey
            val random = SecureRandom()
            val iv = ByteArray(16).also(random::nextBytes)
            val aes = ByteArray(32).also(random::nextBytes)
            fun rsa(bytes: ByteArray, recipient: PublicKey): ByteArray = Cipher.getInstance("RSA/ECB/OAEPPadding").apply {
                init(Cipher.ENCRYPT_MODE, recipient, OAEPParameterSpec("SHA-1", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT))
            }.doFinal(bytes)
            writeFrame(output, rsa(uuid.toByteArray(Charsets.UTF_8), publicKey))
            listOf(iv, aes).forEach { writeFrame(output, rsa(it, pairedKey)) }
            fun crypt(mode: Int, bytes: ByteArray): ByteArray = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
                init(mode, SecretKeySpec(aes, "AES"), IvParameterSpec(iv))
            }.doFinal(bytes)
            val auth = JSONObject().put("pin", pin).put("name", name.take(32)).put("deviceUserName", name.take(64))
                .put("displayWidth", width).put("displayHeight", height).put("version", 4).put("mpkgVersion", "PKGM0020").put("appVersion", "Pawllpaper 0.1")
            writeFrame(output, crypt(Cipher.ENCRYPT_MODE, auth.toString().toByteArray(Charsets.UTF_8))); output.flush()
            val response = try { JSONObject(String(crypt(Cipher.DECRYPT_MODE, readFrame(input, 4096)), Charsets.UTF_8)) }
                catch (error: Exception) { if (trustedPublicKey != null && error !is CancellationException) throw DesktopKeyChangedException() else throw error }
            if (response.optString("status") != "AuthOK") throw DesktopAuthException(response.optString("status").take(100))
            handshakeDeadline = Long.MAX_VALUE
            onAuthenticated(pairedKey.encoded)
            coroutineScope {
                val heartbeat = launch(Dispatchers.IO) {
                    while (isActive) { delay(3000); try { output.write("heartbeat\n".toByteArray(Charsets.US_ASCII)); output.flush() } catch (_: IOException) { close(); break } }
                }
                try {
                    while (currentCoroutineContext().isActive) {
                        val command = JSONObject(String(crypt(Cipher.DECRYPT_MODE, readFrame(input, 4096, allowSessionEnd = true)), Charsets.UTF_8))
                        when (command.optString("command")) {
                            "beginUpload" -> Unit
                            "transmissionStart" -> sink.start(command.optString("file"), command.optString("title"), command.getLong("size"))
                            "transmissionCancel" -> sink.cancelFromDesktop()
                            "transmissionContinue" -> {
                                if (command.optLong("size") > 0) {
                                    val bytes = crypt(Cipher.DECRYPT_MODE, readFrame(input, 1_048_592))
                                    sink.data(bytes)
                                }
                            }
                            else -> throw IOException("Unsupported desktop command")
                        }
                    }
                } finally { heartbeat.cancel() }
            }
        } finally { sink.cancel(); close(); socket = null }
    }
    private suspend fun readFrame(input: DataInputStream, limit: Int, allowSessionEnd: Boolean = false): ByteArray {
        val header = readExactly(input, 4, allowSessionEnd)
        val length = java.nio.ByteBuffer.wrap(header).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
        if (length !in 1..limit) throw IOException("Invalid desktop frame length")
        return readExactly(input, length)
    }
    private suspend fun readExactly(input: DataInputStream, length: Int, allowSessionEnd: Boolean = false): ByteArray {
        val bytes = ByteArray(length)
        var offset = 0
        var lastData = android.os.SystemClock.elapsedRealtime()
        while (offset < length) {
            currentCoroutineContext().ensureActive()
            try {
                val count = input.read(bytes, offset, length - offset)
                if (count < 0) {
                    if (allowSessionEnd && offset == 0) throw DesktopSessionClosedException()
                    throw EOFException()
                }
                offset += count; lastData = android.os.SystemClock.elapsedRealtime()
            } catch (error: SocketTimeoutException) {
                if (android.os.SystemClock.elapsedRealtime() > handshakeDeadline || (offset > 0 && android.os.SystemClock.elapsedRealtime() - lastData > 30_000)) throw error
            } catch (error: SocketException) {
                currentCoroutineContext().ensureActive()
                if (allowSessionEnd && offset == 0) throw DesktopSessionClosedException()
                throw error
            }
        }
        return bytes
    }
    private fun writeFrame(output: DataOutputStream, bytes: ByteArray) {
        output.write(java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(bytes.size).array()); output.write(bytes)
    }
}
