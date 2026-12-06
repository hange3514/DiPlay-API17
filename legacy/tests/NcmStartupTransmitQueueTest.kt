package local.headunit.diplay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NcmStartupTransmitQueueTest {
    @Test fun multicastReportsDoNotHideSolicitationDuringAuthentication() {
        val gate = NcmStartupGate()
        val queue = NcmStartupTransmitQueue()
        val firstReport = ipv6Frame(0, 86, 1)
        val secondReport = ipv6Frame(0, 86, 2)
        val tcp = ipv6Frame(6, 74, 3)
        val udp = ipv6Frame(17, 62, 4)
        val routerSolicitation = solicitation(5)

        gate.startWarmup()
        for (frame in listOf(firstReport, secondReport, tcp, udp)) {
            assertEquals(NcmStartupTransmitQueue.Action.Hold, queue.acceptNative(frame, frame.size, gate.isReady()))
            assertNull(queue.pollReady(gate.isReady()))
            assertTrue(queue.canReadForWarmup)
        }
        assertEquals(
            NcmStartupTransmitQueue.Action.Warmup("router_solicitation"),
            queue.acceptNative(routerSolicitation, routerSolicitation.size, gate.isReady()),
        )
        assertFalse(queue.canReadForWarmup)
        gate.start()
        for (frame in listOf(firstReport, secondReport, tcp, udp)) {
            assertArrayEquals(frame, queue.pollReady(gate.isReady()))
        }
        assertNull(queue.pollReady(gate.isReady()))
    }

    @Test fun failedWarmupIsRetainedAndAConcurrentGateOpenPreservesFifo() {
        val gate = NcmStartupGate()
        val queue = NcmStartupTransmitQueue()
        val report = ipv6Frame(0, 86, 1)
        val ndp = solicitation(2)
        val tcp = ipv6Frame(6, 74, 3)
        queue.acceptNative(report, report.size, gate.isReady())
        assertEquals(
            NcmStartupTransmitQueue.Action.Warmup("router_solicitation"),
            queue.acceptNative(ndp, ndp.size, gate.isReady()),
        )
        queue.defer(ndp, ndp.size)

        // NCM may already be waiting for output when the control-channel gate opens.
        gate.start()
        assertEquals(NcmStartupTransmitQueue.Action.Hold, queue.acceptNative(tcp, tcp.size, gate.isReady()))
        assertArrayEquals(report, queue.pollReady(gate.isReady()))
        assertArrayEquals(ndp, queue.pollReady(gate.isReady()))
        queue.retryFirst(ndp, ndp.size)
        assertArrayEquals(ndp, queue.pollReady(gate.isReady()))
        assertArrayEquals(tcp, queue.pollReady(gate.isReady()))
        assertNull(queue.pollReady(gate.isReady()))
        assertEquals(NcmStartupTransmitQueue.Action.Send, queue.acceptNative(tcp, tcp.size, gate.isReady()))
    }

    @Test fun gateOpensWhileCheckingForMoreNativePackets() {
        val gate = NcmStartupGate()
        val queue = NcmStartupTransmitQueue()
        val report = ipv6Frame(0, 86, 1)
        gate.startWarmup()
        queue.acceptNative(report, report.size, gate.isReady())

        val count = queue.readNative(gate.isReady(), 250, gate) { timeoutMillis ->
            assertEquals("The deferred head must not be held behind a native wait", 0, timeoutMillis)
            gate.start()
            0
        }
        assertEquals(0, count)
        assertArrayEquals(report, queue.pollReady(gate.isReady()))
    }

    @Test fun emptyAndSteadyQueuesKeepTheRegularNativePoll() {
        val gate = NcmStartupGate()
        val queue = NcmStartupTransmitQueue()
        gate.startWarmup()
        for (ready in listOf(false, true)) {
            if (ready) gate.start()
            assertEquals(9, queue.readNative(gate.isReady(), 250, gate) { timeoutMillis ->
                assertEquals(250, timeoutMillis)
                9
            })
        }
    }

    @Test fun scanIsBoundedAndClosingDoesNotReleaseQueuedFrames() {
        val gate = NcmStartupGate()
        val queue = NcmStartupTransmitQueue()
        for (marker in 1..8) {
            assertTrue(queue.canReadForWarmup)
            val frame = ipv6Frame(0, 86, marker)
            assertEquals(NcmStartupTransmitQueue.Action.Hold, queue.acceptNative(frame, frame.size, gate.isReady()))
        }
        assertFalse(queue.canReadForWarmup)
        gate.close()
        assertFalse(gate.awaitReady())
        assertFalse(gate.awaitReady(250))
        assertNull(queue.pollReady(gate.isReady()))
    }

    private fun solicitation(marker: Int): ByteArray = ipv6Frame(58, 70, marker).apply {
        this[54] = 133.toByte()
    }

    private fun ipv6Frame(nextHeader: Int, size: Int, marker: Int): ByteArray = ByteArray(size).apply {
        this[0] = marker.toByte()
        this[12] = 0x86.toByte()
        this[13] = 0xdd.toByte()
        this[14] = 0x60
        this[19] = (size - 54).toByte()
        this[20] = nextHeader.toByte()
    }
}
