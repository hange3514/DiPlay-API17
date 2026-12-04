package local.headunit.diplay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CallDownlinkGainTest {
    @Test fun zeroDbPreservesAllPcmSamples() {
        val expected = pcm(-32768, -500, 0, 501, 32767)
        val input = expected.copyOf()
        CallDownlinkGain(32000, 1).apply(input, 0)
        assertArrayEquals(expected, input)
    }

    @Test fun positiveOffsetUsesDecibelAmplitudeRatio() {
        val gain = CallDownlinkGain(32000, 1)
        val input = pcm(1000, -1000, 0)
        gain.apply(input, 6)
        assertArrayEquals(pcm(1995, -1995, 0), input)
    }

    @Test fun negativeOffsetAlsoReducesFullScaleSamples() {
        val input = pcm(-32768, 32767)
        CallDownlinkGain(32000, 1).apply(input, -6)
        assertArrayEquals(pcm(-16423, 16422), input)
    }

    @Test fun positiveOffsetProtectsPeaksAcrossBothChannels() {
        val input = pcm(16000, -8000, 12000, -6000)
        val gain = CallDownlinkGain(48000, 2)
        gain.apply(input, 12)
        assertArrayEquals(pcm(29490, -14745, 22118, -11059), input)
        assertTrue(gain.summary().contains("callGainLimitedBlocks=1"))
    }

    @Test fun doesNotReduceAnAlreadyNearFullScaleUnboostedBlock() {
        val original = pcm(-32768, 32100)
        val input = original.copyOf()
        CallDownlinkGain(32000, 1).apply(input, 12)
        assertArrayEquals(original, input)
    }

    @Test fun updatedOffsetCompletesItsRampWithinTenMilliseconds() {
        val gain = CallDownlinkGain(32000, 1)
        gain.apply(pcm(1000), 0)
        val input = pcm(*IntArray(640) { 1000 })
        gain.apply(input, 6)
        assertTrue(sample(input, 0) in 1001..1010)
        assertEquals(1995, sample(input, 319))
        assertEquals(1995, sample(input, 639))
        val reset = pcm(*IntArray(640) { 1000 })
        gain.apply(reset, 0)
        assertEquals(1000, sample(reset, 319))
        assertEquals(1000, sample(reset, 639))
        val next = pcm(-32768, 200, 32767)
        val expected = next.copyOf()
        gain.apply(next, 0)
        assertArrayEquals(expected, next)
    }

    @Test fun boundsTheOffsetAndPreservesIncompleteFrames() {
        val input = pcm(1000)
        CallDownlinkGain(32000, 1).apply(input, Int.MAX_VALUE)
        assertEquals(3981, sample(input, 0))
        val oddStereo = pcm(100, 200, 300)
        val expected = oddStereo.copyOf()
        CallDownlinkGain(32000, 2).apply(oddStereo, -12)
        assertArrayEquals(expected, oddStereo)
    }

    private fun pcm(vararg samples: Int): ByteArray = ByteArray(samples.size * 2) { index ->
        (samples[index / 2] shr ((index % 2) * 8)).toByte()
    }

    private fun sample(pcm: ByteArray, index: Int): Int =
        ((pcm[index * 2].toInt() and 255) or (pcm[index * 2 + 1].toInt() shl 8)).toShort().toInt()
}

