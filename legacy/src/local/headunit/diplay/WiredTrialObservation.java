package local.headunit.diplay;

import org.json.JSONException;
import org.json.JSONObject;

/** Optional observations from the same ATC8317 test run. */
final class WiredTrialObservation {
    enum Trial {
        CONNECTION("connection", "连接",
            new String[] {"未测试", "自动出画面", "进度一直卡住", "按音量后出画面", "显示已连接但黑屏"},
            new String[] {"untested", "ready", "progress_stuck", "volume_revealed", "ready_black"}),
        CALL("call", "挂断后音乐",
            new String[] {"未测试", "声音正常", "短暂发闷后恢复", "一直发闷"},
            new String[] {"untested", "normal", "temporary_muffled", "persistent_muffled"}),
        HVAC("hvac", "原车空调界面",
            new String[] {"未测试", "正常出现并消失", "没有出现", "出现后不消失", "按音量后才消失",
                "全屏异常，保留系统栏正常", "两种显示方式都异常"},
            new String[] {"untested", "normal", "not_shown", "stuck", "volume_dismissed",
                "compat_fixed", "both_failed"});

        final String key;
        final String title;
        private final String[] labels;
        private final String[] codes;

        Trial(String key, String title, String[] labels, String[] codes) {
            this.key = key;
            this.title = title;
            this.labels = labels;
            this.codes = codes;
        }

        String[] labels() { return labels.clone(); }
    }

    static final WiredTrialObservation EMPTY = new WiredTrialObservation(new int[0]);
    private final int[] choices = new int[Trial.values().length];

    WiredTrialObservation(int[] selected) {
        for (Trial trial : Trial.values()) {
            int index = trial.ordinal();
            int value = index < selected.length ? selected[index] : 0;
            if (value >= 0 && value < trial.codes.length) choices[index] = value;
        }
    }

    int choice(Trial trial) { return choices[trial.ordinal()]; }

    String description() {
        StringBuilder text = new StringBuilder();
        for (Trial trial : Trial.values()) {
            int choice = choice(trial);
            if (choice == 0) continue;
            if (text.length() != 0) text.append("，");
            text.append(trial.title).append(' ').append(trial.labels[choice]);
        }
        return text.toString();
    }

    JSONObject event(long offsetMs) throws JSONException {
        StringBuilder summary = new StringBuilder("eventType=wired_trial_observation");
        for (Trial trial : Trial.values()) {
            summary.append(' ').append(trial.key).append('=').append(trial.codes[choice(trial)]);
        }
        return new JSONObject().put("offsetMs", offsetMs).put("type", "WIRED_TRIAL_OBSERVATION")
            .put("data", new JSONObject().put("eventType", "wired_trial_observation")
                .put("diagnosticSummary", summary.toString()));
    }
}
