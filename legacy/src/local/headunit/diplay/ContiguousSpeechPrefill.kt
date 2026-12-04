package local.headunit.diplay

/** Count only speech that can immediately follow the first packet without a hole. */
internal class ContiguousSpeechPrefill(private val sampleRate: Int, private val clockRate: Int) {
    // 32 packets cover 80ms at Opus's shortest 2.5ms frame duration. Speech
    // requests at most 48ms and the existing time budget still applies.
    private val timestamps = IntArray(32)
    private val sizes = IntArray(timestamps.size)

    fun reset() {
        sizes.fill(0)
    }

    fun offer(distance: Int, timestamp: Int, frames: Int) {
        if (distance in sizes.indices && sizes[distance] == 0 && frames > 0) {
            timestamps[distance] = timestamp
            sizes[distance] = frames
        }
    }

    fun result(firstTimestamp: Int, firstFrames: Int): Int {
        var next = rtpTicks(firstFrames, sampleRate, clockRate)
        var frames = firstFrames.coerceAtLeast(0)
        if (next <= 0) return frames
        for (index in sizes.indices) {
            val size = sizes[index]
            if (size == 0 || (timestamps[index] - firstTimestamp).toLong() != next) break
            val ticks = rtpTicks(size, sampleRate, clockRate)
            if (ticks <= 0) break
            frames += size
            next += ticks
        }
        return frames
    }
}
