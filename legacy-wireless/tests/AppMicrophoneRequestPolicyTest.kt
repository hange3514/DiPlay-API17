package local.headunit.diplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppMicrophoneRequestPolicyTest {
    @Test fun onlyNegotiatedDuplexSpeechUsesInteractiveRecovery() {
        for (kind in listOf("default", "compatibility", "speechrecognition")) {
            assertTrue(AppMicrophoneRequestPolicy.isDuplexSpeechPlayback(kind, true))
            assertFalse(AppMicrophoneRequestPolicy.isDuplexSpeechPlayback(kind, false))
        }
        for (kind in listOf("telephony", "media", "alert", "navigation")) {
            assertFalse(AppMicrophoneRequestPolicy.isDuplexSpeechPlayback(kind, true))
        }
    }
    @Test fun sharedVoiceUsesMediaWhileGuidanceKeepsTheNavigationRoute() {
        val duplex = LegacyAudioPolicy.role(100, "default", duplexSpeech = true)
        val guidance = LegacyAudioPolicy.role(100, "default")
        assertEquals("assistant", duplex)
        assertEquals(3, LegacyAudioPolicy.stream(duplex, 10))
        assertEquals(10, LegacyAudioPolicy.stream(guidance, 10))
        assertEquals("call", LegacyAudioPolicy.role(100, "telephony"))
        assertEquals("media", LegacyAudioPolicy.role(102, "media"))
    }
}
