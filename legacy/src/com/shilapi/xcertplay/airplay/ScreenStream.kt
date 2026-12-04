package com.shilapi.xcertplay.airplay

import java.io.Closeable
import java.io.InputStream
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

enum class VideoCodec { H264, H265 }

enum class ScreenStartup { LISTENING, TCP_ACCEPTED, CONFIG, FIRST_BODY, FIRST_PAYLOAD }

/**
 * Receives one CarPlay screen stream on a TCP data port.
 *
 * Each message is a 128-byte AirPlayScreenHeader followed by a body: a clear VideoConfig
 * (avcC/hvcC) or a ChaCha20-Poly1305 sealed VideoFrame. The key is the DataStream output key
 * and the per-frame nonce is an 8-byte little-endian counter.
 */
class ScreenStream(
    private val key: ByteArray,
    private val onDiagnostic: (String) -> Unit = {},
    private val bindAddress: InetAddress = local.headunit.diplay.LegacySockets.anyAddress(),
    private val streamType: Int = STREAM_TYPE_MAIN_SCREEN,
    private val onStartup: (ScreenStartup, Long) -> Unit = { _, _ -> },
) : Closeable {
    interface Listener {
        fun onCodec(codec: VideoCodec) {}
        fun onConfig(codecData: ByteArray) {}
        fun onFrame(naluBytes: ByteArray) {}
        /**
         * A frame with the iPhone's frame time ([senderNanos], from the header) and when its body finished
         * arriving ([arrivalNanos], System.nanoTime). Listeners that do not pace frames ignore both.
         */
        fun onFrame(naluBytes: ByteArray, senderNanos: Long, arrivalNanos: Long) = onFrame(naluBytes)
        fun onClosed(cause: Throwable?) {}
    }

    private val closed = AtomicBoolean(false)
    private val notified = AtomicBoolean(false)
    private val frameCounter = AtomicLong(0)
    // Only the receive worker accesses the first-message markers.
    private var firstBodyReceived = false
    private var firstPayloadReceived = false
    private var firstConfigReceived = false
    private var server: ServerSocket? = null
    private var socket: Socket? = null
    private var thread: Thread? = null
    @Volatile private var listener: Listener = object : Listener {}

    @Synchronized fun listen(listener: Listener): Int {
        check(!closed.get() && server == null) { "Screen stream already started or closed" }
        try {
        this.listener = listener
        val bound = local.headunit.diplay.LegacySockets.tcp(bindAddress)
        server = bound
        startup(ScreenStartup.LISTENING)
        thread = local.headunit.diplay.MediaWorkers.start("airplay-screen") { accept(bound) }
        return bound.localPort
        } catch (failure: Throwable) { close(); throw failure }
    }

    @Synchronized override fun close() {
        if (!closed.compareAndSet(false, true)) return
        safeClose(socket)
        safeClose(server)
        thread?.interrupt()
    }

    private fun accept(bound: ServerSocket) {
        try {
            val accepted = bound.accept()
            synchronized(this) {
                if (closed.get()) { safeClose(accepted); return }
                socket = accepted
            }
            startup(ScreenStartup.TCP_ACCEPTED)
            run(accepted)
        } catch (error: Exception) {
            ended(error)
        }
    }

    private fun startup(stage: ScreenStartup, atNanos: Long = System.nanoTime()) {
        runCatching { onStartup(stage, atNanos) }
    }

    private fun ended(cause: Throwable?) {
        val notify = !closed.get() && notified.compareAndSet(false, true)
        close()
        if (notify) runCatching { listener.onClosed(cause) }
    }

    private fun run(sock: Socket) {
        var failure: Throwable? = null
        val stats = StreamReceiveStats("video eventType=video_rx_window streamType=$streamType", onDiagnostic, video = true)
        try {
            // A buffered read may return immediately with available data: this is not
            // an extra frame queue and never waits to fill the 16KiB buffer.
            val input = BufferedInputStream(sock.getInputStream(), 16 * 1024)
            val header = ByteArray(HEADER_LEN)
            while (!closed.get()) {
                stats.reading()
                if (!readFully(input, header)) break
                val bodySize = readU32Le(header, 0)
                if (bodySize < 0 || bodySize > MAX_BODY) throw IOException("Invalid video body size")
                stats.videoHeaderReceived()
                val body = ByteArray(bodySize)
                if (!readFully(input, body)) throw EOFException("Truncated video body")
                val arrivalNanos = System.nanoTime()
                stats.received(HEADER_LEN + bodySize)
                onMessage(header, body, stats, arrivalNanos)
                stats.processed()
            }
        } catch (error: Exception) {
            failure = error
        } finally {
            stats.flush(ended = true)
            if (socket === sock) socket = null
            safeClose(sock)
            ended(failure)
        }
    }

    private fun onMessage(header: ByteArray, body: ByteArray, stats: StreamReceiveStats, arrivalNanos: Long) {
        when (header[OPCODE_OFFSET].toInt() and 0xff) {
            OP_VIDEO_FRAME -> {
                if (body.isNotEmpty() && !firstBodyReceived) {
                    firstBodyReceived = true
                    startup(ScreenStartup.FIRST_BODY, arrivalNanos)
                }
                val payload = if (body.size >= ScreenCodec.TAG_SIZE) {
                    val start = System.nanoTime()
                    ScreenCodec.decryptFrame(key, frameCounter.get(), header, body)
                        .also {
                            stats.decrypted(System.nanoTime() - start, body.size)
                            frameCounter.incrementAndGet()
                        }
                } else {
                    body
                }
                val frame = ScreenCodec.lengthPrefixedToAnnexB(payload)
                if (!firstPayloadReceived && frame.isNotEmpty()) {
                    firstPayloadReceived = true
                    startup(ScreenStartup.FIRST_PAYLOAD)
                    runCatching { onDiagnostic("screen_video eventType=screen_first_payload payloadBytes=${payload.size}") }
                }
                val senderNanos = ScreenCodec.senderNanos(header)
                if (frame.isNotEmpty()) stats.videoFrame(senderNanos, arrivalNanos)
                listener.onFrame(frame, senderNanos, arrivalNanos)
            }
            OP_VIDEO_CONFIG -> {
                val (codec, codecData) = ScreenCodec.detectConfig(body)
                if (!firstConfigReceived) {
                    firstConfigReceived = true
                    startup(ScreenStartup.CONFIG, arrivalNanos)
                }
                runCatching { onDiagnostic("screen_video eventType=screen_config codec=$codec payloadBytes=${codecData.size}") }
                listener.onCodec(codec)
                listener.onConfig(codecData)
            }
        }
    }

    private fun readFully(input: InputStream, output: ByteArray): Boolean {
        var offset = 0
        while (offset < output.size) {
            val read = input.read(output, offset, output.size - offset)
            if (read < 0) {
                if (offset == 0) return false
                throw EOFException("Truncated video message")
            }
            if (read == 0) throw IOException("Video read made no progress")
            offset += read
        }
        return true
    }

    private companion object {
        const val HEADER_LEN = 128
        const val OPCODE_OFFSET = 4
        const val OP_VIDEO_FRAME = 0
        const val OP_VIDEO_CONFIG = 1
        const val MAX_BODY = 8 * 1024 * 1024
    }
}

/** Extracts the avcC/hvcC codec-data record from a VideoConfig payload. */
object ScreenCodec {
    /**
     * The frame time in a screen header: bytes 8..15, a little-endian NTP 32.32 value, in nanoseconds.
     * On a Tang with iOS 27 consecutive main-screen frames are exactly 1/60 s apart (1/30 s on the
     * cluster stream), and skipped frames leave whole multiples.
     */
    fun senderNanos(header: ByteArray): Long {
        if (header.size < SENDER_TIME_OFFSET + 8) return 0L
        var raw = 0L
        for (index in 7 downTo 0) raw = (raw shl 8) or (header[SENDER_TIME_OFFSET + index].toLong() and 0xff)
        return (raw ushr 32) * 1_000_000_000L + ((raw and 0xffff_ffffL) * 1_000_000_000L ushr 32)
    }

    private const val SENDER_TIME_OFFSET = 8

    fun decryptFrame(key: ByteArray, counter: Long, header: ByteArray, body: ByteArray): ByteArray =
        if (body.size < TAG_SIZE) body
        else if(local.headunit.diplay.NativeCrypto.available) local.headunit.diplay.NativeCrypto.open(key,AirPlayCrypto.nonce64(counter),body,header)
        else AirPlayCrypto.chachaOpen(key, AirPlayCrypto.nonce64(counter), body, header)

    /**
     * Replaces each four-byte NAL length with an Annex B start code in place.
     *
     * The payload is left untouched unless every length-prefixed NAL is valid, so malformed
     * input keeps its original bytes for the normal decoder error path.
     */
    fun lengthPrefixedToAnnexB(payload: ByteArray): ByteArray {
        if (payload.size < 4 || payload.startsWithStartCode()) return payload

        var offset = 0
        while (offset + 4 <= payload.size) {
            val length = readU32Be(payload, offset)
            offset += 4
            if (length <= 0 || length > payload.size - offset) return payload
            offset += length
        }
        if (offset != payload.size) return payload

        offset = 0
        while (offset + 4 <= payload.size) {
            val length = readU32Be(payload, offset)
            payload[offset] = 0
            payload[offset + 1] = 0
            payload[offset + 2] = 0
            payload[offset + 3] = 1
            offset += 4 + length
        }
        return payload
    }

    fun detectConfig(payload: ByteArray): Pair<VideoCodec, ByteArray> {
        for (index in 4..payload.size - 4) {
            val fourcc = String(payload, index, 4, Charsets.US_ASCII)
            when (fourcc) {
                "hvcC" -> return VideoCodec.H265 to payload.copyOfRange(index + 4, payload.size)
                "avcC" -> return VideoCodec.H264 to payload.copyOfRange(index + 4, payload.size)
            }
        }
        return if (looksLikeAvcC(payload)) VideoCodec.H264 to payload else VideoCodec.H265 to payload
    }

    private fun looksLikeAvcC(payload: ByteArray): Boolean {
        if (payload.size < 9) return false
        if ((payload[5].toInt() and 0x1f) < 1) return false
        val spsLength = readU16Be(payload, 6)
        if (8 + spsLength > payload.size) return false
        return (payload[8].toInt() and 0x1f) == 7
    }

    private fun readU16Be(source: ByteArray, offset: Int): Int =
        ((source[offset].toInt() and 0xff) shl 8) or (source[offset + 1].toInt() and 0xff)

    const val TAG_SIZE = 16
}

private fun ByteArray.startsWithStartCode(): Boolean =
    size >= 4 &&
        this[0] == 0.toByte() &&
        this[1] == 0.toByte() &&
        this[2] == 0.toByte() &&
        this[3] == 1.toByte()

private fun readU32Be(source: ByteArray, offset: Int): Int =
    ((source[offset].toInt() and 0xff) shl 24) or
        ((source[offset + 1].toInt() and 0xff) shl 16) or
        ((source[offset + 2].toInt() and 0xff) shl 8) or
        (source[offset + 3].toInt() and 0xff)

private fun readU32Le(source: ByteArray, offset: Int): Int =
    (source[offset].toInt() and 0xff) or
        ((source[offset + 1].toInt() and 0xff) shl 8) or
        ((source[offset + 2].toInt() and 0xff) shl 16) or
        ((source[offset + 3].toInt() and 0xff) shl 24)
