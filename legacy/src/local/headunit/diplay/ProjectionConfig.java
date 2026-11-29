package local.headunit.diplay;

import android.content.Context;
import android.content.Intent;
import android.graphics.Point;
import android.util.DisplayMetrics;
import android.view.WindowManager;

/** Immutable landscape video and touch geometry for one CarPlay connection. */
public final class ProjectionConfig {
    static final ProjectionConfig FALLBACK = new ProjectionConfig(1024, 600);
    static final int MAX_WIDTH = 1920;
    static final int MAX_HEIGHT = 1080;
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
                if (real.x >= 2 && real.y >= 2) return fromDisplaySize(real.x, real.y);
            }
        } catch (RuntimeException brokenDisplayService) {
            // The legacy vehicle software may supply usable resource metrics instead.
        }
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        return fromDisplaySize(metrics.widthPixels, metrics.heightPixels);
    }

    static ProjectionConfig fromDisplaySize(int first, int second) {
        int width = Math.max(first, second);
        int height = Math.min(first, second);
        if (height < 2) return FALLBACK;
        if (width > MAX_WIDTH && (long) width * MAX_HEIGHT >= (long) height * MAX_WIDTH) {
            height = (int) ((long) height * MAX_WIDTH / width);
            width = MAX_WIDTH;
        } else if (height > MAX_HEIGHT) {
            width = (int) ((long) width * MAX_HEIGHT / height);
            height = MAX_HEIGHT;
        }
        // AVC uses 4:2:0 chroma with even sample dimensions.
        width &= ~1;
        height &= ~1;
        return height < 2 ? FALLBACK : new ProjectionConfig(width, height);
    }

    void writeTo(Intent start) {
        start.putExtra(EXTRA_WIDTH, width).putExtra(EXTRA_HEIGHT, height);
    }

    static ProjectionConfig fromStartIntent(Context context, Intent start) {
        if (start != null) {
            int width = start.getIntExtra(EXTRA_WIDTH, 0);
            int height = start.getIntExtra(EXTRA_HEIGHT, 0);
            if (width >= 2 && height >= 2) return fromDisplaySize(width, height);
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
