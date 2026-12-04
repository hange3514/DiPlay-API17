package local.headunit.diplay

/** A small PCM sample window for each new prompt. Keeps counters only. */
internal class NavigationPlaybackProbe(private val maxBursts: Int) {
    internal class Burst(val number: Int, val startedNs: Long) {
        var count = 0
            private set
        var peak = 0
            private set
        var clipped = 0
            private set
        private var squares = 0L
        private var differences = 0L
        private var previousLeft = 0
        private var previousRight = 0

        fun add(pcm: ByteArray, channels: Int) {
            val bytesPerFrame = channels * 2
            // Compare adjacent samples on each channel, not left against right.
            for (offset in 0 until pcm.size - bytesPerFrame + 1 step bytesPerFrame) {
                if (count + channels > MAX_SAMPLES) break
                val left = sample(pcm, offset)
                observe(left, previousLeft, count != 0)
                previousLeft = left
                if (channels == 2) {
                    val right = sample(pcm, offset + 2)
                    observe(right, previousRight, count > 1)
                    previousRight = right
                }
            }
        }

        private fun observe(value: Int, previous: Int, continuous: Boolean) {
            val amplitude = kotlin.math.abs(value)
            peak = maxOf(peak, amplitude)
            if (amplitude >= 32767) clipped++
            squares += value.toLong() * value
            if (continuous) {
                val delta = value - previous
                differences += delta.toLong() * delta
            }
            count++
        }

        fun summary(): String {
            val rms = if (count == 0) 0 else kotlin.math.sqrt(squares.toDouble() / count).toInt()
            // An adjacent-sample energy ratio can flag a timbre change only at the same rate.
            val delta = if (squares == 0L) 0L else minOf(1000L, differences * 250L / squares)
            return "pcmSamples=$count pcmPeak=$peak pcmRms=$rms pcmClipped=$clipped pcmDeltaPermille=$delta"
        }
    }

    private var startedBursts = 0
    private var lastSignalNs: Long? = null
    private var current: Burst? = null

    /** True when [pcm] starts a new reportable burst. */
    fun observe(pcm: ByteArray, channels: Int, maybeSignal: Boolean, nowNs: Long): Boolean {
        if (current == null && startedBursts >= maxBursts || channels !in 1..2) return false
        val audible = maybeSignal && hasSignal(pcm)
        val previousSignal = lastSignalNs
        if (audible) lastSignalNs = nowNs
        val start = audible && current == null &&
            (previousSignal == null || nowNs - previousSignal >= PROMPT_GAP_NS) &&
            startedBursts < maxBursts
        if (start) current = Burst(++startedBursts, nowNs)
        current?.add(pcm, channels)
        return start
    }

    fun sample(nowNs: Long, force: Boolean = false): Burst? {
        val burst = current ?: return null
        if (!force && nowNs - burst.startedNs < SAMPLE_WINDOW_NS) return null
        current = null
        return burst
    }

    companion object {
        private const val MAX_SAMPLES = 8192
        private const val SAMPLE_WINDOW_NS = 320_000_000L
        private const val PROMPT_GAP_NS = 500_000_000L
        private const val SIGNAL_FLOOR = 24

        private fun sample(bytes: ByteArray, offset: Int): Int =
            ((bytes[offset].toInt() and 255) or (bytes[offset + 1].toInt() shl 8)).toShort().toInt()

        private fun hasSignal(bytes: ByteArray): Boolean {
            for (offset in 0 until bytes.size - 1 step 2) {
                if (kotlin.math.abs(sample(bytes, offset)) > SIGNAL_FLOOR) return true
            }
            return false
        }
    }
}
