package local.headunit.diplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class SpeechRtpLossTest {
    @Test fun shortVerifiedPacketLossSurvivesBothRtpWrapsAndDifferentClockRates() {
        val loss = SpeechRtpLoss(48_000, 16_000)
        val firstTimestamp = Int.MAX_VALUE - 200
        val nextTimestamp = (firstTimestamp.toLong() + 640).toInt()
        loss.decoded(65535, firstTimestamp, 960, ms(100), 2)

        assertEquals(960, loss.missingFrames(1, 1, nextTimestamp, 960, ms(141), 2))
        assertEquals(0, loss.missingFrames(0, 1, nextTimestamp, 960, ms(141), 2))
        assertEquals(0, loss.missingFrames(1, 1, nextTimestamp, 960, ms(141), 3))
        assertEquals(0, loss.missingFrames(1, 1, nextTimestamp + 1, 960, ms(141), 2))
    }

    @Test fun leavesSparseRingbackContinuityAndResetAlone() {
        val loss = SpeechRtpLoss(48_000, 48_000)
        loss.decoded(20, 0, 960, ms(100), 1)
        assertEquals(0, loss.missingFrames(0, 21, 96_000, 960, ms(2_100), 1))
        assertEquals(0, loss.missingFrames(1, 22, 96_000, 960, ms(2_100), 1))
        assertEquals(0, loss.missingFrames(1, 22, 1_920, 960, ms(2_100), 1))
        loss.reset()
        assertEquals(0, loss.missingFrames(1, 22, 1_920, 960, ms(125), 1))
    }

    @Test fun rejectsLongOrVariableGapsButCanConcealTwoShortPackets() {
        val short = SpeechRtpLoss(48_000, 48_000)
        short.decoded(1, 0, 480, ms(50), 0)
        assertEquals(960, short.missingFrames(2, 4, 1_440, 480, ms(80), 0))
        assertEquals(0, short.missingFrames(2, 4, 1_440, 960, ms(80), 0))
        assertEquals(0, short.missingFrames(3, 5, 1_920, 480, ms(90), 0))

        val long = SpeechRtpLoss(48_000, 48_000)
        long.decoded(1, 0, 960, ms(50), 0)
        assertEquals(0, long.missingFrames(2, 4, 2_880, 960, ms(110), 0))
    }

    @Test fun speechPrefillWaitsForContiguousSequenceAndClockWithoutCountingDuplicates() {
        val order = Stream(16_000, speechPrefillRate = 48_000)
        order.offer(65535, -320)
        val first = checkNotNull(order.poll())
        order.offer(1, 320)
        order.offer(2, 640)
        order.offer(2, 640)
        assertEquals(960, order.prefill(first))
        order.offer(0, 0)
        assertEquals(4 * 960, order.prefill(first))
    }

    @Test fun earlyTimestampDiscontinuityAndNewSourceDoNotPretendToBePlayableReserve() {
        val order = Stream(48_000, speechPrefillRate = 48_000)
        order.offer(80, 0)
        val first = checkNotNull(order.poll())
        order.offer(81, 96_000)
        assertEquals(960, order.prefill(first))
        order.offer(1, 0, source = 2)
        assertEquals(0, order.prefill(first))
        assertEquals(96_000, order.poll()!!.sample)
        assertEquals(0L, order.order.generation)
        assertEquals(0, order.poll()!!.sample)
        assertEquals(1L, order.order.generation)
        assertEquals(0, order.order.skippedBeforePacket)
    }

    @Test fun skipMarkerOnlyAppliesToItsOwnDelivery() {
        val stream = Stream(48_000, speechPrefillRate = 48_000)
        stream.offer(20, 0)
        assertNotNull(stream.poll())
        stream.offer(22, 1_920)
        assertEquals(1_920, stream.poll(allowWait = false)!!.sample)
        assertEquals(1, stream.order.skippedBeforePacket)
        assertNull(stream.poll(allowWait = false))
        assertEquals(0, stream.order.skippedBeforePacket)
        stream.offer(23, 2_880)
        assertNotNull(stream.poll())
        assertEquals(0, stream.order.skippedBeforePacket)
    }

    @Test fun lpcmFadeKeepsChannelsDistinctAndDoesNotRepeatPriorPcm() {
        val pcm = SpeechPcmConcealment(8_000, 2)
        val last = byteArrayOf(0x10, 0x27, 0xf0.toByte(), 0xd8.toByte())
        pcm.remember(last)
        val inserted = pcm.fadeToSilence(160)
        assertEquals(160 * 4, inserted.size)
        assertEquals(9_750, sample(inserted, 0))
        assertEquals(-9_750, sample(inserted, 2))
        assertEquals(0, sample(inserted, 39 * 4))
        assertTrue(inserted.copyOfRange(40 * 4, inserted.size).all { it == 0.toByte() })

        val resumed = ByteArray(160 * 4) { last[it % 4] }
        pcm.fadeIn(resumed)
        assertEquals(625, sample(resumed, 0))
        assertEquals(-625, sample(resumed, 2))
        assertEquals(10_000, sample(resumed, 15 * 4))
        assertEquals(-10_000, sample(resumed, resumed.size - 2))
    }

    @Test fun existingConcentusDecoderSupportsExactPlcAndResumesSpeech() {
        val decoder = WirelessOpus.Decoder(48_000, 1)
        WirelessOpus.Encoder(48_000, 1).use { softwareEncoder ->
            val input = ByteArray(1920)
            fun packet(number: Int): ByteArray {
                for (index in 0 until 960) {
                    val value = (sin((number * 960 + index) * 0.047) * 6_000).toInt()
                    input[index * 2] = value.toByte()
                    input[index * 2 + 1] = (value shr 8).toByte()
                }
                return checkNotNull(softwareEncoder.encode(input))
            }
            repeat(4) { index ->
                val actual = packet(index)
                assertEquals(1920, decoder.decode(actual, 0, actual.size)!!.size)
            }
            packet(4) // Drop exactly one encoded 20-ms packet.
            val filled = checkNotNull(decoder.conceal(960))
            assertEquals(1_920, filled.size)
            assertTrue(filled.any { it != 0.toByte() })
            assertNull(decoder.conceal(961))
            assertNull(decoder.conceal(1920))
            val resumed = packet(5)
            assertEquals(1_920, decoder.decode(resumed, 0, resumed.size)!!.size)
        }
    }

    private class Stream(rate: Int, speechPrefillRate: Int) {
        private val queue = AudioInput()
        val order = RealtimeAudioOrder(queue, rate, 12, speechPrefillRate = speechPrefillRate)

        fun offer(sequence: Int, timestamp: Int, source: Int = 1) {
            val rtp = ByteArray(12)
            rtp[2] = (sequence shr 8).toByte()
            rtp[3] = sequence.toByte()
            rtp[11] = source.toByte()
            queue.offerOwned(rtp, timestamp, 960)
        }

        fun poll(allowWait: Boolean = true): AudioInput.Packet? = order.poll(0) { allowWait }
        fun prefill(first: AudioInput.Packet): Int = order.awaitPrefill(first, 6 * 960, 0)
    }

    private fun sample(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 255) or (bytes[offset + 1].toInt() shl 8)).toShort().toInt()

    private fun ms(value: Long) = value * 1_000_000L
}
