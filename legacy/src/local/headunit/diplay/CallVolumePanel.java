package local.headunit.diplay;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.view.View;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

final class CallVolumePanel {
    static final String TITLE = "\u901a\u8bdd\u97f3\u91cf\u8865\u507f";

    static String format(int db) {
        return (db > 0 ? "+" : "") + db + " dB";
    }

    static AlertDialog create(Activity activity, Runnable saved) {
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        float density = activity.getResources().getDisplayMetrics().density;
        int margin = Math.round(22 * density);
        content.setPadding(margin, Math.round(12 * density), margin, Math.round(8 * density));

        TextView explanation = new TextView(activity);
        explanation.setText("\u4ee5\u8f66\u673a\u5f53\u524d\u5a92\u4f53\u97f3\u91cf\u4e3a\u57fa\u51c6\uff0c\u53ea\u8c03\u6574\u901a\u8bdd\u4e2d\u5bf9\u65b9\u7684\u58f0\u97f3\u3002");
        content.addView(explanation);

        TextView value = new TextView(activity);
        value.setTextSize(22);
        value.setGravity(Gravity.CENTER);
        value.setPadding(0, Math.round(12 * density), 0, 0);
        content.addView(value);

        SeekBar slider = new SeekBar(activity);
        slider.setMax(CallVolumeOptions.MAX_DB - CallVolumeOptions.MIN_DB);
        slider.setProgress(CallVolumeOptions.load(activity) - CallVolumeOptions.MIN_DB);
        slider.setKeyProgressIncrement(1);
        updateValue(value, slider);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                updateValue(value, seekBar);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        content.addView(slider, new LinearLayout.LayoutParams(-1, Math.round(48 * density)));

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(TITLE)
                .setView(content)
                .setNegativeButton("\u53d6\u6d88", null)
                .setNeutralButton("0 dB", null)
                .setPositiveButton("\u4fdd\u5b58", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface selection, int which) {
                        CallVolumeOptions.save(activity, slider.getProgress() + CallVolumeOptions.MIN_DB);
                        saved.run();
                    }
                })
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override public void onShow(DialogInterface shown) {
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View view) {
                        slider.setProgress(-CallVolumeOptions.MIN_DB);
                    }
                });
            }
        });
        return dialog;
    }

    private static void updateValue(TextView value, SeekBar slider) {
        String text = format(slider.getProgress() + CallVolumeOptions.MIN_DB);
        value.setText(text);
        slider.setContentDescription(TITLE + " " + text);
    }

}

