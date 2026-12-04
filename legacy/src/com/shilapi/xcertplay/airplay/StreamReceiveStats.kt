package com.shilapi.xcertplay.airplay

/** Receive-thread timing only: no payloads, endpoint addresses, or route data. */
internal class StreamReceiveStats(
    private val label: String,
    private val report: (String) -> Unit,
    private val video: Boolean = false,
    private val nowNs: () -> Long = System::nanoTime,
) {
    private var windowStart = nowNs()
    private var readStart = windowStart
    private var processingStart = windowStart
    private var packets = 0
    private var bytes = 0L
    private var maxReadNs = 0L
    private var readsOver250Ms = 0
    private var seqGapAfterReadOver250Ms = 0
    private var seqMissingAfterReadOver250Ms = 0
    private var lastReceivedNs = 0L
    private var maxInterArrivalNs = 0L
    private var maxProcessNs = 0L
    private var lastTimestamp: Int? = null
    private var nextSequence: Int? = null
    private var forwardGapPackets = 0
    private var sequenceGapEvents = 0
    private var maxSequenceGap = 0
    private var lastSequenceGap = "none"
    private var lastSequenceGapAtMs = -1L
    private var lateOrDuplicate = 0
    private var decryptSamples = 0
    private var decryptBytes = 0L
    private var decryptSumNs = 0L
    private var maxDecryptNs = 0L
    private var decryptOver33Ms = 0
    private var headerReceivedNs = 0L
    private var videoHeaderMaxNs = 0L
    private var videoBodyMaxNs = 0L
    private var videoFrames = 0
    private var lastVideoSenderNs = 0L
    private var lastVideoArrivalNs = 0L
    private var senderGapSamples = 0
    private var senderGapMaxNs = 0L
    private var arrivalGapMaxNs = 0L
    private var deliveryJitterMaxNs = 0L
    private var regularSenderPairs = 0
    private var regularArrivalOver100Ms = 0
    private var regularDeliveryJitterMaxNs = 0L

    fun reading() { readStart = nowNs() }

    fun videoHeaderReceived() {
        headerReceivedNs = nowNs()
        videoHeaderMaxNs = maxOf(videoHeaderMaxNs, headerReceivedNs - readStart)
    }

    fun videoFrame(senderNs: Long, arrivalNs: Long) {
        videoFrames++
        if (lastVideoArrivalNs != 0L && arrivalNs >= lastVideoArrivalNs) {
            val arrivalGap = arrivalNs - lastVideoArrivalNs
            arrivalGapMaxNs = maxOf(arrivalGapMaxNs, arrivalGap)
            if (lastVideoSenderNs > 0L && senderNs > lastVideoSenderNs) {
                val senderGap = senderNs - lastVideoSenderNs
                senderGapSamples++
                senderGapMaxNs = maxOf(senderGapMaxNs, senderGap)
                // Compare deltas only. Sender and receiver use different clocks.
                val jitter = kotlin.math.abs(arrivalGap - senderGap)
                deliveryJitterMaxNs = maxOf(deliveryJitterMaxNs, jitter)
                if (senderGap <= 80_000_000L) {
                    regularSenderPairs++
                    if (arrivalGap >= 100_000_000L) regularArrivalOver100Ms++
                    regularDeliveryJitterMaxNs = maxOf(regularDeliveryJitterMaxNs, jitter)
                }
            }
        }
        lastVideoArrivalNs = arrivalNs
        lastVideoSenderNs = senderNs
    }

    fun received(size: Int, sequence: Int? = null, timestamp: Int? = null) {
        processingStart = nowNs()
        val readNs = processingStart - readStart
        if (video && headerReceivedNs != 0L) {
            videoBodyMaxNs = maxOf(videoBodyMaxNs, processingStart - headerReceivedNs)
            headerReceivedNs = 0L
        }
        maxReadNs = maxOf(maxReadNs, readNs)
        if (readNs >= LONG_READ_NS) readsOver250Ms++
        if (lastReceivedNs != 0L) {
            maxInterArrivalNs = maxOf(maxInterArrivalNs, processingStart - lastReceivedNs)
        }
        lastReceivedNs = processingStart
        packets++
        bytes += size
        if (sequence != null) {
            val expected = nextSequence
            val delta = if (expected == null) 0 else (sequence - expected) and 0xffff
            if (delta < 0x8000) {
                forwardGapPackets += delta
                if (delta > 0) {
                    sequenceGapEvents++
                    if (readNs >= LONG_READ_NS) {
                        seqGapAfterReadOver250Ms++
                        seqMissingAfterReadOver250Ms += delta
                    }
                    maxSequenceGap = maxOf(maxSequenceGap, delta)
                    lastSequenceGap = "expected=$expected received=$sequence missing=$delta " +
                        "previousRtpTs=${lastTimestamp?.toUnsignedLong() ?: "unknown"} " +
                        "receivedRtpTs=${timestamp?.toUnsignedLong() ?: "unknown"}"
                    lastSequenceGapAtMs = (processingStart - windowStart) / 1_000_000L
                }
                nextSequence = (sequence + 1) and 0xffff
            } else lateOrDuplicate++
        }
        if (timestamp != null) lastTimestamp = timestamp
    }

    /** One payload opened in [durationNs]; reported only for streams that call it. */
    fun decrypted(durationNs: Long, size: Int) {
        decryptSamples++
        decryptBytes += size
        decryptSumNs += durationNs
        maxDecryptNs = maxOf(maxDecryptNs, durationNs)
        if (video && durationNs >= 33_000_000L) decryptOver33Ms++
    }

    fun processed() {
        maxProcessNs = maxOf(maxProcessNs, nowNs() - processingStart)
        flush()
    }

    fun flush(ended: Boolean = false) {
        val now = nowNs()
        val durationNs = (now - windowStart).coerceAtLeast(0)
        if (!ended && durationNs < 5_000_000_000L) return
        runCatching { report("Receive: $label packets=$packets bytes=$bytes readMaxMs=${maxReadNs / 1_000_000} " +
            "processMaxUs=${maxProcessNs / 1000} seqForwardGaps=$forwardGapPackets " +
            "lateOrDuplicate=$lateOrDuplicate interArrivalMaxMs=${maxInterArrivalNs / 1_000_000} " +
            "seqGapEvents=$sequenceGapEvents seqGapMax=$maxSequenceGap " +
            "seqGapLast=[$lastSequenceGap] seqGapAtMs=$lastSequenceGapAtMs ended=$ended " +
            "windowMs=${durationNs / 1_000_000} " +
            "readsOver250Ms=$readsOver250Ms seqGapAfterReadOver250Ms=$seqGapAfterReadOver250Ms " +
            "seqMissingAfterReadOver250Ms=$seqMissingAfterReadOver250Ms" + decryptSummary() +
            if (video) videoSummary(durationNs) else "") }
        windowStart = now
        decryptSamples = 0
        decryptBytes = 0
        decryptSumNs = 0
        maxDecryptNs = 0
        decryptOver33Ms = 0
        packets = 0
        bytes = 0
        maxReadNs = 0
        readsOver250Ms = 0
        seqGapAfterReadOver250Ms = 0
        seqMissingAfterReadOver250Ms = 0
        maxInterArrivalNs = 0
        maxProcessNs = 0
        forwardGapPackets = 0
        sequenceGapEvents = 0
        maxSequenceGap = 0
        lastSequenceGap = "none"
        lastSequenceGapAtMs = -1L
        lateOrDuplicate = 0
        videoHeaderMaxNs = 0L
        videoBodyMaxNs = 0L
        videoFrames = 0
        senderGapSamples = 0
        senderGapMaxNs = 0L
        arrivalGapMaxNs = 0L
        deliveryJitterMaxNs = 0L
        regularSenderPairs = 0
        regularArrivalOver100Ms = 0
        regularDeliveryJitterMaxNs = 0L
    }

    private fun Int.toUnsignedLong(): Long = toLong() and 0xffff_ffffL

    private fun decryptSummary(): String {
        if (decryptSamples == 0) return ""
        val mbPerSecond = if (decryptSumNs == 0L) 0L else decryptBytes * 1_000L / decryptSumNs
        return " decryptAvgUs=${decryptSumNs / decryptSamples / 1000} decryptMaxUs=${maxDecryptNs / 1000} " +
            "decryptMBps=$mbPerSecond"
    }

    private fun videoSummary(durationNs: Long): String {
        val fpsMilli = videoFrames * 1_000_000_000_000L / durationNs.coerceAtLeast(1L)
        return " receivedFrames=$videoFrames receivedFpsMilli=$fpsMilli senderGapSamples=$senderGapSamples" +
            " senderGapMaxMs=${senderGapMaxNs / 1_000_000} arrivalGapMaxMs=${arrivalGapMaxNs / 1_000_000}" +
            " deliveryJitterMaxMs=${deliveryJitterMaxNs / 1_000_000}" +
            " headerReadMaxMs=${videoHeaderMaxNs / 1_000_000} bodyReadMaxMs=${videoBodyMaxNs / 1_000_000}" +
            " regularSenderPairs=$regularSenderPairs regularArrivalOver100Ms=$regularArrivalOver100Ms" +
            " regularDeliveryJitterMaxMs=${regularDeliveryJitterMaxNs / 1_000_000}" +
            " decryptSamples=$decryptSamples decryptOver33Ms=$decryptOver33Ms"
    }

    private companion object { const val LONG_READ_NS = 250_000_000L }

}
