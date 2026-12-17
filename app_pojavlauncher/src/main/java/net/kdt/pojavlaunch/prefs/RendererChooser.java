package net.kdt.pojavlaunch.prefs;

import android.content.Context;
import android.content.SharedPreferences;
import android.widget.Toast;

import androidx.annotation.NonNull;

import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.utils.JREUtils;

/**
 * Single write path for the launcher-wide Minecraft renderer choice
 * ({@code game_renderer}). Shared by the Home "Graphics Renderers" panel and
 * the dedicated Renderers page so both stay in sync with the Settings page
 * and the game process.
 */
public final class RendererChooser {
    public static final String KEY = "game_renderer";

    /** Stock MobileGlues path (stored as an empty value = auto). */
    public static final String MOBILEGLUES = "";
    public static final String APERTURE = "opengles_aperture";
    public static final String LTW = "opengles3_ltw";
    public static final String ZINK = "vulkan_zink";

    private RendererChooser() {}

    /** Reads the persisted renderer value, normalised to one of the four choices. */
    @NonNull
    public static String current(Context ctx) {
        String raw = null;
        SharedPreferences prefs = ctx != null
                ? ctx.getSharedPreferences("cslauncher_settings", Context.MODE_PRIVATE)
                : LauncherPreferences.DEFAULT_PREF;
        if (prefs != null) raw = prefs.getString(KEY, LauncherPreferences.PREF_GAME_RENDERER);
        if (raw == null) raw = LauncherPreferences.PREF_GAME_RENDERER;
        return normalize(raw);
    }

    /** Normalises any stored/legacy value to one of the four canonical choices. */
    @NonNull
    public static String normalize(String value) {
        String v = Tools.normalizeRendererId(value == null ? "" : value);
        if (APERTURE.equals(v) || LTW.equals(v) || ZINK.equals(v)) return v;
        return MOBILEGLUES;
    }

    /**
     * Persists the choice for both processes and warns when the device may not
     * satisfy the backend (matching the Settings dropdown's compatibility hints).
     */
    public static void select(@NonNull Context ctx, String value) {
        final String v = normalize(value);
        SharedSettings.putString(ctx, KEY, v);
        LauncherPreferences.PREF_GAME_RENDERER = v;
        // Keep the Settings editor's draft in step with this write so a later
        // Settings visit neither shows a stale renderer nor commits the old one back.
        try {
            SettingsSaveManager.getDraftPrefs(ctx).edit().putString(KEY, v).apply();
        } catch (Throwable ignored) {}
        if (ZINK.equals(v)) {
            if (!Tools.checkVulkanSupport(ctx.getPackageManager())) {
                Toast.makeText(ctx,
                        "This device does not report Vulkan support; Zink will fall back to Aperture.",
                        Toast.LENGTH_LONG).show();
            }
        } else if (LTW.equals(v)) {
            try {
                if (JREUtils.getDetectedVersion() < 3) {
                    Toast.makeText(ctx,
                            "LTW needs OpenGL ES 3; it will fall back to Aperture on this device.",
                            Toast.LENGTH_LONG).show();
                }
            } catch (Throwable ignored) {}
        }
    }

    /** Human label for a renderer value. */
    @NonNull
    public static String label(String value) {
        String v = normalize(value);
        if (APERTURE.equals(v)) return "Aperture";
        if (LTW.equals(v)) return "LTW";
        if (ZINK.equals(v)) return "Zink (Vulkan)";
        return "MobileGlues";
    }
}
