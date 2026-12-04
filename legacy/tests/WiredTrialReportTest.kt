package local.headunit.diplay

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WiredTrialReportTest {
    @Test fun observationsAreOptionalAndKeepTheThreeOutcomesDistinct() {
        assertEquals("", WiredTrialObservation.EMPTY.description())
        val report = WiredTrialObservation(intArrayOf(3, 3, 4))
        val data = report.event(2030).getJSONObject("data")
        assertTrue(report.description().contains("按音量后出画面"))
        assertTrue(report.description().contains("一直发闷"))
        assertTrue(report.description().contains("按音量后才消失"))
        assertEquals("eventType=wired_trial_observation connection=volume_revealed call=persistent_muffled hvac=volume_dismissed",
            data.getString("diagnosticSummary"))
        assertEquals(2030, report.event(2030).getInt("offsetMs"))
        assertEquals("", WiredTrialObservation(intArrayOf(-1, 9, Int.MAX_VALUE)).description())
    }

    @Test fun unrelatedLogsCannotDisplaceAnOlderTrialMarker() {
        val logs = JSONArray()
        fun add(type: String, data: JSONObject) {
            val index = logs.length()
            logs.put(JSONObject().put("id", "report-$index").put("time", 10000L + index)
                .put("event", "$type $data"))
        }
        add("PROJECTION_STARTUP_TRACE", JSONObject().put("outcome", "feedback")
            .put("diagnosticSummary", "connection=stalled startFlushMs=1100 controlAcceptMs=-1"))
        add("PROJECTION_FEEDBACK_MARK", JSONObject().put("diagnosticSummary",
            "phase=feedback_open connection=stalled videoReady=false surfaceValid=true"))
        add("WHEEL_KEY", JSONObject().put("keyCode", 24).put("keyDecision", "volume_passthrough"))
        add("CALL_MEDIA_RETURN", JSONObject().put("phase", "first_media_write").put("diagnosticSummary",
            "phase=first_media_write gainPermille=200 audioSession=4"))
        add("PROJECTION_OEM_WINDOW", JSONObject().put("phase", "mode_selected")
            .put("diagnosticSummary", "phase=mode_selected keepSystemBars=true"))
        add("PROJECTION_UI_READY", JSONObject().put("diagnosticSummary",
            "phase=state_check connection=ready progressVisible=false blankVisible=false"))
        repeat(100) { i ->
            add("WHEEL_KEY", JSONObject().put("keyDecision", "observer_focused"))
            add("CALL_OUTPUT_DIAG", JSONObject().put("diagnosticSummary", "role=call sample=$i"))
            add("PROJECTION_UI", JSONObject().put("phase", "pause"))
            add("USERLAND_NETWORK", JSONObject().put("detail", "userland final" + " rxUsbBytes=100000000".repeat(50)))
        }
        add("AIRPLAY_FAILURE_RAW", JSONObject().put("requestBodyBase64", "QUFB".repeat(2700))
            .put("errorRaw", "E".repeat(2000)).put("stackTraceRaw", "S".repeat(6000)))
        val events = filter(logs)
        val rows = (0 until events.length()).map { events.getJSONObject(it) }
        val types = rows.map { it.getString("type") }
        assertTrue(types.containsAll(listOf("PROJECTION_STARTUP_TRACE", "PROJECTION_FEEDBACK_MARK",
            "CALL_MEDIA_RETURN", "PROJECTION_OEM_WINDOW", "PROJECTION_UI_READY")))
        assertEquals(1, rows.count { it.getJSONObject("data").optInt("keyCode", -1) == 24 })
        assertEquals(rows.size, rows.map { it.getLong("offsetMs") }.distinct().size)
        assertTrue(rows.size <= 197)
    }

    @Test fun explicitSummariesFitTheLiveServerLimit() {
        val marker = JSONObject().put("diagnosticSummary", "phase=redraw_pre_draw " + "frames=12345 ".repeat(65) + "tail=1")
        val logs = JSONArray().put(JSONObject().put("id", "window").put("time", 10000)
            .put("event", "PROJECTION_OEM_WINDOW $marker"))
        val summary = filter(logs).getJSONObject(0).getJSONObject("data").getString("diagnosticSummary")
        assertTrue(summary.length <= 768)
        assertTrue(summary.startsWith("phase=redraw_pre_draw "))
        assertTrue(summary.endsWith("frames=12345"))
        assertFalse(summary.contains("tail=1"))
    }

    @Test fun navigationComparisonKeepsMarkersNegotiationAndBurstsUnderReportPressure() {
        val logs = JSONArray()
        fun add(type: String, data: JSONObject) {
            val index = logs.length()
            logs.put(JSONObject().put("id", "nav-$index").put("time", 10000L + index)
                .put("event", "$type $data"))
        }
        fun navigation(phase: String, facts: String) = add("NAV_PLAYBACK_EVIDENCE",
            JSONObject().put("phase", phase).put("diagnosticSummary", facts))

        navigation("trial_start", "trial=nav-1 connection=first")
        navigation("trial_result", "trial=nav-1 step=amap_first outcome=muffled")
        navigation("trial_result", "trial=nav-1 step=baidu outcome=clear")
        navigation("trial_result", "trial=nav-1 step=amap_return outcome=clear")
        navigation("trial_finish", "trial=nav-1 connection=second")
        add("PROJECTION_STARTUP_TRACE", JSONObject().put("diagnosticSummary", "connection=first startFlushMs=70"))
        add("CALL_MEDIA_RETURN", JSONObject().put("phase", "first_media_write")
            .put("diagnosticSummary", "phase=first_media_write gainPermille=1000"))
        repeat(6) { index ->
            navigation("setup", "connection=conn-${index / 3} kind=default rate=8000 channels=1")
        }
        repeat(10) { index ->
            navigation("burst_sample", "connection=conn-${index / 5} stream=3 burst=$index")
        }
        repeat(30) { index ->
            navigation("track_open", "connection=conn-${index / 15} stream=3 audioSession=$index")
        }
        repeat(20) { index ->
            navigation("setup", "connection=conn-1 kind=media rate=48000 sequence=$index")
            navigation("burst_sample", "connection=conn-1 stream=3 burst=${10 + index}")
        }
        // These must not reserve slots or remove otherwise useful compatible events.
        navigation("bad phase", "connection=first")
        navigation("trial_finish", "secret=\"not a summary\"")
        repeat(3) {
            add("AIRPLAY", JSONObject().put("detail", "Receive: video eventType=video_rx_window windowMs=1500"))
            add("MEDIA", JSONObject().put("detail", "video_progress eventType=video_render_window windowMs=1500"))
            add("NCM", JSONObject().put("detail", "ncm_bulk_in eventType=video_usb_window windowMs=1500"))
        }
        repeat(200) { add("misc", JSONObject().put("elapsedMs", it)) }

        val result = filter(logs)
        val rows = (0 until result.length()).map { result.getJSONObject(it) }
        val nav = rows.filter { it.getString("type") == "NAV_PLAYBACK_EVIDENCE" }
            .map { it.getJSONObject("data") }
        assertEquals(5, nav.count { it.getString("phase").startsWith("trial_") })
        assertEquals(6, nav.count { it.getString("phase") == "setup" })
        assertEquals(10, nav.count { it.getString("phase") == "burst_sample" })
        assertEquals(16, nav.count { it.getString("phase") == "track_open" })
        assertTrue(nav.any { it.getString("diagnosticSummary") == "trial=nav-1 step=amap_first outcome=muffled" })
        assertTrue(nav.any { it.getString("diagnosticSummary").startsWith("connection=conn-0 kind=default") })
        assertTrue(nav.any { it.getString("diagnosticSummary").startsWith("connection=conn-1 kind=media") })
        assertTrue(nav.any { it.getString("diagnosticSummary").startsWith("connection=conn-0 stream=3 burst=") })
        assertTrue(nav.any { it.getString("diagnosticSummary").startsWith("connection=conn-1 stream=3 burst=") })
        assertTrue(rows.any { it.getString("type") == "PROJECTION_STARTUP_TRACE" })
        assertTrue(rows.any { it.getString("type") == "CALL_MEDIA_RETURN" })
        for (type in listOf("video_rx_window", "video_render_window", "video_usb_window")) {
            assertEquals(3, rows.count { it.getJSONObject("data").optString("eventType") == type })
        }
        assertEquals(197, rows.size)
        assertEquals(197, rows.map { it.getLong("offsetMs") }.distinct().size)
    }

    private fun filter(logs: JSONArray): JSONArray {
        val method = CompatibilityTools::class.java.getDeclaredMethod("filterEvents", JSONArray::class.java)
        method.isAccessible = true
        val result = method.invoke(null, logs)
        val field = result.javaClass.getDeclaredField("events")
        field.isAccessible = true
        return field.get(result) as JSONArray
    }
}
