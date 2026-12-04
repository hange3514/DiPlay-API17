package local.headunit.diplay

import android.content.Context

/** Persist the signed call offset and publish it to the audio worker without disk access. */
object CallVolumeOptions {
    const val MIN_DB = CallDownlinkGain.MIN_DB
    const val MAX_DB = CallDownlinkGain.MAX_DB
    const val DEFAULT_DB = CallDownlinkGain.DEFAULT_DB
    private const val PREFERENCES = "playback"
    private const val KEY = "call_playback_offset_db"

    @Volatile private var offsetDb = DEFAULT_DB

    @JvmStatic @Synchronized
    fun load(context: Context): Int {
        val value = try {
            context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getInt(KEY, DEFAULT_DB)
        } catch (_: ClassCastException) {
            DEFAULT_DB
        }
        offsetDb = value.coerceIn(MIN_DB, MAX_DB)
        return offsetDb
    }

    @JvmStatic @Synchronized
    fun save(context: Context, value: Int) {
        val selected = value.coerceIn(MIN_DB, MAX_DB)
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().putInt(KEY, selected).apply()
        offsetDb = selected
    }

    @JvmStatic fun current(): Int = offsetDb
}

