package net.kdt.pojavlaunch.v3;

import android.content.Context;

import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.prefs.CrossProcessState;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import org.json.JSONObject;

import java.io.File;

/**
 * Evara Continuity: remembers the last world/server played per instance and carries a
 * one-shot pending target from the UI process to the game process.
 */
public final class ContinuityStore {
    private static final String KEY_PENDING = "v3_pending_target";
    private static final String KEY_MAP = "v3_continuity_map";
    public static final long PENDING_TTL_MS = 15L * 60L * 1000L;

    private ContinuityStore() {}

    public static final class Target {
        public String type;          // "world" | "server"
        public String profileKey;
        public String name;
        public String worldFolder;
        public String serverAddress;
        public long updatedAt;

        public boolean isWorld() { return "world".equals(type); }
        public boolean isServer() { return "server".equals(type); }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("type", type == null ? "" : type);
                o.put("profileKey", profileKey == null ? "" : profileKey);
                o.put("name", name == null ? "" : name);
                o.put("worldFolder", worldFolder == null ? "" : worldFolder);
                o.put("serverAddress", serverAddress == null ? "" : serverAddress);
                o.put("updatedAt", updatedAt);
            } catch (Exception ignored) {}
            return o;
        }

        @Nullable
        public static Target fromJson(@Nullable JSONObject o) {
            if (o == null) return null;
            String type = o.optString("type", "");
            if (!"world".equals(type) && !"server".equals(type)) return null;
            Target t = new Target();
            t.type = type;
            t.profileKey = o.optString("profileKey", "");
            t.name = o.optString("name", "");
            t.worldFolder = o.optString("worldFolder", "");
            t.serverAddress = o.optString("serverAddress", "");
            t.updatedAt = o.optLong("updatedAt", 0L);
            if (t.isWorld() && (t.worldFolder == null || t.worldFolder.isEmpty())) return null;
            if (t.isServer() && (t.serverAddress == null || t.serverAddress.isEmpty())) return null;
            return t;
        }

        public String label() {
            if (name != null && !name.isEmpty()) return name;
            return isWorld() ? worldFolder : serverAddress;
        }
    }

    public static Target worldTarget(String profileKey, String worldName, String folderName) {
        Target t = new Target();
        t.type = "world";
        t.profileKey = profileKey == null ? "" : profileKey;
        t.name = worldName == null ? folderName : worldName;
        t.worldFolder = folderName == null ? "" : folderName;
        t.updatedAt = System.currentTimeMillis();
        return t;
    }

    public static Target serverTarget(String profileKey, String serverName, String address) {
        Target t = new Target();
        t.type = "server";
        t.profileKey = profileKey == null ? "" : profileKey;
        t.name = (serverName == null || serverName.isEmpty()) ? address : serverName;
        t.serverAddress = address == null ? "" : address;
        t.updatedAt = System.currentTimeMillis();
        return t;
    }

    // ── pending hand-off ────────────────────────────────────────────────

    public static void setPending(Context ctx, Target target) {
        if (ctx == null || target == null) return;
        target.updatedAt = System.currentTimeMillis();
        CrossProcessState.put(ctx, KEY_PENDING, target.toJson().toString());
    }

    public static void setPendingWorld(Context ctx, String profileKey, String worldName, String folderName) {
        if (folderName == null || folderName.isEmpty()) return;
        setPending(ctx, worldTarget(profileKey, worldName, folderName));
    }

    public static void setPendingServer(Context ctx, String profileKey, String serverName, String address) {
        if (address == null || address.isEmpty()) return;
        setPending(ctx, serverTarget(profileKey, serverName, address));
    }

    @Nullable
    public static Target peekPending(Context ctx) {
        if (ctx == null) return null;
        String raw = CrossProcessState.getString(ctx, KEY_PENDING, null);
        if (raw == null || raw.isEmpty()) return null;
        try {
            Target t = Target.fromJson(new JSONObject(raw));
            if (t == null) { clearPending(ctx); return null; }
            if (System.currentTimeMillis() - t.updatedAt > PENDING_TTL_MS) {
                clearPending(ctx);
                return null;
            }
            return t;
        } catch (Exception e) {
            clearPending(ctx);
            return null;
        }
    }

    @Nullable
    public static Target consumePending(Context ctx) {
        Target t = peekPending(ctx);
        if (ctx != null) CrossProcessState.remove(ctx, KEY_PENDING);
        return t;
    }

    public static void clearPending(Context ctx) {
        if (ctx != null) CrossProcessState.remove(ctx, KEY_PENDING);
    }

    // ── last played per instance ────────────────────────────────────────

    private static JSONObject readMap(Context ctx) {
        String raw = CrossProcessState.getString(ctx, KEY_MAP, null);
        if (raw == null || raw.isEmpty()) return new JSONObject();
        try {
            return new JSONObject(raw);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static void writeMap(Context ctx, JSONObject map) {
        CrossProcessState.put(ctx, KEY_MAP, map == null ? "{}" : map.toString());
    }

    @Nullable
    public static Target getLast(Context ctx, String profileKey) {
        if (ctx == null || profileKey == null || profileKey.isEmpty()) return null;
        JSONObject map = readMap(ctx);
        JSONObject o = map.optJSONObject(profileKey);
        if (o == null) return null;
        Target t = Target.fromJson(o);
        if (t != null && (t.profileKey == null || t.profileKey.isEmpty())) t.profileKey = profileKey;
        return t;
    }

    public static void setLast(Context ctx, Target target) {
        if (ctx == null || target == null || target.profileKey == null || target.profileKey.isEmpty()) return;
        JSONObject map = readMap(ctx);
        try {
            target.updatedAt = System.currentTimeMillis();
            map.put(target.profileKey, target.toJson());
            writeMap(ctx, map);
        } catch (Exception ignored) {}
    }

    public static void clearLast(Context ctx, String profileKey) {
        if (ctx == null || profileKey == null) return;
        JSONObject map = readMap(ctx);
        map.remove(profileKey);
        writeMap(ctx, map);
    }

    /** Drops the last-played target and any queued one-shot launch for a deleted profile. */
    public static void clearForProfile(Context ctx, String profileKey) {
        if (ctx == null || profileKey == null || profileKey.isEmpty()) return;
        clearLast(ctx, profileKey);
        Target pending = peekPending(ctx);
        if (pending != null && profileKey.equals(pending.profileKey)) {
            clearPending(ctx);
        }
    }

    public static JSONObject getAllLast(Context ctx) {
        return readMap(ctx);
    }

    // ── validation helpers ──────────────────────────────────────────────

    @Nullable
    public static File worldDir(MinecraftProfile profile, String worldFolder) {
        if (profile == null || worldFolder == null || worldFolder.isEmpty()) return null;
        try {
            File gameDir = profile.resolveGameDir();
            if (gameDir == null) return null;
            File dir = new File(new File(gameDir, "saves"), worldFolder);
            return dir.isDirectory() ? dir : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** True when the target can still be used for the given profile. */
    public static boolean isAvailable(MinecraftProfile profile, @Nullable Target target) {
        if (target == null) return false;
        if (target.isServer()) return target.serverAddress != null && !target.serverAddress.isEmpty();
        return worldDir(profile, target.worldFolder) != null;
    }

    public static boolean sameTarget(@Nullable Target a, @Nullable Target b) {
        if (a == null || b == null) return false;
        if (!a.type.equals(b.type)) return false;
        if (a.isWorld()) return eq(a.worldFolder, b.worldFolder);
        return eq(a.serverAddress, b.serverAddress);
    }

    private static boolean eq(String a, String b) {
        return a == null ? b == null : a.equalsIgnoreCase(b == null ? "" : b);
    }
}
