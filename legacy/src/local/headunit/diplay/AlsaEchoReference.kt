package local.headunit.diplay

import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.abs

private const val ECHO_RATE = 16_000
private const val ECHO_CHANNELS = 4
private const val TICK_NS = 62_500L
private const val SECOND_NS = 1_000_000_000L
private const val TAIL_SAMPLES = 3_840
private const val PLAYBACK_LEAD_NS = 16_000_000L

/** One active ALSA call per media connection. Playback never calls the echo processor. */
internal class AlsaEchoReference {
    @Volatile private var session: AlsaCallEcho? = null

    fun active(): Boolean = session?.referenceActive() == true

    @Synchronized
    fun open(captureRate: Int, packetBytes: Int): AlsaCallEcho? {
        if (session != null) return null
        val echo = AlsaCallEcho.open(captureRate, packetBytes) ?: return null
        session = echo
        return echo
    }

    @Synchronized
    fun release(echo: AlsaCallEcho?) {
        if (echo == null) return
        if (session === echo) session = null
        echo.close()
    }

    fun accept(
        track: Any, bytes: ByteArray, offset: Int, length: Int, rate: Int, channels: Int,
        navigation: Boolean, firstFrame: Long, head: Long, measuredAtNs: Long, gain: Float
    ) {
        val echo = session ?: return
        if (!echo.referenceActive()) return
        echo.mixer.accept(track, bytes, offset, length, rate, channels, navigation,
            firstFrame, head, measuredAtNs, gain)
    }

    fun invalidate(track: Any) {
        session?.mixer?.invalidate(track, System.nanoTime())
    }

    /** Permanent replacement/close. A late result from this AudioTrack cannot add queued PCM. */
    fun retire(track: Any) {
        session?.mixer?.retire(track, System.nanoTime())
    }
}

/** Bounded play-time history. Separate L/R buffers preserve stereo and the navigation route. */
internal class EchoPlaybackTimeline(private val epochNs: Long) {
    enum class ReadResult { SIGNAL, QUIET, BUSY }

    private val timelineLock = ReentrantLock()
    private val tracks = arrayOfNulls<TrackHistory>(8)
    private val retiredTracks = WeakHashMap<Any, Unit>()
    private val renderBusy = AtomicInteger()
    private val captureBusy = AtomicInteger()
    private var accepted = 0L
    private var invalid = 0L
    private var navigationBlocks = 0L
    private var retiredWrites = 0L

    fun accept(
        key: Any, pcm: ByteArray, offset: Int, length: Int, rate: Int, channels: Int,
        navigation: Boolean, firstFrame: Long, head: Long, measuredAtNs: Long, gain: Float
    ) {
        if (!timelineLock.tryLock()) {
            renderBusy.incrementAndGet()
            return
        }
        try {
            if (retiredTracks.containsKey(key)) {
                retiredWrites++
                return
            }
            acceptLocked(key, pcm, offset, length, rate, channels, navigation, firstFrame, head, measuredAtNs, gain)
        } finally {
            timelineLock.unlock()
        }
    }

    private fun acceptLocked(
        key: Any, pcm: ByteArray, offset: Int, length: Int, rate: Int, channels: Int,
        navigation: Boolean, firstFrame: Long, head: Long, measuredAtNs: Long, gain: Float
    ) {
        if (rate !in 8_000..96_000 || channels !in 1..2 || length <= 0 ||
            length > pcm.size || offset < 0 || offset > pcm.size - length ||
            offset % (2 * channels) != 0 || length % (2 * channels) != 0 ||
            firstFrame < 0 || head !in 0L..0xffffffffL || measuredAtNs <= 0 ||
            !gain.isFinite()) {
            invalid++
            return
        }

        // AudioTrack exposes an unsigned 32-bit frame count on API 17.
        val queued = ((firstFrame - head).toInt()).toLong()
        if (queued !in -(rate / 10L)..(rate / 2L)) {
            invalid++
            return
        }

        val frames = length / (2 * channels)
        if (frames > rate / 2) {
            invalid++
            return
        }

        val estimated = tick(measuredAtNs + queued * SECOND_NS / rate)
        val slot = tracks.indexOfFirst { it?.key === key }.let { existing ->
            if (existing >= 0) existing else {
                val empty = tracks.indexOfFirst { it == null }
                if (empty >= 0) empty else tracks.indices.minByOrNull { tracks[it]!!.endTick } ?: 0
            }
        }
        val history = tracks[slot]?.takeIf { it.key === key }
            ?: TrackHistory(key).also { tracks[slot] = it }
        val expectedTick = if (history.rate == rate) {
            history.anchorTick + ceilSamples(firstFrame - history.anchorFrame, rate)
        } else {
            estimated
        }

        // Keep a continuous frame grid across short writes. Re-anchor after a real
        // playback gap or track-rate change, discarding the affected future reference.
        val continuous = history.nextFrame == firstFrame && history.rate == rate &&
            abs(estimated - expectedTick) <= ECHO_RATE / 50
        if (!continuous) {
            history.truncate(maxOf(tick(measuredAtNs), estimated))
            history.anchorTick = estimated
            history.anchorFrame = firstFrame
            history.rate = rate
        }
        history.navigation = navigation
        val relativeFrame = firstFrame - history.anchorFrame
        val begin = history.anchorTick + ceilSamples(relativeFrame, rate)
        val end = history.anchorTick + ceilSamples(relativeFrame + frames, rate)
        val level = gain.coerceIn(0f, 1f)

        for (whenTick in begin until end) {
            val numerator = (whenTick - history.anchorTick).toLong() * rate - relativeFrame * ECHO_RATE
            val from = (numerator / ECHO_RATE).toInt().coerceIn(0, frames - 1)
            val fraction = (numerator % ECHO_RATE).toInt().coerceIn(0, ECHO_RATE - 1)
            val at = offset + from * 2 * channels
            val next = if (from + 1 == frames) at else at + 2 * channels
            val left = lerp(sample(pcm, at), sample(pcm, next), fraction)
            val right = if (channels == 1) left else
                lerp(sample(pcm, at + 2), sample(pcm, next + 2), fraction)
            val index = whenTick and TRACK_MASK
            history.times[index] = whenTick
            history.stereo[index * 2] = (left * level).toInt().toShort()
            history.stereo[index * 2 + 1] = (right * level).toInt().toShort()
        }
        history.nextFrame = firstFrame + frames
        history.endTick = end
        accepted++
        if (navigation) navigationBlocks++
    }

    fun invalidate(key: Any, nowNs: Long) = timelineLock.withLock {
        invalidateLocked(key, nowNs)
    }

    fun retire(key: Any, nowNs: Long) = timelineLock.withLock {
        retiredTracks[key] = Unit
        invalidateLocked(key, nowNs)
    }

    private fun invalidateLocked(key: Any, nowNs: Long) {
        val history = tracks.firstOrNull { it?.key === key } ?: return
        history.truncate(tick(nowNs))
        history.nextFrame = -1L
    }

    /** A busy timeline leaves the output untouched, distinct from a quiet reference. */
    fun read(startNs: Long, output: ShortArray): ReadResult {
        if (!timelineLock.tryLock()) {
            captureBusy.incrementAndGet()
            return ReadResult.BUSY
        }
        return try {
            readLocked(startNs, output)
        } finally {
            timelineLock.unlock()
        }
    }

    private fun readLocked(startNs: Long, output: ShortArray): ReadResult {
        val begin = tick(startNs)
        var energy = 0L
        for (frame in 0 until output.size / ECHO_CHANNELS) {
            val whenTick = begin + frame
            val index = whenTick and TRACK_MASK
            var left = 0
            var right = 0
            var navLeft = 0
            var navRight = 0
            for (history in tracks) {
                if (history == null || history.times[index] != whenTick) continue
                if (history.navigation) {
                    navLeft += history.stereo[index * 2]
                    navRight += history.stereo[index * 2 + 1]
                } else {
                    left += history.stereo[index * 2]
                    right += history.stereo[index * 2 + 1]
                }
            }
            val offset = frame * ECHO_CHANNELS
            output[offset] = bounded(left)
            output[offset + 1] = bounded(right)
            output[offset + 2] = bounded(navLeft)
            output[offset + 3] = bounded(navRight)
            for (channel in 0 until ECHO_CHANNELS) {
                val value = output[offset + channel].toInt()
                energy += value.toLong() * value
            }
        }
        return if (energy >= 64L * 64 * (output.size / ECHO_CHANNELS))
            ReadResult.SIGNAL else ReadResult.QUIET
    }

    fun summary(): String {
        val contention = "echoRefRenderBusy=${renderBusy.get()} echoRefCaptureBusy=${captureBusy.get()}"
        if (!timelineLock.tryLock()) return "echoRefSnapshotBusy=true $contention"
        return try {
            "echoRefWrites=$accepted echoRefNavigation=$navigationBlocks echoRefInvalid=$invalid " +
                "$contention echoRefRetiredWrites=$retiredWrites"
        } finally {
            timelineLock.unlock()
        }
    }

    private fun tick(timeNs: Long): Int = ((timeNs - epochNs) / TICK_NS).toInt()

    private fun ceilSamples(frames: Long, rate: Int): Int =
        ((frames * ECHO_RATE + rate - 1) / rate).toInt()

    private class TrackHistory(val key: Any) {
        val times = IntArray(TRACK_SLOTS) { Int.MIN_VALUE }
        val stereo = ShortArray(TRACK_SLOTS * 2)
        var nextFrame = -1L
        var rate = 0
        var anchorTick = 0
        var anchorFrame = 0L
        var endTick = Int.MIN_VALUE
        var navigation = false

        fun truncate(from: Int) {
            if (endTick <= from) return
            for (whenTick in maxOf(from, endTick - TRACK_SLOTS) until endTick) {
                val index = whenTick and TRACK_MASK
                if (times[index] == whenTick) times[index] = Int.MIN_VALUE
            }
            endTick = from
        }
    }

    private companion object {
        const val TRACK_SLOTS = 16_384
        const val TRACK_MASK = TRACK_SLOTS - 1
    }
}

/** The ALSA worker processes the same complete PCM block it is already sending. */
internal class AlsaCallEcho private constructor(
    private val inputRate: Int, private val chunkSamples: Int, private val frameSamples: Int,
    private var handle: Long
) {
    internal val mixer = EchoPlaybackTimeline(System.nanoTime())
    private val input = ShortArray(frameSamples)
    private val reference = ShortArray(frameSamples * ECHO_CHANNELS)
    private val cleaned = ShortArray(frameSamples)
    @Volatile private var collectingReference = true
    private var lastCaptureEnd = 0L
    private var lastSignalEnd = Long.MIN_VALUE
    private var processed = 0L
    private var missing = 0L
    private var bypassed = 0L
    private var resets = 0L
    private var busyFrames = 0L
    private var busyAdvanced = 0L

    fun referenceActive(): Boolean = collectingReference

    fun process(pcm: ByteArray, captureEndNs: Long) {
        if (handle == 0L || pcm.isEmpty() || pcm.size % (chunkSamples * 2) != 0 ||
            captureEndNs <= 0) return
        val duration = pcm.size / 2L * SECOND_NS / inputRate
        val rawStart = captureEndNs - duration
        val start = if (lastCaptureEnd == 0L) rawStart else {
            val jitter = rawStart - lastCaptureEnd
            if (abs(jitter) > 40_000_000L) {
                reset()
                rawStart
            } else {
                // Smooth capture-read jitter while following small clock drift.
                lastCaptureEnd + (jitter / 16L).coerceIn(-250_000L, 250_000L)
            }
        }
        lastCaptureEnd = start + duration

        for (offset in 0 until pcm.size step chunkSamples * 2) {
            val blockStart = start + (offset / 2L) * SECOND_NS / inputRate
            val result = mixer.read(blockStart + PLAYBACK_LEAD_NS, reference)
            val busy = result == EchoPlaybackTimeline.ReadResult.BUSY
            if (busy) busyFrames++
            if (result == EchoPlaybackTimeline.ReadResult.SIGNAL) lastSignalEnd = blockStart
            if (lastSignalEnd == Long.MIN_VALUE ||
                blockStart - lastSignalEnd > TAIL_SAMPLES * TICK_NS) {
                if (!busy) missing++
                continue
            }
            // Advance the native history with no invented render samples. The outgoing
            // PCM remains dry when the reference could not be read for this block.
            if (busy) reference.fill(0)

            for (i in input.indices) {
                val position = i * inputRate
                val lower = position / ECHO_RATE
                val next = minOf(lower + 1, chunkSamples - 1)
                input[i] = lerp(sample(pcm, offset + lower * 2),
                    sample(pcm, offset + next * 2), position % ECHO_RATE).toShort()
            }

            val okay = try {
                NativeCallEcho.process(handle, input, reference, cleaned)
            } catch (_: LinkageError) {
                close()
                false
            } catch (_: RuntimeException) {
                close()
                false
            }

            if (!okay) {
                bypassed++
                if (handle == 0L) return
                continue
            }
            if (busy) {
                busyAdvanced++
                continue
            }
            var before = 0L
            var after = 0L
            for (i in input.indices) {
                val raw = input[i].toInt()
                val residual = cleaned[i].toInt()
                before += raw.toLong() * raw
                after += residual.toLong() * residual
            }
            if (after > before + before / 3) {
                bypassed++
                continue
            }

            // Subtract only the estimated echo, keeping the microphone's original
            // sample rate, packet length, and frequencies outside the AEC band.
            for (i in 0 until chunkSamples) {
                val position = i * ECHO_RATE
                val lower = position / inputRate
                val next = minOf(lower + 1, frameSamples - 1)
                val first = input[lower].toInt() - cleaned[lower]
                val second = input[next].toInt() - cleaned[next]
                val echo = first + ((second - first).toLong() * (position % inputRate) / inputRate).toInt()
                val at = offset + i * 2
                val value = (sample(pcm, at) - echo).coerceIn(-32768, 32767)
                pcm[at] = value.toByte()
                pcm[at + 1] = (value shr 8).toByte()
            }
            processed++
        }
    }

    fun reset() {
        lastCaptureEnd = 0L
        lastSignalEnd = Long.MIN_VALUE
        if (handle != 0L) {
            try {
                NativeCallEcho.reset(handle)
            } catch (_: LinkageError) {
                close()
            } catch (_: RuntimeException) {
                close()
            }
        }
        resets++
    }

    fun close() {
        collectingReference = false
        val active = handle
        handle = 0L
        if (active != 0L) {
            try {
                NativeCallEcho.destroy(active)
            } catch (_: LinkageError) {
                // Keep the ALSA/AudioRecord fallback path available.
            } catch (_: RuntimeException) {
                // Native state may already have failed initialization.
            }
        }
    }

    fun diagnosticSummary(): String = "echoFrames=$processed echoNoReference=$missing " +
        "echoBypassed=$bypassed echoResets=$resets echoBusyFrames=$busyFrames " +
        "echoBusyAdvanced=$busyAdvanced " + mixer.summary()

    companion object {
        fun open(rate: Int, packetBytes: Int): AlsaCallEcho? {
            if (rate !in 8_000..48_000 || packetBytes <= 0 || packetBytes % 2 != 0 ||
                packetBytes / 2 > rate / 10 || !NativeCallEcho.available()) return null
            val frames = packetBytes / 2
            val durationMs = intArrayOf(10, 5, 20).firstOrNull { ms ->
                (rate * ms) % 1000 == 0 && frames % (rate * ms / 1000) == 0
            } ?: return null
            val chunk = rate * durationMs / 1000
            val referenceFrames = ECHO_RATE * durationMs / 1000
            val native = try {
                NativeCallEcho.create(ECHO_RATE, referenceFrames, TAIL_SAMPLES, ECHO_CHANNELS)
            } catch (_: LinkageError) {
                0L
            } catch (_: RuntimeException) {
                0L
            }
            return if (native != 0L) AlsaCallEcho(rate, chunk, referenceFrames, native) else null
        }
    }
}

private fun sample(bytes: ByteArray, at: Int): Int =
    ((bytes[at].toInt() and 255) or (bytes[at + 1].toInt() shl 8)).toShort().toInt()

private fun lerp(a: Int, b: Int, fraction: Int): Int = a + (b - a) * fraction / ECHO_RATE

private fun bounded(value: Int): Short = value.coerceIn(-32768, 32767).toShort()

