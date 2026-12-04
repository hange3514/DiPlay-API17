package local.headunit.diplay;

import android.content.Context;
import android.content.SharedPreferences;

final class CallVolumeOptions {
    private static final String PREFS = "hybrid_settings";
    private static final String OFFSET = "call_playback_offset_db";
    private static volatile int offsetDb = CallDownlinkGain.DEFAULT_DB;
    private static boolean loaded;

    private CallVolumeOptions() {
    }

    static synchronized int read(Context context) {
        if (!loaded) {
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            try {
                offsetDb = clamp(prefs.getInt(OFFSET, CallDownlinkGain.DEFAULT_DB));
            } catch (ClassCastException malformed) {
                offsetDb = CallDownlinkGain.DEFAULT_DB;
            }
            loaded = true;
        }
        return offsetDb;
    }

    static int current() {
        return offsetDb;
    }

    static synchronized void save(Context context, int value) {
        int selected = clamp(value);
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(OFFSET, selected).apply();
        offsetDb = selected;
        loaded = true;
    }

    private static int clamp(int value) {
        return Math.max(CallDownlinkGain.MIN_DB, Math.min(CallDownlinkGain.MAX_DB, value));
    }

    static String format(int value) {
        return (value > 0 ? "+" : "") + value + " dB";
    }
}
