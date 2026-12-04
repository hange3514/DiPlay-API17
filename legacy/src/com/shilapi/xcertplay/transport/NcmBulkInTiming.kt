package com.shilapi.xcertplay.transport

/** Low-overhead USB transfer timing. Callers serialize reads and snapshots. */
internal class NcmBulkInTiming {
    data class Sample(
        val windowMs: Long,
        val calls: Int,
        val positiveReads: Int,
        val bytes: Long,
        val timeouts: Int,
        val emptyReads: Int,
        val errors: Int,
        val maxReadUs: Long,
        val maxGapMs: Long,
        val silenceAtEndMs: Long,
        val ended: Boolean,
    ) {
        fun diagnostic(): String =
            "ncm_bulk_in eventType=video_usb_window windowMs=$windowMs usbReadCalls=$calls " +
                "usbPositiveReads=$positiveReads usbBytes=$bytes usbTimeouts=$timeouts " +
                "usbEmptyReads=$emptyReads usbErrors=$errors usbReadMaxUs=$maxReadUs " +
                "usbGapMaxMs=$maxGapMs usbSilenceAtEndMs=$silenceAtEndMs ended=$ended"
    }

    private var started = false
    private var windowStartNs = 0L
    private var lastReadNs = 0L
    private var lastPositiveNs = 0L
    private var hasPositiveRead = false
    private var calls = 0
    private var positiveReads = 0
    private var bytes = 0L
    private var timeouts = 0
    private var emptyReads = 0
    private var errors = 0
    private var maxReadNs = 0L
    private var maxGapNs = 0L

    fun observe(startNs: Long, completedNs: Long, result: Int) {
        if (!started) {
            started = true
            windowStartNs = startNs
            lastPositiveNs = startNs
        }
        lastReadNs = completedNs
        calls++
        maxReadNs = maxOf(maxReadNs, completedNs - startNs)
        when {
            result > 0 -> {
                positiveReads++
                bytes += result
                if (hasPositiveRead) maxGapNs = maxOf(maxGapNs, completedNs - lastPositiveNs)
                lastPositiveNs = completedNs
                hasPositiveRead = true
            }
            result == 0 -> emptyReads++
            result == -110 -> timeouts++ // USBDEVFS_BULK returned -ETIMEDOUT.
            else -> errors++
        }
    }

    fun take(ended: Boolean = false): Sample? {
        val durationNs = lastReadNs - windowStartNs
        if (calls == 0 || (!ended && errors == 0 && durationNs < WINDOW_NS)) return null
        val sample = Sample(
            durationNs / NANOS_PER_MILLISECOND, calls, positiveReads, bytes, timeouts,
            emptyReads, errors, maxReadNs / 1_000L, maxGapNs / NANOS_PER_MILLISECOND,
            (lastReadNs - lastPositiveNs) / NANOS_PER_MILLISECOND, ended,
        )
        windowStartNs = lastReadNs
        calls = 0
        positiveReads = 0
        bytes = 0
        timeouts = 0
        emptyReads = 0
        errors = 0
        maxReadNs = 0
        maxGapNs = 0
        return sample
    }

    companion object {
        private const val NANOS_PER_MILLISECOND = 1_000_000L
        private const val WINDOW_NS = 5_000_000_000L
    }
}
