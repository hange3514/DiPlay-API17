package local.headunit.diplay

import com.shilapi.xcertplay.airplay.ScreenStartup
import com.shilapi.xcertplay.airplay.ScreenStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenStartupTraceTest {
    @Test fun startupAnchorsDistinguishTcpConfigAndFirstNonemptyFrame() {
        val address = InetAddress.getLoopbackAddress()
        val events = CopyOnWriteArrayList<Pair<ScreenStartup, Long>>()
        val frames = CountDownLatch(2)
        val stream = ScreenStream(ByteArray(32), bindAddress = address, onStartup = { stage, stamp ->
            events.add(stage to stamp)
        })
        try {
            val port = stream.listen(object : ScreenStream.Listener {
                override fun onFrame(naluBytes: ByteArray) {
                    if (naluBytes.isNotEmpty()) frames.countDown()
                }
            })
            assertEquals(listOf(ScreenStartup.LISTENING), events.map { it.first })
            Socket(address, port).use { peer ->
                val out = peer.getOutputStream()
                out.sendMessage(0, ByteArray(0))
                repeat(2) { out.sendMessage(1, byteArrayOf(1, 100, 0, 40)) }
                repeat(2) { out.sendMessage(0, byteArrayOf(0, 0, 0, 1, 0x65)) }
                out.flush()
                assertTrue(frames.await(2, TimeUnit.SECONDS))
            }
            assertEquals(
                listOf(
                    ScreenStartup.LISTENING,
                    ScreenStartup.TCP_ACCEPTED,
                    ScreenStartup.CONFIG,
                    ScreenStartup.FIRST_BODY,
                    ScreenStartup.FIRST_PAYLOAD,
                ),
                events.map { it.first },
            )
            assertTrue(events.zipWithNext().all { (before, after) -> before.second <= after.second })
        } finally {
            stream.close()
        }
    }

    private fun OutputStream.sendMessage(opcode: Int, body: ByteArray) {
        val header = ByteArray(128)
        repeat(4) { index -> header[index] = (body.size ushr (8 * index)).toByte() }
        header[4] = opcode.toByte()
        write(header)
        write(body)
    }
}
