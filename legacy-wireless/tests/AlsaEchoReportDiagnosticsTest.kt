package local.headunit.diplay

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlsaEchoReportDiagnosticsTest {
    @Test fun retainsEchoTelemetryInTheUploadedEvent() {
        val counts = "echoFrames=701 echoNoReference=82 echoBypassed=3 echoResets=2 " +
            "echoBusyFrames=11 echoBusyAdvanced=9 echoRefWrites=418 echoRefNavigation=1 " +
            "echoRefInvalid=8 echoRefRenderBusy=2 echoRefCaptureBusy=12 echoRefRetiredWrites=0"
        val data = event("MEDIA", "microphone_alsa_echo $counts phoneIdentifier=private-name")
        assertEquals("echo", data.getString("eventType"))
        assertEquals(counts, data.getString("diagnosticSummary"))
        assertFalse(data.has("phoneIdentifier"))
    }

    @Test fun distinguishesBusySnapshotFromMalformedOrPrivateValues() {
        val data = event("MEDIA", "microphone_alsa_echo echoFrames=1 echoBypassed=phone " +
            "echoBusyFrames=-1 echoRefWrites=1000000000 echoRefSnapshotBusy=true request=private")
        assertEquals("echoFrames=1 echoRefSnapshotBusy=true", data.getString("diagnosticSummary"))
    }

    @Test fun preservesExistingMicDspSummaryWhenEchoCountersAreAdjacent() {
        val data = event("MEDIA", "microphone_duplex_evidence kind=telephony " +
            "dsp=hpfHz=90 noiseFloorRms=155 gateGain=81 filteredRms=458 outputRms=412 echoFrames=4")
        assertEquals("duplex", data.getString("eventType"))
        assertEquals("hpfHz=90 noiseFloorRms=155 gateGain=81 filteredRms=458 outputRms=412 echoFrames=4",
            data.getString("diagnosticSummary"))
    }

    @Test fun retainsOnlyApprovedOpusDecoderAndCpuTimingFields() {
        val good = event("AUDIO_SPEECH_PLAYOUT", "audio_speech_playout eventType=audio_speech_playout " +
            "stage=window role=call codec=OPUS opusDecoder=native_opus decodeCpuAtMaxUs=3219 decodeCpuMaxUs=4014")
        val goodSummary = good.getString("diagnosticSummary")
        assertTrue(goodSummary.contains("opusDecoder=native_opus decodeCpuAtMaxUs=3219 decodeCpuMaxUs=4014"))
        val bad = event("AUDIO_SPEECH_PLAYOUT", "audio_speech_playout eventType=audio_speech_playout " +
            "stage=window role=call codec=OPUS opusDecoder=private-id decodeCpuAtMaxUs=unknown decodeCpuMaxUs=-1")
        val badSummary = bad.getString("diagnosticSummary")
        assertTrue(badSummary.contains("decodeCpuMaxUs=-1"))
        assertFalse(badSummary.contains("opusDecoder="))
        assertFalse(badSummary.contains("decodeCpuAtMaxUs="))
    }

    @Test fun retainsDuplexVoiceClassificationOnlyInAudioDiagnostics() {
        val playout = event("AUDIO_SPEECH_PLAYOUT", "audio_speech_playout stage=window " +
            "role=assistant kind=speechrecognition codec=LPCM duplexSpeech=true")
        assertTrue(playout.getString("diagnosticSummary").contains("duplexSpeech=true"))
        val receive = event("AUDIO_SPEECH_RECEIVE", "Receive: audio eventType=audio_rx_window " +
            "role=assistant kind=speechrecognition duplexSpeech=false codec=OPUS")
        assertTrue(receive.getString("diagnosticSummary").contains("duplexSpeech=false"))
    }

    private fun event(type: String, detail: String): JSONObject {
        val entry = DiagnosticLog.Entry(JSONObject().put("id", "test-echo")
            .put("time", 10_000L).put("event", "$type " + JSONObject().put("detail", detail)))
        val filter = CompatibilityTools::class.java.getDeclaredMethod("filterEvents", List::class.java)
        filter.isAccessible = true
        val result = filter.invoke(null, listOf(entry))
        val field = result.javaClass.getDeclaredField("events")
        field.isAccessible = true
        val events = field.get(result) as JSONArray
        return events.getJSONObject(0).getJSONObject("data")
    }
}
