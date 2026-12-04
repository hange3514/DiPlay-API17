package local.headunit.diplay

/** Distinguishes app voice capture from guidance that shares the default audio type. */
object AppMicrophoneRequestPolicy {
    /** Default audio is interactive only when a compatible input was actually negotiated. */
    @JvmStatic fun isDuplexSpeechPlayback(audioType: String, microphoneConfigured: Boolean): Boolean =
        microphoneConfigured && (audioType == "speechrecognition" || audioType == "default" || audioType == "compatibility")

    @JvmStatic fun wantsMicrophone(audioType: String, stream: Map<String, Any?>): Boolean = when (audioType) {
        "telephony", "speechrecognition" -> true
        "default", "compatibility" -> when (val input = stream["input"]) {
            is Boolean -> input
            is Number -> input.toInt() != 0
            else -> (stream["dataPort"] as? Number)?.toInt()?.let { it in 1..65535 } == true
        }
        else -> false
    }
}
