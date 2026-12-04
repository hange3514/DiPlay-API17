package local.headunit.diplay

import com.shilapi.xcertplay.airplay.StreamReceiveStats
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoWindowDiagnosticsTest {
    @Test fun separatesBodyReadsAndMeasuresOnlyRelativeSenderTiming() {
        var now = 1_000_000L
        val lines = mutableListOf<String>()
        val stats = StreamReceiveStats("video", lines::add, video = true) { now }
        stats.reading()
        now = 21_000_000L
        stats.videoHeaderReceived()
        now = 31_000_000L
        stats.received(120)
        stats.videoFrame(5_000_000_000L, now)
        stats.processed()

        now = 90_000_000L
        stats.reading()
        now = 145_000_000L
        stats.videoHeaderReceived()
        now = 161_000_000L
        stats.received(180)
        stats.videoFrame(5_066_000_000L, now)
        stats.processed()

        now = 5_001_000_000L
        stats.flush()
        val window = lines.single()
        assertTrue(window.contains("receivedFrames=2 receivedFpsMilli=400 senderGapSamples=1"))
        assertTrue(window.contains("senderGapMaxMs=66 arrivalGapMaxMs=130 deliveryJitterMaxMs=64"))
        assertTrue(window.contains("headerReadMaxMs=55 bodyReadMaxMs=16"))
        assertTrue(window.contains("regularSenderPairs=1 regularArrivalOver100Ms=1 regularDeliveryJitterMaxMs=64"))
    }

    @Test fun preservesTheNativeSizeAndTheThreeTimingStagesInOneReport() {
        val logs = JSONArray()
        fun add(type: String, detail: String, data: JSONObject = JSONObject()) {
            val ordinal = logs.length()
            data.put("connection", "evidence-session").put("elapsedMs", 5000 + ordinal).put("detail", detail)
            logs.put(JSONObject().put("id", "session-$ordinal").put("time", 10_000L + ordinal)
                .put("event", "$type $data"))
        }
        fun geometry() = JSONObject().put("width", 1920).put("height", 720).put("requestedFps", 30)
        add("VIDEO_CONFIG", "", geometry())
        add("VIDEO_DECODER_FORMAT", "video_output_format eventType=video_output_format streamType=110 " +
            "decoderName=OMX.oem.decoder width=1920 height=736 cropBottom=719 unsafe=private")
        add("NCM", "ncm_bulk_in eventType=video_usb_window windowMs=5000 usbReadCalls=60 usbBytes=1000 " +
            "usbReadMaxUs=150000 usbGapMaxMs=120 ended=false")
        add("AIRPLAY", "Receive: video eventType=video_rx_window windowMs=5000 receivedFrames=100 " +
            "regularSenderPairs=92 regularArrivalOver100Ms=3 decryptOver33Ms=2", geometry())
        add("MEDIA", "video_progress eventType=video_render_window windowMs=5000 submittedFrames=97 " +
            "decoderInputFrames=100 decoderOutputFrames=98 decodeAgeSamples=90 decodeAgeOver33Ms=7 " +
            "oversizedAccessUnitDrops=1 codecInputCapacityDrops=0", geometry())
        val events = filter(logs)
        assertEquals(5, events.length())
        val data = (0 until events.length()).associate {
            val event = events.getJSONObject(it)
            event.getString("type") to event.getJSONObject("data")
        }
        assertEquals(1920, data.getValue("VIDEO_CONFIG").getInt("width"))
        assertEquals(736, data.getValue("VIDEO_DECODER_FORMAT").getInt("height"))
        assertTrue(data.getValue("VIDEO_DECODER_FORMAT").getString("diagnosticSummary").contains("cropBottom=719"))
        assertFalse(data.getValue("VIDEO_DECODER_FORMAT").getString("diagnosticSummary").contains("private"))
        assertTrue(data.getValue("NCM").getString("diagnosticSummary").contains("usbReadMaxUs=150000"))
        assertTrue(data.getValue("AIRPLAY").getString("diagnosticSummary").contains("regularArrivalOver100Ms=3"))
        assertTrue(data.getValue("MEDIA").getString("diagnosticSummary").contains("decoderOutputFrames=98"))
        data.values.forEach {
            val summary = it.getString("diagnosticSummary")
            assertTrue(summary.contains("connection=evidence-session"))
            assertTrue(summary.length <= 768)
        }
    }

    @Test fun retainsCappedVideoWindowsAndDropsUnapprovedPayloadFields() {
        val logs = JSONArray()
        fun add(type: String, detail: String) {
            val index = logs.length()
            logs.put(JSONObject().put("id", "video-$index").put("time", 10_000L + index)
                .put("event", "$type " + JSONObject().put("elapsedMs", index).put("detail", detail)))
        }
        repeat(21) {
            add("AIRPLAY", "Receive: video eventType=video_rx_window streamType=110 requestedFps=20 " +
                "windowMs=5000 receivedFrames=90 receivedFpsMilli=18000 senderGapMaxMs=51 ended=false unknown=900")
            add("MEDIA", "video_progress eventType=video_render_window streamType=110 requestedFps=20 " +
                "windowMs=5000 submittedFrames=89 queuePeak=3 decodeMaxMs=7 receiveToSurfaceMaxMs=31 unknown=900")
        }
        add("VIDEO_READY", "ready")
        val events = filter(logs)
        val data = (0 until events.length()).map { events.getJSONObject(it).getJSONObject("data") }
        val received = data.filter { it.optString("eventType") == "video_rx_window" }
        val rendered = data.filter { it.optString("eventType") == "video_render_window" }

        assertEquals(18, received.size)
        assertEquals(18, rendered.size)
        assertEquals(37, events.length())
        assertEquals(6, received.first().getInt("elapsedMs"))
        assertEquals(20, received.first().getInt("requestedFps"))
        assertTrue(received.first().getString("diagnosticSummary").contains("requestedFps=20"))
        assertTrue(received.first().getString("diagnosticSummary").contains("senderGapMaxMs=51"))
        assertFalse(received.first().getString("diagnosticSummary").contains("unknown"))
        assertEquals(17800, rendered.first().getInt("submittedFpsMilli"))
        assertEquals(31, rendered.first().getInt("receiveToSurfaceMaxMs"))
    }

    @Test fun retainsAllVideoStagesWithLargeNetworkAndUsbHistory() {
        val logs = JSONArray()
        fun add(type: String, detail: String) {
            val index = logs.length()
            logs.put(JSONObject().put("id", "busy-$index").put("time", 10_000L + index)
                .put("event", "$type " + JSONObject().put("elapsedMs", index).put("detail", detail)))
        }

        add("VIDEO_READY", "first video frame")
        repeat(3) {
            add("AIRPLAY", "Receive: video eventType=video_rx_window windowMs=5000 receivedFrames=125 seqMissingAfterReadOver250Ms=0")
            add("MEDIA", "video_progress eventType=video_render_window windowMs=5000 decoderInputFrames=125 decoderOutputFrames=124")
        }
        val networkMilestone = "userland final" + " rxUsbBytes=100000000".repeat(55)
        repeat(28) { add("USERLAND_NETWORK", networkMilestone) }
        repeat(18) {
            add("NCM", "ncm_bulk_in eventType=video_usb_window windowMs=5000 usbReadCalls=692 usbPositiveReads=692 " +
                "usbBytes=1100000 usbTimeouts=0 usbReadMaxUs=12000 usbGapMaxMs=30 ended=false")
        }

        val events = filter(logs)
        val entries = (0 until events.length()).map { events.getJSONObject(it) }
        val data = entries.map { it.getJSONObject("data") }
        assertEquals(1, entries.count { it.getString("type") == "VIDEO_READY" })
        assertEquals(3, data.count { it.optString("eventType") == "video_rx_window" })
        assertEquals(3, data.count { it.optString("eventType") == "video_render_window" })
        assertTrue(data.count { it.optString("eventType") == "video_usb_window" } >= 3)
        assertFalse(data.any { it.optString("diagnosticCode") == "component_missing" })
        assertEquals(entries.size, entries.map { it.getLong("offsetMs") }.distinct().size)
    }

    @Test fun serviceAndUiReadinessShareTheSessionInTheReport() {
        val logs = JSONArray()
        val service = JSONObject().put("connection", "projection-test").put("elapsedMs", 8326)
        val ui = JSONObject().put("phase", "state_check").put("diagnosticSummary",
            "phase=state_check connection=projection-test progressVisible=false blankVisible=false surfaceValid=true")
        val paused = JSONObject().put("phase", "pause").put("surfaceValid", true).put("diagnosticSummary",
            "phase=pause connection=projection-test surfaceValid=true resumed=false")
        val resumed = JSONObject().put("phase", "resume").put("surfaceValid", true).put("diagnosticSummary",
            "phase=resume connection=projection-test surfaceValid=true resumed=true")
        val timeline = listOf("VIDEO_READY" to service, "PROJECTION_UI_READY" to ui,
            "PROJECTION_UI" to paused, "PROJECTION_UI" to resumed)
        for ((index, entry) in timeline.withIndex()) {
            logs.put(JSONObject().put("id", "ready-$index").put("time", 1000L + index)
                .put("event", "${entry.first} ${entry.second}"))
        }
        val events = filter(logs)
        assertEquals(4, events.length())
        val ready = events.getJSONObject(0).getJSONObject("data")
        val visible = events.getJSONObject(1).getJSONObject("data")
        assertEquals("eventType=video_ready connection=projection-test", ready.getString("diagnosticSummary"))
        assertEquals(8326, ready.getInt("elapsedMs"))
        assertEquals("state_check", visible.getString("phase"))
        assertTrue(visible.getString("diagnosticSummary").contains("progressVisible=false"))
        assertEquals("pause", events.getJSONObject(2).getJSONObject("data").getString("phase"))
        assertEquals("resume", events.getJSONObject(3).getJSONObject("data").getString("phase"))
    }

    @Test fun reservesFourCalibrationSamplesAndLatestResultUnderLaterReportPressure() {
        val logs = JSONArray()
        fun add(type: String, detail: JSONObject) {
            val ordinal = logs.length()
            logs.put(JSONObject().put("id", "calibration-$ordinal").put("time", 1000L + ordinal)
                .put("event", "$type $detail"))
        }
        fun sample(fps: Int) = add("VIDEO_CALIBRATION_SAMPLE", JSONObject().put("requestedFps", fps)
            .put("eventType", "video_calibration_sample")
            .put("diagnosticSummary", "requestedFps=$fps submittedFrames=180"))
        fun result(summary: String) = add("VIDEO_CALIBRATION_RESULT", JSONObject().put("stage", "result")
            .put("diagnosticSummary", summary))

        sample(60)
        result("recommendedFps=60 status=RECOMMENDED")
        listOf(25, 15, 20, 30).forEach(::sample)
        val latest = "recommendedFps=0 status=NO_STABLE_RATE"
        result(latest)
        add("NAV_PLAYBACK_EVIDENCE", JSONObject().put("phase", "trial_start")
            .put("diagnosticSummary", "trial=nav connection=video-session"))
        repeat(110) {
            add("PROJECTION_UI", JSONObject().put("phase", "pause")
                .put("diagnosticSummary", "connection=video-session elapsedMs=$it"))
        }
        repeat(24) {
            add("USERLAND_NETWORK", JSONObject().put("detail",
                "userland final" + " rxUsbBytes=100000000".repeat(55)))
        }

        val events = filter(logs)
        val rows = (0 until events.length()).map { events.getJSONObject(it) }
        val samples = rows.filter { it.getString("type") == "VIDEO_CALIBRATION_SAMPLE" }
        assertEquals(listOf(25, 15, 20, 30), samples.map { it.getJSONObject("data").getInt("requestedFps") })
        val results = rows.filter { it.getString("type") == "VIDEO_CALIBRATION_RESULT" }
        assertEquals(latest, results.single().getJSONObject("data").getString("diagnosticSummary"))
        assertEquals(1, rows.count { it.getString("type") == "NAV_PLAYBACK_EVIDENCE" })
        assertTrue(rows.size <= 197)
    }

    private fun filter(logs: JSONArray): JSONArray {
        val filter = CompatibilityTools::class.java.getDeclaredMethod("filterEvents", JSONArray::class.java)
        filter.isAccessible = true
        val result = filter.invoke(null, logs)
        val field = result.javaClass.getDeclaredField("events")
        field.isAccessible = true
        return field.get(result) as JSONArray
    }
}
