package net.kdt.pojavlaunch.v3;

import android.content.Context;

import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Evara Warp Deck: pinned worlds, servers and instances for one-tap launching. */
public final class WarpDeckStore {
    private static final String FILE = "warp_deck.json";
    private static final int MAX_PINS = 24;

    private WarpDeckStore() {}

    private static File file(Context ctx) {
        return V3Store.file(ctx, FILE);
    }

    public static synchronized List<JSONObject> list(Context ctx) {
        List<JSONObject> out = new ArrayList<>();
        if (ctx == null) return out;
        JSONArray arr = V3Store.readArray(file(ctx));
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && !o.optString("id", "").isEmpty()) out.add(o);
        }
        return out;
    }

    public static File snapshotFile(Context ctx) {
        return file(ctx);
    }

    private static synchronized void save(Context ctx, List<JSONObject> pins) {
        JSONArray arr = new JSONArray();
        for (JSONObject o : pins) arr.put(o);
        V3Store.writeArray(file(ctx), arr);
    }

    private static String newId() {
        return "pin-" + System.currentTimeMillis() + "-" + Integer.toHexString((int) (Math.random() * 0xFFFF));
    }

    /** Returns true when a new pin was added (false when already pinned or invalid). */
    public static synchronized boolean add(Context ctx, JSONObject pin) {
        if (ctx == null || pin == null) return false;
        String type = pin.optString("type", "");
        String profileKey = pin.optString("profileKey", "");
        if (type.isEmpty()) return false;
        if ("instance".equals(type) && profileKey.isEmpty()) return false;
        if ("world".equals(type) && pin.optString("worldFolder", "").isEmpty()) return false;
        if ("server".equals(type) && pin.optString("serverAddress", "").isEmpty()) return false;

        List<JSONObject> pins = list(ctx);
        for (JSONObject p : pins) {
            if (sameIdentity(p, pin)) return false;
        }
        if (pins.size() >= MAX_PINS) return false;
        try {
            if (pin.optString("id", "").isEmpty()) pin.put("id", newId());
            if (!pin.has("createdAt")) pin.put("createdAt", System.currentTimeMillis());
        } catch (Exception ignored) {}
        pins.add(pin);
        save(ctx, pins);
        return true;
    }

    private static boolean sameIdentity(JSONObject a, JSONObject b) {
        if (!a.optString("type", "").equals(b.optString("type", ""))) return false;
        if (!a.optString("profileKey", "").equals(b.optString("profileKey", ""))) return false;
        String type = a.optString("type", "");
        if ("world".equals(type)) {
            return a.optString("worldFolder", "").equalsIgnoreCase(b.optString("worldFolder", ""));
        }
        if ("server".equals(type)) {
            return a.optString("serverAddress", "").equalsIgnoreCase(b.optString("serverAddress", ""));
        }
        return true; // instance: one pin per profile key
    }

    public static boolean pinInstance(Context ctx, String key, @Nullable MinecraftProfile profile) {
        if (ctx == null || key == null || key.isEmpty()) return false;
        try {
            JSONObject pin = new JSONObject();
            pin.put("type", "instance");
            pin.put("profileKey", key);
            pin.put("profileName", profile != null && profile.name != null ? profile.name : key);
            pin.put("name", profile != null && profile.name != null && !profile.name.isEmpty() ? profile.name : key);
            String version = profile != null && profile.lastVersionId != null ? profile.lastVersionId : "";
            pin.put("subtitle", version);
            pin.put("versionId", version);
            return add(ctx, pin);
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean pinWorld(Context ctx, String profileKey, String profileName,
                                   String worldName, String folderName) {
        if (ctx == null || folderName == null || folderName.isEmpty()) return false;
        try {
            JSONObject pin = new JSONObject();
            pin.put("type", "world");
            pin.put("profileKey", profileKey == null ? "" : profileKey);
            pin.put("profileName", profileName == null ? "" : profileName);
            pin.put("name", worldName == null || worldName.isEmpty() ? folderName : worldName);
            pin.put("subtitle", profileName == null || profileName.isEmpty() ? folderName : profileName);
            pin.put("worldFolder", folderName);
            return add(ctx, pin);
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean pinServer(Context ctx, String profileKey, String profileName,
                                    String serverName, String address) {
        if (ctx == null || address == null || address.isEmpty()) return false;
        try {
            JSONObject pin = new JSONObject();
            pin.put("type", "server");
            pin.put("profileKey", profileKey == null ? "" : profileKey);
            pin.put("profileName", profileName == null ? "" : profileName);
            pin.put("name", serverName == null || serverName.isEmpty() ? address : serverName);
            pin.put("subtitle", address);
            pin.put("serverAddress", address);
            return add(ctx, pin);
        } catch (Exception e) {
            return false;
        }
    }

    public static synchronized boolean remove(Context ctx, String id) {
        if (ctx == null || id == null) return false;
        List<JSONObject> pins = list(ctx);
        boolean removed = false;
        for (int i = pins.size() - 1; i >= 0; i--) {
            if (id.equals(pins.get(i).optString("id", ""))) {
                pins.remove(i);
                removed = true;
            }
        }
        if (removed) save(ctx, pins);
        return removed;
    }

    /** Removes every pinned world, server and instance owned by a deleted profile. */
    public static synchronized boolean removeForProfile(Context ctx, String profileKey) {
        if (ctx == null || profileKey == null || profileKey.isEmpty()) return false;
        List<JSONObject> pins = list(ctx);
        boolean removed = false;
        for (int i = pins.size() - 1; i >= 0; i--) {
            if (profileKey.equals(pins.get(i).optString("profileKey", ""))) {
                pins.remove(i);
                removed = true;
            }
        }
        if (removed) save(ctx, pins);
        return removed;
    }

    /** Move a pin by -1 (up/left) or +1 (down/right). */
    public static synchronized boolean move(Context ctx, String id, int delta) {
        if (ctx == null || id == null || delta == 0) return false;
        List<JSONObject> pins = list(ctx);
        int idx = -1;
        for (int i = 0; i < pins.size(); i++) {
            if (id.equals(pins.get(i).optString("id", ""))) { idx = i; break; }
        }
        if (idx < 0) return false;
        int target = idx + delta;
        if (target < 0 || target >= pins.size()) return false;
        JSONObject tmp = pins.get(idx);
        pins.set(idx, pins.get(target));
        pins.set(target, tmp);
        save(ctx, pins);
        return true;
    }

    public static boolean isPinnedInstance(Context ctx, String profileKey) {
        if (ctx == null || profileKey == null) return false;
        for (JSONObject p : list(ctx)) {
            if ("instance".equals(p.optString("type")) && profileKey.equals(p.optString("profileKey"))) return true;
        }
        return false;
    }

    public static boolean isPinnedWorld(Context ctx, String profileKey, String folderName) {
        if (ctx == null || folderName == null) return false;
        for (JSONObject p : list(ctx)) {
            if ("world".equals(p.optString("type"))
                    && folderName.equalsIgnoreCase(p.optString("worldFolder", ""))
                    && (profileKey == null || profileKey.equals(p.optString("profileKey", "")))) return true;
        }
        return false;
    }

    public static boolean isPinnedServer(Context ctx, String profileKey, String address) {
        if (ctx == null || address == null) return false;
        for (JSONObject p : list(ctx)) {
            if ("server".equals(p.optString("type"))
                    && address.equalsIgnoreCase(p.optString("serverAddress", ""))
                    && (profileKey == null || profileKey.equals(p.optString("profileKey", "")))) return true;
        }
        return false;
    }

    @Nullable
    public static ContinuityStore.Target toTarget(JSONObject pin) {
        if (pin == null) return null;
        String type = pin.optString("type", "");
        String profileKey = pin.optString("profileKey", "");
        if ("world".equals(type)) {
            return ContinuityStore.worldTarget(profileKey, pin.optString("name", ""), pin.optString("worldFolder", ""));
        }
        if ("server".equals(type)) {
            return ContinuityStore.serverTarget(profileKey, pin.optString("name", ""), pin.optString("serverAddress", ""));
        }
        return null;
    }

    public static String typeLabel(JSONObject pin) {
        String type = pin == null ? "" : pin.optString("type", "");
        if ("world".equals(type)) return "WORLD";
        if ("server".equals(type)) return "SERVER";
        return "INSTANCE";
    }

    public static int count(Context ctx) {
        return list(ctx).size();
    }
}
