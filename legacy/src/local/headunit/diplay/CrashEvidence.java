package local.headunit.diplay;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Process;
import android.os.SystemClock;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/** Durable breadcrumbs for process death during a wired CarPlay connection. */
final class CrashEvidence {
    private static final String PREFS = "diplay_crash_evidence";
    private static final String CAPTURE_PREFS = "diplay_native_capture";
    private static final java.util.regex.Pattern NATIVE_FATAL =
        java.util.regex.Pattern.compile(
            "(?:^| )signal=(?:4|6|7|8|11) code=-?[0-9]+ address=(?:0x[0-9a-f]+|unknown) pid=([0-9]{1,10})(?: |$)");
    private static final int MAX_NATIVE_CRASH_BYTES = 8192;
    private static final int MAX_NATIVE_CRASH_SUMMARY = 768;
    private static final Object LOCK = new Object();
    private static final ExecutorService RECOVERY_WORKER = Executors.newSingleThreadExecutor();
    private static volatile Context app;
    private static volatile String currentConnection = "";
    private static volatile String currentPhase = "unknown";
    private static volatile long connectionStartedElapsed;
    private static volatile boolean currentUsbLinked;
    private static volatile boolean currentVideoReady;
    private static boolean initialized;
    private static boolean nativeCaptureArmed;
    private static String kernelBootId = "";

    private CrashEvidence() {}

    static void initialize(Context context) {
        synchronized (LOCK) {
            if (initialized) return;
            initialized = true;
            app = context.getApplicationContext();
            kernelBootId = readKernelBootId();
        }
        installUncaughtHandler();
        AutoUsbService.clearCrashBlockAfterKernelBoot(app, kernelBootId, SystemClock.elapsedRealtime());
        recoverPreviousProcess();
    }

    static void begin(Context context, String connectionId) {
        Context c = application(context);
        if (c == null) return;
        synchronized (LOCK) {
            String id = safe(connectionId, 48, "unknown");
            long now = SystemClock.elapsedRealtime();
            currentConnection = id;
            currentPhase = "service_start";
            connectionStartedElapsed = now;
            currentUsbLinked = false;
            currentVideoReady = false;
            writeMarker(c, id, "service_start", now, false, false, true);
        }
    }

    static void updateStage(Context context, String connectionId, String stage,
                            boolean usbLinked, boolean videoReady) {
        updateStage(context, connectionId, stage, usbLinked, videoReady, true);
    }

    static void markVideoReady(Context context, String connectionId, boolean usbLinked) {
        // apply() updates the process marker immediately and queues its disk write.
        // The first decoded frame must not make the decoder wait on a flash fsync.
        updateStage(context, connectionId, "video_active", usbLinked, true, false);
    }

    private static void updateStage(Context context, String connectionId, String stage,
                                    boolean usbLinked, boolean videoReady, boolean durable) {
        Context c = application(context);
        if (c == null) return;
        synchronized (LOCK) {
            String id = safe(connectionId, 48, "unknown");
            if (!id.equals(currentConnection) || (currentVideoReady && !videoReady)) return;
            String next = safe(stage, 48, "unknown");
            currentPhase = next;
            currentUsbLinked = usbLinked;
            currentVideoReady = videoReady;
            writeMarker(c, id, next, connectionStartedElapsed, usbLinked, videoReady, durable);
        }
    }

    static void end(Context context, String connectionId, String stage, long elapsedMs) {
        Context c = application(context);
        if (c == null) return;
        final boolean usbLinked;
        final boolean videoReady;
        synchronized (LOCK) {
            String id = safe(connectionId, 48, "unknown");
            if (!id.equals(currentConnection)) return;
            usbLinked = currentUsbLinked;
            videoReady = currentVideoReady;
            currentConnection = "";
            currentPhase = "unknown";
            connectionStartedElapsed = 0L;
            currentUsbLinked = false;
            currentVideoReady = false;
            try {
                SharedPreferences prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                if (id.equals(prefs.getString("connection", ""))) prefs.edit().clear().commit();
            } catch (Throwable ignored) {}
        }
        // Clearing an already-closed connection does not depend on the report disk write.
        try {
            DiagnosticLog.recordImmediately(c, "CONNECTION_CLEAN_EXIT", new JSONObject()
                .put("phase", safe(stage, 48, "cleanup_complete"))
                .put("reason", "orderly_shutdown")
                .put("elapsedMs", Math.max(0L, elapsedMs))
                .put("usbLinked", usbLinked)
                .put("videoReady", videoReady));
        } catch (Throwable ignored) {}
    }

    private static void writeMarker(Context c, String id, String stage, long startedElapsed,
                                    boolean usbLinked, boolean videoReady, boolean durable) {
        try {
            SharedPreferences.Editor marker = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean("active", true)
                .putString("connection", id)
                .putString("phase", stage)
                .putInt("processId", Process.myPid())
                .putLong("startedAt", startedElapsed)
                .putLong("stageAt", SystemClock.elapsedRealtime())
                .putString("kernelBootId", kernelBootId)
                .putBoolean("usbLinked", usbLinked)
                .putBoolean("videoReady", videoReady);
            if (durable) marker.commit();
            else marker.apply();
        } catch (Throwable ignored) {
            // Diagnostics must never interrupt the USB/CarPlay path.
        }
    }

    private static void recoverPreviousProcess() {
        final Context c = app;
        if (c == null) return;
        final SharedPreferences prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        final SharedPreferences capturePrefs = c.getSharedPreferences(CAPTURE_PREFS, Context.MODE_PRIVATE);
        final boolean savedActive = prefs.getBoolean("active", false);
        final int savedPid = prefs.getInt("processId", 0);
        final String savedId = safe(prefs.getString("connection", ""), 48, "unknown");
        final long savedStartedAt = prefs.getLong("startedAt", 0L);
        final String savedBoot = prefs.getString("kernelBootId", "");

        final int capturedPid = capturePrefs.getInt("processId", 0);
        final int slot = capturePrefs.getInt("slot", -1);
        final long capturedAt = capturePrefs.getLong("armedAt", 0L);
        final String captureBoot = capturePrefs.getString("kernelBootId", "");
        final boolean matchingBoot = savedBoot.isEmpty() || captureBoot.isEmpty() || savedBoot.equals(captureBoot);
        final boolean matchingCapture = capturedPid > 0 && capturedPid == savedPid && matchingBoot;
        // Snapshot the latest native writer before another component can start its capture.
        final File ownedFile = capturedPid > 0 && (slot == 0 || slot == 1) ? captureFile(c, slot) : null;
        final String ownedFailure = ownedFile != null ? readNativeFailure(ownedFile) : "";
        final boolean capturedFatal = hasNativeFatal(ownedFailure, capturedPid);
        final boolean newerCapture = captureIsAtLeastAsRecent(savedBoot, savedStartedAt, captureBoot, capturedAt, kernelBootId);
        final boolean standaloneNative = useStandaloneNative(savedActive, matchingCapture, capturedFatal, newerCapture);
        final boolean supersededCapture = savedActive && capturedFatal && !matchingCapture && !newerCapture;
        final boolean active = savedActive && !standaloneNative;
        final int oldPid = active ? savedPid : capturedPid;
        final String previousBoot = active ? savedBoot : captureBoot;
        final boolean ownedCapture = ownedFile != null && (standaloneNative || (active && matchingCapture));
        final boolean legacyCapture = active && slot < 0;
        final File nativeFile = ownedCapture ? ownedFile : legacyCapture ? new File(c.getFilesDir(), "native-crash.txt") : null;
        final String nativeFailure = ownedCapture ? ownedFailure : legacyCapture ? readNativeFailure(nativeFile) : "";
        final boolean fatal = hasNativeFatal(nativeFailure, oldPid);
        if (!active && !fatal) return;

        final long started = active ? savedStartedAt : capturedAt;
        final long now = SystemClock.elapsedRealtime();
        final long stageAt = active ? prefs.getLong("stageAt", 0L) : capturedAt;
        final String bootRelation = compareKernelBoot(previousBoot, kernelBootId, stageAt, now);
        final long elapsed = !"different".equals(bootRelation) && started > 0L && now >= started ? now - started : 0L;
        final String id = active ? savedId : "native_capture";
        final String phase = active ? safe(prefs.getString("phase", "unknown"), 48, "unknown") : "native_without_connection";
        final boolean usbLinked = active && prefs.getBoolean("usbLinked", false);
        final boolean videoReady = active && prefs.getBoolean("videoReady", false);
        final boolean paused = shouldPause(bootRelation, active, videoReady, fatal);
        if (paused) AutoUsbService.blockAfterUnexpectedExit(c, kernelBootId, now);

        try {
            RECOVERY_WORKER.execute(new Runnable() {
                @Override public void run() {
                    try {
                        String reason = !active ? "native_exit_without_connection"
                            : paused ? "active_connection_after_process_restart" : "power_cycle_after_projection";
                        JSONObject recovery = new JSONObject()
                            .put("phase", phase)
                            .put("reason", reason)
                            .put("origin", "application_start")
                            .put("errorType", fatal ? "NativeSignal" : paused ? "UnexpectedProcessExit" : "KernelRestart")
                            .put("attempt", oldPid)
                            .put("state", Process.myPid())
                            .put("elapsedMs", elapsed)
                            .put("usbLinked", usbLinked)
                            .put("videoReady", videoReady)
                            .put("paused", paused)
                            .put("diagnosticCode", id);
                        String summary = "kernelBoot=" + bootRelation + " currentUptimeMs=" + now +
                            " nativeEvidence=" + (ownedCapture ? "owned" : legacyCapture ? "legacy" : "unavailable");
                        if (!nativeFailure.isEmpty()) {
                            int tail = Math.min(nativeFailure.length(), 640);
                            summary += " " + nativeFailure.substring(nativeFailure.length() - tail);
                        }
                        recovery.put("diagnosticSummary", summary);
                        DiagnosticLog.recordImmediately(c, "PROCESS_RECOVERY", recovery);
                        synchronized (LOCK) {
                            if (savedActive && savedId.equals(prefs.getString("connection", "")) &&
                                    savedStartedAt == prefs.getLong("startedAt", 0L)) prefs.edit().clear().commit();
                            // A later writer may already own another slot. Never remove its file.
                            if (legacyCapture) nativeFile.delete();
                            if ((ownedCapture || supersededCapture) && ownedFile != null &&
                                    capturedAt == capturePrefs.getLong("armedAt", 0L) &&
                                    capturedPid == capturePrefs.getInt("processId", 0) &&
                                    slot == capturePrefs.getInt("slot", -1)) ownedFile.delete();
                        }
                    } catch (Throwable ignored) {
                        // Retain the capture and marker if recovery could not be persisted.
                    }
                }
            });
        } catch (Throwable ignored) {}
    }

    static boolean captureIsAtLeastAsRecent(String markerBoot, long markerAt,
                                           String captureBoot, long captureAt, String currentBoot) {
        if (!markerBoot.isEmpty() && !captureBoot.isEmpty() && !markerBoot.equals(captureBoot)) {
            // Monotonic time is comparable only on one boot. Use the current boot when it
            // identifies one of the records. Otherwise retain the fatal capture conservatively.
            return !markerBoot.equals(currentBoot);
        }
        return captureAt >= markerAt;
    }

    static boolean useStandaloneNative(boolean savedActive, boolean matchingCapture,
                                       boolean fatal, boolean newerCapture) {
        return fatal && (!savedActive || (!matchingCapture && newerCapture));
    }

    static boolean shouldPause(String bootRelation, boolean active, boolean videoReady, boolean fatal) {
        return fatal || (active && (!"different".equals(bootRelation) || !videoReady));
    }

    static boolean hasNativeFatal(String summary, int expectedPid) {
        if (expectedPid <= 0) return false;
        java.util.regex.Matcher signal = NATIVE_FATAL.matcher(summary);
        String pid = Integer.toString(expectedPid);
        while (signal.find()) if (pid.equals(signal.group(1))) return true;
        return false;
    }

    private static File captureFile(Context context, int slot) {
        return new File(context.getFilesDir(), slot == 0 ? "native-crash-a.txt" : "native-crash-b.txt");
    }

    static boolean armNativeCapture(Context context) {
        synchronized (LOCK) {
            if (!nativeCaptureArmed) {
                SharedPreferences prefs = context.getSharedPreferences(CAPTURE_PREFS, Context.MODE_PRIVATE);
                int slot = prefs.getInt("slot", -1) == 0 ? 1 : 0;
                File file = captureFile(context, slot);
                nativeCaptureArmed = NativeIpStack.installCrashCapture(file.getAbsolutePath());
                if (nativeCaptureArmed) {
                    try {
                        prefs.edit().putInt("slot", slot).putInt("processId", Process.myPid())
                            .putLong("armedAt", SystemClock.elapsedRealtime()).putString("kernelBootId", kernelBootId).commit();
                    } catch (RuntimeException ignored) {
                        // A failed diagnostic write must not interrupt native startup.
                    }
                }
            }
            return nativeCaptureArmed;
        }
    }

    private static String readKernelBootId() {
        FileInputStream in = null;
        try {
            in = new FileInputStream("/proc/sys/kernel/random/boot_id");
            byte[] bytes = new byte[48];
            int count = in.read(bytes);
            if (count <= 0) return "";
            String id = new String(bytes, 0, count, "US-ASCII").trim();
            return id.matches("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}") ? id : "";
        } catch (Exception unavailable) {
            return "";
        } finally {
            if (in != null) try { in.close(); } catch (Exception ignored) {}
        }
    }

    static String compareKernelBoot(String previous, String current, long previousStageAt, long now) {
        if (!previous.isEmpty() && !current.isEmpty()) return previous.equals(current) ? "same" : "different";
        return previousStageAt > now ? "different" : "unknown";
    }

    private static String readNativeFailure(File file) {
        if (!file.isFile() || file.length() <= 0) return "";
        FileInputStream in = null;
        try {
            in = new FileInputStream(file);
            long skipRemaining = Math.max(0L, file.length() - MAX_NATIVE_CRASH_BYTES);
            while (skipRemaining > 0L) {
                long skipped = in.skip(skipRemaining);
                if (skipped <= 0L) {
                    if (in.read() < 0) break;
                    skipped = 1L;
                }
                skipRemaining -= skipped;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(MAX_NATIVE_CRASH_BYTES);
            byte[] buffer = new byte[512];
            int count;
            while ((count = in.read(buffer, 0, Math.min(buffer.length, MAX_NATIVE_CRASH_BYTES - out.size()))) > 0 && out.size() < MAX_NATIVE_CRASH_BYTES) out.write(buffer, 0, count);
            String raw = new String(out.toByteArray(), "UTF-8");
            if (raw.length() > MAX_NATIVE_CRASH_SUMMARY) {
                int start = raw.length() - MAX_NATIVE_CRASH_SUMMARY;
                int nextLine = raw.indexOf('\n', start);
                if (nextLine >= 0 && nextLine + 1 < raw.length()) start = nextLine + 1;
                raw = raw.substring(start);
            }
            raw = raw.replace('\n', ' ').replace('\r', ' ');
            StringBuilder safe = new StringBuilder(Math.min(MAX_NATIVE_CRASH_SUMMARY, raw.length()));
            for (int i = 0; i < raw.length() && safe.length() < MAX_NATIVE_CRASH_SUMMARY; i++) {
                char ch = raw.charAt(i);
                safe.append((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') ||
                    (ch >= '0' && ch <= '9') || "_.,:/;=x[]()+# -".indexOf(ch) >= 0 ? ch : '_');
            }
            return safe.toString().trim();
        } catch (Throwable ignored) {
            return "native_crash_record_unreadable";
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }

    private static void installUncaughtHandler() {
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread thread, Throwable error) {
                try { recordUncaught(error, thread); } catch (Throwable ignored) {}
                if (previous != null && previous != this) {
                    previous.uncaughtException(thread, error);
                } else {
                    Process.killProcess(Process.myPid());
                    System.exit(10);
                }
            }
        });
    }

    private static void recordUncaught(Throwable error, Thread thread) throws Exception {
        Context c = app;
        if (c == null) return;
        Throwable root = error;
        int causes = 0;
        while (root != null && root.getCause() != null && root.getCause() != root && causes++ < 8) root = root.getCause();
        String summary = stackSummary(error, root);
        long now = SystemClock.elapsedRealtime();
        long elapsed = connectionStartedElapsed > 0L && now >= connectionStartedElapsed
            ? now - connectionStartedElapsed : 0L;
        String threadName = thread == null ? "unknown" : safe(thread.getName(), 48, "unknown");
        DiagnosticLog.recordImmediately(c, "JAVA_UNCAUGHT_EXCEPTION", new JSONObject()
            .put("phase", safe(currentPhase, 48, "unknown"))
            .put("reason", "uncaught_java_exception")
            .put("origin", "uncaught_handler")
            .put("errorType", simpleType(error))
            .put("causeType", simpleType(root))
            .put("causeMessage", safe(root == null ? null : root.getMessage(), 180, ""))
            .put("attempt", error == null ? 0 : error.getStackTrace().length)
            .put("state", Process.myPid())
            .put("elapsedMs", elapsed)
            .put("usbLinked", currentUsbLinked)
            .put("videoReady", currentVideoReady)
            .put("diagnosticCode", threadName)
            .put("diagnosticSummary", summary));
    }

    private static String stackSummary(Throwable error, Throwable root) {
        StringBuilder out = new StringBuilder(640);
        appendFrames(out, error, "e");
        if (root != error) appendFrames(out, root, "c");
        String value = out.toString();
        return value.length() <= 700 ? value : value.substring(0, 700);
    }

    private static void appendFrames(StringBuilder out, Throwable error, String prefix) {
        if (error == null) return;
        StackTraceElement[] frames = error.getStackTrace();
        int limit = Math.min(frames == null ? 0 : frames.length, 8);
        for (int i = 0; i < limit && out.length() < 680; i++) {
            StackTraceElement frame = frames[i];
            String cls = frame.getClassName() == null ? "unknown" : frame.getClassName();
            int packageEnd = cls.lastIndexOf('.');
            if (packageEnd >= 0) cls = cls.substring(packageEnd + 1);
            String method = frame.getMethodName() == null ? "unknown" : frame.getMethodName();
            String token = (out.length() == 0 ? "" : ";") + prefix + i + "_" + cls + "." + method + ":" + frame.getLineNumber();
            token = token.replace('$', '_').replace('<', '_').replace('>', '_');
            StringBuilder safe = new StringBuilder(token.length());
            for (int j = 0; j < token.length(); j++) {
                char ch = token.charAt(j);
                safe.append((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') ||
                    (ch >= '0' && ch <= '9') || "_.,:/;=x[]()+# -".indexOf(ch) >= 0 ? ch : '_');
            }
            if (out.length() + safe.length() > 700) break;
            out.append(safe);
        }
    }

    private static String simpleType(Throwable value) {
        if (value == null || value.getClass() == null) return "Throwable";
        return safe(value.getClass().getSimpleName(), 48, "Throwable");
    }

    private static String safe(String value, int max, String fallback) {
        if (value == null) return fallback;
        StringBuilder out = new StringBuilder(Math.min(value.length(), max));
        for (int i = 0; i < value.length() && out.length() < max; i++) {
            char ch = value.charAt(i);
            if ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') ||
                (ch >= '0' && ch <= '9') || "_.:/-".indexOf(ch) >= 0) out.append(ch);
            else out.append('_');
        }
        return out.length() == 0 ? fallback : out.toString();
    }

    private static Context application(Context context) {
        Context c = app;
        if (c != null) return c;
        if (context == null) return null;
        c = context.getApplicationContext();
        app = c;
        return c;
    }
}
