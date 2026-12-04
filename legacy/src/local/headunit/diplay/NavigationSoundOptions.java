package local.headunit.diplay;

import android.content.Context;
import android.os.Build;

/** ATC8317 test setting read once at the start of a wired session. */
final class NavigationSoundOptions {
    private static final String PREFS = "navigation_sound";
    private static final String WIDEBAND = "wideband_prompts";

    static boolean supported() {
        return Build.VERSION.SDK_INT == 17 && "atc".equalsIgnoreCase(trim(Build.MANUFACTURER))
            && "at8317_1753788561".equalsIgnoreCase(trim(Build.MODEL));
    }

    static boolean wideband(Context context) {
        return supported() && context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(WIDEBAND, false);
    }

    static void save(Context context, boolean enabled) {
        if (supported()) context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(WIDEBAND, enabled).apply();
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }
}
