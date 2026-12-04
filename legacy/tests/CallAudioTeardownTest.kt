package local.headunit.diplay

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class CallAudioTeardownTest {
    @Test fun captureStopsBeforePlaybackRestoresFocus() {
        val events = mutableListOf<String>()
        val delivery = AudioDeliveryGate(
            alive = { true },
            start = { events.add("playback_started") },
            packet = { _, _ -> fail("retired stream delivered another packet") },
            stop = { events.add("playback_stopped") },
            stopCapture = { events.add("capture_stopped") },
        )
        delivery.onStarted(10)
        delivery.close()
        delivery.onPacket(byteArrayOf(1), 11)
        delivery.close()
        assertEquals(listOf("playback_started", "capture_stopped", "playback_stopped"), events)
    }

    @Test fun aCaptureReleaseExceptionStillClosesPlayback() {
        var stopped = 0
        val delivery = AudioDeliveryGate(
            alive = { true }, start = {}, packet = { _, _ -> },
            stop = { stopped++ },
            stopCapture = { throw IllegalStateException("capture release failed") },
        )
        delivery.onStarted(0)
        try {
            delivery.close()
            fail("release exception was lost")
        } catch (expected: IllegalStateException) {
            assertEquals("capture release failed", expected.message)
        }
        delivery.close()
        assertEquals(1, stopped)
    }

    @Test fun anInputOnlyStreamStillClosesItsCaptureGate() {
        var captureStops = 0
        val delivery = AudioDeliveryGate(
            alive = { true }, start = { fail("output was never started") }, packet = { _, _ -> },
            stop = { fail("output was never started") },
            stopCapture = { captureStops++ },
        )
        delivery.close()
        assertEquals(1, captureStops)
    }

    @Test fun reportPreservesFocusAndMediaReturnEvidence() {
        val focus = "role=media granted hint=1 stream=3 requested=true blocked=false gainPermille=1000"
        val capture = "phase=capture_stop released=true"
        val resumed = "phase=first_media_pcm stream=3 codec=AAC_LC outputRate=48000 outputChannels=2 gainPermille=1000"
        val entries = JSONArray()
        for ((index, event) in listOf("AUDIO_FOCUS" to focus, "CALL_MEDIA_RETURN" to capture, "CALL_MEDIA_RETURN" to resumed).withIndex()) {
            val detail = JSONObject().put("diagnosticSummary", event.second)
            if (index == 0) detail.put("detail", "granted hint=1 stream=3")
            entries.put(JSONObject().put("id", "call-$index").put("time", 1000L + index)
                .put("event", "${event.first} $detail"))
        }
        repeat(35) { index ->
            val detail = JSONObject().put("diagnosticSummary", "role=call stream=3")
            entries.put(JSONObject().put("id", "detail-$index").put("time", 2000L + index)
                .put("event", "CALL_OUTPUT_DIAG $detail"))
        }
        val filter = CompatibilityTools::class.java.getDeclaredMethod("filterEvents", JSONArray::class.java)
        filter.isAccessible = true
        val result = filter.invoke(null, entries)
        val events = result.javaClass.getDeclaredField("events").apply { isAccessible = true }.get(result) as JSONArray
        val summaries = (0 until events.length()).map { events.getJSONObject(it) }
            .filter { it.getString("type") != "CALL_OUTPUT_DIAG" }
            .map { it.getJSONObject("data").getString("diagnosticSummary") }
        assertEquals(listOf(focus, capture, resumed), summaries)
    }
}
