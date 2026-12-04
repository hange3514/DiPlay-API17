package com.shilapi.xcertplay.airplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationSoundOfferTest {
    @Test fun widebandChangesOnlyOrdinarySpokenOutputOffers() {
        val config = AirPlayConfig(
            "Test", "02:00:00:00:00:01", "02:00:00:00:00:01", "320.20",
            AirPlayDisplayConfig(1024, 600), microphone = true, mainBufferedAudio = true,
        )
        val compatible = AirPlayInfoPlist.build(config)["audioFormats"] as List<*>
        val wideband = AirPlayInfoPlist.build(config.copy(speechWithout8And16Khz = true))["audioFormats"] as List<*>
        assertEquals(compatible.size, wideband.size)
        val changed = mutableSetOf<Pair<Any?, Any?>>()
        for ((beforeRaw, afterRaw) in compatible.zip(wideband)) {
            val before = beforeRaw as Map<*, *>
            val after = afterRaw as Map<*, *>
            if (before != after) {
                changed.add(before["type"] to before["audioType"])
                val oldMask = before["audioOutputFormats"] as Int
                val newMask = after["audioOutputFormats"] as Int
                assertEquals(0x3c, oldMask xor newMask)
                assertEquals(0, newMask and 0x3c)
                assertTrue(newMask and 0x40 != 0)
                assertEquals(before - "audioOutputFormats", after - "audioOutputFormats")
            }
        }
        assertEquals(setOf(100 to "default", 100 to "alert", 101 to "default"), changed)
    }

    @Test fun negotiationEvidenceDistinguishes8KhzFromAmbiguousOffer() {
        assertTrue(AudioStreamCodec.recognizesFormatBits(0x8))
        val format = AudioStreamCodec.fromFormatBits(0x8, 101, "default")
        assertEquals(AudioCodecKind.LPCM, format.codec)
        assertEquals(8000, format.sampleRate)
        assertEquals(2, format.channels)
        assertFalse(AudioStreamCodec.recognizesFormatBits(0))
        assertFalse(AudioStreamCodec.recognizesFormatBits(0xc3fc))
    }
}
