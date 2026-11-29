package local.headunit.diplay;

import android.content.Context;
import android.content.Intent;
import android.graphics.Point;
import android.util.DisplayMetrics;
import android.view.WindowManager;

/** Immutable landscape video and touch geometry for one CarPlay connection. */
public final class ProjectionConfig {
    static final ProjectionConfig FALLBACK = new ProjectionConfig(1024, 600);
    // CarPlay's touch descriptor and coordinate reports encode each axis in 16 bits.
    private static final int MAX_TOUCH_AXIS = 0xffff;
    private static final String EXTRA_WIDTH = "projection_width";
    private static final String EXTRA_HEIGHT = "projection_height";

    public final int width;
    public final int height;

    private ProjectionConfig(int width, int height) {
        this.width = width;
        this.height = height;
    }

    static ProjectionConfig detect(Context context) {
        // API 17 includes real display size; resource metrics can omit system bars.
        try {
            WindowManager windows = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            if (windows != null) {
                Point real = new Point();
                windows.getDefaultDisplay().getRealSize(real);
                if (isRepresentable(real.x, real.y)) return fromDisplaySize(real.x, real.y);
            }
        } catch (RuntimeException brokenDisplayService) {
            // The legacy vehicle software may supply usable resource metrics instead.
        }
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        return fromDisplaySize(metrics.widthPixels, metrics.heightPixels);
    }

    static ProjectionConfig fromDisplaySize(int first, int second) {
        if (!isRepresentable(first, second)) return FALLBACK;
        // AVC uses 4:2:0 chroma with even sample dimensions.
        return new ProjectionConfig(Math.max(first, second) & ~1, Math.min(first, second) & ~1);
    }

    private static boolean isRepresentable(int width, int height) {
        return width >= 2 && width <= MAX_TOUCH_AXIS && height >= 2 && height <= MAX_TOUCH_AXIS;
    }

    void writeTo(Intent start) {
        start.putExtra(EXTRA_WIDTH, width).putExtra(EXTRA_HEIGHT, height);
    }

    static ProjectionConfig fromStartIntent(Context context, Intent start) {
        if (start != null) {
            int width = start.getIntExtra(EXTRA_WIDTH, 0);
            int height = start.getIntExtra(EXTRA_HEIGHT, 0);
            if (isRepresentable(width, height)) return fromDisplaySize(width, height);
        }
        return detect(context);
    }

    int fitWidth(int availableWidth, int availableHeight) {
        return (int) Math.min(availableWidth, (long) availableHeight * width / height);
    }

    int fitHeight(int availableWidth, int availableHeight) {
        return (int) Math.min(availableHeight, (long) availableWidth * height / width);
    }
}
