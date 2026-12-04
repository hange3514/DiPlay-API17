package local.headunit.diplay

/** Conceal only a short packet hole that the sequencer actually declared missing. */
internal class SpeechRtpLoss(private val sampleRate: Int, private val clockRate: Int) {
    private var previousSequence = -1
    private var previousTimestamp = 0
    private var previousFrames = 0
    private var previousArrival = 0L
    private var previousGeneration = 0L

    init {
        require(sampleRate > 0 && clockRate > 0)
    }

    fun missingFrames(
        skippedPackets: Int, sequence: Int, timestamp: Int, frames: Int,
        arrivedNs: Long, generation: Long
    ): Int {
        if (skippedPackets !in 1..2 || previousSequence < 0 || generation != previousGeneration ||
            frames <= 0 || frames != previousFrames ||
            (sequence - previousSequence).toShort().toInt() != skippedPackets + 1) return 0

        // Confer with the sender timestamp as well as the sequence. A sparse prompt
        // or DTX pause does not add synthesized time to real speech.
        val arrivalDistance = arrivedNs - previousArrival
        if (arrivalDistance !in -30_000_000L..120_000_000L) return 0
        val missing = previousFrames.toLong() * skippedPackets
        if (missing * 1000L > sampleRate * 30L) return 0
        val expectedTicks = rtpTicks(previousFrames, sampleRate, clockRate)
        val actualTicks = (timestamp - previousTimestamp).toLong()
        if (expectedTicks <= 0 || actualTicks != expectedTicks * (skippedPackets + 1)) return 0
        return missing.toInt()
    }

    fun decoded(sequence: Int, timestamp: Int, frames: Int, arrivedNs: Long, generation: Long) {
        previousSequence = sequence and 0xffff
        previousTimestamp = timestamp
        previousFrames = frames
        previousArrival = arrivedNs
        previousGeneration = generation
    }

    fun reset() {
        previousSequence = -1
    }
}

/** Preserve complete decoded frames and smooth the edges of a missed LPCM packet. */
internal class SpeechPcmConcealment(private val sampleRate: Int, private val channels: Int) {
    private val frameBytes = channels * 2
    private val last = IntArray(channels)
    private var synthetic = ByteArray(0)

    init {
        require(sampleRate > 0 && channels in 1..2)
    }

    fun remember(pcm: ByteArray) {
        if (pcm.isEmpty() || pcm.size % frameBytes != 0) return
        val base = pcm.size - frameBytes
        for (channel in 0 until channels) last[channel] = sample(pcm, base + 2 * channel)
    }

    /** A short edge ramp then silence, with no repeated content. */
    fun fadeToSilence(frames: Int): ByteArray {
        require(frames in 1..(sampleRate * 30 / 1000))
        val bytes = frames * frameBytes
        if (synthetic.size != bytes) synthetic = ByteArray(bytes) else synthetic.fill(0)
        val fadeFrames = minOf(frames, (sampleRate * 5 / 1000).coerceAtLeast(1))
        for (frame in 0 until fadeFrames) {
            for (channel in 0 until channels) {
                val value = last[channel] * (fadeFrames - frame - 1) / fadeFrames
                setSample(synthetic, frame * frameBytes + 2 * channel, value)
            }
        }
        return synthetic
    }

    fun fadeIn(pcm: ByteArray) {
        val fadeFrames = minOf(pcm.size / frameBytes, (sampleRate * 2 / 1000).coerceAtLeast(1))
        for (frame in 0 until fadeFrames) {
            for (channel in 0 until channels) {
                val at = frame * frameBytes + 2 * channel
                setSample(pcm, at, sample(pcm, at) * (frame + 1) / fadeFrames)
            }
        }
    }

    private fun sample(pcm: ByteArray, at: Int): Int =
        ((pcm[at].toInt() and 255) or (pcm[at + 1].toInt() shl 8)).toShort().toInt()

    private fun setSample(pcm: ByteArray, at: Int, value: Int) {
        pcm[at] = value.toByte()
        pcm[at + 1] = (value shr 8).toByte()
    }
}

/** Packet and AudioTrack clocks can differ, including Opus clock negotiation. */
internal fun rtpTicks(frames: Int, sampleRate: Int, clockRate: Int): Long {
    val numerator = frames.toLong() * clockRate
    return if (frames > 0 && numerator % sampleRate == 0L) numerator / sampleRate else 0L
}
