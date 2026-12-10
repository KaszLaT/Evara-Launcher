package net.kdt.pojavlaunch;

import static net.kdt.pojavlaunch.Architecture.archAsString;
import static net.kdt.pojavlaunch.Architecture.getDeviceArchitecture;
import static net.kdt.pojavlaunch.Tools.NATIVE_LIB_DIR;
import static net.kdt.pojavlaunch.Tools.isOnline;

import android.app.Activity;
import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import com.kdt.mcgui.ProgressLayout;

import net.kdt.pojavlaunch.multirt.MultiRTUtils;
import net.kdt.pojavlaunch.multirt.Runtime;
import net.kdt.pojavlaunch.progresskeeper.DownloaderProgressWrapper;
import net.kdt.pojavlaunch.utils.DownloadUtils;
import net.kdt.pojavlaunch.utils.MathUtils;
import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;

public class NewJREUtil {
    /**
     * Java 17, 21 and 25 ship inside the Evara APK. The official runtime
     * pipeline normally downloads a tar.xz from GitHub before the first launch
     * that needs it; on-device that download is the step that fails, which
     * leaves the runtime "not installed" and the game launch stuck. These
     * archives are the same AngelAuraMC builds the downloader would fetch, just
     * unpacked straight from assets. The version file is compared with the
     * marker the installer writes into the runtime folder so an APK update
     * refreshes the runtime exactly once.
     */
    private static final String BUNDLED_RUNTIME_DIR = "components/jre-bundled";

    private static String bundledArchivePath(int majorVersion) {
        if (getDeviceArchitecture() != Architecture.ARCH_ARM64) return null;
        if (majorVersion == 17) return BUNDLED_RUNTIME_DIR + "/jre17.tar.xz";
        if (majorVersion == 21) return BUNDLED_RUNTIME_DIR + "/jre21.tar.xz";
        if (majorVersion == 25) return BUNDLED_RUNTIME_DIR + "/jre25.tar.xz";
        return null;
    }

    private static String bundledVersionPath(int majorVersion) {
        if (getDeviceArchitecture() != Architecture.ARCH_ARM64) return null;
        if (majorVersion == 17) return BUNDLED_RUNTIME_DIR + "/jre17.version";
        if (majorVersion == 21) return BUNDLED_RUNTIME_DIR + "/jre21.version";
        if (majorVersion == 25) return BUNDLED_RUNTIME_DIR + "/jre25.version";
        return null;
    }

    /** True when this build carries an installable Java runtime for that major version. */
    public static boolean isRuntimeBundled(int majorVersion) {
        return bundledArchivePath(majorVersion) != null;
    }

    /**
     * Installs an in-APK Java 17/21/25 archive without touching the network.
     * Safe to call from a worker thread.
     */
    public static boolean installBundledRuntime(AssetManager assetManager, int majorVersion) {
        InternalRuntime internalRuntime = null;
        for (InternalRuntime runtime : InternalRuntime.values()) {
            if (runtime.majorVersion == majorVersion) {
                internalRuntime = runtime;
                break;
            }
        }
        if (internalRuntime == null) return false;
        String archivePath = bundledArchivePath(majorVersion);
        String versionPath = bundledVersionPath(majorVersion);
        if (archivePath == null || versionPath == null) return false;
        String version;
        try {
            version = Tools.read(assetManager.open(versionPath)).trim();
        } catch (IOException e) {
            Log.e("NewJREAuto", "Bundled Java " + majorVersion + " version asset missing", e);
            return false;
        }
        return unpackBundledRuntime(assetManager, internalRuntime, archivePath, version);
    }

    private static boolean checkInternalRuntime(AssetManager assetManager, InternalRuntime internalRuntime) {
        String installed_runtime_version = MultiRTUtils.readInternalRuntimeVersion(internalRuntime.name);

        // Prefer the runtime that rides inside the APK: no download, no network.
        String bundledArchive = bundledArchivePath(internalRuntime.majorVersion);
        String bundledVersionAsset = bundledVersionPath(internalRuntime.majorVersion);
        if (bundledArchive != null && bundledVersionAsset != null) {
            try {
                String bundledVersion = Tools.read(assetManager.open(bundledVersionAsset)).trim();
                if (bundledVersion.length() > 0) {
                    if (bundledVersion.equals(installed_runtime_version)) return true;
                    return unpackBundledRuntime(assetManager, internalRuntime, bundledArchive, bundledVersion);
                }
            } catch (IOException ignored) {
                // Asset missing (older build) — fall through to the legacy pipeline.
            }
        }

        String launcher_runtime_version;
        try {
            launcher_runtime_version = Tools.read(assetManager.open(internalRuntime.path+"/version"));
        }catch (IOException exc) {
            //we don't have a runtime included!
            //if we have one installed -> return true -> proceed (no updates but the current one should be functional)
            //if we don't -> return false -> Cannot find compatible Java runtime
            return installed_runtime_version != null;
        }
        // this implicitly checks for null, so it will unpack the runtime even if we don't have one installed
        if(!launcher_runtime_version.equals(installed_runtime_version))
            return unpackInternalRuntime(assetManager, internalRuntime, launcher_runtime_version);
        else return true;
    }

    private static boolean unpackBundledRuntime(AssetManager assetManager, InternalRuntime internalRuntime,
                                                String archivePath, String version) {
        // A real runtime install is beginning — the launch overlay yields and
        // the Download Console (UNPACK_RUNTIME) takes over the chrome.
        net.kdt.pojavlaunch.launch.LaunchTracker.runtime();
        try {
            MultiRTUtils.installRuntimeNamed(NATIVE_LIB_DIR, assetManager.open(archivePath), internalRuntime.name);
            MultiRTUtils.postPrepare(internalRuntime.name);
            MultiRTUtils.writeInternalRuntimeVersion(internalRuntime.name, version);
            MultiRTUtils.forceReread(internalRuntime.name);
            return true;
        } catch (IOException e) {
            Log.e("NewJREAuto", "Bundled JRE " + internalRuntime.majorVersion + " unpack failed", e);
            return false;
        }
    }

    private static boolean unpackInternalRuntime(AssetManager assetManager, InternalRuntime internalRuntime, String version) {
        // A real runtime install is beginning — the launch overlay yields and
        // the Download Console (UNPACK_RUNTIME) takes over the chrome.
        net.kdt.pojavlaunch.launch.LaunchTracker.runtime();
        try {
            MultiRTUtils.installRuntimeNamedBinpack(
                    assetManager.open(internalRuntime.path+"/universal.tar.xz"),
                    assetManager.open(internalRuntime.path+"/bin-" + archAsString(Tools.DEVICE_ARCHITECTURE) + ".tar.xz"),
                    internalRuntime.name, version);
            MultiRTUtils.postPrepare(internalRuntime.name);
            return true;
        }catch (IOException e) {
            Log.e("NewJREAuto", "Internal JRE unpack failed", e);
            return false;
        }
    }

    private static InternalRuntime getInternalRuntime(Runtime runtime) {
        for(InternalRuntime internalRuntime : InternalRuntime.values()) {
            if(internalRuntime.name.equals(runtime.name)) return internalRuntime;
        }
        return null;
    }

    private static MathUtils.RankedValue<Runtime> getNearestInstalledRuntime(int targetVersion) {
        List<Runtime> runtimes = MultiRTUtils.getInstalledRuntimes();
        return MathUtils.findNearestPositive(targetVersion, runtimes, (runtime)->runtime.javaVersion);
    }

    private static MathUtils.RankedValue<InternalRuntime> getNearestInternalRuntime(int targetVersion) {
        List<InternalRuntime> runtimeList = Arrays.asList(InternalRuntime.values());
        return MathUtils.findNearestPositive(targetVersion, runtimeList, (runtime)->runtime.majorVersion);
    }


    /** @return true if everything is good, false otherwise.  */
    public static boolean installNewJreIfNeeded(Activity activity, JMinecraftVersionList.Version versionInfo) {
        //Now we have the reliable information to check if our runtime settings are good enough
        if (versionInfo.javaVersion == null || versionInfo.javaVersion.component.equalsIgnoreCase("jre-legacy"))
            return true;

        int gameRequiredVersion = versionInfo.javaVersion.majorVersion;

        LauncherProfiles.load();
        AssetManager assetManager = activity.getAssets();
        MinecraftProfile minecraftProfile = LauncherProfiles.getCurrentProfile();
        String profileRuntime = Tools.getSelectedRuntime(minecraftProfile);
        Runtime runtime = MultiRTUtils.read(profileRuntime);
        // Partly trust the user with his own selection, if the game can even try to run in this case
        if (runtime.javaVersion >= gameRequiredVersion) {
            // Check whether the selection is an internal runtime
            InternalRuntime internalRuntime = getInternalRuntime(runtime);
            // If it is, check if updates are available from the APK file
            if (internalRuntime != null) {
                // Not calling showRuntimeFail on failure here because we did, technically, find the compatible runtime
                return checkInternalRuntime(assetManager, internalRuntime);
            }
            return true;
        }

        // If the runtime version selected by the user is not appropriate for this version (which means the game won't run at all)
        // automatically pick from either an already installed runtime, or a runtime packed with the launcher
        MathUtils.RankedValue<?> nearestInstalledRuntime = getNearestInstalledRuntime(gameRequiredVersion);
        MathUtils.RankedValue<?> nearestInternalRuntime = getNearestInternalRuntime(gameRequiredVersion);

        MathUtils.RankedValue<?> selectedRankedRuntime = MathUtils.objectMin(
                nearestInternalRuntime, nearestInstalledRuntime, (value)->value.rank
        );

        // Check if the selected runtime actually exists in the APK, else download it
        // If it isn't InternalRuntime then it wasn't in the apk in the first place!
        if (selectedRankedRuntime.value instanceof InternalRuntime)
            if (!checkInternalRuntime(assetManager, (InternalRuntime) selectedRankedRuntime.value)) {
                if (nearestInstalledRuntime == null) // If this was non-null then it would be a valid runtime and we can leave it be
                    tryDownloadRuntime(activity, gameRequiredVersion);
                // This means the internal runtime didn't extract so let's use installed instead
                // This also refreshes it so after the runtime download, it can find the new runtime
                selectedRankedRuntime = getNearestInstalledRuntime(gameRequiredVersion);
            }


        // No possible selections
        if(selectedRankedRuntime == null) {
            showRuntimeFail(activity, versionInfo);
            return false;
        }

        Object selected = selectedRankedRuntime.value;
        String appropriateRuntime;
        InternalRuntime internalRuntime;

        // Perform checks on the picked runtime
        if(selected instanceof Runtime) {
            // If it's an already installed runtime, save its name and check if
            // it's actually an internal one (just in case)
            Runtime selectedRuntime = (Runtime) selected;
            appropriateRuntime = selectedRuntime.name;
            internalRuntime = getInternalRuntime(selectedRuntime);
        } else if (selected instanceof InternalRuntime) {
            // If it's an internal runtime, set it's name as the appropriate one.
            internalRuntime = (InternalRuntime) selected;
            appropriateRuntime = internalRuntime.name;
        } else {
            throw new RuntimeException("Unexpected type of selected: "+selected.getClass().getName());
        }

        // If it turns out the selected runtime is actually an internal one, attempt automatic installation or update
        if(internalRuntime != null && !checkInternalRuntime(assetManager, internalRuntime)) {
            // Not calling showRuntimeFail here because we did, technically, find the compatible runtime
            return false;
        }

        minecraftProfile.javaDir = Tools.LAUNCHERPROFILES_RTPREFIX + appropriateRuntime;
        LauncherProfiles.write();
        return true;
    }

    private static void showRuntimeFail(Activity activity, JMinecraftVersionList.Version verInfo) {
        Tools.dialogOnUiThread(activity, activity.getString(R.string.global_error),
                activity.getString(R.string.multirt_nocompatiblert, verInfo.javaVersion.majorVersion));
    }

    public static boolean isJavaVersionAvailableForDownload(int version) {
        for (ExternalRuntime javaVersion : ExternalRuntime.values()) {
            if (javaVersion.majorVersion == version) {
                return true;
            }
        }
        return false;
    }

    private static String getJreSource(int javaVersion, String arch){
        return String.format("https://github.com/AngelAuraMC/angelauramc-openjdk-build/releases/download/download_jre%1$s/jre%1$s-android-%2$s.tar.xz", javaVersion, arch);
    }
    /**
     * @return whether installation was successful or not
     */
    private static void validateRuntimeDownload(Context context,int javaVersion){if(!isOnline(context)){net.kdt.pojavlaunch.launch.LaunchTracker.fail();throw new RuntimeException(context.getString(R.string.multirt_no_internet));}if(!isJavaVersionAvailableForDownload(javaVersion))throw new RuntimeException("This is not an available JRE version");if(getDeviceArchitecture()==Architecture.ARCH_X86&&javaVersion>=21)throw new RuntimeException("x86 is not supported on Java"+javaVersion);}
    public static File downloadRuntimeArchive(Context context,int javaVersion,String progressRecord){validateRuntimeDownload(context,javaVersion);net.kdt.pojavlaunch.launch.LaunchTracker.runtime();String arch=archAsString(getDeviceArchitecture());File output=new File(Tools.DIR_CACHE,String.format("jre%s-android-%s.tar.xz",javaVersion,arch));DownloaderProgressWrapper monitor=new DownloaderProgressWrapper(R.string.newdl_downloading_jre_runtime,progressRecord);monitor.extraString=Integer.toString(javaVersion);try{DownloadUtils.downloadFileMonitored(getJreSource(javaVersion,arch),output,null,monitor);return output;}catch(IOException e){throw new RuntimeException("Failed to download Java "+javaVersion+" for "+arch,e);}}
    public static void installRuntimeArchive(File archive,int javaVersion){try{String name="External-"+javaVersion;MultiRTUtils.installRuntimeNamed(NATIVE_LIB_DIR,new FileInputStream(archive),name);MultiRTUtils.postPrepare(name);archive.delete();}catch(IOException e){throw new RuntimeException("Failed to install Java "+javaVersion,e);}}
    private static void tryDownloadRuntime(Context context,int javaVersion){
        // Java 17/21/25 are packed into the APK; install those first so a
        // failed network download can never block the game launch again.
        if (isRuntimeBundled(javaVersion) && installBundledRuntime(context.getAssets(), javaVersion)) return;
        File archive=downloadRuntimeArchive(context,javaVersion,ProgressLayout.UNPACK_RUNTIME);
        installRuntimeArchive(archive,javaVersion);
    }

    private enum InternalRuntime {
        JRE_17(17, "Internal-17", "components/jre-new"),
        JRE_21(21, "Internal-21", "components/jre-21"),
        JRE_25(25, "Internal-25", "components/jre-25");
        public final int majorVersion;
        public final String name;
        public final String path;
        InternalRuntime(int majorVersion, String name, String path) {
            this.majorVersion = majorVersion;
            this.name = name;
            this.path = path;
        }
    }

    public enum ExternalRuntime {
        JRE_8(8, "External-8"),
        JRE_17(17, "External-17"),
        JRE_21(21, "External-21"),
        JRE_25(25, "External-25");
        public final int majorVersion;
        public final String name;
        public final String downloadLink;
        public boolean isDownloading = false;

        ExternalRuntime(int majorVersion, String name) {
            this.majorVersion = majorVersion;
            this.name = name;
            this.downloadLink = getJreSource(majorVersion, archAsString(getDeviceArchitecture()));
        }
        public void downloadRuntime(Context activity){
            tryDownloadRuntime(activity, majorVersion);
        }
    }

}