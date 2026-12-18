package net.kdt.pojavlaunch.prefs;

import static android.os.Build.VERSION.SDK_INT;
import static android.os.Build.VERSION_CODES.P;

import static net.kdt.pojavlaunch.Architecture.is32BitsDevice;

import android.app.Activity;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Build;
import android.util.DisplayMetrics;
import android.util.Log;

import net.kdt.pojavlaunch.*;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.kdt.pojavlaunch.multirt.MultiRTUtils;
import net.kdt.pojavlaunch.utils.FileUtils;
import net.kdt.pojavlaunch.utils.JREUtils;
import net.kdt.pojavlaunch.customcontrols.ControlStyle;

import java.io.File;
import java.io.IOException;

public class LauncherPreferences {
    public static final String PREF_KEY_CURRENT_PROFILE = "currentProfile";
    public static final String PREF_KEY_SKIP_NOTIFICATION_CHECK = "skipNotificationPermissionCheck";

    /** The lowest internal render scale offered by the settings slider. */
    public static final int MIN_RENDER_SCALE = 25;
    /** Marker left by the experimental 25% default build. */
    private static final String PREF_RENDER_SCALE_LOW_DEFAULT = "resolutionRatioLowDefaultApplied";
    /** One-time marker: the experimental 25% default was rolled back. */
    private static final String PREF_RENDER_SCALE_ROLLED_BACK = "resolutionRatioLowDefaultRolledBack";

    public static SharedPreferences DEFAULT_PREF;

    /** Settings the launcher used to act on and no longer reads. */
    private static final String[] OBSOLETE_PERFORMANCE_KEYS = {
            "bigCoreAffinity", "cs_perf_boost", "cs_perf_big_cores", "thermalTelemetry", "low_pause_gc",
            // A stored true here used to mean "hold the display at its sustained rate" — on many panels
            // that is a 60 FPS ceiling, so the key is retired rather than inherited.
            "sustainedPerformance"
    };

	public static boolean PREF_IGNORE_NOTCH = false;
	public static boolean PREF_FULLSCREEN = true;
    /** Launcher-wide renderer id; empty means "auto pick for this version". */
    public static String PREF_GAME_RENDERER = "";
	public static int PREF_NOTCH_SIZE = 0;
	public static float PREF_BUTTONSIZE = 100f;
	public static float PREF_MOUSESCALE = 1f;
	public static int PREF_LONGPRESS_TRIGGER = 300;
	public static String PREF_DEFAULTCTRL_PATH = Tools.CTRLDEF_FILE;
	public static String PREF_CUSTOM_JAVA_ARGS;
    public static boolean PREF_FORCE_ENGLISH = false;
    public static final String PREF_VERSION_REPOS = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
    public static boolean PREF_CHECK_LIBRARY_SHA = true;
    public static boolean PREF_DISABLE_GESTURES = false;
    public static boolean PREF_GAMEPAD_SDL_PASSTHRU = false;
    public static boolean PREF_GAMEPAD_FORCEDSDL_PASSTHRU = false;
    public static boolean PREF_DISABLE_SWAP_HAND = false;
    public static float PREF_MOUSESPEED = 1f;
    public static int PREF_RAM_ALLOCATION;
    public static String PREF_DEFAULT_RUNTIME;
    public static boolean PREF_VIRTUAL_MOUSE_START = false;
    public static boolean PREF_ARC_CAPES = false;
    public static boolean PREF_USE_ALTERNATE_SURFACE = true;
    public static boolean PREF_JAVA_SANDBOX = true;
    public static float PREF_SCALE_FACTOR = 1f;

    /**
     * The player's resolution choice before any Aperture-only reduction.
     *
     * <p>Aperture's frame boost is applied on top of this rather than written
     * into {@code resolutionRatio}, so switching back to stock MobileGlues
     * restores the exact surface size the player picked.
     */
    private static float sBaseScaleFactor = 1f;

    public static boolean PREF_ENABLE_GYRO = false;
    public static float PREF_GYRO_SENSITIVITY = 1f;
    public static int PREF_GYRO_SAMPLE_RATE = 16;
    public static boolean PREF_GYRO_SMOOTHING = true;
    public static boolean PREF_GYRO_INVERT_X = false;
    public static boolean PREF_GYRO_INVERT_Y = false;

    public static boolean PREF_FORCE_VSYNC = false;

    public static boolean PREF_BUTTON_ALL_CAPS = true;
    public static boolean PREF_DUMP_SHADERS = false;
    public static float PREF_DEADZONE_SCALE = 1f;
    public static boolean PREF_ZINK_PREFER_SYSTEM_DRIVER = false;
    
    public static boolean PREF_VERIFY_MANIFEST = true;
    public static String PREF_DOWNLOAD_SOURCE = "default";
    public static String PREF_GAME_LOG_DISPLAY_MODE = "animated_smart";
    public static boolean PREF_SKIP_NOTIFICATION_PERMISSION_CHECK = false;

    public static boolean PREF_VSYNC_IN_ZINK = true;
    public static boolean PREF_FORCE_ENABLE_TOUCHCONTROLLER = false;
    public static int PREF_TOUCHCONTROLLER_VIBRATE_LENGTH = 100;

    public static boolean PREF_MOUSE_GRAB_FORCE = false;

    public static String PREF_CUSTOM_CURSOR_PATH = null;
    public static boolean PREF_CUSTOM_CURSOR_ENABLED = false;
    public static int PREF_CUSTOM_CURSOR_GLOW_RADIUS = 0;
    public static int PREF_CUSTOM_CURSOR_GLOW_COLOR = Color.parseColor("#A6FF3D");
    public static float PREF_CUSTOM_CURSOR_SCALE = 100f; // stored as percentage (25 to 300)
    public static float PREF_CUSTOM_CURSOR_OPACITY = 1f; // stored as float (0.0 to 1.0)

    public static void loadPreferences(Context ctx) {
        //Required for CTRLDEF_FILE and MultiRT
        Tools.initStorageConstants(ctx);
        boolean isDevicePowerful = isDevicePowerful(ctx);

        if (DEFAULT_PREF == null) {
            DEFAULT_PREF = ctx.getSharedPreferences("cslauncher_settings", Context.MODE_PRIVATE);
        }

        // The launcher and the game are two processes with two independent copies of this file.
        // Pull anything the other one changed back in BEFORE the values below are read, otherwise
        // this process would keep serving (and later rewrite) a stale copy — that is what made the
        // in-game FPS toggle come back off after every relaunch.
        try {
            SharedSettings.syncIntoPreferences(ctx);
        } catch (Throwable e) {
            Log.w("LauncherPreferences", "cross-process settings sync failed", e);
        }
        // Evara 3.4 — resolve the switchable control-style configuration right
        // after syncing so both processes see the newest tuned preset.
        try {
            ControlStyle.load(DEFAULT_PREF);
        } catch (Throwable e) {
            Log.w("LauncherPreferences", "control style load failed", e);
        }

        PREF_BUTTONSIZE = DEFAULT_PREF.getInt("buttonscale", 100);
        PREF_MOUSESCALE = DEFAULT_PREF.getInt("mousescale", 100)/100f;
        PREF_MOUSESPEED = ((float)DEFAULT_PREF.getInt("mousespeed",100))/100f;
        PREF_IGNORE_NOTCH = DEFAULT_PREF.getBoolean("ignoreNotch", false);
        PREF_FULLSCREEN = DEFAULT_PREF.getBoolean("game_fullscreen", true);
        PREF_GAME_RENDERER = DEFAULT_PREF.getString("game_renderer", "");
		PREF_LONGPRESS_TRIGGER = DEFAULT_PREF.getInt("timeLongPressTrigger", 300);
		PREF_DEFAULTCTRL_PATH = DEFAULT_PREF.getString("defaultCtrl", Tools.CTRLDEF_FILE);
        PREF_FORCE_ENGLISH = DEFAULT_PREF.getBoolean("force_english", false);
        PREF_CHECK_LIBRARY_SHA = DEFAULT_PREF.getBoolean("checkLibraries",true);
        PREF_DISABLE_GESTURES = DEFAULT_PREF.getBoolean("disableGestures",false);
        PREF_GAMEPAD_SDL_PASSTHRU = DEFAULT_PREF.getBoolean("gamepadPassthru",false);
        PREF_GAMEPAD_FORCEDSDL_PASSTHRU = DEFAULT_PREF.getBoolean("gamepadPassthruForced",false);
        PREF_DISABLE_SWAP_HAND = DEFAULT_PREF.getBoolean("disableDoubleTap", false);
        PREF_RAM_ALLOCATION = DEFAULT_PREF.getInt("allocation", findBestRAMAllocation(ctx));
        PREF_CUSTOM_JAVA_ARGS = DEFAULT_PREF.getString("javaArgs", "");
        PREF_VIRTUAL_MOUSE_START = DEFAULT_PREF.getBoolean("mouse_start", false);
        PREF_ARC_CAPES = DEFAULT_PREF.getBoolean("arc_capes",false);
        // SurfaceView lets the display consume the game buffer directly instead of
        // compositing a TextureView copy every frame. The settings screen already
        // presents SurfaceView as the default; make the stored default agree with it.
        // TextureView remains one switch away, and Kopper Zink still forces it in
        // MinecraftGLSurface because of its orientation issue.
        PREF_USE_ALTERNATE_SURFACE = DEFAULT_PREF.getBoolean("alternate_surface", true);
        PREF_JAVA_SANDBOX = DEFAULT_PREF.getBoolean("java_sandbox", true);
        sBaseScaleFactor = loadRenderScale(ctx, isDevicePowerful)/100f;
        PREF_SCALE_FACTOR = effectiveRenderScale();
        PREF_ENABLE_GYRO = DEFAULT_PREF.getBoolean("enableGyro", false);
        PREF_GYRO_SENSITIVITY = ((float)DEFAULT_PREF.getInt("gyroSensitivity", 100))/100f;
        PREF_GYRO_SAMPLE_RATE = DEFAULT_PREF.getInt("gyroSampleRate", 16);
        PREF_GYRO_SMOOTHING = DEFAULT_PREF.getBoolean("gyroSmoothing", true);
        PREF_GYRO_INVERT_X = DEFAULT_PREF.getBoolean("gyroInvertX", false);
        PREF_GYRO_INVERT_Y = DEFAULT_PREF.getBoolean("gyroInvertY", false);
        // Default false = UNLIMITED FPS (matches the settings UI switch
        // default). Previously this fell back to isDevicePowerful, which
        // silently force-locked powerful devices to their screen refresh.
        PREF_FORCE_VSYNC = DEFAULT_PREF.getBoolean("force_vsync", false);
        PREF_BUTTON_ALL_CAPS = DEFAULT_PREF.getBoolean("buttonAllCaps", true);
        PREF_DUMP_SHADERS = DEFAULT_PREF.getBoolean("dump_shaders", false);
        PREF_DEADZONE_SCALE = ((float) DEFAULT_PREF.getInt("gamepad_deadzone_scale", 100))/100f;
        // Removed hacks, deleted rather than left dormant: per-thread affinity is a no-op for an app
        // (Android confines the process through cpusets), and the boost switches that used to drive it
        // are now expressed by the performance profile. Dropping the keys stops an old install from
        // carrying a setting nothing reads.
        for (String obsoleteKey : OBSOLETE_PERFORMANCE_KEYS) {
            if (DEFAULT_PREF.contains(obsoleteKey)) {
                DEFAULT_PREF.edit().remove(obsoleteKey).apply();
            }
        }
        PREF_ZINK_PREFER_SYSTEM_DRIVER = DEFAULT_PREF.getBoolean("zinkPreferSystemDriver", false);
        PREF_DOWNLOAD_SOURCE = DEFAULT_PREF.getString("downloadSource", "default");
        PREF_GAME_LOG_DISPLAY_MODE = DEFAULT_PREF.getString("game_log_display_mode", "animated_smart");
        PREF_VERIFY_MANIFEST = DEFAULT_PREF.getBoolean("verifyManifest", true);
        PREF_SKIP_NOTIFICATION_PERMISSION_CHECK = DEFAULT_PREF.getBoolean(PREF_KEY_SKIP_NOTIFICATION_CHECK, false);
        PREF_VSYNC_IN_ZINK = DEFAULT_PREF.getBoolean("vsync_in_zink", true); // TRUE (env present) = zink obeys the game's swapInterval → uncapped when MC vsync is off; absent env = driver-forced vsync lock
        PREF_FORCE_ENABLE_TOUCHCONTROLLER = DEFAULT_PREF.getBoolean("forceEnableTouchController", false);
        PREF_TOUCHCONTROLLER_VIBRATE_LENGTH = DEFAULT_PREF.getInt("touchControllerVibrateLength", 100);
        PREF_MOUSE_GRAB_FORCE = DEFAULT_PREF.getBoolean("always_grab_mouse", false);
 
        String argLwjglLibname = "-Dorg.lwjgl.opengl.libname=";
        for (String arg : JREUtils.parseJavaArguments(PREF_CUSTOM_JAVA_ARGS)) {
            if (arg.startsWith(argLwjglLibname)) {
                // purge arg
                DEFAULT_PREF.edit().putString("javaArgs",
                    PREF_CUSTOM_JAVA_ARGS.replace(arg, "")).apply();
            }
        }
        if(DEFAULT_PREF.contains("defaultRuntime")) {
            PREF_DEFAULT_RUNTIME = DEFAULT_PREF.getString("defaultRuntime","");
        }else{
            if(MultiRTUtils.getInstalledRuntimes().isEmpty()) {
                PREF_DEFAULT_RUNTIME = "";
                return;
            }
            PREF_DEFAULT_RUNTIME = MultiRTUtils.getInstalledRuntimes().get(0).name;
            LauncherPreferences.DEFAULT_PREF.edit().putString("defaultRuntime",LauncherPreferences.PREF_DEFAULT_RUNTIME).apply();
        }
 
        PREF_CUSTOM_CURSOR_PATH = DEFAULT_PREF.getString("custom_cursor_path", null);
        PREF_CUSTOM_CURSOR_ENABLED = DEFAULT_PREF.getBoolean("custom_cursor_enabled", false);
        PREF_CUSTOM_CURSOR_GLOW_RADIUS = DEFAULT_PREF.getInt("custom_cursor_glow_radius", 0);
        PREF_CUSTOM_CURSOR_GLOW_COLOR = DEFAULT_PREF.getInt("custom_cursor_glow_color", Color.parseColor("#A6FF3D"));
        PREF_CUSTOM_CURSOR_SCALE = DEFAULT_PREF.getFloat("custom_cursor_scale", 100f);
        PREF_CUSTOM_CURSOR_OPACITY = DEFAULT_PREF.getInt("custom_cursor_opacity", 100) / 100f;
        try {
            writeMGRendererSettings();
        } catch (Throwable ignored) {}
    }

    /**
     * This functions aims at finding the best default RAM amount,
     * according to the RAM amount of the physical device.
     * Put not enough RAM ? Minecraft will lag and crash.
     * Put too much RAM ?
     * The GC will lag, android won't be able to breathe properly.
     * @param ctx Context needed to get the total memory of the device.
     * @return The best default value found.
     */
    private static int findBestRAMAllocation(Context ctx){
        int deviceRam = Tools.getTotalDeviceMemory(ctx);
        if (deviceRam < 1024) return 296;
        if (deviceRam < 1536) return 448;
        if (deviceRam < 2048) return 656;
        // Limit the max for 32 bits devices more harshly
        if (is32BitsDevice()) return 696;

        if (deviceRam < 3064) return 936;
        if (deviceRam < 4096) return 1144;
        if (deviceRam < 6144) return 1536;
        if (deviceRam < 8192) return 2304;
        return 3072; // Generous default for modern 8GB+ mobile devices
    }

    /**
     * Loads the internal game render scale.
     *
     * <p>The 25% default was tried and made frame rate worse on the Snapdragon 695
     * test device, so it must not survive as a default. Installs that received it
     * are rolled back once if they are still sitting at exactly that value; a
     * scale the player chose afterwards is left alone.
     */
    private static int loadRenderScale(Context context, boolean isDevicePowerful) {
        int automatic = findBestResolution(context, isDevicePowerful);
        int scale = DEFAULT_PREF.getInt("resolutionRatio", automatic);
        if (!DEFAULT_PREF.getBoolean(PREF_RENDER_SCALE_LOW_DEFAULT, false)
                || DEFAULT_PREF.getBoolean(PREF_RENDER_SCALE_ROLLED_BACK, false)) {
            return scale;
        }

        if (scale == MIN_RENDER_SCALE) {
            scale = automatic;
            DEFAULT_PREF.edit().putInt("resolutionRatio", scale).apply();
            SharedSettings.mirror(context, "resolutionRatio", scale);
        }
        DEFAULT_PREF.edit().putBoolean(PREF_RENDER_SCALE_ROLLED_BACK, true).apply();
        return scale;
    }

    /**
     * Extra internal-resolution reduction that only Aperture pays.
     *
     * <p>The launcher already knows how to shrink the game surface and let the
     * display compositor scale it back to the view; that path is used by the
     * resolution slider and is proven on this class of device. Aperture's
     * performance profile can therefore cap the surface at 60% without
     * touching the launcher UI, the physical display mode, or the stock
     * MobileGlues config. It is read at launch, and can be switched off from
     * the renderer settings card.
     *
     * <p>This is deliberately not an FSR preset: the fork's FSR1 path renders
     * the application at the EGL surface size and then upscales into a larger
     * offscreen target, which is not a fill-rate win for vanilla Minecraft.
     * Reducing the surface itself is the lever that actually lowers the number
     * of pixels the driver shades.
     */
    public static boolean apertureFrameBoostEnabled() {
        return "opengles_aperture".equals(Tools.LOCAL_RENDERER)
                && (DEFAULT_PREF == null || DEFAULT_PREF.getBoolean("aperture_frame_boost", true));
    }

    /**
     * The scale the game surface is actually created at.
     *
     * <p>The boost is a ceiling, not a multiplier. A player who already chose
     * 60% or lower keeps that choice; everyone else gets the 60% surface.
     * Multiplying on top of an already-low choice was how the old experimental
     * default reached 25% and made frame rate worse instead of better.
     */
    public static float effectiveRenderScale() {
        float scale = sBaseScaleFactor;
        if (apertureFrameBoostEnabled()) scale = Math.min(scale, 0.60f);
        return scale;
    }

    /** Recompute the effective game scale after the renderer has been chosen. */
    public static void refreshRenderScale() {
        PREF_SCALE_FACTOR = effectiveRenderScale();
    }

    /// Find a correct resolution for the device
    ///
    /// Some devices are shipped with a ridiculously high resolution, which can cause performance issues
    /// This function will try to find a resolution that is good enough for the device
    private static int findBestResolution(Context context, boolean isDevicePowerful) {
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        int minSide = Math.min(metrics.widthPixels, metrics.heightPixels);
        int targetSide = isDevicePowerful ? 1080 : 720;
        if (minSide <= targetSide) return 100; // No need to scale down

        float ratio = (100f * targetSide / minSide);
        // The value must match the seekbar values
        int increment = context.getResources().getInteger(R.integer.resolution_seekbar_increment);
        return (int) (Math.ceil(ratio / increment) * increment);
    }

    /// Check if the device is considered powerful.
    /// Powerful devices will have some energy saving tweaks enabled by default
    private static boolean isDevicePowerful(Context context) {
        if (SDK_INT < Build.VERSION_CODES.Q) return false;
        if (Tools.getTotalDeviceMemory(context) <= 4096) return false;
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        if (Math.min(metrics.widthPixels, metrics.heightPixels) < 1080) return false;
        if (Runtime.getRuntime().availableProcessors() <= 4) return false;
        if (hasAllCoreSameFreq()) return false;
        return true;
    }

    private static boolean hasAllCoreSameFreq() {
        int coreCount = Runtime.getRuntime().availableProcessors();
        try {
            String freq0 = Tools.read("/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq");
            String freqX = Tools.read("/sys/devices/system/cpu/cpu" + (coreCount - 1) + "/cpufreq/cpuinfo_max_freq");
            if(freq0.equals(freqX)) return true;
        } catch (IOException e) {
            Log.e("LauncherPreferences", "Failed to read CPU frequencies", e);
        }
        return false;
    }

    /** Compute the notch size to avoid being out of bounds */
    public static void computeNotchSize(Activity activity) {
        if (Build.VERSION.SDK_INT < P) return;
        try {
            final Rect cutout;
            if(SDK_INT >= Build.VERSION_CODES.S){
                cutout = activity.getWindowManager().getCurrentWindowMetrics().getWindowInsets().getDisplayCutout().getBoundingRects().get(0);
            } else {
                cutout = activity.getWindow().getDecorView().getRootWindowInsets().getDisplayCutout().getBoundingRects().get(0);
            }

            // Notch values are rotation sensitive, handle all cases
            int orientation = activity.getResources().getConfiguration().orientation;
            if (orientation == Configuration.ORIENTATION_PORTRAIT) LauncherPreferences.PREF_NOTCH_SIZE = cutout.height();
            else if (orientation == Configuration.ORIENTATION_LANDSCAPE) LauncherPreferences.PREF_NOTCH_SIZE = cutout.width();
            else LauncherPreferences.PREF_NOTCH_SIZE = Math.min(cutout.width(), cutout.height());

        }catch (Exception e){
            Log.i("NOTCH DETECTION", "No notch detected, or the device if in split screen mode");
            LauncherPreferences.PREF_NOTCH_SIZE = -1;
        }
        Tools.updateWindowSize(activity);
    }
    /**
     * MobileGlues reads this file before every context creation. The launcher owns
     * the keys exposed in its renderer card, but the file also holds keys written by
     * MobileGlues itself (its multidraw benchmark result, custom GL version,
     * compatibility state). Those used to be dropped on every launch because the
     * whole object was rebuilt from a fixed map. Merge instead: rewrite the keys the
     * launcher owns and leave everything else alone.
     */
    public static void writeMGRendererSettings() throws IOException {
        // Two independent configs with the same schema:
        //   MobileGlues/ -> the untouched control renderer.
        //   Aperture/    -> Evara's fork, with its own performance profile.
        // Writing both means the renderer can be switched per-profile without a
        // restart, and neither renderer inherits the other's tuning.
        writeRendererConfig(new File(Tools.DIR_DATA + "/MobileGlues", "config.json"), false);
        writeRendererConfig(new File(Tools.DIR_DATA + "/Aperture", "config.json"), true);
    }

    private static void writeRendererConfig(File configFile, boolean aperture) throws IOException {
        FileUtils.ensureParentDirectory(configFile);

        JsonObject config = new JsonObject();
        if (configFile.isFile()) {
            try {
                JsonElement parsed = JsonParser.parseString(Tools.read(configFile.getAbsolutePath()));
                if (parsed != null && parsed.isJsonObject()) config = parsed.getAsJsonObject();
            } catch (Throwable ignored) {
                Logger.appendToLog((aperture ? "Aperture" : "MG")
                        + " config was unreadable; rebuilding launcher-owned keys only");
            }
        }

        // Aperture ships a performance-first profile. It stays on the system GLES
        // driver because the ANGLE/Vulkan test on this Adreno produced no gain,
        // ignores only shader/program errors (not driver errors), exposes DSA and
        // compute, keeps a larger persistent shader cache for faster world loads,
        // and uses the multidraw order measured by the fork's own benchmark.
        // Every value remains overridable from the renderer settings card.
        boolean aperturePerf = aperture && DEFAULT_PREF.getBoolean("aperture_perf_mode", true);

        // MobileGlues reads enableANGLE as: 0 disable-if-possible, 1
        // enable-if-possible, 2 force-disable, 3 force-enable. Aperture's default
        // is 2 (native) because ANGLE 1.1 on the Adreno 619 measured no faster.
        int angleSetting = aperturePerf ? 2
                : Integer.parseInt(DEFAULT_PREF.getString("mg_renderer_setting_angle", "1"));
        if (angleSetting < 0 || angleSetting > 3) angleSetting = 1;
        config.addProperty("enableANGLE", angleSetting);

        // MobileGlues v2 uses: 0 auto/off, 1 off, 2 partial (shader/program errors
        // ignored), 3 full. The launcher's "Ignore" option stores 1, which v2 reads
        // as "off" — map it to partial so the switch actually does what it says.
        int errorSetting = Integer.parseInt(DEFAULT_PREF.getString("mg_renderer_setting_errorSetting", "0"));
        if (errorSetting == 1) errorSetting = 2;
        if (aperturePerf) errorSetting = 2;
        config.addProperty("enableNoError", errorSetting);

        // The shared FSR dropdown remains the stock MobileGlues control. Aperture's
        // frame boost already lowers the real EGL surface, and the fork's FSR1 path
        // then upscales into a larger offscreen target before the final blit. That
        // is extra work for a surface that is already the resolution we want, so do
        // not stack the two. With the boost switched off, the dropdown applies to
        // Aperture exactly as it does upstream.
        int fsrSetting = Integer.parseInt(DEFAULT_PREF.getString("mg_renderer_setting_fsr", "0"));
        if (aperture && aperturePerf && DEFAULT_PREF.getBoolean("aperture_frame_boost", true)) {
            fsrSetting = 0;
        }
        config.addProperty("fsr1Setting", fsrSetting);

        config.addProperty("enableExtGL43",
                aperturePerf || DEFAULT_PREF.getBoolean("mg_renderer_setting_gl43exts", false) ? 1 : 0);
        config.addProperty("enableExtComputeShader",
                aperturePerf || DEFAULT_PREF.getBoolean("mg_renderer_computeShaderext", false) ? 1 : 0);
        config.addProperty("angleDepthClearFixMode",
                DEFAULT_PREF.getBoolean("mg_renderer_setting_angleDepthClearFixMode", false) ? 1 : 0);
        config.addProperty("enableExtTimerQuery",
                !aperturePerf && DEFAULT_PREF.getBoolean("mg_renderer_setting_timerQueryExt", false) ? 1 : 0);
        config.addProperty("enableExtDirectStateAccess",
                aperturePerf || DEFAULT_PREF.getBoolean("mg_renderer_dsaExt", false) ? 1 : 0);

        int cacheMb = Integer.parseInt(DEFAULT_PREF.getString("mg_renderer_setting_glsl_cache_size", "128"));
        // The cache is held in RAM as well as on disk. 128 MB already covers a
        // large shader pack; going higher on a 6 GB phone trades stutter for GC
        // pressure, so only enforce the floor for the performance profile.
        if (aperturePerf && cacheMb < 128) cacheMb = 128;
        config.addProperty("maxGlslCacheSize", cacheMb);

        // Aperture's frame counters: draw/bind/upload rates, the time the present
        // itself blocked, the time spent in GL sync waits, and the swap interval,
        // logged once every three seconds as an "AperturePerf:" line under the
        // LIBGL tag -- which is one of the tags this launcher already copies into
        // latestlog.txt, so the player can share the measurement with no PC and
        // no adb. Diagnostic only: stock MobileGlues never writes it and its
        // config is left alone. This is what tells the next test run whether a
        // frame is CPU-submission-bound or paced by the display/GPU.
        config.addProperty("apertureStats", aperture ? 1 : 0);

        // MobileGlues 2.x replaced "multidrawMode" with an ordered fallback list.
        // Auto (0) deliberately leaves an existing order alone: the renderer's own
        // benchmark may have written a device-specific order there. Any explicit
        // choice in the launcher rewrites it.
        //
        // Aperture's profile comes from this fork's own multidraw benchmark on the
        // Adreno 619, not from guesswork. Medians per batch, lower is better:
        //   glMultiDrawElements:           unroll 1488, indirect 1777
        //   ...ElementsBaseVertex:         basevertex 1487, indirect 1773,
        //                                   compute 2695, unroll 4472
        // So compute-first was backwards for this GPU, and the two element entry
        // points want different orders. Per-entry keys express that; the global
        // list is only the fallback for entry points without an override.
        String order = null;
        boolean apertureMeasured = false;
        int mode = Integer.parseInt(DEFAULT_PREF.getString("mg_renderer_setting_multidraw", "0"));
        boolean computeFirst = DEFAULT_PREF.getBoolean("mg_renderer_multidrawCompute", false);
        if (aperturePerf && mode == 0) {
            // The profile wins over the old "compute multidraw" experiment.
            // Compute measured 1.8x slower here, and a stale toggle from an
            // earlier test must not silently turn the fast profile back off.
            // Turn the profile off to test compute deliberately.
            apertureMeasured = true;
            order = "native,basevertex,indirect,unroll,multiindirect,multibasevertex,multiarrays,compute";
        } else if (computeFirst) {
            order = "compute,multiindirect,native,indirect,multibasevertex,multiarrays,basevertex,unroll";
        } else if (mode == 1) {
            order = "indirect,native,multiindirect,multibasevertex,multiarrays,basevertex,unroll,compute";
        } else if (mode == 2) {
            order = "basevertex,native,indirect,multiindirect,multibasevertex,multiarrays,unroll,compute";
        } else if (mode == 3) {
            order = "multiindirect,native,indirect,multibasevertex,multiarrays,basevertex,unroll,compute";
        } else if (mode == 4) {
            order = "unroll";
        }
        if (order != null) config.addProperty("multidrawOrder", order);
        if (apertureMeasured) {
            config.addProperty("multidrawOrderArrays", "multiarrays,unroll,multiindirect");
            config.addProperty("multidrawOrderElements", "unroll,indirect,multiindirect,multibasevertex,multiarrays");
            config.addProperty("multidrawOrderElementsBaseVertex", "basevertex,indirect,compute,unroll");
            config.addProperty("multidrawOrderArraysIndirect", "indirect,multiindirect");
            config.addProperty("multidrawOrderElementsIndirect", "indirect,multiindirect");
        } else if (aperture) {
            // Turning the profile off must actually hand control back to the
            // dropdown/global order instead of leaving the measured per-entry
            // lists behind. Stock MobileGlues is left untouched: those keys may
            // have been written by its own benchmark.
            config.remove("multidrawOrderArrays");
            config.remove("multidrawOrderElements");
            config.remove("multidrawOrderElementsBaseVertex");
            config.remove("multidrawOrderArraysIndirect");
            config.remove("multidrawOrderElementsIndirect");
        }

        // Retired keys produce a warning in MobileGlues 2.x and no longer select
        // anything. Remove them without touching other renderer-owned state.
        config.remove("multidrawMode");
        config.remove("multidrawModeArrays");
        config.remove("multidrawModeElements");
        config.remove("multidrawModeElementsBaseVertex");
        config.remove("multidrawModeArraysIndirect");
        config.remove("multidrawModeElementsIndirect");
        config.remove("multidrawDisableBackends");

        try {
            String desired = Tools.GLOBAL_GSON.toJson(config);
            String existing = configFile.isFile() ? Tools.read(configFile.getAbsolutePath()) : null;
            if (!desired.equals(existing)) {
                Tools.write(configFile.getAbsolutePath(), desired);
                Logger.appendToLog("Updated " + (aperture ? "Aperture" : "MG")
                        + " config at " + configFile.getAbsolutePath());
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}