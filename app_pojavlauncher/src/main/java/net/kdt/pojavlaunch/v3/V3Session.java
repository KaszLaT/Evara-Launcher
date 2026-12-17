package net.kdt.pojavlaunch.v3;

import android.content.Context;
import android.util.Log;

import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.prefs.CrossProcessState;
import net.kdt.pojavlaunch.performance.FrameSampleCollector;

import org.json.JSONObject;

import java.io.File;
import java.util.Locale;

/**
 * Bridges a single Minecraft session across the launch, gameplay and shutdown paths.
 * The seed is written before the JVM starts; finalization is idempotent and records a
 * Flight Log entry, updates Continuity and (on crash) writes a Black Box report.
 */
public final class V3Session {
    private static final String TAG = "EvaraV3Session";
    public static final String KEY_ACTIVE = "v3_active_session";
    public static final String KEY_LAST_REPORT = "v3_last_blackbox_id";

    private V3Session() {}

    public static void startSession(@Nullable Context ctx, @Nullable JSONObject seed) {
        if (ctx == null || seed == null) return;
        try {
            if (!seed.has("startedAt")) seed.put("startedAt", System.currentTimeMillis());
            CrossProcessState.put(ctx, KEY_ACTIVE, seed.toString());
            CrossProcessState.remove(ctx, KEY_LAST_REPORT);
        } catch (Throwable t) {
            Log.w(TAG, "startSession failed", t);
        }
    }

    @Nullable
    public static JSONObject readActive(@Nullable Context ctx) {
        if (ctx == null) return null;
        String raw = CrossProcessState.getString(ctx, KEY_ACTIVE, null);
        if (raw == null || raw.isEmpty()) return null;
        try {
            return new JSONObject(raw);
        } catch (Throwable t) {
            return null;
        }
    }

    public static boolean isActive(@Nullable Context ctx) {
        return readActive(ctx) != null;
    }

    public static void clearActive(@Nullable Context ctx) {
        if (ctx != null) CrossProcessState.remove(ctx, KEY_ACTIVE);
    }

    @Nullable
    public static String getLastCrashReportId(@Nullable Context ctx) {
        if (ctx == null) return null;
        String id = CrossProcessState.getString(ctx, KEY_LAST_REPORT, null);
        return id == null || id.isEmpty() ? null : id;
    }

    /**
     * Finalize the active session once.
     *
     * @param clean   true when the JVM exited with status 0
     * @param exitCode process exit code (-1 when unknown)
     * @param logFile  current profile log file, used for a Black Box report on crash
     * @return the Flight Log record, or null when there was no active session
     */
    @Nullable
    public static synchronized JSONObject finalizeSession(@Nullable Context ctx, boolean clean,
                                                           int exitCode, @Nullable File logFile) {
        if (ctx == null) return null;
        JSONObject seed = readActive(ctx);
        if (seed == null) return null;

        // Consume first inside this process; cross-process removal happens after the writes.
        long endedAt = System.currentTimeMillis();
        long startedAt = seed.optLong("startedAt", endedAt);
        long duration = Math.max(0L, endedAt - startedAt);
        String profileKey = seed.optString("profileKey", "default");
        String renderer = seed.optString("renderer", "");
        String worldName = seed.optString("worldName", "");
        String worldFolder = seed.optString("worldFolder", "");
        String serverName = seed.optString("serverName", "");
        String serverAddress = seed.optString("serverAddress", "");

        FrameSampleCollector.LiveStats live = null;
        try {
            live = FrameSampleCollector.liveStats();
            // Flush the measurement once. MainActivity.onDestroy's second call is a no-op.
            FrameSampleCollector.finishAndClear(ctx);
        } catch (Throwable ignored) {}

        JSONObject rec = new JSONObject();
        String id = "fl-" + endedAt + "-" + Integer.toHexString((int) (Math.random() * 0xFFFF));
        try {
            rec.put("id", id);
            rec.put("timestamp", endedAt);
            rec.put("startedAt", startedAt);
            rec.put("durationMs", duration);
            rec.put("clean", clean);
            rec.put("crashed", !clean);
            rec.put("exitCode", exitCode);
            rec.put("profileKey", profileKey);
            rec.put("profileName", seed.optString("profileName", profileKey));
            rec.put("versionId", seed.optString("versionId", ""));
            rec.put("renderer", renderer);
            rec.put("rendererLabel", FlightLogStore.rendererLabel(renderer));
            rec.put("javaVersion", seed.optInt("javaVersion", 0));
            rec.put("ramMb", seed.optInt("ramMb", 0));
            rec.put("modCount", seed.optInt("modCount", 0));
            rec.put("worldName", worldName);
            rec.put("worldFolder", worldFolder);
            rec.put("serverName", serverName);
            rec.put("serverAddress", serverAddress);
            if (live != null) {
                rec.put("averageFps", live.averageFps);
                rec.put("medianFps", live.medianFps);
                rec.put("worstFps", live.worstFps);
                rec.put("fpsSamples", live.samples);
            } else {
                rec.put("averageFps", -1);
                rec.put("medianFps", -1);
                rec.put("worstFps", -1);
                rec.put("fpsSamples", 0);
            }

            if (!clean) {
                JSONObject report = BlackBoxStore.captureFromText(
                        ctx, seed, exitCode,
                        readLogText(logFile),
                        logFile == null ? "" : logFile.getAbsolutePath());
                if (report != null) {
                    String bbId = report.optString("id", "");
                    rec.put("blackboxId", bbId);
                    if (!bbId.isEmpty()) CrossProcessState.put(ctx, KEY_LAST_REPORT, bbId);
                    JSONObject analysis = report.optJSONObject("analysis");
                    if (analysis != null) {
                        rec.put("crashTitle", analysis.optString("title", ""));
                        rec.put("crashCategory", analysis.optString("category", ""));
                        rec.put("crashCulprit", analysis.optString("culprit", ""));
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "record build failed", t);
        }

        // Flight Log first, then expose the unseen recap to Home.
        try {
            FlightLogStore.append(ctx, rec);
            FlightLogStore.markRecapUnseen(ctx, id);
        } catch (Throwable t) {
            Log.w(TAG, "flight log append failed", t);
        }

        // Continuity: remember this world/server as the instance's last target.
        try {
            ContinuityStore.Target target = null;
            if (worldFolder != null && !worldFolder.isEmpty()) {
                target = ContinuityStore.worldTarget(profileKey,
                        worldName == null || worldName.isEmpty() ? worldFolder : worldName, worldFolder);
            } else if (serverAddress != null && !serverAddress.isEmpty()) {
                target = ContinuityStore.serverTarget(profileKey,
                        serverName == null || serverName.isEmpty() ? serverAddress : serverName, serverAddress);
            }
            if (target != null) ContinuityStore.setLast(ctx, target);
        } catch (Throwable ignored) {}

        clearActive(ctx);
        return rec;
    }

    private static String readLogText(@Nullable File logFile) {
        if (logFile == null || !logFile.isFile()) return "";
        return V3Store.tail(logFile, 14000);
    }

    /** Formatting used by the Home recap card and Flight Log rows. */
    public static String describeFps(JSONObject rec) {
        if (rec == null) return "";
        int avg = rec.optInt("averageFps", -1);
        int worst = rec.optInt("worstFps", -1);
        if (avg < 0) return "FPS not sampled";
        StringBuilder b = new StringBuilder();
        b.append(avg).append(" avg fps");
        if (worst >= 0) b.append("  ·  ").append(worst).append(" low");
        return b.toString();
    }

    public static String compactStatus(JSONObject rec) {
        if (rec == null) return "";
        boolean clean = rec.optBoolean("clean", true);
        String target = FlightLogStore.targetLabel(rec);
        String duration = FlightLogStore.formatDuration(rec.optLong("durationMs", 0L));
        if (clean) return target + "  ·  " + duration;
        String title = rec.optString("crashTitle", "");
        return (title.isEmpty() ? "Game stopped" : title) + "  ·  " + target;
    }

    public static String sanitizeProfileKey(String key) {
        return V3Store.sanitize(key);
    }

    public static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }
}
