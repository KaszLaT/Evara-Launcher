package net.kdt.pojavlaunch.v3;

import android.content.Context;

import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Evara Save Points: snapshots of an instance's mods/, config/, options.txt and profile metadata
 * with one-tap restore and automatic snapshots before risky changes.
 */
public final class SavePointStore {
    private static final String DIR = "savepoints";
    private static final int MAX_KEEP = 8;

    private SavePointStore() {}

    public static final class Snapshot {
        public final File dir;
        public final JSONObject manifest;

        Snapshot(File dir, JSONObject manifest) {
            this.dir = dir;
            this.manifest = manifest;
        }

        public String id() { return dir.getName(); }
        public String profileKey() { return manifest.optString("profileKey", ""); }
        public String profileName() { return manifest.optString("profileName", ""); }
        public String versionId() { return manifest.optString("versionId", ""); }
        public String label() { return manifest.optString("label", "Save Point"); }
        public String trigger() { return manifest.optString("trigger", "manual"); }
        public long createdAt() { return manifest.optLong("createdAt", 0L); }
        public int modCount() { return manifest.optInt("modCount", 0); }
        public int configCount() { return manifest.optInt("configCount", 0); }
        public boolean hasOptions() { return manifest.optBoolean("hasOptions", false); }
        public long sizeBytes() { return V3Store.dirSize(dir); }
        public boolean isAuto() { return "auto".equals(trigger()); }
    }

    private static File profileRoot(Context ctx, String profileKey) {
        return V3Store.dir(ctx, DIR, V3Store.sanitize(profileKey));
    }

    /** Removes every save point owned by a profile. */
    public static void deleteForProfile(Context ctx, String profileKey) {
        if (ctx == null || profileKey == null || profileKey.isEmpty()) return;
        V3Store.deleteTree(profileRoot(ctx, profileKey));
    }

    @Nullable
    public static MinecraftProfile resolveProfile(String profileKey, @Nullable MinecraftProfile hint) {
        if (hint != null) return hint;
        try {
            if (LauncherProfiles.mainProfileJson == null || LauncherProfiles.mainProfileJson.profiles == null) {
                LauncherProfiles.load();
            }
            if (LauncherProfiles.mainProfileJson != null && LauncherProfiles.mainProfileJson.profiles != null) {
                return LauncherProfiles.mainProfileJson.profiles.get(profileKey);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static JSONObject profileSnapshot(MinecraftProfile p) {
        JSONObject o = new JSONObject();
        if (p == null) return o;
        try {
            o.put("name", p.name == null ? "" : p.name);
            o.put("type", p.type == null ? "" : p.type);
            o.put("lastVersionId", p.lastVersionId == null ? "" : p.lastVersionId);
            o.put("javaDir", p.javaDir == null ? "" : p.javaDir);
            o.put("javaArgs", p.javaArgs == null ? "" : p.javaArgs);
            o.put("pojavRendererName", p.pojavRendererName == null ? "" : p.pojavRendererName);
            o.put("controlFile", p.controlFile == null ? "" : p.controlFile);
            o.put("gameDir", p.gameDir == null ? "" : p.gameDir);
            o.put("background", p.background == null ? "" : p.background);
            o.put("icon", p.icon == null ? "" : p.icon);
            o.put("logConfig", p.logConfig == null ? "" : p.logConfig);
            o.put("logConfigIsXML", p.logConfigIsXML);
        } catch (Exception ignored) {}
        return o;
    }

    private static int countFiles(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return 1;
        int n = 0;
        File[] children = f.listFiles();
        if (children != null) for (File c : children) n += countFiles(c);
        return n;
    }

    /** Create a snapshot on the calling thread (call from a background thread). */
    @Nullable
    public static Snapshot create(Context ctx, String profileKey, @Nullable MinecraftProfile profileHint,
                                  String label, String trigger) {
        if (ctx == null || profileKey == null || profileKey.isEmpty()) return null;
        MinecraftProfile profile = resolveProfile(profileKey, profileHint);
        File gameDir = null;
        try {
            if (profile != null) gameDir = profile.resolveGameDir();
        } catch (Throwable ignored) {}
        if (gameDir == null || !gameDir.isDirectory()) return null;

        long now = System.currentTimeMillis();
        File root = profileRoot(ctx, profileKey);
        File snapDir = new File(root, String.valueOf(now));
        int bump = 1;
        while (snapDir.exists()) {
            snapDir = new File(root, now + "-" + (bump++));
        }
        if (!snapDir.mkdirs()) return null;

        try {
            File modsSrc = new File(gameDir, "mods");
            File configSrc = new File(gameDir, "config");
            File optionsSrc = new File(gameDir, "options.txt");
            int modCount = 0;
            int configCount = 0;

            if (modsSrc.isDirectory()) {
                V3Store.copyTree(modsSrc, new File(snapDir, "mods"));
                modCount = countFiles(new File(snapDir, "mods"));
            }
            if (configSrc.isDirectory()) {
                V3Store.copyTree(configSrc, new File(snapDir, "config"));
                configCount = countFiles(new File(snapDir, "config"));
            }
            boolean hasOptions = false;
            if (optionsSrc.isFile()) {
                hasOptions = V3Store.copyFile(optionsSrc, new File(snapDir, "options.txt"));
            }

            JSONObject manifest = new JSONObject();
            manifest.put("profileKey", profileKey);
            manifest.put("profileName", profile != null && profile.name != null ? profile.name : profileKey);
            manifest.put("versionId", profile != null && profile.lastVersionId != null ? profile.lastVersionId : "");
            manifest.put("createdAt", now);
            manifest.put("label", label == null || label.isEmpty() ? "Save Point" : label);
            manifest.put("trigger", trigger == null ? "manual" : trigger);
            manifest.put("modCount", modCount);
            manifest.put("configCount", configCount);
            manifest.put("hasOptions", hasOptions);
            manifest.put("gameDir", gameDir.getAbsolutePath());
            manifest.put("profileSnapshot", profileSnapshot(profile));
            V3Store.writeJson(new File(snapDir, "manifest.json"), manifest);

            prune(root);
            return new Snapshot(snapDir, manifest);
        } catch (Throwable t) {
            V3Store.deleteTree(snapDir);
            return null;
        }
    }

    /** Convenience used before destructive actions (mod import, disabling a mod). */
    @Nullable
    public static Snapshot autoSnapshot(Context ctx, String profileKey, String label) {
        return create(ctx, profileKey, null, label, "auto");
    }

    private static void prune(File root) {
        List<Snapshot> all = listIn(root);
        for (int i = MAX_KEEP; i < all.size(); i++) {
            V3Store.deleteTree(all.get(i).dir);
        }
    }

    private static List<Snapshot> listIn(File root) {
        List<Snapshot> out = new ArrayList<>();
        if (root == null || !root.isDirectory()) return out;
        File[] dirs = root.listFiles();
        if (dirs == null) return out;
        for (File d : dirs) {
            if (!d.isDirectory()) continue;
            File mf = new File(d, "manifest.json");
            if (!mf.isFile()) continue;
            JSONObject m = V3Store.readJson(mf);
            if (m.length() == 0) continue;
            out.add(new Snapshot(d, m));
        }
        Collections.sort(out, new Comparator<Snapshot>() {
            @Override public int compare(Snapshot a, Snapshot b) {
                return Long.compare(b.createdAt(), a.createdAt());
            }
        });
        return out;
    }

    public static List<Snapshot> list(Context ctx, String profileKey) {
        if (ctx == null) return new ArrayList<>();
        return listIn(new File(V3Store.root(ctx), DIR + "/" + V3Store.sanitize(profileKey)));
    }

    /** All profiles' snapshots, newest first. */
    public static List<Snapshot> listAll(Context ctx) {
        List<Snapshot> out = new ArrayList<>();
        if (ctx == null) return out;
        File dir = new File(V3Store.root(ctx), DIR);
        if (!dir.isDirectory()) return out;
        File[] children = dir.listFiles();
        if (children == null) return out;
        for (File c : children) {
            if (c.isDirectory()) out.addAll(listIn(c));
        }
        Collections.sort(out, new Comparator<Snapshot>() {
            @Override public int compare(Snapshot a, Snapshot b) {
                return Long.compare(b.createdAt(), a.createdAt());
            }
        });
        return out;
    }

    public static boolean delete(Context ctx, Snapshot snapshot) {
        if (snapshot == null || snapshot.dir == null) return false;
        V3Store.deleteTree(snapshot.dir);
        return !snapshot.dir.exists();
    }

    /**
     * Restore a snapshot's mods/, config/, options.txt and profile metadata.
     * @return null on success, otherwise an error message.
     */
    @Nullable
    public static String restore(Context ctx, Snapshot snapshot) {
        if (ctx == null || snapshot == null) return "Snapshot unavailable";
        if (!snapshot.dir.isDirectory()) return "Snapshot files are missing";
        JSONObject m = snapshot.manifest;
        String profileKey = m.optString("profileKey", "");
        MinecraftProfile profile = resolveProfile(profileKey, null);

        File gameDir = null;
        if (profile != null) {
            try { gameDir = profile.resolveGameDir(); } catch (Throwable ignored) {}
        }
        if (gameDir == null) {
            String savedPath = m.optString("gameDir", "");
            if (!savedPath.isEmpty()) gameDir = new File(savedPath);
        }
        if (gameDir == null) return "Instance folder not found";
        if (!gameDir.exists() && !gameDir.mkdirs()) return "Could not create instance folder";

        try {
            // Restore mods
            File modsDst = new File(gameDir, "mods");
            if (!modsDst.exists()) modsDst.mkdirs();
            V3Store.clearDirContents(modsDst);
            File modsSrc = new File(snapshot.dir, "mods");
            if (modsSrc.isDirectory()) V3Store.copyTree(modsSrc, modsDst);

            // Restore config
            File configDst = new File(gameDir, "config");
            if (!configDst.exists()) configDst.mkdirs();
            V3Store.clearDirContents(configDst);
            File configSrc = new File(snapshot.dir, "config");
            if (configSrc.isDirectory()) V3Store.copyTree(configSrc, configDst);

            // Restore options.txt
            File optSrc = new File(snapshot.dir, "options.txt");
            File optDst = new File(gameDir, "options.txt");
            if (optSrc.isFile()) {
                V3Store.copyFile(optSrc, optDst);
            } else if (optDst.exists()) {
                //noinspection ResultOfMethodCallIgnored
                optDst.delete();
            }

            // Restore profile metadata
            if (profile != null) {
                JSONObject ps = m.optJSONObject("profileSnapshot");
                if (ps != null) {
                    profile.name = ps.optString("name", profile.name);
                    profile.type = ps.optString("type", profile.type);
                    profile.lastVersionId = ps.optString("lastVersionId", profile.lastVersionId);
                    profile.javaDir = emptyToNull(ps.optString("javaDir", ""));
                    profile.javaArgs = emptyToNull(ps.optString("javaArgs", ""));
                    profile.pojavRendererName = emptyToNull(ps.optString("pojavRendererName", ""));
                    profile.controlFile = emptyToNull(ps.optString("controlFile", ""));
                    profile.gameDir = emptyToNull(ps.optString("gameDir", ""));
                    String bg = ps.optString("background", "");
                    if (!bg.isEmpty()) profile.background = bg;
                    String icon = ps.optString("icon", "");
                    if (!icon.isEmpty()) profile.icon = icon;
                    profile.logConfig = emptyToNull(ps.optString("logConfig", ""));
                    profile.logConfigIsXML = ps.optBoolean("logConfigIsXML", profile.logConfigIsXML);
                    LauncherProfiles.write();
                }
            }
            return null;
        } catch (Throwable t) {
            return "Restore failed: " + t.getMessage();
        }
    }

    private static String emptyToNull(String s) {
        return s == null || s.isEmpty() ? null : s;
    }

    public static String compactSummary(Snapshot s) {
        if (s == null) return "";
        return s.modCount() + " mod files · " + s.configCount() + " config files"
                + (s.hasOptions() ? " · options.txt" : "");
    }

    public static String formatTime(long ts) {
        if (ts <= 0) return "—";
        return new SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault()).format(new Date(ts));
    }
}
