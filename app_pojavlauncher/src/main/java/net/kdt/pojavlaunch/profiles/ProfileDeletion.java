package net.kdt.pojavlaunch.profiles;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.modloaders.modpacks.InstalledContentTracker;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.servers.ServerStore;
import net.kdt.pojavlaunch.shortcuts.ProfileShortcutHelper;
import net.kdt.pojavlaunch.v3.BlackBoxStore;
import net.kdt.pojavlaunch.v3.ContinuityStore;
import net.kdt.pojavlaunch.v3.FlightLogStore;
import net.kdt.pojavlaunch.v3.IntegrityScanner;
import net.kdt.pojavlaunch.v3.SavePointStore;
import net.kdt.pojavlaunch.v3.V3Store;
import net.kdt.pojavlaunch.v3.WarpDeckStore;
import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import java.io.File;
import java.util.List;
import java.util.Map;

/**
 * Central instance/profile deletion pipeline.
 *
 * <p>Removes the profile entry, repairs the selected-profile preference, cleans every
 * profile-scoped store, and only deletes a game directory when it is a dedicated instance
 * folder under the launcher's safe instance roots (never the shared {@code .minecraft} or an
 * arbitrary external folder).</p>
 */
public final class ProfileDeletion {
    private static final String TAG = "ProfileDeletion";

    private ProfileDeletion() {}

    public static final class Result {
        public final boolean deleted;
        @Nullable public final String nextProfileKey;
        public final boolean directoryDeleted;

        Result(boolean deleted, @Nullable String nextProfileKey, boolean directoryDeleted) {
            this.deleted = deleted;
            this.nextProfileKey = nextProfileKey;
            this.directoryDeleted = directoryDeleted;
        }

        static Result failed() {
            return new Result(false, null, false);
        }
    }

    /**
     * Delete a profile and its owned data on the calling (background) thread.
     * Safe to call for an unknown key; returns a failed result in that case.
     */
    @NonNull
    public static Result delete(@NonNull Context context, @NonNull String profileKey) {
        if (context == null || profileKey == null || profileKey.isEmpty()) return Result.failed();
        final Context ctx = context.getApplicationContext();
        final MinecraftProfile removed;
        String nextKey = null;
        String createdDefaultKey = null;
        String oldCurrent = "";
        String selectedKey = null;

        synchronized (LauncherProfiles.class) {
            try {
                // Re-read disk state first so deletion never works from a stale map.
                LauncherProfiles.load();
            } catch (Throwable t) {
                Log.e(TAG, "Could not load profiles before deletion", t);
                return Result.failed();
            }
            if (LauncherProfiles.mainProfileJson == null
                    || LauncherProfiles.mainProfileJson.profiles == null) {
                return Result.failed();
            }
            removed = LauncherProfiles.mainProfileJson.profiles.remove(profileKey);
            if (removed == null) return Result.failed();

            oldCurrent = LauncherPreferences.DEFAULT_PREF.getString(
                    LauncherPreferences.PREF_KEY_CURRENT_PROFILE, "");

            try {
                List<Map.Entry<String, MinecraftProfile>> remaining =
                        LauncherProfiles.getOrderedEntries();
                for (Map.Entry<String, MinecraftProfile> e : remaining) {
                    if (e != null && e.getKey() != null && !e.getKey().isEmpty()
                            && e.getValue() != null && e.getValue().name != null
                            && !e.getValue().name.trim().isEmpty()) {
                        nextKey = e.getKey();
                        break;
                    }
                }
            } catch (Throwable ignored) {}

            if (nextKey == null) {
                // The launcher always keeps one usable profile (load() does the same).
                // Persist the default right away so the current-profile preference can
                // never point at a deleted or empty key.
                MinecraftProfile fresh = MinecraftProfile.getDefaultProfile();
                nextKey = LauncherProfiles.getFreeProfileKey();
                LauncherProfiles.mainProfileJson.profiles.put(nextKey, fresh);
                createdDefaultKey = nextKey;
            }

            String current = oldCurrent;
            boolean needsRepair = current == null || current.isEmpty()
                    || profileKey.equals(current)
                    || !LauncherProfiles.mainProfileJson.profiles.containsKey(current);
            if (needsRepair) {
                LauncherPreferences.DEFAULT_PREF.edit()
                        .putString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, nextKey)
                        .apply();
                selectedKey = nextKey;
            } else {
                // Deleting a non-selected instance must never switch the active profile.
                selectedKey = current;
            }

            try {
                LauncherProfiles.write();
            } catch (Throwable t) {
                Log.e(TAG, "Could not persist profile deletion; rolling back", t);
                if (createdDefaultKey != null) {
                    LauncherProfiles.mainProfileJson.profiles.remove(createdDefaultKey);
                }
                LauncherProfiles.mainProfileJson.profiles.put(profileKey, removed);
                LauncherPreferences.DEFAULT_PREF.edit()
                        .putString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE,
                                oldCurrent == null ? "" : oldCurrent)
                        .apply();
                return Result.failed();
            }
        }

        cleanupProfileScopedData(ctx, profileKey);
        boolean dirDeleted = deleteInstanceDirectoryIfOwned(removed);
        return new Result(true, selectedKey, dirDeleted);
    }

    private static void cleanupProfileScopedData(@NonNull Context ctx, @NonNull String profileKey) {
        quietly("icon cache", () -> ProfileIconCache.dropIcon(profileKey));
        quietly("shortcuts", () -> ProfileShortcutHelper.removeShortcutsForProfile(ctx, profileKey));
        quietly("profile log", () -> ProfileLogStore.deleteForProfile(profileKey));
        quietly("save points", () -> SavePointStore.deleteForProfile(ctx, profileKey));
        quietly("integrity cache", () -> IntegrityScanner.invalidate(ctx, profileKey));
        quietly("continuity", () -> ContinuityStore.clearForProfile(ctx, profileKey));
        quietly("warp deck", () -> WarpDeckStore.removeForProfile(ctx, profileKey));
        quietly("flight log", () -> FlightLogStore.removeForProfile(ctx, profileKey));
        quietly("black box", () -> BlackBoxStore.removeForProfile(ctx, profileKey));
        quietly("installed content index", () -> InstalledContentTracker.removeProfile(ctx, profileKey));
        quietly("server hub", () -> ServerStore.removeProfile(ctx, profileKey));
    }

    private static void quietly(String label, Runnable action) {
        try {
            action.run();
        } catch (Throwable t) {
            Log.w(TAG, "Cleanup failed for " + label, t);
        }
    }

    /**
     * Deletes the profile's game directory only when it is a strict descendant of the
     * launcher-owned instance roots and no other profile still points at it.
     */
    private static boolean deleteInstanceDirectoryIfOwned(@Nullable MinecraftProfile profile) {
        if (profile == null) return false;
        String rawGameDir = profile.gameDir;
        if (rawGameDir == null || rawGameDir.trim().isEmpty()) return false;
        try {
            if (Tools.DIR_GAME_HOME == null || Tools.DIR_GAME_HOME.isEmpty()) return false;
            File gameDir = Tools.getGameDirPath(profile);
            if (gameDir == null) return false;
            File target = gameDir.getCanonicalFile();
            if (!target.isDirectory()) return false;

            File instancesRoot = Tools.getInstancesRoot();
            File legacyRoot = new File(Tools.DIR_GAME_HOME, Tools.DIRNAME_LEGACY_INSTANCES);
            boolean underInstances = isStrictDescendant(target, instancesRoot);
            boolean underLegacy = isStrictDescendant(target, legacyRoot);
            if (!underInstances && !underLegacy) return false;

            if (isReferencedByAnotherProfile(target, profile)) return false;

            deleteTreeWithin(target, target, true);
            return !target.exists();
        } catch (Throwable t) {
            Log.w(TAG, "Instance directory cleanup skipped", t);
            return false;
        }
    }

    /**
     * Deletes a directory tree without ever following a symlink/junction. Links
     * inside the frame are unlinked themselves; their targets are left untouched.
     */
    private static void deleteTreeWithin(@NonNull File file, @NonNull File canonicalRoot,
                                         boolean isRoot) {
        try {
            if (!isRoot) {
                if (isSymlink(file)) {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                    return;
                }
                File canonical = file.getCanonicalFile();
                if (!isStrictDescendant(canonical, canonicalRoot)) {
                    // Escaped the owned instance folder: remove only the entry itself.
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                    return;
                }
            }
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteTreeWithin(child, canonicalRoot, false);
            }
        } catch (Throwable ignored) {
            // Fall through to a best-effort unlink of the entry itself.
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private static boolean isSymlink(@NonNull File file) {
        try {
            android.system.StructStat stat = android.system.Os.lstat(file.getAbsolutePath());
            return android.system.OsConstants.S_ISLNK(stat.st_mode);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isStrictDescendant(@NonNull File targetCanonical, @Nullable File root)
            throws Exception {
        if (root == null) return false;
        File rootCanonical = root.getCanonicalFile();
        String rootPath = rootCanonical.getPath();
        String targetPath = targetCanonical.getPath();
        if (targetPath.equals(rootPath)) return false;
        String prefix = rootPath.endsWith(File.separator)
                ? rootPath : rootPath + File.separator;
        return targetPath.startsWith(prefix);
    }

    private static boolean isReferencedByAnotherProfile(@NonNull File targetCanonical,
                                                        @NonNull MinecraftProfile removed) {
        try {
            if (LauncherProfiles.mainProfileJson == null
                    || LauncherProfiles.mainProfileJson.profiles == null) return false;
            for (MinecraftProfile p : LauncherProfiles.mainProfileJson.profiles.values()) {
                if (p == null || p == removed) continue;
                if (p.gameDir == null || p.gameDir.trim().isEmpty()) continue;
                File other = Tools.getGameDirPath(p);
                if (other != null && targetCanonical.equals(other.getCanonicalFile())) {
                    return true;
                }
            }
        } catch (Throwable t) {
            // When in doubt, preserve data.
            return true;
        }
        return false;
    }
}
