package dev.pawllpaper.core.engine

import android.media.MediaCodec
import android.net.Uri
import androidx.media3.common.*
import androidx.media3.datasource.*
import androidx.media3.muxer.Muxer
import androidx.media3.transformer.DefaultMuxer
import androidx.media3.transformer.InAppMuxer
import java.io.File
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer

// Write the same encoded samples to a seekable cache file and a short-lived fragmented stream.
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class PreviewMuxerFactory(private val stream: File, private val normal: Muxer.Factory = DefaultMuxer.Factory()) :
    Muxer.Factory by normal {
    override fun create(path: String): Muxer {
        val output = normal.create(path)
        var live: Muxer? = runCatching {
            InAppMuxer.Factory.Builder().setOutputFragmentedMp4(true).setFragmentDurationMs(180L)
                .build().create(stream.path)
        }.getOrNull()
        return object : Muxer by output {
            private val tracks = mutableMapOf<Muxer.TrackToken, Muxer.TrackToken>()
            private fun mirror(write: (Muxer) -> Unit) {
                val muxer = live ?: return
                try { write(muxer) } catch (_: Exception) {
                    live = null
                    runCatching { muxer.close() }
                    stream.delete()
                }
            }
            override fun addTrack(format: Format): Muxer.TrackToken {
                val token = output.addTrack(format)
                mirror { tracks[token] = it.addTrack(format) }
                return token
            }
            override fun writeSampleData(token: Muxer.TrackToken, buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
                val sample = buffer.duplicate()
                output.writeSampleData(token, buffer, info)
                mirror {
                    val bounds = MediaCodec.BufferInfo().apply { set(info.offset, info.size, info.presentationTimeUs, info.flags) }
                    it.writeSampleData(tracks.getValue(token), sample, bounds)
                }
            }
            override fun close() {
                try { output.close() } finally { runCatching { live?.close() } }
            }
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class PreviewStream(private val file: File) : BaseDataSource(false) {
    private var reader: RandomAccessFile? = null
    override fun getUri(): Uri = Uri.fromFile(file)
    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        reader = RandomAccessFile(file, "r")
        reader!!.seek(dataSpec.position)
        transferStarted(dataSpec)
        return C.LENGTH_UNSET.toLong()
    }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val input = reader ?: return C.RESULT_END_OF_INPUT
        // EOF between MP4 fragments is temporary until the writer unlinks the stream.
        while (true) {
            val count = input.read(buffer, offset, length)
            if (count >= 0) {
                if (count > 0) bytesTransferred(count)
                return count
            }
            if (!file.exists()) return C.RESULT_END_OF_INPUT
            try { Thread.sleep(20) } catch (_: InterruptedException) { throw InterruptedIOException() }
        }
    }
    override fun close() {
        val input = reader ?: return
        reader = null
        try { input.close() } finally { transferEnded() }
    }
}
