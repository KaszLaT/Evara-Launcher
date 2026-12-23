package net.kdt.pojavlaunch.v3;

import android.content.Context;

import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.prefs.CrossProcessState;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Persistent Flight Log history and the unseen-recap hand-off for Home. */
public final class FlightLogStore {
    private static final String FILE = "flight_log.json";
    private static final String KEY_RECAP_UNSEEN = "v3_recap_unseen";
    private static final int CAP = 120;

    private FlightLogStore() {}

    private static File file(Context ctx) {
        return V3Store.file(ctx, FILE);
    }

    public static synchronized void append(Context ctx, JSONObject record) {
        if (ctx == null || record == null) return;
        try {
            JSONArray old = V3Store.readArray(file(ctx));
            JSONArray next = new JSONArray();
            next.put(record);
            for (int i = 0; i < old.length() && next.length() < CAP; i++) {
                JSONObject o = old.optJSONObject(i);
                if (o != null) next.put(o);
            }
            V3Store.writeArray(file(ctx), next);
        } catch (Throwable ignored) {}
    }

    public static List<JSONObject> list(Context ctx) {
        List<JSONObject> out = new ArrayList<>();
        if (ctx == null) return out;
        JSONArray arr = V3Store.readArray(file(ctx));
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) out.add(o);
        }
        return out;
    }

    @Nullable
    public static JSONObject find(Context ctx, String id) {
        if (ctx == null || id == null || id.isEmpty()) return null;
        for (JSONObject o : list(ctx)) {
            if (id.equals(o.optString("id", ""))) return o;
        }
        return null;
    }

    @Nullable
    public static JSONObject latest(Context ctx) {
        List<JSONObject> all = list(ctx);
        return all.isEmpty() ? null : all.get(0);
    }

    public static void clear(Context ctx) {
        if (ctx == null) return;
        V3Store.deleteTree(file(ctx));
        CrossProcessState.remove(ctx, KEY_RECAP_UNSEEN);
    }

    /** Removes this profile's flight history and clears a recap that pointed at it. */
    public static synchronized void removeForProfile(Context ctx, String profileKey) {
        if (ctx == null || profileKey == null || profileKey.isEmpty()) return;
        JSONArray old = V3Store.readArray(file(ctx));
        JSONArray next = new JSONArray();
        String unseenId = CrossProcessState.getString(ctx, KEY_RECAP_UNSEEN, null);
        boolean removed = false;
        boolean clearedRecap = false;
        for (int i = 0; i < old.length(); i++) {
            JSONObject o = old.optJSONObject(i);
            if (o == null) continue;
            if (profileKey.equals(o.optString("profileKey", ""))) {
                removed = true;
                if (unseenId != null && unseenId.equals(o.optString("id", ""))) {
                    clearedRecap = true;
                }
            } else {
                next.put(o);
            }
        }
        if (removed) V3Store.writeArray(file(ctx), next);
        if (removed && clearedRecap) dismissRecap(ctx);
    }

    // ── Home recap hand-off ─────────────────────────────────────────────

    public static void markRecapUnseen(Context ctx, String recordId) {
        if (ctx == null || recordId == null) return;
        CrossProcessState.put(ctx, KEY_RECAP_UNSEEN, recordId);
    }

    @Nullable
    public static JSONObject getUnseenRecap(Context ctx) {
        if (ctx == null) return null;
        String id = CrossProcessState.getString(ctx, KEY_RECAP_UNSEEN, null);
        if (id == null || id.isEmpty()) return null;
        JSONObject rec = find(ctx, id);
        if (rec == null) {
            CrossProcessState.remove(ctx, KEY_RECAP_UNSEEN);
            return null;
        }
        return rec;
    }

    public static void dismissRecap(Context ctx) {
        if (ctx != null) CrossProcessState.remove(ctx, KEY_RECAP_UNSEEN);
    }

    // ── formatting ──────────────────────────────────────────────────────

    public static String formatDuration(long ms) {
        if (ms < 0) ms = 0;
        long totalSec = ms / 1000L;
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        if (h > 0) return h + "h " + m + "m";
        if (m > 0) return m + "m " + String.format(Locale.US, "%02ds", s);
        return s + "s";
    }

    public static String formatTime(long epochMs) {
        if (epochMs <= 0) return "—";
        return new SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(new Date(epochMs));
    }

    public static String targetLabel(JSONObject rec) {
        if (rec == null) return "Instance";
        String world = rec.optString("worldName", "");
        if (!world.isEmpty()) return "World · " + world;
        String server = rec.optString("serverName", "");
        if (!server.isEmpty()) return "Server · " + server;
        String addr = rec.optString("serverAddress", "");
        if (!addr.isEmpty()) return "Server · " + addr;
        return "Instance";
    }

    public static String rendererLabel(String raw) {
        if (raw == null || raw.isEmpty()) return "Auto";
        String v = raw.toLowerCase(Locale.ROOT);
        if (v.contains("aperture")) return "Aperture";
        if (v.contains("ltw")) return "LTW";
        if (v.contains("zink")) return "Zink";
        if (v.contains("glues")) return "MobileGlues";
        if (v.contains("krypton") || v.contains("gl4es")) return "Krypton";
        return raw;
    }
}
