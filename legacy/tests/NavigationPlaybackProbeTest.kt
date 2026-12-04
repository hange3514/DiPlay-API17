package local.headunit.diplay

import org.junit.Assert.*
import org.junit.Test

class NavigationPlaybackProbeTest {
    @Test fun samplesEachPromptButNotContinuousPlayback() {
        val probe = NavigationPlaybackProbe(maxBursts = 2)
        val voice = pcm(280, -180, 180, -280)
        assertFalse(probe.observe(pcm(1, -1), 1, true, 0))
        assertTrue(probe.observe(voice, 1, true, 100_000_000))
        assertNull(probe.sample(350_000_000))
        assertFalse(probe.observe(voice, 1, true, 410_000_000))
        assertEquals(1, probe.sample(420_000_000)?.number)
        assertFalse(probe.observe(voice, 1, true, 850_000_000))
        assertTrue(probe.observe(voice, 1, true, 1_351_000_000))
        assertEquals(2, probe.sample(1_400_000_000, force = true)?.number)
        assertFalse(probe.observe(voice, 1, true, 3_000_000_000))
    }

    @Test fun stereoDoesNotConfuseChannelSeparationWithHighFrequency() {
        val probe = NavigationPlaybackProbe(1)
        assertTrue(probe.observe(pcm(1200, -1200, 1200, -1200, 1200, -1200), 2, true, 0))
        val measured = probe.sample(0, force = true)!!
        assertEquals("pcmSamples=6 pcmPeak=1200 pcmRms=1200 pcmClipped=0 pcmDeltaPermille=0", measured.summary())
    }

    @Test fun clipsAndCapsCollectedSamplesAcrossPackets() {
        val probe = NavigationPlaybackProbe(1)
        val voice = ByteArray(16_000)
        voice[1] = 0x80.toByte()
        assertTrue(probe.observe(voice, 1, true, 0))
        assertFalse(probe.observe(voice, 1, true, 160_000_000))
        val measured = probe.sample(320_000_000)!!
        assertEquals(8192, measured.count)
        assertEquals(32768, measured.peak)
        assertEquals(2, measured.clipped)
    }

    private fun pcm(vararg samples: Int): ByteArray {
        val out = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            out[i * 2] = samples[i].toByte()
            out[i * 2 + 1] = (samples[i] shr 8).toByte()
        }
        return out
    }
}
