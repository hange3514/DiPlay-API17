package local.headunit.diplay;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Opt-in environment matching, compatibility reports, and historical APK downloads. */
final class CompatibilityTools {
    private static final String API = "http://next.hzy.cloud:20001/diplay/v1";
    private static final String PREFS = "diplay_compatibility";
    private static final String CONSENT_VERSION = "0.44.19-airplay-raw-failure-beta";
    private static final String PENDING_CARLIFE = "pending_carlife_attachments";
    private static final int MAX_PENDING_CARLIFE = 16;
    private static final int MAX_USB_MODE_REPORT_EVENTS = 24;
    private static final int MAX_USB_CAPABILITY_EVENTS = 96;
    private static final int USB_CAPABILITY_REPORT_BYTES = 22_000;
    private static final String USB_CAPABILITIES = "USB_CAPABILITIES";
    private static final AtomicBoolean REPORT_RUNNING = new AtomicBoolean();
    private static final int MAX_APK = 20 * 1024 * 1024;
    private static final Pattern TIMEOUT_WORD = Pattern.compile("\\btimeout\\b");
    private static final Pattern SAFE_TOKEN = Pattern.compile("[A-Za-z0-9_.:/-]{1,48}");
    private static final Pattern SAFE_ALSA_PATH = Pattern.compile("/dev/snd/pcmC[0-9]{1,3}D[0-9]{1,3}c");
    private static final Pattern SAFE_ALSA_SUMMARY = Pattern.compile("[A-Za-z0-9_.,:/;=x\\[\\]()+# -]{1,1200}");
    private static final Set<String> AIRPLAY_FAILURE_TEXT_FIELDS = set(
        "requestMethod", "requestPath", "requestProtocol", "requestHeadersJson", "bodyEncoding",
        "requestBodyBase64", "errorRaw", "stackTraceRaw", "peerName", "peerDeviceId",
        "peerWifiMac", "peerModel", "peerOsVersion", "peerSourceVersion"
    );
    private static final Set<String> NUMERIC_FIELDS = set(
        "elapsedMs", "waitMs", "durationMs", "sdk", "width", "height", "densityDpi",
        "refreshMilliHz", "attempt", "retryCount", "resultCode", "state", "mode",
        "stream", "volume", "maxVolume", "sampleRate", "channels", "bufferSize",
        "frames", "writtenBytes", "playbackHeadFrames", "packetCount", "timeoutCount",
        "usbDeviceCount", "usbInterfaceCount", "endpointCount", "frameCount", "fpsMilli",
        "candidateCount", "triedCount", "targetRate", "peak", "meanAbs", "errors", "capturedPackets",
        "requestedRate", "requestedChannels", "rateMin", "rateMax", "channelsMin", "channelsMax", "untriedCandidateCount", "omittedCandidateCount",
        "negotiatedRate", "negotiatedChannels", "errno", "card", "controlCount", "keyCode", "keyAction", "keyRepeatCount", "keySource", "keyFlags", "wheelAction", "mediaIndex", "oemServiceVersion",
        "failureCount", "retryCount", "retryInMs", "sessionCount", "appleDevicesPresent", "connectAttempt", "installedCode",
        "payloadBytes", "transferBytes", "listenerPort", "tcpSynToPort", "startFlushedAgoMs", "firstNcmBulkOutAcceptedAgoMs", "ncmNetworkReadyAgoMs", "tcpSynBaseline", "tcpSynCurrent", "lastTcpSynAgeMs", "lastIpv4TcpSynAgeMs", "lastRxMdnsServiceAgeMs", "lastRxMdnsServiceMask", "lastRxMdnsServiceQueryMask", "lastRxMdnsServiceResponseMask",
        "ipVersion", "ipProtocol", "tcpSourcePort", "tcpDestinationPort", "tcpFlags", "frameBytes",
        "deviceVid", "devicePid", "deviceClass", "deviceSubclass", "deviceProtocol", "usbInterfaceCount", "appleDevicesPresent", "usbSpeedMbps", "usbConfiguration", "oemFrameLength", "oemHeader0", "oemHeader1", "width", "height", "requestedFps", "usbStartupProfile", "vpnWaitMs", "beforeServiceMs", "totalMs", "uptimeMs", "ageMs", "mtu", "localPort", "usb_discovery", "usb_permission", "descriptors", "usb_reenumeration", "configuration_takeover", "usbmux_open", "ncm_open", "usbmux_handshake", "lockdown_pairing", "carkit_tls", "iap2_setup", "mfi_identity", "vpn_bridge", "airplay_listener", "iap2_auth_and_phone_start", "mfi_authentication", "phone_availability", "phone_projection_start", "first_video", "video_ready"
    );
    private static final Set<String> BOOLEAN_FIELDS = set(
        "connected", "videoReady", "surfaceValid", "granted", "success", "muted",
        "active", "musicActive", "phonePresent", "speakerphone", "bluetoothSco",
        "bluetoothA2dp", "wiredHeadset", "microphoneMuted", "nativeProbeLoaded", "candidateListTruncated",
        "readOnly", "snapshotTruncated", "keyHandled", "keyIsSiriCandidate", "devicePermission", "usbSysfsReadable", "knownProfileMatched", "receiverRegistered",
        "serviceBusy", "paused", "launchPending", "usbLinked", "activeSession", "tunnelOpen",
        "vpnRequired", "vpnUsed", "ipv4", "ipv6", "tcp", "udp", "tcpSynSinceNcmOpen", "tcpSynSinceStart", "tcpSynAfterStartFlushAndNetworkReady", "ipv4TcpSynSinceStart", "ipv4TcpSynAfterStartFlushAndNetworkReady", "anyTcpSynAfterStartFlushAndNetworkReady",
        "serviceDiscoverySinceStart", "serviceDiscoveryQuiet"
    );
    private static final Set<String> ENUM_FIELDS = set("stage", "phase", "outcome", "status", "reason", "strategy", "eventType", "keyDecision", "keyPath", "usbTransition", "usbVersion", "diagnosticCode", "result", "errorType", "origin", "causeType", "decision", "backend", "networkBackend", "family", "service", "connection");
    private static final Set<String> ALSA_PATH_FIELDS = set("devicePath", "selectedPath", "retainedPath", "fromPath", "toPath", "rememberedPath");
    private static final Set<String> ALSA_SUMMARY_FIELDS = set("candidateSummary", "attemptSummary", "alsaCardsSummary", "alsaPcmSummary", "mixerSnapshot", "usbInterfaceSummary", "diagnosticSummary");
    private static final Set<String> ALSA_TOKEN_FIELDS = set("profileKey", "source", "audioType", "result", "fallbackTarget", "stage", "phase");

    private static final class EventCandidate {
        final long time; final JSONObject event; final JSONObject acknowledged; final String id; final boolean network; final boolean networkMilestone;
        EventCandidate(long time, JSONObject event, JSONObject acknowledged, boolean network, boolean networkMilestone) {
            this.time = time; this.event = event; this.acknowledged = acknowledged;
            this.id = acknowledged.optString("id", ""); this.network = network; this.networkMilestone = networkMilestone;
        }
    }

    private static final class FilteredEvents {
        final JSONArray events = new JSONArray();
        final JSONArray acknowledgedRows = new JSONArray();
    }

    private CompatibilityTools() {}

    private static Set<String> set(String... values) {
        HashSet<String> result = new HashSet<String>();
        for (String value : values) result.add(value);
        return result;
    }

    static void open(final MainActivity activity) {
        if (activity.busy || activity.closed) return;
        if (activity.connecting) {
            WiredService.recordStartupObservation();
            String connection = WiredService.currentConnectionId();
            boolean ready = WiredService.isVideoReady();
            boolean valid = activity.isProjectionSurfaceReady();
            try {
                MainActivity.record(activity, "PROJECTION_FEEDBACK_MARK", new JSONObject()
                    .put("phase", "feedback_open").put("videoReady", ready).put("surfaceValid", valid)
                    .put("diagnosticSummary", "phase=feedback_open connection=" + connection
                        + " videoReady=" + ready + " surfaceValid=" + valid
                        + " frames=" + WiredService.renderedVideoFrames()));
            } catch (Exception ignored) { }
            requireConsent(activity, new Runnable() { public void run() { askIssue(activity); } });
            return;
        }
        final List<String> pending = PendingAttachmentReports.read(
            activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PENDING_CARLIFE, ""));
        final String[] options = pending.isEmpty()
            ? new String[] {"车型匹配与版本历史", "提交问题说明和诊断", "上传范围与隐私说明"}
            : new String[] {"车型匹配与版本历史", "提交问题说明和诊断", "上传范围与隐私说明", "补传 CarLife 附件"};
        new AlertDialog.Builder(activity).setTitle("车型兼容")
            .setItems(options, new DialogInterface.OnClickListener() { public void onClick(DialogInterface dialog, int which) {
                if (which == 0) requireConsent(activity, new Runnable() { public void run() { showCatalog(activity); } });
                else if (which == 1) requireConsent(activity, new Runnable() { public void run() { askIssue(activity); } });
                else if (which == 2) showPrivacy(activity);
                else requireConsent(activity, new Runnable() { public void run() { chooseCarLifeRetry(activity, pending); } });
            }}).setNegativeButton("关闭", null).show();
    }

    static void checkForUpdate(final MainActivity activity) {
        if (activity.busy || activity.closed || activity.connecting) return;
        requireConsent(activity, new Runnable() { public void run() { checkCompatibleUpdate(activity); }});
    }

    private static void checkCompatibleUpdate(final MainActivity activity) {
        if (activity.busy || activity.closed || activity.connecting) return;
        activity.busy = true;
        activity.showOperation("正在检查本车机的更新…");
        activity.worker.execute(new Runnable() { public void run() {
            try {
                final PackageInfo installed = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
                JSONObject response = post("/catalog", new JSONObject().put("profile", profile(activity)).put("installedVersionCode", installed.versionCode));
                JSONArray versions = response.optJSONArray("versions");
                JSONObject newest = null; int newestSort = Integer.MIN_VALUE; int updateCount = 0;
                if (versions != null) for (int i = 0; i < versions.length(); i++) {
                    JSONObject item = versions.optJSONObject(i); if (item == null) continue;
                    String track = item.optString("trackLabel", "");
                    if (!"车型测试".equals(track) && !"公开兼容入口".equals(track)) continue;
                    if (item.optInt("versionCode", 0) <= installed.versionCode) continue;
                    updateCount++;
                    int sort = item.optInt("sortCode", item.optInt("versionCode", 0));
                    if (newest == null || sort > newestSort) { newest = item; newestSort = sort; }
                }
                final JSONObject update = newest;
                final int candidateCount = updateCount;
                try { MainActivity.record(activity, "VERSION_UPDATE_CHECK", new JSONObject().put("installedCode", installed.versionCode).put("candidateCount", candidateCount).put("status", update == null ? "up_to_date" : "update_available")); } catch (Exception ignored) {}
                activity.runOnUiThread(new Runnable() { public void run() {
                    activity.busy = false;
                    if (activity.closed) return;
                    if (update == null) {
                        new AlertDialog.Builder(activity).setTitle("已是最新版本").setMessage("当前车机没有更高的兼容版本。").setPositiveButton("确定", null).show();
                        return;
                    }
                    String notes = update.optString("notes", "");
                    String message = "当前：" + installed.versionName + "\n可更新：" + update.optString("versionName") + "\n\n" + notes + "\n\nAPK 将先进行 SHA-256 和版本校验，再交给系统安装器。";
                    new AlertDialog.Builder(activity).setTitle("发现本车型更新").setMessage(message)
                        .setNegativeButton("稍后", null)
                        .setPositiveButton("下载并安装", new DialogInterface.OnClickListener() { public void onClick(DialogInterface dialog, int which) { download(activity, update); }}).show();
                }});
            } catch (final Exception e) { finishError(activity, "检查在线更新失败", e); }
        }});
    }

    private static void requireConsent(final MainActivity activity, final Runnable accepted) {
        SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (prefs.getBoolean("consent", false) && CONSENT_VERSION.equals(prefs.getString("consent_version", ""))) { accepted.run(); return; }
        new AlertDialog.Builder(activity).setTitle("上传前请阅读")
            .setMessage(privacyText())
            .setPositiveButton("同意并继续", new DialogInterface.OnClickListener() { public void onClick(DialogInterface dialog, int which) {
                activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("consent", true).putString("consent_version", CONSENT_VERSION).commit();
                accepted.run();
            }}).setNegativeButton("拒绝", null).show();
    }

    private static String privacyText() {
        return "只有你主动打开车机兼容功能并确认后，应用才会联网。点击在线更新时会发送车机型号、Android API、分辨率和当前应用版本用于匹配版本，不会在检查更新时上传日志。\n\n常规报告自动包含可读取的原厂车型代码、车机与固件版本、屏幕规格、DiPlay 版本、随机连接编号、筛选后的诊断事件、ALSA 声卡/PCM 与只读 mixer 值、麦克风候选、错误阶段/errno、USB 状态和时序、方向盘按键观察，以及用户态 IPv6/TCP/UDP 网络状态计数。若 AirPlay 请求处理器抛出异常，本版还会记录该失败请求的解析后方法、路径、协议、请求头（最多 4 KB）、请求体（最多 8 KB，Base64 编码）、异常原文和堆栈（分别最多 2 KB / 6 KB），以及已收到的 iPhone 名称、设备 ID、Wi-Fi MAC、型号和系统/来源版本。报告筛选最多保留 1 条此类事件。它不采集连续的 CarPlay 音视频流、通话音频或麦克风录音。\n\n失败事件会包含请求内容、异常详情和手机标识，可能包含请求中的认证或设备信息。请仅在你同意该采集范围时提交。车机本地日志最多保留 24 小时，上传成功后清除已确认上传的记录；服务器报告保留到手动删除。\n\n拒绝上传不会影响本地有线 CarPlay。上传前会再次确认。当前公网报告接口使用未加密 HTTP；介意时请拒绝上传。";
    }

    private static void showPrivacy(Activity activity) {
        new AlertDialog.Builder(activity).setTitle("发送哪些数据").setMessage(privacyText() +
                "\n\n安装了原厂百度 CarLife 的 API 17 车机可以随反馈附带 CarLife 安装包及可读取的同名 ODEX，供方向盘按键适配分析。提交时可取消勾选。附件与报告关联，安装包之外的 CarLife 应用数据不会读取。")
            .setPositiveButton("知道了", null)
            .setNegativeButton("撤回上传同意", new DialogInterface.OnClickListener() { public void onClick(DialogInterface dialog, int which) {
                activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("consent").remove("consent_version").commit();
                android.widget.Toast.makeText(activity, "已撤回。不会再查询版本或提交报告，除非你重新同意。", android.widget.Toast.LENGTH_LONG).show();
            }}).show();
    }

    private static JSONObject profile(Context context) throws Exception {
        JSONObject p = new JSONObject();
        p.put("sdk", Build.VERSION.SDK_INT).put("release", clean(Build.VERSION.RELEASE, 40))
            .put("manufacturer", clean(Build.MANUFACTURER, 80)).put("model", clean(Build.MODEL, 80))
            .put("device", clean(Build.DEVICE, 80)).put("product", clean(Build.PRODUCT, 80))
            .put("board", clean(Build.BOARD, 80)).put("hardware", clean(Build.HARDWARE, 80));
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        p.put("width", metrics.widthPixels).put("height", metrics.heightPixels).put("densityDpi", metrics.densityDpi);
        float refresh = 0f;
        try {
            WindowManager manager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            Display display = manager == null ? null : manager.getDefaultDisplay();
            if (display != null) refresh = display.getRefreshRate();
        } catch (Throwable ignored) {}
        p.put("refreshMilliHz", Math.round(refresh * 1000f));
        return p;
    }

    private static String clean(String value, int max) {
        if (value == null) return "";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < value.length() && out.length() < max; i++) {
            char c = value.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '.' || c == '_' || c == '-' || c == ' ') out.append(c);
        }
        return out.toString().trim();
    }

    private static void showCatalog(final MainActivity activity) {
        if (activity.busy || activity.closed) return;
        activity.busy = true;
        activity.showOperation("正在读取本机匹配的版本清单…");
        activity.worker.execute(new Runnable() { public void run() {
            try {
                int installedCode = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionCode;
                JSONObject response = post("/catalog", new JSONObject().put("profile", profile(activity)).put("installedVersionCode", installedCode));
                final JSONArray versions = response.optJSONArray("versions");
                final String profileLabel = response.optJSONObject("profileSummary") == null ? "本机环境" : response.optJSONObject("profileSummary").optString("label", "本机环境");
                final String[] labels = new String[versions == null ? 0 : versions.length()];
                if (versions != null) for (int i = 0; i < versions.length(); i++) {
                    JSONObject item = versions.getJSONObject(i);
                    labels[i] = item.optString("trackLabel", "历史版本") + "  ·  " + item.optString("versionName") +
                        (item.optBoolean("requiresUninstall") ? "  ·  需先卸载" : "");
                }
                activity.runOnUiThread(new Runnable() { public void run() {
                    activity.busy = false;
                    if (activity.closed) return;
                    if (labels.length == 0) { activity.showOperation("服务器暂时没有适用于本机的版本。"); return; }
                    new AlertDialog.Builder(activity).setTitle("匹配：" + profileLabel)
                        .setItems(labels, new DialogInterface.OnClickListener() { public void onClick(DialogInterface dialog, int which) { confirmDownload(activity, versions, which); }})
                        .setNegativeButton("关闭", null).show();
                }});
            } catch (final Exception e) { finishError(activity, "读取版本清单失败", e); }
        }});
    }

    private static void confirmDownload(final MainActivity activity, JSONArray versions, int which) {
        try {
            final JSONObject item = versions.getJSONObject(which);
            String message = item.optString("notes", "") + "\n\nSHA-256：" + item.optString("sha256") +
                (item.optBoolean("requiresUninstall") ? "\n\n这是旧版本。请先在车机设置中卸载当前 DiPlay，再安装下载的 APK。下载文件保存在公共 Download/DiPlayVersions 目录，卸载应用不会删除该文件；卸载会清除应用内部状态。" : "\n\n下载后会调用 Android 安装器；系统仍会显示安装确认。");
            new AlertDialog.Builder(activity).setTitle(item.optString("versionName"))
                .setMessage(message).setPositiveButton("下载 APK", new DialogInterface.OnClickListener() { public void onClick(DialogInterface dialog, int w) { download(activity, item); }})
                .setNegativeButton("取消", null).show();
        } catch (Exception e) { activity.showOperation("版本信息读取失败。"); }
    }

    private static void download(final MainActivity activity, final JSONObject item) {
        if (activity.busy || activity.closed) return;
        activity.busy = true;
        activity.showOperation("正在下载并校验 APK…");
        activity.worker.execute(new Runnable() { public void run() {
            try {
                String digest = item.getString("sha256");
                long size = item.getLong("size");
                if (!digest.matches("[a-f0-9]{64}") || size < 1 || size > MAX_APK) throw new Exception("版本清单或文件大小无效");
                File folder = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "DiPlayVersions");
                if (!folder.isDirectory() && !folder.mkdirs()) throw new Exception("无法创建公共下载目录");
                File target = new File(folder, "DiPlay-" + digest + ".apk");
                if (!target.isFile() || target.length() != size || !digest.equals(sha256(target))) {
                    File part = new File(folder, "DiPlay-" + digest + ".part");
                    if (part.exists()) part.delete();
                    HttpURLConnection connection = open("/apk/" + digest);
                    try {
                        if (connection.getResponseCode() != 200) throw new Exception("下载 HTTP " + connection.getResponseCode());
                        InputStream in = connection.getInputStream();
                        FileOutputStream out = new FileOutputStream(part);
                        try {
                            byte[] buffer = new byte[8192]; int n; long total = 0;
                            while ((n = in.read(buffer)) != -1) { total += n; if (total > size || total > MAX_APK) throw new Exception("APK 超出清单大小"); out.write(buffer, 0, n); }
                        } finally { try { in.close(); } catch (Exception ignored) {} try { out.close(); } catch (Exception ignored) {} }
                    } finally { connection.disconnect(); }
                    if (part.length() != size || !digest.equals(sha256(part))) { part.delete(); throw new Exception("APK 校验失败，未安装"); }
                    if (target.exists() && !target.delete()) { part.delete(); throw new Exception("无法替换不完整的 APK"); }
                    if (!part.renameTo(target)) { part.delete(); throw new Exception("无法保存已校验的 APK"); }
                }
                final File verified = target;
                PackageInfo archive = activity.getPackageManager().getPackageArchiveInfo(verified.getAbsolutePath(), 0);
                if (archive == null || !activity.getPackageName().equals(archive.packageName) ||
                    archive.versionCode != item.getInt("versionCode") ||
                    !item.getString("versionName").equals(archive.versionName)) throw new Exception("下载的 APK 与版本清单不匹配");
                activity.runOnUiThread(new Runnable() { public void run() {
                    activity.busy = false;
                    if (activity.closed) return;
                    activity.showOperation("APK 已校验并保存到：" + verified.getAbsolutePath());
                    if (item.optBoolean("requiresUninstall")) {
                        new AlertDialog.Builder(activity).setTitle("旧版已下载")
                            .setMessage("文件已保存到公共下载目录：\n" + verified.getAbsolutePath() +
                                "\n\n请先在车机设置中卸载当前 DiPlay，然后用文件管理器打开这个 APK 安装。下载文件会保留，DiPlay 的应用内部数据会被清除。")
                            .setPositiveButton("知道了", null).show();
                        return;
                    }
                    try {
                        Intent install = new Intent(Intent.ACTION_VIEW);
                        install.setDataAndType(Uri.fromFile(verified), "application/vnd.android.package-archive");
                        install.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        activity.startActivity(install);
                    } catch (Exception e) {
                        new AlertDialog.Builder(activity).setTitle("APK 已下载")
                            .setMessage("已保存到公共下载目录：\n" + verified.getAbsolutePath() + "\n请用文件管理器打开安装。")
                            .setPositiveButton("知道了", null).show();
                    }
                }});
            } catch (final Exception e) { finishError(activity, "下载未完成", e); }
        }});
    }

    private static void askIssue(final MainActivity activity) {
        askIssue(activity, "", true, WiredTrialObservation.EMPTY, false);
    }

    static void openNavigationTrialReport(final MainActivity activity, final String draft) {
        requireConsent(activity, new Runnable() {
            @Override public void run() {
                askIssue(activity, draft, false, WiredTrialObservation.EMPTY, true);
            }
        });
    }

    private static void askIssue(final MainActivity activity, String draft, boolean attachPreviouslySelected,
                                 WiredTrialObservation previous, final boolean navigationTrial) {
        final EditText input = new EditText(activity);
        input.setSingleLine(false);
        input.setMinLines(2);
        input.setMaxLines(5);
        input.setHint("例如，打电话没有声音");
        input.setText(draft);
        input.setSelection(input.length());
        TextView hint = new TextView(activity);
        hint.setText(navigationTrial
            ? "已填入导航对照结果。连接、音频格式、音轨和焦点的记录会随报告提交。"
            : "只需描述遇到的问题。车机、声卡、通话和方向盘诊断由程序自动附带。");
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * activity.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, 0);
        box.addView(hint);
        box.addView(input);
        final boolean targeted = Build.VERSION.SDK_INT == 17
            && Build.MANUFACTURER != null && "atc".equalsIgnoreCase(Build.MANUFACTURER.trim())
            && Build.MODEL != null && "at8317_1753788561".equalsIgnoreCase(Build.MODEL.trim());
        final WiredTrialObservation.Trial[] trials = WiredTrialObservation.Trial.values();
        final Spinner[] choices = new Spinner[trials.length];
        if (targeted && !navigationTrial) {
            for (WiredTrialObservation.Trial trial : trials) {
                TextView label = new TextView(activity);
                label.setText(trial.title);
                box.addView(label);
                Spinner choice = new Spinner(activity);
                ArrayAdapter<String> adapter = new ArrayAdapter<String>(
                    activity, android.R.layout.simple_spinner_item, trial.labels());
                adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                choice.setAdapter(adapter);
                choice.setSelection(previous.choice(trial));
                choices[trial.ordinal()] = choice;
                box.addView(choice);
            }
        }
        final CheckBox carLife = new CheckBox(activity);
        if (!navigationTrial && !activity.connecting && CarLifeArtifactUpload.hasCarLife(activity)) {
            carLife.setText("附带原厂百度 CarLife 安装包，用于分析方向盘按键");
            final String saved = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PENDING_CARLIFE, "");
            boolean canAddAttachment = PendingAttachmentReports.read(saved).size() < MAX_PENDING_CARLIFE;
            carLife.setEnabled(canAddAttachment);
            carLife.setChecked(canAddAttachment && attachPreviouslySelected);
            box.addView(carLife);
            if (!canAddAttachment) {
                TextView pendingHint = new TextView(activity);
                pendingHint.setText("待补传的附件较多。仍可提交报告，也可先在问题反馈中补传附件。");
                box.addView(pendingHint);
            }
        }

        ScrollView form = new ScrollView(activity);
        form.addView(box);
        final AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("描述遇到的问题")
            .setView(form).setPositiveButton("继续", null).setNegativeButton("取消", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View view) {
                int[] selected = new int[trials.length];
                for (int i = 0; i < selected.length; i++) {
                    if (choices[i] != null) selected[i] = choices[i].getSelectedItemPosition();
                }
                final WiredTrialObservation observation = new WiredTrialObservation(selected);
                final String draft = input.getText().toString().replaceAll("^[\\s\\p{Z}]+|[\\s\\p{Z}]+$", "");
                final String issue = draft.isEmpty() ? observation.description() : draft;
                if (issue.isEmpty() || issue.length() > 1000) {
                    input.setError(issue.isEmpty() ? "请填写问题现象" : "问题说明最多 1000 个字符");
                    return;
                }
                final boolean attachCarLife = !activity.connecting && carLife.isChecked();
                dialog.dismiss();
                new AlertDialog.Builder(activity).setTitle("确认提交")
                    .setMessage("将问题说明、所选测试结果和自动采集的诊断发送到维护者的服务器。诊断范围请见上传说明。公网传输使用 HTTP。" +
                        (attachCarLife ? "\n\n报告收到后会单独传送原厂百度 CarLife 的 APK 和可读取的同名 ODEX，用于方向盘按键适配。" : ""))
                    .setPositiveButton("确认提交", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface ignored, int button) { sendReport(activity, issue, attachCarLife, observation); }
                    })
                    .setNegativeButton("返回修改", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface ignored, int button) { askIssue(activity, draft, attachCarLife, observation, navigationTrial); }
                    }).show();
            }
        });
    }

    private static void sendReport(final MainActivity activity, final String issue, final boolean includeCarLife,
                                   final WiredTrialObservation observation) {
        if (!beginReportJob(activity, "正在筛选并提交兼容性报告…")) return;
        try { activity.worker.execute(new Runnable() { public void run() {
            try {
                UsbPresenceLog.recordCurrentPhones(activity, "report_submit");
                FilteredEvents filtered = filterEvents(MainActivity.snapshot(activity));
                if (!observation.description().isEmpty()) {
                    JSONObject last = filtered.events.optJSONObject(filtered.events.length() - 1);
                    filtered.events.put(observation.event(last == null ? 0 : last.optLong("offsetMs", 0)));
                }
                String version = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
                JSONObject alsaEnvironment = CompatibilityEvidence.alsaEnvironment(activity);
                CompatibilityEvidence.appendIdentity(filtered.events, VehicleIdentityEvidence.collect(activity));
                filtered.events.put(registeredAvcDecoders());
                JSONObject body = new JSONObject().put("profile", profile(activity)).put("appVersion", version)
                    .put("issue", issue).put("events", filtered.events).put("alsaEnvironment", alsaEnvironment);
                if (includeCarLife) body.put("carLifeArtifactsRequested", true)
                    .put("carLifeMetadata", CarLifeArtifactUpload.carLifeMetadata(activity));
                JSONObject receipt = post("/report", body);
                String reportId = receipt.optString("id");
                if (!PendingAttachmentReports.isReportId(reportId) ||
                    receipt.optInt("events", -1) != filtered.events.length()) {
                    throw new java.io.IOException("服务器回执与本次报告不匹配");
                }
                boolean retrySaved = includeCarLife && saveCarLifeRetry(activity, reportId);
                String message = "提交成功。报告编号：" + reportId + "\n上传事件：" + receipt.optInt("events") + " 条。";
                try {
                    MainActivity.acknowledge(activity, filtered.acknowledgedRows);
                    message += "\n已清除本次确认上传的本地记录，未上传或并发新增记录保留。";
                } catch (Exception cleanupFailure) {
                    message += "\n服务器已保存报告，本地记录暂未清理。";
                }
                if (includeCarLife) message += uploadCarLife(activity, reportId, retrySaved);
                showReportResult(activity, "已收到", message);
            } catch (final Exception e) { finishError(activity, "报告提交失败；本地诊断日志保留未改动", e); }
            finally { REPORT_RUNNING.set(false); }
        }}); } catch (RuntimeException e) {
            REPORT_RUNNING.set(false);
            finishError(activity, "报告提交未启动", e);
        }
    }

    private static boolean beginReportJob(MainActivity activity, String status) {
        if (activity.busy || activity.closed || activity.isFinishing()) return false;
        if (!REPORT_RUNNING.compareAndSet(false, true)) {
            activity.showOperation("已有报告任务正在结束，请稍后再试。");
            return false;
        }
        activity.busy = true;
        activity.showOperation(status);
        return true;
    }

    private static boolean saveCarLifeRetry(Context context, String reportId) {
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String pending = prefs.getString(PENDING_CARLIFE, "");
            return PendingAttachmentReports.read(pending).size() < MAX_PENDING_CARLIFE &&
                prefs.edit().putString(PENDING_CARLIFE, PendingAttachmentReports.append(pending, reportId)).commit();
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private static void chooseCarLifeRetry(final MainActivity activity, final List<String> pending) {
        new AlertDialog.Builder(activity).setTitle("选择要补传附件的报告")
            .setItems(pending.toArray(new String[0]), new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface dialog, int which) {
                    retryCarLife(activity, pending.get(which));
                }
            }).setNegativeButton("取消", null).show();
    }

    private static void retryCarLife(final MainActivity activity, final String reportId) {
        if (!beginReportJob(activity, "正在补传 CarLife 附件…")) return;
        try { activity.worker.execute(new Runnable() { public void run() {
            try {
                showReportResult(activity, "CarLife 附件", "报告编号：" + reportId +
                    "\n诊断报告此前已收到。" + uploadCarLife(activity, reportId, true));
            } finally { REPORT_RUNNING.set(false); }
        }}); } catch (RuntimeException e) {
            REPORT_RUNNING.set(false);
            finishError(activity, "补传附件未启动，诊断报告此前已收到", e);
        }
    }

    private static String uploadCarLife(final MainActivity activity, final String reportId, boolean saved) {
        String retry = saved ? "\n可在「问题反馈 → 补传 CarLife 附件」继续提交。" :
            "\n车机暂未保存附件补传记录。仍可在下次提交问题时附带安装包。";
        try {
            JSONObject result = CarLifeArtifactUpload.collect(activity, reportId, new CarLifeArtifactUpload.Progress() {
                public void onArtifact(String kind, final int index, final int total) {
                    activity.runOnUiThread(new Runnable() { public void run() {
                        if (!activity.closed) activity.showOperation("日志已收到，正在传送 CarLife 附件（" + index + "/" + total + "）…");
                    }});
                }
            });
            StringBuilder message = new StringBuilder();
            JSONArray files = result.getJSONArray("artifacts");
            for (int i = 0; i < files.length(); i++) {
                JSONObject file = files.getJSONObject(i);
                String status = file.optString("status");
                boolean apk = "carlife-apk".equals(file.optString("kind"));
                message.append("\nCarLife ").append(apk ? "APK" : "ODEX");
                if ("uploaded".equals(status) || "reused".equals(status)) message.append(" 已确认收到。");
                else if (!apk && ("missing".equals(status) || "optional_unreadable".equals(status))) {
                    message.append(" 不可读取或未安装，已跳过。");
                } else message.append(" 暂未收到。");
            }
            if (!"complete".equals(result.optString("status"))) return message.append(retry).toString();
            if (saved) {
                SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                String remaining = PendingAttachmentReports.complete(prefs.getString(PENDING_CARLIFE, ""), reportId);
                if (!prefs.edit().putString(PENDING_CARLIFE, remaining).commit()) {
                    message.append("\n车机暂未写入附件完成状态，可补传核对。");
                }
            }
            return message.toString();
        } catch (Exception failure) {
            return "\nCarLife 附件暂未确认收到。" + retry;
        }
    }

    private static void showReportResult(final MainActivity activity, final String title, final String message) {
        activity.runOnUiThread(new Runnable() { public void run() {
            activity.busy = false;
            if (!activity.closed && !activity.isFinishing()) {
                new AlertDialog.Builder(activity).setTitle(title).setMessage(message).setPositiveButton("确定", null).show();
            }
        }});
    }

    private static final Pattern DIAGNOSTIC_TOKEN = Pattern.compile("([A-Za-z][A-Za-z0-9_]*)=([^\\s;]+)");
    private static final Pattern MUSIC_SUMMARY_NUMBER = Pattern.compile("-?[0-9]{1,16}");
    private static final String VIDEO_RX_WINDOW = "video_rx_window";
    private static final String VIDEO_RENDER_WINDOW = "video_render_window";
    private static final String VIDEO_USB_WINDOW = "video_usb_window";
    private static final String VIDEO_CALIBRATION_SAMPLE = "VIDEO_CALIBRATION_SAMPLE";
    private static final String VIDEO_CALIBRATION_RESULT = "VIDEO_CALIBRATION_RESULT";
    private static final String[] VIDEO_WINDOW_STAGES = {VIDEO_RX_WINDOW, VIDEO_RENDER_WINDOW, VIDEO_USB_WINDOW};
    private static final int MIN_VIDEO_WINDOWS_PER_STAGE = 3;
    private static final int MAX_VIDEO_WINDOWS_PER_STAGE = 18;
    private static final int VIDEO_SUMMARY_CHARS = 768;
    private static final String NAV_PLAYBACK_EVIDENCE = "NAV_PLAYBACK_EVIDENCE";
    private static final int NAV_PLAYBACK_BYTES = 18_000;
    private static final int NAV_PLAYBACK_CONNECTIONS = 4;
    private static final Pattern NAV_CONNECTION = Pattern.compile("(?:^| )connection=([A-Za-z0-9_.:-]{1,48})(?: |$)");
    private enum NavigationEvidence {
        MARKER(8), SETUP(6), BURST(10), STREAM_STATE(16);

        final int events;
        NavigationEvidence(int events) { this.events = events; }

        static NavigationEvidence of(String phase) {
            if ("trial_start".equals(phase) || "trial_result".equals(phase) || "trial_finish".equals(phase)
                || "trial_cancel".equals(phase))
                return MARKER;
            if ("setup".equals(phase)) return SETUP;
            if ("burst_sample".equals(phase)) return BURST;
            return STREAM_STATE;
        }
    }
    private enum TrialEvidence {
        CALIBRATION_RESULT(1, 1_000),
        CALIBRATION_SAMPLE(4, 4_000),
        STARTUP(8, 5_000),
        PROCESS_RECOVERY(4, 4_200),
        BOOT_BROADCAST(4, 1_800),
        NEIGHBOR_WARMUP(8, 3_000),
        CALL_RETURN(18, 11_000),
        WINDOW_LIFECYCLE(10, 3_500),
        OEM_WINDOW(8, 4_500),
        VOLUME_KEY(8, 2_800);

        final int events;
        final int bytes;
        TrialEvidence(int events, int bytes) { this.events = events; this.bytes = bytes; }

        boolean isCalibration() {
            return this == CALIBRATION_RESULT || this == CALIBRATION_SAMPLE;
        }
    }
    private static final Pattern SAFE_CODEC_NAME = Pattern.compile("[A-Za-z0-9_.-]{1,96}");
    private static final Set<String> VIDEO_RECEIVE_FIELDS = orderedVideoFields(
        "width", "height", "requestedFps", "windowMs", "streamType",
        "receivedFrames", "receivedFpsMilli", "regularSenderPairs", "regularArrivalOver100Ms",
        "regularDeliveryJitterMaxMs", "decryptSamples", "decryptOver33Ms",
        "packets", "bytes",
        "senderGapSamples", "senderGapMaxMs", "arrivalGapMaxMs", "deliveryJitterMaxMs",
        "readMaxMs", "headerReadMaxMs", "bodyReadMaxMs", "readsOver250Ms", "processMaxUs",
        "decryptAvgUs", "decryptMaxUs");
    private static final Set<String> VIDEO_RENDER_FIELDS = orderedVideoFields(
        "width", "height", "requestedFps", "windowMs", "streamType",
        "decoderInputFrames", "decoderOutputFrames", "decodeAgeSamples", "decodeAgeMeanUs",
        "decodeAgeOver16Ms", "decodeAgeOver33Ms", "decodeAgeOver66Ms", "codecInputCapacityDrops",
        "oversizedAccessUnitDrops", "submittedFrames", "submittedFpsMilli", "skippedFrames",
        "queueDepth", "queuePeak", "droppedFrames", "queueMaxMs", "decodeMaxMs", "surfaceGapMaxMs",
        "releaseMaxUs", "dequeueOverrunMaxUs", "inputMaxUs", "inFlightPeak", "receiveToSurfaceMaxMs",
        "paceHeldFrames", "paceHoldMaxMs", "pressureSkips", "earlyInputReleases", "inputReadyAfterEarlyRelease");
    private static final Set<String> VIDEO_USB_FIELDS = orderedVideoFields(
        "windowMs", "usbReadCalls", "usbPositiveReads", "usbBytes", "usbTimeouts", "usbEmptyReads",
        "usbErrors", "usbReadMaxUs", "usbGapMaxMs", "usbSilenceAtEndMs");
    private static final Set<String> VIDEO_FORMAT_FIELDS = orderedVideoFields(
        "width", "height", "cropLeft", "cropTop", "cropRight", "cropBottom");
    private static final Pattern VIDEO_METRIC_NUMBER = Pattern.compile("[0-9]{1,10}");

    private static Set<String> orderedVideoFields(String... names) {
        return new java.util.LinkedHashSet<String>(java.util.Arrays.asList(names));
    }

    private static String usbCapabilityConnection(JSONArray source) {
        String latest = null, latestAuthorized = null;
        HashSet<String> finished = new HashSet<String>();
        for (int i = source.length() - 1; i >= 0; i--) {
            JSONObject row = source.optJSONObject(i);
            if (row == null) continue;
            String event = row.optString("event");
            if (!event.startsWith(USB_CAPABILITIES + " ")) continue;
            try {
                JSONObject detail = new JSONObject(event.substring(USB_CAPABILITIES.length() + 1));
                String connection = detail.optString("connection");
                if (connection.isEmpty()) continue;
                if (latest == null) latest = connection;
                String phase = detail.optString("phase");
                if ("terminal".equals(phase)) finished.add(connection);
                if ("authorized".equals(phase)) {
                    if (finished.contains(connection)) return connection;
                    if (latestAuthorized == null) latestAuthorized = connection;
                }
            } catch (JSONException ignored) {}
        }
        return latestAuthorized != null ? latestAuthorized : latest;
    }

    private static FilteredEvents filterEvents(JSONArray source) throws Exception {
        FilteredEvents result = new FilteredEvents();
        ArrayList<EventCandidate> selected = new ArrayList<EventCandidate>();
        EnumMap<NavigationEvidence, LinkedHashMap<String, List<EventCandidate>>> navigation =
            new EnumMap<NavigationEvidence, LinkedHashMap<String, List<EventCandidate>>>(NavigationEvidence.class);
        for (NavigationEvidence category : NavigationEvidence.values())
            navigation.put(category, new LinkedHashMap<String, List<EventCandidate>>());
        long first = Long.MAX_VALUE;
        for (int i = 0; i < source.length(); i++) first = Math.min(first, source.getJSONObject(i).optLong("time", 0));
        if (first == Long.MAX_VALUE) first = 0;
        final int runtimeLimit = 197; // Reserve slots for vehicle, codec, and tester observations.
        int wheelCount = 0, callCount = 0;
        int[] trialCounts = new int[TrialEvidence.values().length];
        int alsaCount = 0, priorityCount = 0;
        int transportCount = 0, networkCount = 0, networkMilestoneCount = 0;
        int usbModeCount = 0, usbCapabilityCount = 0;
        String capabilityConnection = usbCapabilityConnection(source);
        int receivedWindows = 0, renderedWindows = 0, usbWindows = 0, videoContexts = 0;
        HashSet<String> selectedIds = new HashSet<String>();
        // Keep the newest evidence so old unsubmitted logs cannot crowd out this test run.
        // Reserve keys and call events separately so a busy session cannot displace either.
        for (int pass = -2; pass < 4 && selected.size() < runtimeLimit; pass++) {
            for (int i = source.length() - 1; i >= 0 && selected.size() < runtimeLimit; i--) {
                JSONObject row = source.optJSONObject(i); if (row == null) continue;
                String rowId = row.optString("id", ""); if (rowId.length() == 0 || selectedIds.contains(rowId)) continue;
                String raw = row.optString("event", ""); int brace = raw.indexOf('{');
                String type = (brace >= 0 ? raw.substring(0, brace) : raw).trim();
                if (!type.matches("[A-Za-z][A-Za-z0-9_]{0,63}")) continue;
                if (NAV_PLAYBACK_EVIDENCE.equals(type) && pass != -1) continue;
                JSONObject detail = null;
                if (brace >= 0) try { detail = new JSONObject(raw.substring(brace)); } catch (Exception ignored) {}
                if (NAV_PLAYBACK_EVIDENCE.equals(type)) {
                    if (detail == null) continue;
                    String phase = detail.optString("phase", "");
                    String summary = detail.optString("diagnosticSummary", "");
                    NavigationEvidence category = NavigationEvidence.of(phase);
                    if (!SAFE_TOKEN.matcher(phase).matches() || summary.length() > VIDEO_SUMMARY_CHARS
                        || !SAFE_ALSA_SUMMARY.matcher(summary).matches()) continue;
                    java.util.regex.Matcher connection = NAV_CONNECTION.matcher(summary);
                    String connectionId = category != NavigationEvidence.MARKER && connection.find()
                        ? connection.group(1) : "";
                    LinkedHashMap<String, List<EventCandidate>> sessions = navigation.get(category);
                    List<EventCandidate> recent = sessions.get(connectionId);
                    if (recent == null) {
                        if (sessions.size() >= NAV_PLAYBACK_CONNECTIONS) continue;
                        recent = new ArrayList<EventCandidate>();
                        sessions.put(connectionId, recent);
                    }
                    if (recent.size() >= category.events) continue;
                    long time = row.optLong("time", first);
                    JSONObject event = new JSONObject().put("type", type)
                        .put("offsetMs", Math.min(86400000L, Math.max(0, time - first)))
                        .put("data", new JSONObject().put("phase", phase).put("diagnosticSummary", summary));
                    recent.add(new EventCandidate(time, event, new JSONObject().put("id", rowId), false, false));
                    selectedIds.add(rowId);
                    continue;
                }
                boolean usbCapability = USB_CAPABILITIES.equals(type);
                if (usbCapability) {
                    if (pass != -2 || detail == null || usbCapabilityCount >= MAX_USB_CAPABILITY_EVENTS ||
                        !detail.optString("connection").equals(capabilityConnection)) continue;
                } else if (pass == -2) continue;
                String detailText = detail == null ? "" : detail.optString("detail", "");
                boolean alsa = "MEDIA".equals(type) && isAlsaDiagnostic(detailText);
                boolean wheel = CompatibilityEvidence.isWheel(type);
                boolean call = CompatibilityEvidence.isAudio(type);
                TrialEvidence trial = trialEvidence(type, detail);
                if (trial != null && trial.isCalibration() && pass != -1) continue;
                boolean usbMode = "USB_MODE".equals(type);
                if (usbMode && (usbModeCount >= MAX_USB_MODE_REPORT_EVENTS ||
                        detailText.contains("result=incomplete"))) continue;
                boolean priority = isHighValueDiagnostic(type);
                boolean transport = isTransportDiagnostic(type);
                boolean network = CompatibilityReportPolicy.isNetworkStackEvent(type);
                boolean networkMilestone = network && CompatibilityReportPolicy.isNetworkStackMilestone(type, detailText);
                boolean airplayFailure = "AIRPLAY_FAILURE_RAW".equals(type);
                String videoEvent = videoWindowEvent(type, detailText);
                boolean videoContext = isVideoContext(type) && videoContexts < 6;
                int windows = VIDEO_RX_WINDOW.equals(videoEvent) ? receivedWindows
                    : VIDEO_USB_WINDOW.equals(videoEvent) ? usbWindows : renderedWindows;
                if (videoEvent != null && (pass != 0 ||
                    windows >= MAX_VIDEO_WINDOWS_PER_STAGE)) continue;
                if (pass == -1 && !(wheel && wheelCount < 28 || call && callCount < 32 ||
                        trial != null && trialCounts[trial.ordinal()] < trial.events) ||
                    pass == 0 && videoEvent == null && !videoContext && !usbMode && !((alsa && alsaCount < 40) || (networkMilestone && networkMilestoneCount < 32) || airplayFailure) ||
                    pass == 1 && (alsa || !priority || transport || priorityCount >= 100) ||
                    pass == 2 && (alsa || !transport || transportCount >= 60 || (network && networkCount >= 36)) ||
                    pass == 3 && (alsa || priority)) continue;
                long time = row.optLong("time", first);
                long offset = Math.min(86400000L, Math.max(0, time - first));
                JSONObject safeEvent;
                if (alsa) {
                    safeEvent = new JSONObject().put("offsetMs", offset)
                        .put("type", "ALSA_CAPTURE").put("data", parseAlsaDiagnostic(detailText));
                    alsaCount++;
                } else {
                    JSONObject safe = new JSONObject();
                    if (detail != null) {
                        Iterator<?> keys = detail.keys();
                        while (keys.hasNext()) {
                            String key = String.valueOf(keys.next()); Object value = detail.opt(key);
                            if (airplayFailure && copyAirPlayFailureField(safe, key, value)) {
                                continue;
                            } else if (NUMERIC_FIELDS.contains(key) && value instanceof Number) {
                                double n = ((Number)value).doubleValue(); if (!Double.isNaN(n) && !Double.isInfinite(n) && Math.abs(n) <= 1000000000d) safe.put(key, value);
                            } else if (BOOLEAN_FIELDS.contains(key) && value instanceof Boolean) safe.put(key, value);
                            else if (ENUM_FIELDS.contains(key) && value instanceof String && SAFE_TOKEN.matcher((String)value).matches()) safe.put(key, value);
                            else if (ALSA_SUMMARY_FIELDS.contains(key) && value instanceof String && SAFE_ALSA_SUMMARY.matcher((String)value).matches()) {
                                String text = (String)value;
                                if ("diagnosticSummary".equals(key) && text.length() > VIDEO_SUMMARY_CHARS) {
                                    int split = text.lastIndexOf(' ', VIDEO_SUMMARY_CHARS);
                                    text = text.substring(0, split > 0 ? split : VIDEO_SUMMARY_CHARS);
                                }
                                safe.put(key, text);
                            }
                        }
                    }
                    String code = videoEvent == null ? diagnosticCode(type, detailText) : "";
                    String summary = diagnosticSummary(type, detailText);
                    if (!code.isEmpty()) safe.put("diagnosticCode", code);
                    if (!summary.isEmpty() && !safe.has("diagnosticSummary")) safe.put("diagnosticSummary", summary);
                    if (CompatibilityReportPolicy.isNeighborWarmup(type, detailText)) {
                        safe.put("eventType", CompatibilityReportPolicy.NEIGHBOR_WARMUP_EVENT);
                    }
                    CompatibilityEvidence.addRuntimeContext(type, detail, safe);
                    if (videoEvent != null) {
                        appendVideoWindow(safe, videoEvent, detailText);
                        if (VIDEO_RX_WINDOW.equals(videoEvent)) receivedWindows++;
                        else if (VIDEO_USB_WINDOW.equals(videoEvent)) usbWindows++;
                        else renderedWindows++;
                    } else if ("VIDEO_DECODER_FORMAT".equals(type)) {
                        appendVideoFormat(safe, detailText);
                    } else if ("VIDEO_CONFIG".equals(type)) {
                        StringBuilder videoConfig = new StringBuilder("eventType=video_config");
                        appendVideoSession(videoConfig, safe);
                        safe.put("diagnosticSummary", videoConfig.toString());
                    } else if ("VIDEO_READY".equals(type)) {
                        StringBuilder firstFrame = new StringBuilder("eventType=video_ready");
                        appendVideoSession(firstFrame, safe);
                        safe.put("diagnosticSummary", firstFrame.toString());
                    }
                    if (videoContext) videoContexts++;
                    if (network) {
                        String networkDetail = CompatibilityReportPolicy.safeNetworkDetail(detailText);
                        if (!networkDetail.isEmpty()) safe.put("networkDetail", networkDetail);
                    }
                    safeEvent = new JSONObject().put("offsetMs", offset).put("type", type).put("data", safe);
                    if (priority) priorityCount++;
                    else if (transport) {
                        transportCount++;
                        if (network) networkCount++;
                    }
                }
                selectedIds.add(rowId);
                selected.add(new EventCandidate(time, safeEvent, new JSONObject().put("id", rowId), network, networkMilestone));
                if (usbCapability) usbCapabilityCount++;
                if (usbMode) usbModeCount++;
                if (wheel) wheelCount++;
                if (call) callCount++;
                if (trial != null) trialCounts[trial.ordinal()]++;
                if (networkMilestone) networkMilestoneCount++;
            }
        }
        java.util.Collections.sort(selected, new java.util.Comparator<EventCandidate>() {
            public int compare(EventCandidate left, EventCandidate right) { return left.time < right.time ? -1 : left.time == right.time ? 0 : 1; }
        });
        ArrayList<EventCandidate> bounded = new ArrayList<EventCandidate>();
        HashSet<String> boundedIds = new HashSet<String>();
        int remainingBytes = 42000, networkBudgetBytes = 22000, videoBudgetBytes = 12000;
        int[] trialBytes = new int[TrialEvidence.values().length];
        for (TrialEvidence trial : TrialEvidence.values()) trialBytes[trial.ordinal()] = trial.bytes;
        java.util.Arrays.fill(trialCounts, 0);
        int usbCapabilityBytes = USB_CAPABILITY_REPORT_BYTES;
        for (int i = selected.size() - 1; i >= 0; i--) {
            EventCandidate item = selected.get(i);
            if (!USB_CAPABILITIES.equals(item.event.optString("type"))) continue;
            int size = item.event.toString().getBytes("UTF-8").length + 8;
            if (size > usbCapabilityBytes) continue;
            bounded.add(item); boundedIds.add(item.id); remainingBytes -= size; usbCapabilityBytes -= size;
        }
        // A calibration result and its per-FPS samples are a deliberate test, not periodic windows.
        for (int i = selected.size() - 1; i >= 0; i--) {
            EventCandidate item = selected.get(i);
            TrialEvidence trial = trialEvidence(item.event.optString("type"), item.event.optJSONObject("data"));
            if (trial == null || !trial.isCalibration() || trialCounts[trial.ordinal()] >= trial.events) continue;
            int size = item.event.toString().getBytes("UTF-8").length + 8;
            if (size > remainingBytes || size > trialBytes[trial.ordinal()]) continue;
            bounded.add(item); boundedIds.add(item.id); remainingBytes -= size;
            trialBytes[trial.ordinal()] -= size;
            trialCounts[trial.ordinal()]++;
        }
        int usbModeBytes = 3_500;
        for (int i = selected.size() - 1; i >= 0; i--) {
            EventCandidate item = selected.get(i);
            if (!"USB_MODE".equals(item.event.optString("type"))) continue;
            int size = item.event.toString().getBytes("UTF-8").length + 8;
            if (size > remainingBytes || size > usbModeBytes) continue;
            bounded.add(item); boundedIds.add(item.id); remainingBytes -= size; usbModeBytes -= size;
        }
        // Keep the newest negotiation and decoder format with the video timing windows.
        HashSet<String> videoMetadataTypes = new HashSet<String>();
        for (int i = selected.size() - 1; i >= 0; i--) {
            EventCandidate item = selected.get(i);
            String type = item.event.optString("type");
            if (!isVideoContext(type) || videoMetadataTypes.contains(type)) continue;
            int size = item.event.toString().getBytes("UTF-8").length + 8;
            if (size > remainingBytes || size > videoBudgetBytes) continue;
            bounded.add(item); boundedIds.add(item.id); remainingBytes -= size; videoBudgetBytes -= size;
            videoMetadataTypes.add(type);
        }
        // Keep recent windows from each stage before adding audio, keys and network history.
        // USB counters alone cannot distinguish frame delivery from decoder pressure.
        for (String stage : VIDEO_WINDOW_STAGES) {
            int kept = 0;
            for (int i = selected.size() - 1; i >= 0 && kept < MIN_VIDEO_WINDOWS_PER_STAGE; i--) {
                EventCandidate item = selected.get(i);
                JSONObject data = item.event.optJSONObject("data");
                if (data == null || !stage.equals(data.optString("eventType"))) continue;
                int size = item.event.toString().getBytes("UTF-8").length + 8;
                if (size > remainingBytes || size > videoBudgetBytes) continue;
                bounded.add(item); boundedIds.add(item.id); remainingBytes -= size; videoBudgetBytes -= size;
                kept++;
            }
        }
        for (int i = selected.size() - 1; i >= 0; i--) {
            EventCandidate item = selected.get(i);
            TrialEvidence trial = trialEvidence(item.event.optString("type"), item.event.optJSONObject("data"));
            if (trial == null || trial.isCalibration() || trialCounts[trial.ordinal()] >= trial.events) continue;
            int size = item.event.toString().getBytes("UTF-8").length + 8;
            if (size > remainingBytes || size > trialBytes[trial.ordinal()]) continue;
            bounded.add(item); boundedIds.add(item.id); remainingBytes -= size;
            trialBytes[trial.ordinal()] -= size;
            trialCounts[trial.ordinal()]++;
        }
        // Reserve the marked comparison and its real audio bursts before adding routine logs.
        int navigationBytes = NAV_PLAYBACK_BYTES;
        for (NavigationEvidence category : NavigationEvidence.values()) {
            int kept = 0;
            // A busy reconnect must not replace every observation from the previous connection.
            for (int index = 0; index < category.events && kept < category.events; index++) {
                for (List<EventCandidate> recent : navigation.get(category).values()) {
                    if (kept == category.events || index >= recent.size()) continue;
                    EventCandidate item = recent.get(index);
                    int size = item.event.toString().getBytes("UTF-8").length + 8;
                    if (size > remainingBytes || size > navigationBytes) continue;
                    bounded.add(item); boundedIds.add(item.id); remainingBytes -= size; navigationBytes -= size;
                    kept++;
                }
            }
        }
        // One raw failure can be large. It must not displace the timing trace,
        // call return, or OEM window observations needed to interpret it.
        for (int i = selected.size() - 1; i >= 0; i--) {
            EventCandidate item = selected.get(i);
            if (!"AIRPLAY_FAILURE_RAW".equals(item.event.optString("type"))) continue;
            int size = item.event.toString().getBytes("UTF-8").length + 8;
            if (size <= remainingBytes) {
                bounded.add(item); boundedIds.add(item.id); remainingBytes -= size;
                break;
            }
        }
        int wheelBytes = 5_000, audioBytes = 14_000;
        for (int i = selected.size() - 1; i >= 0; i--) {
            EventCandidate item = selected.get(i);
            if (boundedIds.contains(item.id)) continue;
            String type = item.event.optString("type");
            boolean wheel = CompatibilityEvidence.isWheel(type);
            if (!wheel && !CompatibilityEvidence.isAudio(type)) continue;
            int size = item.event.toString().getBytes("UTF-8").length + 8;
            if (size > remainingBytes || size > (wheel ? wheelBytes : audioBytes)) continue;
            bounded.add(item); boundedIds.add(item.id); remainingBytes -= size;
            if (wheel) wheelBytes -= size; else audioBytes -= size;
        }
        int pairingEvents = 12;
        for (int i = selected.size() - 1; i >= 0 && pairingEvents > 0; i--) {
            EventCandidate item = selected.get(i);
            if (!"LOCKDOWN_PAIRING".equals(item.event.optString("type"))) continue;
            int size = item.event.toString().getBytes("UTF-8").length + 8;
            if (size > remainingBytes) continue;
            bounded.add(item); boundedIds.add(item.id); remainingBytes -= size; pairingEvents--;
        }
        // Reserve the small number of stack lifecycle anchors, then a bounded recent counter window.
        for (EventCandidate item : selected) if (item.networkMilestone && !boundedIds.contains(item.id)) {
            int size = item.event.toString().getBytes("UTF-8").length + 8;
            if (size <= remainingBytes) { bounded.add(item); boundedIds.add(item.id); remainingBytes -= size; }
        }
        // Retain recent video timings after the critical stack anchors, alongside other report evidence.
        for (int i = selected.size() - 1; i >= 0; i--) {
            EventCandidate item = selected.get(i);
            if (boundedIds.contains(item.id)) continue;
            JSONObject data = item.event.optJSONObject("data");
            String event = data == null ? "" : data.optString("eventType");
            if (!VIDEO_RX_WINDOW.equals(event) && !VIDEO_RENDER_WINDOW.equals(event) && !VIDEO_USB_WINDOW.equals(event)) continue;
            int size = item.event.toString().getBytes("UTF-8").length + 8;
            if (size > remainingBytes || size > videoBudgetBytes) continue;
            bounded.add(item); boundedIds.add(item.id); remainingBytes -= size; videoBudgetBytes -= size;
        }
        for (int i = selected.size() - 1; i >= 0; i--) {
            EventCandidate item = selected.get(i);
            if (boundedIds.contains(item.id) || !item.network || item.networkMilestone) continue;
            int size = item.event.toString().getBytes("UTF-8").length + 8;
            if (size > networkBudgetBytes || size > remainingBytes) continue;
            bounded.add(item); boundedIds.add(item.id); networkBudgetBytes -= size; remainingBytes -= size;
        }
        for (int i = selected.size() - 1; i >= 0; i--) {
            EventCandidate item = selected.get(i);
            if (boundedIds.contains(item.id) || "AIRPLAY_FAILURE_RAW".equals(item.event.optString("type"))) continue;
            int size = item.event.toString().getBytes("UTF-8").length + 8;
            if (size > remainingBytes) continue;
            bounded.add(item); boundedIds.add(item.id); remainingBytes -= size;
        }
        // The server allows 200 events, including the three append-only report observations.
        if (bounded.size() > runtimeLimit) bounded.subList(runtimeLimit, bounded.size()).clear();
        java.util.Collections.sort(bounded, new java.util.Comparator<EventCandidate>() {
            public int compare(EventCandidate left, EventCandidate right) { return left.time < right.time ? -1 : left.time == right.time ? 0 : 1; }
        });
        for (EventCandidate item : bounded) { result.events.put(item.event); result.acknowledgedRows.put(item.acknowledged); }
        return result;
    }

    private static String videoWindowEvent(String type, String detail) {
        if ("AIRPLAY".equals(type) && detail.startsWith("Receive: video eventType=" + VIDEO_RX_WINDOW + " ")) {
            return VIDEO_RX_WINDOW;
        }
        if ("MEDIA".equals(type) && detail.startsWith("video_progress eventType=" + VIDEO_RENDER_WINDOW + " ")) {
            return VIDEO_RENDER_WINDOW;
        }
        if ("NCM".equals(type) && detail.startsWith("ncm_bulk_in eventType=" + VIDEO_USB_WINDOW + " ")) {
            return VIDEO_USB_WINDOW;
        }
        return null;
    }

    private static boolean isVideoContext(String type) {
        return "VIDEO_CONFIG".equals(type) || "VIDEO_DECODER_FORMAT".equals(type)
            || "VIDEO_READY".equals(type) || "PROJECTION_UI_READY".equals(type);
    }

    private static TrialEvidence trialEvidence(String type, JSONObject data) {
        if (VIDEO_CALIBRATION_RESULT.equals(type)) return TrialEvidence.CALIBRATION_RESULT;
        if (VIDEO_CALIBRATION_SAMPLE.equals(type)) return TrialEvidence.CALIBRATION_SAMPLE;
        if ("PROJECTION_STARTUP_TRACE".equals(type) || "PROJECTION_FEEDBACK_MARK".equals(type)) return TrialEvidence.STARTUP;
        if ("PROCESS_RECOVERY".equals(type)) return TrialEvidence.PROCESS_RECOVERY;
        if ("AUTO_BOOT".equals(type)) return TrialEvidence.BOOT_BROADCAST;
        if (data != null && "USERLAND_NETWORK".equals(type) &&
            (CompatibilityReportPolicy.NEIGHBOR_WARMUP_EVENT.equals(data.optString("eventType")) ||
             CompatibilityReportPolicy.isNeighborWarmup(type, data.optString("detail")))) return TrialEvidence.NEIGHBOR_WARMUP;
        if ("CALL_MEDIA_RETURN".equals(type) || "CALL_STATE_PHASE".equals(type)) return TrialEvidence.CALL_RETURN;
        if ("PROJECTION_UI".equals(type)) return TrialEvidence.WINDOW_LIFECYCLE;
        if ("PROJECTION_OEM_WINDOW".equals(type)) return TrialEvidence.OEM_WINDOW;
        if ("WHEEL_KEY".equals(type) && data != null) {
            int key = data.optInt("keyCode", -1);
            if (key == android.view.KeyEvent.KEYCODE_VOLUME_UP || key == android.view.KeyEvent.KEYCODE_VOLUME_DOWN)
                return TrialEvidence.VOLUME_KEY;
        }
        return null;
    }

    private static void appendVideoWindow(JSONObject out, String event, String detail) throws Exception {
        out.put("eventType", event);
        boolean render = VIDEO_RENDER_WINDOW.equals(event);
        Set<String> fields = render ? VIDEO_RENDER_FIELDS
            : VIDEO_USB_WINDOW.equals(event) ? VIDEO_USB_FIELDS : VIDEO_RECEIVE_FIELDS;
        java.util.regex.Matcher matcher = DIAGNOSTIC_TOKEN.matcher(detail);
        while (matcher.find()) {
            String key = matcher.group(1);
            String value = matcher.group(2);
            if (!render && "ended".equals(key) && ("true".equals(value) || "false".equals(value))) {
                out.put(key, Boolean.parseBoolean(value));
            } else if (fields.contains(key) && VIDEO_METRIC_NUMBER.matcher(value).matches()) {
                long count = Long.parseLong(value);
                if (count >= 0 && count <= 1000000000L) out.put(key, count);
            }
        }
        long windowMs = out.optLong("windowMs");
        if (render && windowMs > 0 && out.has("submittedFrames") && !out.has("submittedFpsMilli")) {
            long fpsMilli = out.optLong("submittedFrames") * 1000000L / windowMs;
            if (fpsMilli <= 1000000000L) out.put("submittedFpsMilli", fpsMilli);
        }
        // Older servers drop newly introduced structured keys. Preserve the same bounded,
        // allowlisted measurements in the existing compatible summary column.
        StringBuilder summary = new StringBuilder("eventType=").append(event);
        appendVideoSession(summary, out);
        if (out.has("ended")) appendVideoToken(summary, "ended", out.getBoolean("ended"));
        for (String key : fields) {
            if (out.has(key)) appendVideoToken(summary, key, out.getLong(key));
        }
        out.put("diagnosticSummary", summary.toString());
    }

    private static void appendVideoFormat(JSONObject out, String detail) throws Exception {
        String event = "video_output_format";
        out.put("eventType", event);
        StringBuilder summary = new StringBuilder("eventType=").append(event);
        appendVideoSession(summary, out);
        java.util.regex.Matcher matcher = DIAGNOSTIC_TOKEN.matcher(detail);
        while (matcher.find()) {
            String key = matcher.group(1);
            String value = matcher.group(2);
            if ("decoderName".equals(key) && SAFE_CODEC_NAME.matcher(value).matches()) {
                appendVideoToken(summary, key, value);
            } else if (VIDEO_FORMAT_FIELDS.contains(key) && VIDEO_METRIC_NUMBER.matcher(value).matches()) {
                long pixels = Long.parseLong(value);
                if (pixels > 65535L) continue;
                out.put(key, pixels);
                appendVideoToken(summary, key, pixels);
            }
        }
        out.put("diagnosticSummary", summary.toString());
    }

    private static void appendVideoSession(StringBuilder summary, JSONObject data) {
        String id = data.optString("connection", "");
        if (SAFE_TOKEN.matcher(id).matches()) appendVideoToken(summary, "connection", id);
    }

    private static void appendVideoToken(StringBuilder summary, String key, Object value) {
        String text = String.valueOf(value);
        if (summary.length() + key.length() + text.length() + 2 <= VIDEO_SUMMARY_CHARS) {
            summary.append(' ').append(key).append('=').append(text);
        }
    }

    /** Report the platform's AVC decoder order without allocating an OMX component. */
    private static JSONObject registeredAvcDecoders() throws Exception {
        StringBuilder names = new StringBuilder();
        int count = 0;
        String status = "complete";
        try {
            int total = MediaCodecList.getCodecCount();
            if (total > 128) status = "partial";
            for (int i = 0; i < Math.min(total, 128); i++) {
                MediaCodecInfo codec = MediaCodecList.getCodecInfoAt(i);
                if (codec.isEncoder()) continue;
                for (String mime : codec.getSupportedTypes()) {
                    if (!"video/avc".equalsIgnoreCase(mime)) continue;
                    count++;
                    String name = codec.getName();
                    if (name != null && SAFE_CODEC_NAME.matcher(name).matches() && names.length() + name.length() < 640) {
                        if (names.length() != 0) names.append(',');
                        names.append(name);
                    } else {
                        status = "partial";
                    }
                    break;
                }
            }
        } catch (RuntimeException unavailable) {
            status = names.length() == 0 ? "unavailable" : "partial";
        }
        String summary = "eventType=video_avc_inventory status=" + status + " avcRegistered=" + count;
        if (names.length() != 0) summary += " avcCandidates=" + names;
        return new JSONObject().put("offsetMs", 0).put("type", "VIDEO_DECODER_INVENTORY")
            .put("data", new JSONObject().put("eventType", "video_avc_inventory").put("diagnosticSummary", summary));
    }

    private static boolean isAlsaDiagnostic(String text) {
        return text.startsWith("microphone_alsa_") || text.startsWith("microphone_duplex_evidence ") || text.startsWith("microphone_capture_path=") || text.startsWith("microphone_capture_fallback ");
    }

    private static boolean isHighValueDiagnostic(String type) {
        return isVideoContext(type) || "PROJECTION_UI".equals(type) ||
            "WHEEL_KEY".equals(type) || "WHEEL_CONTROL".equals(type) || "USB_DEVICE".equals(type) ||
            "APP_STARTUP".equals(type) || "USB_DEFAULT_HANDLER".equals(type) ||
            "USB_PERMISSION_REQUEST".equals(type) || "USB_PERMISSION_RESULT".equals(type) || "USB_PERMISSION_WAIT".equals(type) ||
            "LOCKDOWN_PAIRING".equals(type) ||
            "USBMUX_WRITE_TIMING".equals(type) || "NCM_WRITE_TIMING".equals(type) ||
            "START_SESSION_QUEUE".equals(type) || "CONNECTION_PREWARM".equals(type) ||
            "USB_PRESENCE".equals(type) || "FAILED".equals(type) || "DISCONNECTED".equals(type) ||
            "CONNECTION_FAILURE".equals(type) || "AUTO_USB_STATE".equals(type) || "AUTO_BOOT".equals(type) ||
            "PROCESS_RECOVERY".equals(type) || "JAVA_UNCAUGHT_EXCEPTION".equals(type) || "CONNECTION_CLEAN_EXIT".equals(type) ||
            "AUDIO_ROUTING".equals(type) || "AUDIO_FOCUS".equals(type) || "AIRPLAY_FAILURE_RAW".equals(type) || type.startsWith("CALL_");
    }

    private static boolean copyAirPlayFailureField(JSONObject target, String key, Object value) throws Exception {
        if (AIRPLAY_FAILURE_TEXT_FIELDS.contains(key)) {
            if (!(value instanceof String)) return true;
            String text = (String)value;
            int limit = key.equals("requestHeadersJson") ? 4096 : key.equals("requestBodyBase64") ? 10924 :
                key.equals("stackTraceRaw") ? 6144 : key.equals("errorRaw") ? 2048 :
                key.equals("requestPath") ? 1024 : key.equals("peerDeviceId") ? 256 :
                key.equals("peerName") || key.equals("peerWifiMac") || key.equals("peerModel") ? 128 : 64;
            if (text.length() > limit || text.indexOf('\u0000') >= 0) return true;
            if (key.equals("requestMethod") && !text.matches("[A-Za-z_]{1,32}")) return true;
            if (key.equals("requestProtocol") && !text.matches("[A-Za-z0-9./-]{1,32}")) return true;
            if (key.equals("bodyEncoding") && !"base64".equals(text)) return true;
            if (key.equals("requestBodyBase64") && (text.length() % 4 != 0 || !text.matches("[A-Za-z0-9+/]*={0,2}"))) return true;
            target.put(key, text);
            return true;
        }
        if (key.equals("requestBodyBytes") || key.equals("requestBodyCapturedBytes")) {
            if (value instanceof Number) {
                long number = ((Number)value).longValue();
                if (number >= 0 && number <= (key.equals("requestBodyBytes") ? 8L * 1024 * 1024 : 8192L)) target.put(key, number);
            }
            return true;
        }
        if (key.equals("requestHeadersTruncated") || key.equals("requestPathTruncated") || key.equals("requestBodyTruncated") ||
            key.equals("errorTruncated") || key.equals("stackTraceTruncated")) {
            if (value instanceof Boolean) target.put(key, value);
            return true;
        }
        return false;
    }

    private static boolean isTransportDiagnostic(String type) {
        return "CONNECT_SUMMARY".equals(type) || "CONNECT_TIMING".equals(type) ||
            "START_SESSION_RECOVERY".equals(type) || "USB".equals(type) ||
            "USB_NATIVE".equals(type) || "USB_MODE".equals(type) || "NCM".equals(type) || "MUX".equals(type) || "USB_TAKEOVER".equals(type) ||
            "USB_PERMISSION".equals(type) || "PAIRING".equals(type) || "PAIRING_RETRY".equals(type) ||
            "REENUMERATION".equals(type) || "WAIT_USB".equals(type) || "PHONE_START".equals(type) ||
            "AIRPLAY".equals(type) ||
            "AIRPLAY_ENDED".equals(type) || "CONTROL_ENDED".equals(type) || "AUTO_USB".equals(type) ||
            CompatibilityReportPolicy.isNetworkStackEvent(type);
    }

    private static String diagnosticCode(String type, String text) {
        if (text == null || text.length() == 0 || !(isHighValueDiagnostic(type) || isTransportDiagnostic(type))) return "";
        String value = text.toLowerCase(Locale.US);
        if (value.contains("errno=")) return "errno";
        if (value.contains("timed out") || TIMEOUT_WORD.matcher(value).find()) return "timeout";
        if (value.contains("reset by the peer") || value.contains("peer reset")) return "peer_reset";
        if (value.contains("result=denied") || value.contains("permission denied") ||
            value.contains("permission was denied") || value.contains("permission has not been granted")) return "permission_denied";
        if (value.contains("could not claim") || value.contains("claim failed")) return "interface_claim_failed";
        if (value.contains("not found") || value.contains("missing") || value.contains("no free")) return "component_missing";
        if (value.contains("invalid") || value.contains("protocol")) return "protocol_error";
        if (value.contains("disconnected") || value.contains("closed")) return "link_closed";
        if (type.equals("FAILED")) return "connection_failed";
        return "";
    }

    private static String diagnosticSummary(String type, String text) {
        if (text == null || text.length() == 0 || "USB_NETWORK".equals(type) || !(isHighValueDiagnostic(type) || isTransportDiagnostic(type))) return "";
        java.util.regex.Matcher matcher = Pattern.compile("([A-Za-z][A-Za-z0-9_]*)=([^\\s;]+)").matcher(text);
        Set<String> allowed = set("role", "kind", "codec", "duplexSpeech", "targetMs", "bufferedMs", "trackQueuedFrames", "errno", "result", "attempt", "attempts", "completed", "next", "durationMs", "elapsedMs", "waitedMs", "timeoutMs", "readTimeouts", "readErrors", "descriptor", "wiredAvailable", "usbTransport", "receivedBytes", "submitted", "polls", "cancelled", "actualBytes", "urbStatus", "inbound", "linkUp", "carrier", "connected", "interface", "configuration", "target", "expected", "observed", "length", "declaredLength", "bufferedBytes", "lastUsbReadBytes", "optionalReplyPadding", "previousProtocol", "previousLength", "nextProtocol", "nextLength", "version", "stage", "phase", "profile", "outcome", "sequence", "expectedSequence", "receivedSequence", "stream", "mode", "state", "route", "method", "errorType", "frameClass", "frameMethod", "contentBytes", "payloadBytes", "transferBytes", "frameBytes", "protocol", "etherType", "ipVersion", "ipProtocol", "tcpSourcePort", "tcpDestinationPort", "tcpFlags", "baseline", "listenerPort", "tcpSynToPort", "startFlushedAgoMs", "firstNcmBulkOutAcceptedAgoMs", "ncmNetworkReadyAgoMs", "tcpSynBaseline", "tcpSynCurrent", "lastTcpSynAgeMs", "lastIpv4TcpSynAgeMs", "lastRxMdnsServiceAgeMs", "lastRxMdnsServiceMask", "lastRxMdnsServiceQueryMask", "lastRxMdnsServiceResponseMask", "tcpSynSinceNcmOpen", "tcpSynSinceStart", "tcpSynAfterStartFlushAndNetworkReady", "ipv4TcpSynSinceStart", "ipv4TcpSynAfterStartFlushAndNetworkReady", "anyTcpSynAfterStartFlushAndNetworkReady", "serviceDiscoverySinceStart", "serviceDiscoveryQuiet", "status", "decision", "focus", "usage", "content", "muted", "active", "musicActive", "phonePresent", "speakerphone", "bluetoothSco", "bluetoothA2dp", "wiredHeadset", "microphoneMuted", "sampleRate", "channels", "volume", "maxVolume", "frames", "writtenBytes", "playbackHeadFrames", "ageMs", "calls", "timeouts", "firstSubmitAgeMs", "nativeWaitMs", "nativeErrorCode", "identityReady", "nativeReady", "nativeStatus", "networkStartDurationMs", "readyBeforeUse", "rxMdns", "rxIpv6Mdns", "rxIpv4Mdns", "mfiReady", "notificationIndex", "expectedControlInterface", "dataInterface", "matchesDataInterface", "payloadLength", "linkWord", "carrierMutation", "notifications", "appleLinkNotifications", "lastCarrierAgeMs", "lastAppleLinkWord", "lastAppleLinkAgeMs", "controlInterface", "skipped", "resyncs", "count");
        boolean neighborWarmup = CompatibilityReportPolicy.isNeighborWarmup(type, text);
        StringBuilder summary = new StringBuilder();
        while (matcher.find() && summary.length() < 600) {
            String key = matcher.group(1), value = matcher.group(2);
            boolean warmupField = neighborWarmup && CompatibilityReportPolicy.isNeighborWarmupExtraField(key, value);
            if ((!allowed.contains(key) && !warmupField) || value.length() > 48 || !value.matches("[A-Za-z0-9_.:/+-]+")) continue;
            if (summary.length() > 0) summary.append(' ');
            summary.append(key).append('=').append(value);
        }
        return summary.toString();
    }

    private static JSONObject parseAlsaDiagnostic(String text) throws Exception {
        JSONObject out = new JSONObject();
        int space = text.indexOf(' ');
        String head = space < 0 ? text : text.substring(0, space);
        String event = head.startsWith("microphone_alsa_") ? head.substring("microphone_alsa_".length())
            : (head.startsWith("microphone_duplex_evidence") ? "duplex" : (head.startsWith("microphone_capture_path=") ? "path" : "fallback"));
        out.put("eventType", safeToken(event, "unknown"));
        JSONObject tokens = new JSONObject();
        java.util.regex.Matcher matcher = Pattern.compile("([A-Za-z][A-Za-z0-9_]*)=([^\\s]+)").matcher(text);
        while (matcher.find()) tokens.put(matcher.group(1), matcher.group(2));
        putToken(out, tokens, "profile", "profileKey");
        putToken(out, tokens, "source", "source");
        putToken(out, tokens, "kind", "audioType");
        putToken(out, tokens, "reason", "reason");
        putToken(out, tokens, "stage", "stage");
        putToken(out, tokens, "phase", "phase");
        putToken(out, tokens, "result", "result");
        putToken(out, tokens, "native", "nativeProbeLoaded");
        putToken(out, tokens, "truncated", "candidateListTruncated");
        putToken(out, tokens, "path", "devicePath");
        putToken(out, tokens, "selected", "selectedPath");
        putToken(out, tokens, "retained", "retainedPath");
        putToken(out, tokens, "from", "fromPath");
        putToken(out, tokens, "to", "toPath");
        putToken(out, tokens, "fallback", "fallbackTarget");
        putToken(out, tokens, "attempts", "attemptSummary");
        putToken(out, tokens, "mixer", "mixerSnapshot");
        putToken(out, tokens, "candidates", "candidateSummary");
        putNumber(out, tokens, "candidates", "candidateCount");
        putNumber(out, tokens, "tried", "triedCount");
        putNumber(out, tokens, "untriedCandidates", "untriedCandidateCount");
        putNumber(out, tokens, "omittedCandidates", "omittedCandidateCount");
        putNumber(out, tokens, "hwRate", "sampleRate");
        putNumber(out, tokens, "rate", "sampleRate");
        putNumber(out, tokens, "targetRate", "targetRate");
        putNumber(out, tokens, "hwChannels", "channels");
        putNumber(out, tokens, "channels", "channels");
        putNumber(out, tokens, "peak", "peak");
        putNumber(out, tokens, "windowPeak", "peak");
        putNumber(out, tokens, "meanAbs", "meanAbs");
        putNumber(out, tokens, "windowMeanAbs", "meanAbs");
        putNumber(out, tokens, "errors", "errors");
        putNumber(out, tokens, "capturedPackets", "capturedPackets");
        putNumber(out, tokens, "requestedRate", "requestedRate");
        putNumber(out, tokens, "requestedChannels", "requestedChannels");
        putNumber(out, tokens, "rateMin", "rateMin");
        putNumber(out, tokens, "rateMax", "rateMax");
        putNumber(out, tokens, "channelsMin", "channelsMin");
        putNumber(out, tokens, "channelsMax", "channelsMax");
        putNumber(out, tokens, "negotiatedRate", "negotiatedRate");
        putNumber(out, tokens, "negotiatedChannels", "negotiatedChannels");
        putNumber(out, tokens, "errno", "errno");
        putNumber(out, tokens, "card", "card");
        putNumber(out, tokens, "controlCount", "controlCount");
        if (tokens.has("readOnly")) out.put("readOnly", "true".equals(tokens.optString("readOnly")));
        if (tokens.has("snapshotTruncated")) out.put("snapshotTruncated", "true".equals(tokens.optString("snapshotTruncated")));
        if ("AudioRecord".equals(tokens.optString("path"))) out.put("fallbackTarget", "AudioRecord");
        if (tokens.has("native")) out.put("nativeProbeLoaded", "true".equals(tokens.optString("native")));
        if (tokens.has("truncated")) out.put("candidateListTruncated", "true".equals(tokens.optString("truncated")));
        String cards = between(text, " cards=", " pcmCapture=");
        String pcm = between(text, " pcmCapture=", " candidates=");
        if (cards != null) out.put("alsaCardsSummary", sanitizeSummary(cards, 512));
        if (pcm != null) out.put("alsaPcmSummary", sanitizeSummary(pcm, 768));
        String highPass = tokens.optString("dsp");
        if ("duplex".equals(event) && highPass.matches("hpfHz=[0-9]{1,3}")) {
            StringBuilder dsp = new StringBuilder(highPass);
            for (String key : new String[] {"noiseFloorRms", "gateGain", "filteredRms", "outputRms", "echoFrames", "echoNoReference", "echoBypassed", "echoResets"}) {
                String value = tokens.optString(key);
                if (value.matches("[0-9]{1,5}")) dsp.append(' ').append(key).append('=').append(value);
            }
            out.put("diagnosticSummary", dsp.toString());
        }
        return out;
    }

    private static String between(String text, String start, String end) {
        int a = text.indexOf(start); if (a < 0) return null;
        a += start.length(); int b = text.indexOf(end, a); if (b < 0) return null;
        return text.substring(a, b);
    }

    private static String sanitizeSummary(String text, int max) {
        String safe = text.replaceAll("[^A-Za-z0-9_.,:/;=x\\[\\]()+# -]", "_").trim();
        return safe.substring(0, Math.min(max, safe.length()));
    }

    private static String safeToken(String value, String fallback) {
        return value != null && SAFE_TOKEN.matcher(value).matches() ? value : fallback;
    }

    private static void putToken(JSONObject out, JSONObject tokens, String source, String target) throws Exception {
        if (!tokens.has(source)) return;
        String value = tokens.optString(source, "");
        if (ALSA_PATH_FIELDS.contains(target)) {
            if (SAFE_ALSA_PATH.matcher(value).matches()) out.put(target, value);
        } else if (ALSA_SUMMARY_FIELDS.contains(target)) {
            String safe = value.replaceAll("[^A-Za-z0-9_.,:/;=x\\[\\]()+# -]", "_");
            if (safe.length() > 1200) safe = safe.substring(0, 1200);
            if (!safe.isEmpty() && SAFE_ALSA_SUMMARY.matcher(safe).matches()) out.put(target, safe);
        } else if (ALSA_TOKEN_FIELDS.contains(target)) {
            if ("profileKey".equals(target)) { if (value.matches("[a-fA-F0-9]{1,40}")) out.put(target, value); }
            else if (SAFE_TOKEN.matcher(value).matches()) out.put(target, value);
        }
    }

    private static void putNumber(JSONObject out, JSONObject tokens, String source, String target) throws Exception {
        if (!tokens.has(source) || out.has(target)) return;
        try { long value = Long.parseLong(tokens.optString(source)); long minimum = "errno".equals(source) ? -4095L : 0L;
            if (value >= minimum && value <= 1000000000L) out.put(target, value); }
        catch (NumberFormatException ignored) { }
    }

    private static JSONObject post(String path, JSONObject payload) throws Exception {
        byte[] bytes = payload.toString().getBytes("UTF-8");
        if (bytes.length > 96 * 1024) throw new Exception("请求超过允许大小");
        HttpURLConnection c = open(path);
        try {
            c.setRequestMethod("POST"); c.setDoOutput(true); c.setFixedLengthStreamingMode(bytes.length);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            java.io.OutputStream out = c.getOutputStream(); try { out.write(bytes); } finally { out.close(); }
            int code = c.getResponseCode();
            if (code != 200) throw new Exception("服务器 HTTP " + code);
            return new JSONObject(new String(readBounded(c.getInputStream(), 65536), "UTF-8"));
        } finally { c.disconnect(); }
    }

    private static HttpURLConnection open(String path) throws Exception {
        HttpURLConnection c = (HttpURLConnection)new URL(API + path).openConnection();
        c.setConnectTimeout(10000); c.setReadTimeout(20000); c.setInstanceFollowRedirects(false); c.setUseCaches(false);
        c.setRequestProperty("Connection", "close");
        return c;
    }

    private static byte[] readBounded(InputStream in, int limit) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try { byte[] b = new byte[2048]; int n; while ((n = in.read(b)) != -1) { if (out.size() + n > limit) throw new Exception("服务器响应超出大小限制"); out.write(b, 0, n); } }
        finally { in.close(); }
        return out.toByteArray();
    }

    private static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256"); InputStream in = new java.io.FileInputStream(file);
        try { byte[] buffer = new byte[16384]; int n; while ((n = in.read(buffer)) != -1) digest.update(buffer, 0, n); }
        finally { in.close(); }
        StringBuilder out = new StringBuilder(); for (byte b : digest.digest()) out.append(String.format(Locale.US, "%02x", b & 255)); return out.toString();
    }

    private static void finishError(final MainActivity activity, final String prefix, final Exception error) {
        activity.runOnUiThread(new Runnable() { public void run() {
            activity.busy = false;
            if (!activity.closed) {
                String reason = error.getMessage();
                if (reason == null || reason.length() > 180) reason = error.getClass().getSimpleName();
                activity.showOperation(prefix + "：" + reason);
                new AlertDialog.Builder(activity).setTitle("未完成").setMessage(prefix + "\n" + reason)
                    .setPositiveButton("确定", null).show();
            }
        }});
    }
}
