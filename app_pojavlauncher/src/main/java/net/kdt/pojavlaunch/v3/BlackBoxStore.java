package net.kdt.pojavlaunch.v3;

import android.content.Context;
import android.os.Build;

import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.BuildConfig;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.utils.CrashAnalyzer;
import net.kdt.pojavlaunch.utils.GLInfoUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Evara Black Box: full crash/diagnostic snapshots stored as JSON reports. */
public final class BlackBoxStore {
    private static final String DIR = "blackbox";
    private static final int LOG_TAIL_CHARS = 14000;

    private BlackBoxStore() {}

    private static File dir(Context ctx) {
        return V3Store.dir(ctx, DIR);
    }

    public static File fileFor(Context ctx, String id) {
        return V3Store.file(ctx, DIR, V3Store.sanitize(id) + ".json");
    }

    /** Capture a crash report from the session seed and current profile log. */
    @Nullable
    public static JSONObject capture(Context ctx, @Nullable JSONObject seed, int exitCode, @Nullable File logFile) {
        if (ctx == null) return null;
        String logText = logFile != null && logFile.isFile()
                ? V3Store.tail(logFile, LOG_TAIL_CHARS)
                : "";
        return captureFromText(ctx, seed, exitCode, logText, logFile == null ? "" : logFile.getAbsolutePath());
    }

    /** Capture a report from an in-memory log (used by CrashActivity's fallback path). */
    @Nullable
    public static JSONObject captureFromText(Context ctx, @Nullable JSONObject seed, int exitCode,
                                             @Nullable String logText, @Nullable String logPath) {
        if (ctx == null) return null;
        try {
            JSONObject report = new JSONObject();
            long now = System.currentTimeMillis();
            String id = "bb-" + now + "-" + Integer.toHexString((int) (Math.random() * 0xFFFF));
            report.put("id", id);
            report.put("timestamp", now);
            report.put("exitCode", exitCode);
            report.put("launcherVersion", BuildConfig.VERSION_NAME);

            JSONObject s = seed != null ? seed : new JSONObject();
            report.put("profileKey", s.optString("profileKey", ""));
            report.put("profileName", s.optString("profileName", ""));
            report.put("versionId", s.optString("versionId", ""));
            report.put("renderer", s.optString("renderer", ""));
            report.put("javaVersion", s.optInt("javaVersion", 0));
            report.put("ramMb", s.optInt("ramMb", 0));
            report.put("modCount", s.optInt("modCount", 0));
            report.put("worldName", s.optString("worldName", ""));
            report.put("worldFolder", s.optString("worldFolder", ""));
            report.put("serverName", s.optString("serverName", ""));
            report.put("serverAddress", s.optString("serverAddress", ""));
            report.put("sessionStartedAt", s.optLong("startedAt", 0L));
            report.put("durationMs", s.optLong("startedAt", 0L) > 0
                    ? Math.max(0L, now - s.optLong("startedAt", 0L)) : 0L);

            JSONObject device = new JSONObject();
            device.put("manufacturer", Build.MANUFACTURER);
            device.put("model", Build.MODEL);
            device.put("android", Build.VERSION.RELEASE);
            device.put("sdk", Build.VERSION.SDK_INT);
            StringBuilder abis = new StringBuilder();
            if (Build.SUPPORTED_ABIS != null) {
                for (int i = 0; i < Build.SUPPORTED_ABIS.length; i++) {
                    if (i > 0) abis.append(", ");
                    abis.append(Build.SUPPORTED_ABIS[i]);
                }
            }
            device.put("abis", abis.toString());
            report.put("device", device);
            report.put("gpu", detectGpu());

            String safeLog = logText == null ? "" : logText;
            if (safeLog.length() > LOG_TAIL_CHARS) safeLog = safeLog.substring(safeLog.length() - LOG_TAIL_CHARS);
            report.put("logTail", safeLog);
            report.put("logPath", logPath == null ? "" : logPath);

            CrashAnalyzer.Result analysis = CrashAnalyzer.analyse(safeLog, exitCode);
            JSONObject a = new JSONObject();
            a.put("category", analysis.category);
            a.put("title", analysis.title);
            a.put("explanation", analysis.explanation);
            a.put("culprit", analysis.culprit == null ? "" : analysis.culprit);
            a.put("confidence", analysis.confidence);
            JSONArray sugg = new JSONArray();
            for (String line : analysis.suggestions) sugg.put(line);
            a.put("suggestions", sugg);
            report.put("analysis", a);

            V3Store.writeJson(fileFor(ctx, id), report);
            return report;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String detectGpu() {
        try {
            GLInfoUtils.GLInfo info = GLInfoUtils.getGlInfo();
            if (info != null) {
                return (info.vendor == null ? "" : info.vendor) + " "
                        + (info.renderer == null ? "" : info.renderer)
                        + " (OpenGL ES " + info.glesMajorVersion + ")";
            }
        } catch (Throwable ignored) {}
        return "Unavailable (GPU info could not be queried outside the game context)";
    }

    @Nullable
    public static JSONObject get(Context ctx, String id) {
        if (ctx == null || id == null || id.isEmpty()) return null;
        File f = fileFor(ctx, id);
        if (!f.isFile()) return null;
        JSONObject o = V3Store.readJson(f);
        return o.length() == 0 ? null : o;
    }

    public static List<JSONObject> list(Context ctx) {
        List<JSONObject> out = new ArrayList<>();
        if (ctx == null) return out;
        File[] files = dir(ctx).listFiles((d, name) -> name.endsWith(".json"));
        if (files == null) return out;
        for (File f : files) {
            JSONObject o = V3Store.readJson(f);
            if (o.length() > 0) out.add(o);
        }
        Collections.sort(out, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                return Long.compare(b.optLong("timestamp", 0L), a.optLong("timestamp", 0L));
            }
        });
        return out;
    }

    @Nullable
    public static JSONObject latest(Context ctx) {
        List<JSONObject> all = list(ctx);
        return all.isEmpty() ? null : all.get(0);
    }

    public static void delete(Context ctx, String id) {
        if (ctx == null || id == null) return;
        //noinspection ResultOfMethodCallIgnored
        fileFor(ctx, id).delete();
    }

    public static void clear(Context ctx) {
        if (ctx == null) return;
        V3Store.clearDirContents(dir(ctx));
    }

    /** Deletes every crash report captured for a deleted profile. */
    public static void removeForProfile(Context ctx, String profileKey) {
        if (ctx == null || profileKey == null || profileKey.isEmpty()) return;
        File[] files = dir(ctx).listFiles((d, name) -> name.endsWith(".json"));
        if (files == null) return;
        for (File f : files) {
            JSONObject o = V3Store.readJson(f);
            if (profileKey.equals(o.optString("profileKey", ""))) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    public static String buildFullReport(Context ctx, JSONObject report) {
        if (report == null) return "";
        try {
            return report.toString(2);
        } catch (Throwable t) {
            return report.toString();
        }
    }

    /** Human-friendly one-line summary used on cards and in CrashActivity. */
    public static String summarise(JSONObject report) {
        if (report == null) return "No report";
        JSONObject a = report.optJSONObject("analysis");
        JSONObject d = report.optJSONObject("device");
        String title = a != null ? a.optString("title", "Unknown crash") : "Unknown crash";
        String device = d != null
                ? (d.optString("manufacturer", "") + " " + d.optString("model", "")).trim()
                : "";
        String renderer = FlightLogStore.rendererLabel(report.optString("renderer", ""));
        int javaV = report.optInt("javaVersion", 0);
        int ram = report.optInt("ramMb", 0);
        StringBuilder b = new StringBuilder();
        b.append(title);
        b.append("\n").append(device.isEmpty() ? "Android device" : device)
                .append("  •  Android ").append(d != null ? d.optString("android", "?") : "?");
        b.append("\nGPU: ").append(report.optString("gpu", "unknown"));
        b.append("\nRenderer: ").append(renderer);
        if (javaV > 0) b.append("  •  Java ").append(javaV);
        if (ram > 0) b.append("  •  ").append(ram).append(" MB RAM");
        b.append("\nExit code: ").append(report.optInt("exitCode", -1));
        if (a != null) {
            String culprit = a.optString("culprit", "");
            if (!culprit.isEmpty()) b.append("\nPossible culprit: ").append(culprit);
            b.append("\nMatch: ").append(a.optInt("confidence", 0)).append("%");
        }
        return b.toString();
    }

    public static String shareText(JSONObject report) {
        if (report == null) return "";
        JSONObject a = report.optJSONObject("analysis");
        StringBuilder b = new StringBuilder();
        b.append("EVARA BLACK BOX REPORT\n");
        b.append("Report ID: ").append(report.optString("id", "—")).append('\n');
        if (a != null) {
            b.append("Diagnosis: ").append(a.optString("title", "")).append('\n');
            b.append("Explanation: ").append(a.optString("explanation", "")).append('\n');
            String culprit = a.optString("culprit", "");
            if (!culprit.isEmpty()) b.append("Possible culprit: ").append(culprit).append('\n');
            JSONArray sugg = a.optJSONArray("suggestions");
            if (sugg != null && sugg.length() > 0) {
                b.append("Suggested fixes:\n");
                for (int i = 0; i < sugg.length(); i++) {
                    b.append("  ").append(i + 1).append(". ").append(sugg.optString(i)).append('\n');
                }
            }
        }
        b.append("Snapshot:\n").append(summarise(report)).append('\n');
        b.append("\n--- FULL REPORT JSON ---\n");
        try {
            b.append(report.toString(2));
        } catch (Throwable t) {
            b.append(report.toString());
        }
        return b.toString();
    }

    public static String profileSummary(Context ctx) {
        if (ctx == null) return "";
        int count = list(ctx).size();
        return String.format(Locale.US, "%d report%s saved", count, count == 1 ? "" : "s");
    }
}
