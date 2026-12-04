package local.headunit.diplay

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** Applies a manual offset to decoded call PCM on its existing output route. */
internal class CallDownlinkGain(sampleRate: Int, private val channels: Int) {
    private val frameBytes = channels * 2
    private val rampFrames = (sampleRate / 100).coerceAtLeast(1)
    private var applied = Float.NaN
    private var offsetDb = DEFAULT_DB
    private var limitedBlocks = 0

    init {
        require(sampleRate > 0 && channels > 0)
    }

    fun apply(pcm: ByteArray, gainDb: Int) {
        if (pcm.isEmpty() || pcm.size % frameBytes != 0) return
        offsetDb = gainDb.coerceIn(MIN_DB, MAX_DB)
        val requested = scales[offsetDb - MIN_DB]
        val previous = if (applied.isNaN()) requested else applied
        if (previous == 1f && requested == 1f) {
            applied = 1f
            return
        }

        val limit = if (maxOf(previous, requested) > 1f) {
            var peak = 0
            for (index in pcm.indices step 2) peak = maxOf(peak, abs(sample(pcm, index)))
            (PEAK_HEADROOM / peak.coerceAtLeast(1)).coerceAtLeast(1f)
        } else {
            1f
        }
        if (requested > limit) limitedBlocks++
        val start = minOf(previous, limit)
        val target = minOf(requested, limit)
        applied = target
        if (start == 1f && target == 1f) return

        // Use the same gain for all channels. Reduce immediately for peaks, and ramp
        // a saved adjustment or release from peak protection over at most 10 ms.
        val frames = pcm.size / frameBytes
        val ramp = minOf(frames, rampFrames)
        val step = (target - start) / ramp
        for (frame in 0 until frames) {
            val scale = if (frame < ramp) start + step * (frame + 1) else target
            val base = frame * frameBytes
            for (index in base until base + frameBytes step 2) {
                val value = (sample(pcm, index) * scale).roundToInt().coerceIn(-32768, 32767)
                pcm[index] = value.toByte()
                pcm[index + 1] = (value shr 8).toByte()
            }
        }
    }

    fun summary(): String {
        val percent = if (applied.isNaN()) 100 else (applied * 100f).roundToInt()
        return "callGainOffsetDb=$offsetDb callGainAppliedPercent=$percent callGainLimitedBlocks=$limitedBlocks"
    }

    private fun sample(pcm: ByteArray, offset: Int): Int =
        ((pcm[offset].toInt() and 255) or (pcm[offset + 1].toInt() shl 8)).toShort().toInt()

    companion object {
        const val MIN_DB = -12
        const val MAX_DB = 12
        const val DEFAULT_DB = 0
        private const val PEAK_HEADROOM = 29490f
        private val scales = FloatArray(MAX_DB - MIN_DB + 1) {
            10.0.pow((it + MIN_DB) / 20.0).toFloat()
        }
    }
}

