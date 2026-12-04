package local.headunit.diplay;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.UUID;
import org.json.JSONObject;

/** Optional listening markers without leaving projection between prompts. */
final class NavigationAudioTrial {
    private static final String[] STEPS = {
        "高德第一段播报", "百度地图播报", "切回高德播报", "宽频重连后高德第一段"
    };
    private static final String[] STEP_CODES = {
        "amap_first", "baidu", "amap_return", "amap_wideband"
    };
    private static final String[] OUTCOMES = {"清楚", "发闷", "未播报"};
    private static final String[] OUTCOME_CODES = {"clear", "muffled", "silent"};

    private final MainActivity activity;
    private LinearLayout panel;
    private TextView title;
    private int step = -1;
    private String trialId = "";
    private final String[] results = new String[STEPS.length];

    NavigationAudioTrial(MainActivity activity) { this.activity = activity; }

    void attach(FrameLayout parent) {
        panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(activity.dp(8), activity.dp(6), activity.dp(8), activity.dp(3));
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xf01a2c3d);
        background.setCornerRadius(activity.dp(10));
        panel.setBackgroundDrawable(background);
        title = new TextView(activity);
        title.setTextColor(0xffedf6ff);
        title.setTextSize(13);
        title.setGravity(Gravity.CENTER);
        panel.addView(title, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout row = new LinearLayout(activity);
        for (int i = 0; i < OUTCOMES.length; i++) {
            final int choice = i;
            Button button = new Button(activity);
            button.setText(OUTCOMES[i]);
            button.setTextSize(12);
            button.setMinWidth(0);
            button.setPadding(activity.dp(6), 0, activity.dp(6), 0);
            button.setFocusable(false);
            button.setOnClickListener(new View.OnClickListener() {
                public void onClick(View view) { heard(choice); }
            });
            row.addView(button, new LinearLayout.LayoutParams(-2, activity.dp(44)));
        }
        panel.addView(row);
        FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT);
        position.setMargins(0, activity.dp(6), activity.dp(6), 0);
        parent.addView(panel, position);
        refresh();
    }

    void open() {
        boolean wideband = NavigationSoundOptions.wideband(activity);
        String mode = wideband ? "宽频" : "兼容";
        String next = "下次连接使用" + (wideband ? "兼容播报" : "宽频播报");
        if (step >= 0) {
            new AlertDialog.Builder(activity).setTitle("导航音质对照")
                .setItems(new String[]{"继续对照", "提交已记下的结果"}, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int item) {
                        if (item != 0) finish("partial");
                        else if (!activity.videoReady || WiredService.currentNavigationWideband() != (step == 3))
                            activity.reconnectForNavigationTrial(step == 3);
                        else activity.setProjectionMode(true);
                    }
                }).setNegativeButton("取消", null).show();
            return;
        }
        new AlertDialog.Builder(activity).setTitle("导航音质")
            .setMessage((activity.videoReady ? "当前连接：" + (WiredService.currentNavigationWideband() ? "宽频" : "兼容") + "。\n" : "")
                + "下次连接：" + mode + "。宽频模式让 iPhone 尽量用更高的采样率发送导航播报。"
                + "\n\n停车后先开始对照，再打开高德。每段播报结束后点一下听感。")
            .setPositiveButton("开始对照", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface dialog, int item) { start(); }
            })
            .setNeutralButton(next, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface dialog, int item) {
                    NavigationSoundOptions.save(activity, !wideband);
                    activity.showOperation("已保存，下一次连接使用" + (wideband ? "兼容播报" : "宽频播报") + "。");
                }
            }).setNegativeButton("关闭", null).show();
    }

    private void start() {
        if (activity.closed) return;
        if (!activity.videoReady) {
            activity.showOperation("请连接 iPhone 并出画面，再开始导航音质对照。");
            return;
        }
        trialId = UUID.randomUUID().toString();
        for (int i = 0; i < results.length; i++) results[i] = null;
        step = 0;
        record("trial_start", "start");
        if (WiredService.currentNavigationWideband()) {
            activity.reconnectForNavigationTrial(false);
        } else {
            activity.setProjectionMode(true);
        }
        refresh();
    }

    void refresh() {
        if (panel == null) return;
        boolean visible = step >= 0 && step < STEPS.length && activity.projectionMode && activity.videoReady
            && WiredService.currentNavigationWideband() == (step == 3);
        panel.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (visible) title.setText((step + 1) + " / " + STEPS.length + "  " + STEPS[step]);
    }

    private void heard(int choice) {
        if (step < 0 || !activity.videoReady || panel.getVisibility() != View.VISIBLE) return;
        results[step] = OUTCOMES[choice];
        record("trial_result", OUTCOME_CODES[choice]);
        if (step == STEPS.length - 1) {
            finish("complete");
            return;
        }
        if (++step == 3) {
            refresh();
            new AlertDialog.Builder(activity).setTitle("对比宽频播报")
                .setMessage("接下来重连一次，听高德的第一段播报。宽频只对本次对照连接生效。")
                .setPositiveButton("开启宽频并重连", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int item) {
                        activity.reconnectForNavigationTrial(true);
                    }
                })
                .setNegativeButton("提交现有结果", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int item) { finish("partial"); }
                }).setCancelable(false).show();
        } else refresh();
    }

    private void finish(String outcome) {
        record("trial_finish", outcome);
        step = -1;
        refresh();
        StringBuilder text = new StringBuilder("导航播报音质对照");
        for (int i = 0; i < results.length; i++) {
            if (results[i] != null) text.append("\n").append(STEPS[i]).append(" ").append(results[i]);
        }
        activity.setProjectionMode(false);
        CompatibilityTools.openNavigationTrialReport(activity, text.toString());
    }

    private void record(String phase, String outcome) {
        String connection = WiredService.currentConnectionId();
        String label = step >= 0 ? STEP_CODES[step] : "none";
        String summary = "phase=" + phase + " trial=" + trialId + " step=" + label
            + " outcome=" + outcome + " connection=" + (connection.isEmpty() ? "none" : connection)
            + " wideband=" + WiredService.currentNavigationWideband();
        try {
            MainActivity.record(activity, "NAV_PLAYBACK_EVIDENCE",
                new JSONObject().put("phase", phase).put("diagnosticSummary", summary));
        } catch (Exception ignored) { }
    }
}
