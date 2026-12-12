package dev.pawllpaper.app

import androidx.test.platform.app.InstrumentationRegistry
import dev.pawllpaper.core.network.*
import java.io.*
import java.math.BigInteger
import java.net.ServerSocket
import java.nio.*
import java.security.*
import java.security.interfaces.RSAPublicKey
import java.security.spec.MGF1ParameterSpec
import java.util.UUID
import javax.crypto.*
import javax.crypto.spec.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*

class DesktopProtocolTest {
    private fun frame(output: OutputStream, bytes: ByteArray, fragmented: Boolean = false) {
        val packet = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(bytes.size).array() + bytes
        if (fragmented) packet.forEach { output.write(it.toInt()); output.flush() } else { output.write(packet); output.flush() }
    }
    private fun read(input: DataInputStream): ByteArray {
        val h = ByteArray(4); input.readFully(h)
        val size = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN).int
        require(size in 1..8192)
        return ByteArray(size).also(input::readFully)
    }
    @Test fun discoveryValidatesVersionAndKeepsRealPeerAddress() {
        val peer = DesktopDiscovery.parse("WallpaperEngine/Ping:07889:Desktop:4:guid", "192.168.1.2")!!
        assertEquals(7889, peer.port); assertEquals("192.168.1.2", peer.host)
        assertNull(DesktopDiscovery.parse("WallpaperEngine/Ping:99999:Desktop:4:guid", "192.168.1.2"))
        assertNull(DesktopDiscovery.parse("WallpaperEngine/Ping:07889:Desktop:99:guid", "192.168.1.2"))
    }
    @Test fun fragmentedHandshakeEncryptedCommandsAndTransferConformToProtocol4() = runBlocking { exerciseHandshake(false) }
    @Test fun reconnectUsesPairedKeyAfterFreshAnnouncement() = runBlocking { exerciseHandshake(true) }
    private suspend fun exerciseHandshake(reconnecting: Boolean) = coroutineScope {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val announcement = if (reconnecting) KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() else key
        val server = ServerSocket(0)
        val data = "whole project bytes".toByteArray()
        val uuid = UUID.randomUUID().toString()
        val session = DesktopSession()
        var authenticated = false
        val received = ByteArrayOutputStream()
        val serverJob = async(Dispatchers.IO) {
            server.accept().use { socket ->
                socket.soTimeout = 10000
                val output = socket.getOutputStream(); val input = DataInputStream(socket.getInputStream())
                val publicKey = announcement.public as RSAPublicKey
                frame(output, publicKey.publicExponent.toByteArray(), true); frame(output, publicKey.modulus.toByteArray(), true)
                fun rsa(bytes: ByteArray, identity: KeyPair = key): ByteArray = Cipher.getInstance("RSA/ECB/OAEPPadding").apply {
                    init(Cipher.DECRYPT_MODE, identity.private, OAEPParameterSpec("SHA-1", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT))
                }.doFinal(bytes)
                assertEquals(uuid, String(rsa(read(input), announcement), Charsets.UTF_8))
                val iv = rsa(read(input)); val aes = rsa(read(input))
                fun crypt(mode: Int, bytes: ByteArray) = Cipher.getInstance("AES/CBC/PKCS5Padding").apply { init(mode, SecretKeySpec(aes, "AES"), IvParameterSpec(iv)) }.doFinal(bytes)
                val auth = JSONObject(String(crypt(Cipher.DECRYPT_MODE, read(input)), Charsets.UTF_8))
                assertEquals("1234", auth.getString("pin")); assertEquals(4, auth.getInt("version")); assertEquals("PKGM0020", auth.getString("mpkgVersion"))
                fun command(json: JSONObject) { frame(output, crypt(Cipher.ENCRYPT_MODE, json.toString().toByteArray(Charsets.UTF_8)), true) }
                command(JSONObject().put("status", "AuthOK"))
                command(JSONObject().put("command", "transmissionStart").put("file", "test.mpkg").put("title", "Test project").put("size", data.size))
                command(JSONObject().put("command", "transmissionContinue").put("size", data.size))
                frame(output, crypt(Cipher.ENCRYPT_MODE, data), true)
                output.write(byteArrayOf(-1,-1,-1,127)); output.flush()
            }
        }
        try {
            session.connect("127.0.0.1", server.localPort, uuid, "1234", "Protocol fixture", 1080, 1920, if (reconnecting) key.public.encoded else null,
                { authenticated = true; assertArrayEquals(key.public.encoded, it) }, object : DesktopTransferSink {
                    override fun start(file: String, title: String, size: Long) { assertEquals(data.size.toLong(), size); assertEquals("test.mpkg", file) }
                    override suspend fun data(bytes: ByteArray) { received.write(bytes) }
                    override fun cancel() { }
                })
            fail("Invalid length accepted")
        } catch (_: IOException) { }
        finally { session.close(); server.close() }
        serverJob.await()
        assertTrue(authenticated); assertArrayEquals(data, received.toByteArray())
    }
    @Test fun liveDesktopHandshakeWhenExplicitlyRequested() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        Assume.assumeTrue(args.containsKey("desktop_host"))
        val session = DesktopSession()
        var authenticated = false
        var failure = "no response"
        try {
            session.connect(args.getString("desktop_host")!!, args.getString("desktop_port", "7889")!!.toInt(), UUID.randomUUID().toString(),
                args.getString("desktop_pin")!!, "Pawllpaper protocol check", 1080, 1920, null,
                { authenticated = true; session.close() }, object : DesktopTransferSink {
                    override fun start(file: String, title: String, size: Long) { }
                    override suspend fun data(bytes: ByteArray) { }
                    override fun cancel() { }
                })
        } catch (error: IOException) { failure = if (error is DesktopAuthException) error.status else "${error.javaClass.simpleName}: ${error.message}" }
        finally { session.close() }
        assertTrue("Real desktop did not accept the protocol handshake: $failure", authenticated)
    }
}
