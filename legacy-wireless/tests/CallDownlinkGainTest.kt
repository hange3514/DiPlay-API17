package local.headunit.diplay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CallDownlinkGainTest {
    @Test fun zeroDbPreservesTheOriginalPcm() {
        val gain = CallDownlinkGain(48000, 2)
        val pcm = pcm(960, 167)
        putSample(pcm, 1, -32768)
        putSample(pcm, 2, 32767)
        val original = pcm.copyOf()

        gain.apply(pcm, CallDownlinkGain.DEFAULT_DB)

        assertArrayEquals(original, pcm)
        assertTrue(gain.summary().contains("callGainAppliedPercent=100"))
    }

    @Test fun signedDecibelsScaleQuietPcmLinearly() {
        val levels = listOf(-12 to 251, -6 to 501, -1 to 891, 1 to 1122, 6 to 1995, 12 to 3981)
        for ((offset, target) in levels) {
            val gain = CallDownlinkGain(32000, 1)
            val pcm = pcm(640, 1000)
            putSample(pcm, 0, -1000)

            gain.apply(pcm, offset)

            assertEquals(target, sample(pcm, 639))
            assertTrue(sample(pcm, 0) in -target - 1..-target + 1)
            assertTrue(gain.summary().contains("callGainOffsetDb=$offset"))
        }
    }

    @Test fun gainIsClampedToTheSliderLimits() {
        val low = pcm(640, 1000)
        val high = pcm(640, 1000)
        CallDownlinkGain(32000, 1).apply(low, Int.MIN_VALUE)
        CallDownlinkGain(32000, 1).apply(high, Int.MAX_VALUE)

        assertEquals(251, sample(low, 639))
        assertEquals(3981, sample(high, 639))
    }

    @Test fun highPeaksLimitBothStereoChannelsTogether() {
        val gain = CallDownlinkGain(48000, 2)
        val pcm = pcm(960, 900)
        putSample(pcm, 25, -24000)

        gain.apply(pcm, 12)

        assertEquals(sample(pcm, 0), sample(pcm, 1))
        assertTrue(sample(pcm, 0) in 1105..1107)
        assertTrue(sample(pcm, 25) in -29490..-29489)
        assertTrue(gain.summary().contains("callGainLimitedBlocks=1"))
    }

    @Test fun fullScaleSamplesRemainIntactWhenAnOffsetCannotBeApplied() {
        val gain = CallDownlinkGain(32000, 1)
        gain.apply(pcm(640, 1000), 12)
        val pcm = pcm(640, 1000)
        putSample(pcm, 13, -32768)
        putSample(pcm, 300, 32767)
        val original = pcm.copyOf()

        gain.apply(pcm, 12)

        assertArrayEquals(original, pcm)
    }

    @Test fun savedGainChangesRampAndReturnToUnity() {
        val gain = CallDownlinkGain(32000, 1)
        gain.apply(pcm(640, 1000), 0)
        val raised = pcm(640, 1000)
        gain.apply(raised, 6)
        assertTrue(sample(raised, 0) in 1001..1100)
        assertEquals(1995, sample(raised, 319))
        assertEquals(1995, sample(raised, 639))

        val restored = pcm(640, 1000)
        gain.apply(restored, 0)
        assertTrue(sample(restored, 0) in 1900..1994)
        assertEquals(1000, sample(restored, 319))
        assertEquals(1000, sample(restored, 639))
        val neutral = pcm(640, 1000)
        gain.apply(neutral, 0)
        assertArrayEquals(pcm(640, 1000), neutral)
    }

    @Test fun incompleteStereoFramesAreLeftAlone() {
        val gain = CallDownlinkGain(48000, 2)
        val pcm = pcm(3, 1000)
        val original = pcm.copyOf()

        gain.apply(pcm, 12)

        assertArrayEquals(original, pcm)
    }

    private fun pcm(samples: Int, value: Int): ByteArray =
        ByteArray(samples * 2).also { bytes ->
            repeat(samples) { putSample(bytes, it, value) }
        }

    private fun putSample(bytes: ByteArray, index: Int, value: Int) {
        bytes[index * 2] = value.toByte()
        bytes[index * 2 + 1] = (value shr 8).toByte()
    }

    private fun sample(bytes: ByteArray, index: Int): Int =
        ((bytes[index * 2].toInt() and 255) or (bytes[index * 2 + 1].toInt() shl 8)).toShort().toInt()
}
