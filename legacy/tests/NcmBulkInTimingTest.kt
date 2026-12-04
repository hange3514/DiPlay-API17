package com.shilapi.xcertplay.transport

import org.junit.Assert.*
import org.junit.Test

class NcmBulkInTimingTest {
    @Test fun classifiesTransferResultsAndKeepsWindowDuration() {
        val timing = NcmBulkInTiming()
        read(timing, 0, 3, 512)
        read(timing, 3, 503, -110)
        read(timing, 503, 505, 0)
        assertNull(timing.take())
        read(timing, 4998, 5001, 2048)

        val window = requireNotNull(timing.take())
        assertEquals(5001L, window.windowMs)
        assertEquals(4, window.calls)
        assertEquals(2, window.positiveReads)
        assertEquals(2560L, window.bytes)
        assertEquals(1, window.timeouts)
        assertEquals(1, window.emptyReads)
        assertEquals(0, window.errors)
        assertEquals(500_000L, window.maxReadUs)
        assertEquals(4998L, window.maxGapMs)
        assertEquals(0L, window.silenceAtEndMs)
        assertTrue(window.diagnostic().startsWith("ncm_bulk_in eventType=video_usb_window "))
        assertNull(timing.take())
    }

    @Test fun retainsArrivalHistoryAcrossAWindowWithoutTraffic() {
        val timing = NcmBulkInTiming()
        read(timing, 0, 4, 128)
        for (start in 4..4504 step 500) read(timing, start, start + 500, -110)
        assertEquals(5000L, requireNotNull(timing.take()).silenceAtEndMs)
        read(timing, 5004, 5010, 256)

        val final = requireNotNull(timing.take(ended = true))
        assertEquals(6L, final.windowMs)
        assertEquals(5006L, final.maxGapMs)
        assertTrue(final.ended)
        assertNull(timing.take(ended = true))
    }

    @Test fun reportsFatalReadInAnOtherwiseIncompleteWindow() {
        val timing = NcmBulkInTiming()
        read(timing, 50, 70, -19)
        val window = requireNotNull(timing.take())
        assertEquals(1, window.errors)
        assertEquals(0, window.timeouts)
        assertEquals(20L, window.silenceAtEndMs)
        assertEquals(0L, window.maxGapMs)
    }

    private fun read(timing: NcmBulkInTiming, startMs: Int, endMs: Int, result: Int) {
        timing.observe(startMs * 1_000_000L, endMs * 1_000_000L, result)
    }
}
