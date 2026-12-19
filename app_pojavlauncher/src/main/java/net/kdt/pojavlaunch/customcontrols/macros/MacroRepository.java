package net.kdt.pojavlaunch.customcontrols.macros;

import android.util.Log;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.EfficientAndroidLWJGLKeycode;
import net.kdt.pojavlaunch.PojavApplication;
import net.kdt.pojavlaunch.Tools;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Process-safe store for the Macro Engine.
 *
 * <p>Macros live in {@code <game storage>/controlmap/macros.json} so both the
 * launcher process (editor) and the game process (execution) see the same
 * definitions, exactly like layout JSON files. Writes are atomic (temp file +
 * rename) and reads are tolerant of a missing or corrupt file: a bad file is
 * treated as "no macros" instead of crashing the launcher or the game.
 *
 * <p>The parsed snapshot is cached and only re-read when the file's stamp
 * (last-modified + length) changes, so a repeated trigger does not hit disk.
 */
public final class MacroRepository {
    private static final String TAG = "MacroRepository";
    private static final String FILE_NAME = "macros.json";
    private static final String TEMP_SUFFIX = ".tmp";
    private static final String BACKUP_SUFFIX = ".bak";
    private static final int STORE_VERSION = 1;

    private static final Object LOCK = new Object();
    private static List<MacroDefinition> sCache;
    private static boolean sLoadedOnce = false;
    private static File sLoadedFile;
    private static long sLoadedStamp = -1L;
    private static long sLoadedLength = -1L;
    private static long sLastSetModified = 0L;

    private MacroRepository() {}

    /** Gson container. Versioned so future schema changes stay detectable. */
    @Keep
    private static final class MacroStore {
        int version = STORE_VERSION;
        List<MacroDefinition> macros = new ArrayList<>();
    }

    @Nullable
    public static File getMacroFile() {
        String dir = Tools.CTRLMAP_PATH;
        if (dir == null || dir.trim().isEmpty()) {
            String home = Tools.DIR_GAME_HOME;
            if (home != null && !home.trim().isEmpty()) {
                dir = home + "/controlmap";
            }
        }
        if (dir == null || dir.trim().isEmpty()) {
            PojavApplication app = PojavApplication.getInstance();
            if (app != null) {
                dir = new File(app.getFilesDir(), "controlmap").getAbsolutePath();
            }
        }
        if (dir == null || dir.trim().isEmpty()) return null;
        return new File(dir, FILE_NAME);
    }

    /** Returns deep copies of all macros, reloading first if the file changed. */
    @NonNull
    public static List<MacroDefinition> getAll() {
        synchronized (LOCK) {
            reloadLocked(false);
            return MacroDefinition.copyAll(sCache);
        }
    }

    /** Returns a deep copy of the macro with this id, or {@code null}. */
    @Nullable
    public static MacroDefinition findById(@Nullable String id) {
        if (id == null || id.trim().isEmpty()) return null;
        synchronized (LOCK) {
            reloadLocked(false);
            if (sCache == null) return null;
            for (MacroDefinition macro : sCache) {
                if (macro != null && id.equals(macro.id)) return macro.copy();
            }
            return null;
        }
    }

    /** Force-checks the shared file for changes made by another process. */
    public static void reloadIfChanged() {
        synchronized (LOCK) {
            reloadLocked(false);
        }
    }

    /**
     * Creates and persists a new macro. Returns a copy (with its generated id)
     * or {@code null} if the file could not be written.
     */
    @Nullable
    public static MacroDefinition create(@Nullable String requestedName) {
        synchronized (LOCK) {
            reloadLocked(false);
            List<MacroDefinition> next = MacroDefinition.copyAll(sCache);
            Set<String> ids = new HashSet<>();
            for (MacroDefinition m : next) ids.add(m.id);
            String id = MacroDefinition.generateId();
            while (ids.contains(id)) id = MacroDefinition.generateId();
            String name = normalizeName(requestedName);
            MacroDefinition created = new MacroDefinition(id, name, new ArrayList<>());
            next.add(created);
            if (!saveLocked(next)) return null;
            return created.copy();
        }
    }

    /** Renames a macro. The id and every button binding stay unchanged. */
    public static boolean rename(@Nullable String id, @Nullable String requestedName) {
        if (id == null || id.trim().isEmpty()) return false;
        synchronized (LOCK) {
            reloadLocked(false);
            List<MacroDefinition> next = MacroDefinition.copyAll(sCache);
            boolean found = false;
            String name = normalizeName(requestedName);
            for (MacroDefinition macro : next) {
                if (id.equals(macro.id)) {
                    macro.name = name;
                    found = true;
                    break;
                }
            }
            if (!found) return false;
            return saveLocked(next);
        }
    }

    /** Deletes a macro. Layouts still bound to the id simply become a no-op. */
    public static boolean delete(@Nullable String id) {
        if (id == null || id.trim().isEmpty()) return false;
        synchronized (LOCK) {
            reloadLocked(false);
            List<MacroDefinition> next = MacroDefinition.copyAll(sCache);
            Iterator<MacroDefinition> it = next.iterator();
            boolean removed = false;
            while (it.hasNext()) {
                MacroDefinition macro = it.next();
                if (macro != null && id.equals(macro.id)) {
                    it.remove();
                    removed = true;
                    break;
                }
            }
            if (!removed) return false;
            return saveLocked(next);
        }
    }

    /** Replaces the ordered action list of one macro. */
    public static boolean updateActions(@Nullable String id, @Nullable List<MacroAction> actions) {
        if (id == null || id.trim().isEmpty()) return false;
        synchronized (LOCK) {
            reloadLocked(false);
            List<MacroDefinition> next = MacroDefinition.copyAll(sCache);
            boolean found = false;
            List<MacroAction> normalized = normalizeActions(actions);
            for (MacroDefinition macro : next) {
                if (id.equals(macro.id)) {
                    macro.actions = normalized;
                    found = true;
                    break;
                }
            }
            if (!found) return false;
            return saveLocked(next);
        }
    }

    // ── internals ────────────────────────────────────────────────────────

    private static String normalizeName(@Nullable String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.length() > 64) name = name.substring(0, 64).trim();
        return name.isEmpty() ? "Macro" : name;
    }

    private static List<MacroAction> normalizeActions(@Nullable List<MacroAction> source) {
        List<MacroAction> out = new ArrayList<>();
        if (source == null) return out;
        for (MacroAction action : source) {
            if (action == null) continue;
            String type = action.normalizedType();
            if (MacroAction.TYPE_KEY.equals(type)) {
                if (!EfficientAndroidLWJGLKeycode.isSupportedKey(action.keycode)) continue;
                out.add(MacroAction.key(action.keycode));
            } else if (MacroAction.TYPE_MOUSE.equals(type)) {
                if (!MacroAction.isSupportedMouseButton(action.mouseButton)) continue;
                out.add(MacroAction.mouse(action.mouseButton));
            } else if (MacroAction.TYPE_WAIT.equals(type)) {
                out.add(MacroAction.waitMs(Math.max(0L, action.delayMs)));
            }
        }
        return out;
    }

    /** Caller must hold {@link #LOCK}. */
    private static void reloadLocked(boolean force) {
        File file = getMacroFile();
        // A previous save may have failed between moving the old file aside
        // and renaming the replacement in. Recover that backup if possible.
        if (file != null && !file.isFile() && file.getParentFile() != null) {
            File pendingBackup = new File(file.getParentFile(), FILE_NAME + BACKUP_SUFFIX);
            if (pendingBackup.isFile() && pendingBackup.renameTo(file)) {
                Log.i(TAG, "Recovered macros.json from backup");
            }
        }
        boolean exists = file != null && file.isFile();
        long stamp = exists ? file.lastModified() : 0L;
        long length = exists ? file.length() : -1L;

        if (!force && sLoadedOnce && sameFile(file, sLoadedFile)
                && stamp == sLoadedStamp && length == sLoadedLength) {
            return;
        }

        sLoadedOnce = true;
        sLoadedFile = file;
        sLoadedStamp = stamp;
        sLoadedLength = length;

        if (!exists) {
            sCache = new ArrayList<>();
            return;
        }

        List<MacroDefinition> loaded = new ArrayList<>();
        try {
            String raw = Tools.read(file);
            MacroStore store = Tools.GLOBAL_GSON.fromJson(raw, MacroStore.class);
            if (store != null && store.macros != null) {
                loaded = sanitizeStore(store.macros);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Ignoring unreadable or corrupt macro file " + file, t);
            loaded = new ArrayList<>();
            // If a backup from an interrupted replace survived, try it once.
            if (file.getParentFile() != null) {
                File backup = new File(file.getParentFile(), FILE_NAME + BACKUP_SUFFIX);
                if (backup.isFile()) {
                    try {
                        String rawBackup = Tools.read(backup);
                        MacroStore backupStore = Tools.GLOBAL_GSON.fromJson(rawBackup, MacroStore.class);
                        if (backupStore != null && backupStore.macros != null) {
                            loaded = sanitizeStore(backupStore.macros);
                        }
                    } catch (Throwable ignored) {}
                }
            }
        }
        sCache = loaded;
    }

    private static boolean sameFile(@Nullable File a, @Nullable File b) {
        if (a == null) return b == null;
        return a.equals(b);
    }

    /** Normalises ids/names/actions and drops malformed entries. */
    private static List<MacroDefinition> sanitizeStore(List<MacroDefinition> source) {
        List<MacroDefinition> out = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (MacroDefinition macro : source) {
            if (macro == null) continue;
            if (macro.name == null) macro.name = "";
            macro.name = macro.name.trim();
            if (macro.name.isEmpty()) macro.name = "Macro";
            if (macro.id == null || macro.id.trim().isEmpty() || ids.contains(macro.id)) {
                String id = MacroDefinition.generateId();
                while (ids.contains(id)) id = MacroDefinition.generateId();
                macro.id = id;
            }
            ids.add(macro.id);
            macro.actions = normalizeActions(macro.actions);
            out.add(macro);
        }
        return out;
    }

    /** Caller must hold {@link #LOCK}. Writes atomically and refreshes cache. */
    private static boolean saveLocked(List<MacroDefinition> macros) {
        File file = getMacroFile();
        if (file == null) return false;
        File dir = file.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            Log.w(TAG, "Unable to create macro directory " + dir);
            return false;
        }

        MacroStore store = new MacroStore();
        store.version = STORE_VERSION;
        store.macros = MacroDefinition.copyAll(macros);
        String json = Tools.GLOBAL_GSON.toJson(store);

        File temp = new File(dir, FILE_NAME + TEMP_SUFFIX);
        File backup = new File(dir, FILE_NAME + BACKUP_SUFFIX);
        try {
            try (FileOutputStream fos = new FileOutputStream(temp);
                 OutputStreamWriter writer = new OutputStreamWriter(fos, StandardCharsets.UTF_8)) {
                writer.write(json);
                writer.flush();
                try { fos.getFD().sync(); } catch (Throwable ignored) {}
            }
            long now = System.currentTimeMillis();
            long stamp = Math.max(now, sLastSetModified + 1L);
            if (stamp <= 0L) stamp = 1L;
            //noinspection ResultOfMethodCallIgnored
            temp.setLastModified(stamp);
            sLastSetModified = stamp;

            boolean ok = temp.renameTo(file);
            if (!ok) {
                // Some Android storage backends refuse rename-over-existing.
                // Move the old file aside briefly, then replace it.
                if (file.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    backup.delete();
                    //noinspection ResultOfMethodCallIgnored
                    file.renameTo(backup);
                }
                ok = temp.renameTo(file);
                if (ok) {
                    //noinspection ResultOfMethodCallIgnored
                    backup.delete();
                } else {
                    if (backup.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        backup.renameTo(file);
                    }
                    //noinspection ResultOfMethodCallIgnored
                    temp.delete();
                    return false;
                }
            }

            sCache = store.macros;
            sLoadedOnce = true;
            sLoadedFile = file;
            sLoadedStamp = file.lastModified();
            sLoadedLength = file.length();
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "Failed to save macros", t);
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
            return false;
        }
    }

    /** Small helper for the editor's missing-binding label. */
    public static String describeMissing(@Nullable String id) {
        if (id == null || id.trim().isEmpty()) return "No macro";
        String suffix = id.length() > 8 ? id.substring(id.length() - 8) : id;
        return "Missing macro (" + suffix + ")";
    }

    /** For debug/logging only. */
    static String debugType(@NonNull MacroAction action) {
        return action.normalizedType().toUpperCase(Locale.US);
    }
}
