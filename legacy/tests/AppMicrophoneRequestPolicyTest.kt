package local.headunit.diplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppMicrophoneRequestPolicyTest {
    @Test fun onlyNegotiatedAppDuplexSpeechUsesInteractivePlayback() {
        for (kind in listOf("speechrecognition", "default", "compatibility")) {
            assertTrue(AppMicrophoneRequestPolicy.isDuplexSpeechPlayback(kind, true))
            assertFalse(AppMicrophoneRequestPolicy.isDuplexSpeechPlayback(kind, false))
        }
        for (kind in listOf("telephony", "media", "alert", "navigation")) {
            assertFalse(AppMicrophoneRequestPolicy.isDuplexSpeechPlayback(kind, true))
        }
    }

    @Test fun interactiveDefaultAudioUsesMediaAndGuidanceKeepsNavigationRoute() {
        val duplex = LegacyAudioPolicy.role(100, "default", duplexSpeech = true)
        val guidance = LegacyAudioPolicy.role(100, "default")
        assertEquals("assistant", duplex)
        assertEquals(3, LegacyAudioPolicy.stream(duplex, 10))
        assertEquals(10, LegacyAudioPolicy.stream(guidance, 10))
        assertEquals("call", LegacyAudioPolicy.role(100, "telephony"))
        assertEquals("media", LegacyAudioPolicy.role(102, "media"))
    }

    private fun wants(audioType: String, vararg fields: Pair<String, Any?>) =
        AppMicrophoneRequestPolicy.wantsMicrophone(audioType, mapOf(*fields))

    @Test fun callsAndSiriAlwaysRequestMicrophone() {
        assertTrue(wants("telephony"))
        assertTrue(wants("speechrecognition"))
    }

    @Test fun appAudioUsesExplicitInputOrUplinkPort() {
        assertTrue(wants("default", "dataPort" to 50_000))
        assertTrue(wants("compatibility", "dataPort" to 50_000))
        assertTrue(wants("default", "input" to true))
        assertTrue(wants("default", "input" to 1L, "dataPort" to 50_000))
    }

    @Test fun guidanceAndNonCaptureStreamsDoNotOpenMicrophone() {
        assertFalse(wants("default"))
        assertFalse(wants("default", "dataPort" to 0))
        assertFalse(wants("default", "input" to false, "dataPort" to 50_000))
        assertFalse(wants("default", "input" to 0, "dataPort" to 50_000))
        assertFalse(wants("media", "dataPort" to 50_000))
        assertFalse(wants("alert", "input" to true, "dataPort" to 50_000))
    }
}
