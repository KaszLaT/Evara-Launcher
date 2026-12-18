package net.kdt.pojavlaunch.customcontrols;

import android.content.SharedPreferences;
import android.graphics.Color;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Evara 3.4 — switchable, tunable visual style system for the on-screen
 * controls. It only resolves colours, strokes, radii and highlights; input,
 * hit areas, positions and layout data are never touched.
 *
 * <p>{@code classic} is the original Pojav look and remains the default.
 * The other presets are monochrome glass/solid looks built around the Evara
 * "Gallery White" palette (white / silver / graphite only, no hue).
 * Every tuning value can be customised globally from Controls settings and
 * per control through the optional fields on {@link ControlData}.
 */
public final class ControlStyle {

    // ── preference keys (shared between :launcher and :game) ─────────────
    public static final String KEY_PRESET = "control_style_preset";               // String
    public static final String KEY_FILL = "control_style_fill";                   // String #AARRGGBB
    public static final String KEY_FILL_OPACITY = "control_style_fill_opacity";   // int 0..100
    public static final String KEY_GRADIENT = "control_style_gradient";           // int 0..100
    public static final String KEY_STROKE = "control_style_stroke";               // String #AARRGGBB
    public static final String KEY_STROKE_WIDTH = "control_style_stroke_width";   // int dp 0..8
    public static final String KEY_CORNER_SCALE = "control_style_corner_scale";   // int 0..400 %
    public static final String KEY_SHADOW = "control_style_shadow";               // int 0..100
    public static final String KEY_GLOW = "control_style_glow";                   // int 0..100
    public static final String KEY_TINT = "control_style_tint";                   // String #AARRGGBB
    public static final String KEY_PRESSED_COLOR = "control_style_pressed_color"; // String #AARRGGBB
    public static final String KEY_PRESSED_ALPHA = "control_style_pressed_alpha"; // int 0..100
    public static final String KEY_TOGGLED_COLOR = "control_style_toggled_color"; // String #AARRGGBB
    public static final String KEY_TOGGLED_ALPHA = "control_style_toggled_alpha"; // int 0..100
    public static final String KEY_TOGGLE_DOT = "control_style_toggle_dot";       // boolean

    public static final String[] SHARED_KEYS = {
            KEY_PRESET, KEY_FILL, KEY_FILL_OPACITY, KEY_GRADIENT, KEY_STROKE,
            KEY_STROKE_WIDTH, KEY_CORNER_SCALE, KEY_SHADOW, KEY_GLOW, KEY_TINT,
            KEY_PRESSED_COLOR, KEY_PRESSED_ALPHA, KEY_TOGGLED_COLOR,
            KEY_TOGGLED_ALPHA, KEY_TOGGLE_DOT
    };

    // ── presets ──────────────────────────────────────────────────────────
    public static final String PRESET_CLASSIC = "classic";
    public static final String PRESET_FROSTED = "frosted";
    public static final String PRESET_SMOKED = "smoked";
    public static final String PRESET_OUTLINE = "outline";
    public static final String PRESET_SOLID = "solid";

    public static final String[] PRESET_VALUES = {
            PRESET_CLASSIC, PRESET_FROSTED, PRESET_SMOKED, PRESET_OUTLINE, PRESET_SOLID
    };
    public static final String[] PRESET_LABELS = {
            "Pojav Classic (default)", "Frosted White", "Smoked Glass", "Outline", "Solid Silver"
    };
    /** Per-control editor spinner: first entry means "inherit the global preset". */
    public static final String[] PRESET_SPINNER_VALUES = {
            "", PRESET_CLASSIC, PRESET_FROSTED, PRESET_SMOKED, PRESET_OUTLINE, PRESET_SOLID
    };
    public static final String[] PRESET_SPINNER_LABELS = {
            "Inherit global", "Pojav Classic", "Frosted White", "Smoked Glass", "Outline", "Solid Silver"
    };

    // ── monochrome colour choices exposed as settings dropdowns ──────────
    public static final String[] FILL_LABELS = {
            "Pearl white", "Pure white", "Silver", "Fog", "Slate", "Smoked", "Graphite", "Ink"
    };
    public static final String[] FILL_VALUES = {
            "#FFEFF1F6", "#FFFFFFFF", "#FFD7DBE4", "#FFAEB3BE",
            "#FF565B67", "#FF20232B", "#FF343842", "#FF111216"
    };

    public static final String[] STROKE_LABELS = {
            "Pure white", "Soft white", "Silver", "Fog", "Slate", "Charcoal", "Ink"
    };
    public static final String[] STROKE_VALUES = {
            "#FFFFFFFF", "#D9FFFFFF", "#FFD7DBE4", "#FFAEB3BE",
            "#FF565B67", "#FF2E3038", "#FF111216"
    };

    public static final String[] TINT_LABELS = {
            "Charcoal", "Ink", "Graphite", "Steel", "Fog", "Silver", "Soft white", "Pure white"
    };
    public static final String[] TINT_VALUES = {
            "#FF2E3038", "#FF111216", "#FF565B67", "#FF7F8695",
            "#FFAEB3BE", "#FFD7DBE4", "#FFF2F3F7", "#FFFFFFFF"
    };

    public static final String[] OVERLAY_LABELS = {
            "Charcoal", "Ink", "Graphite", "Steel", "Fog", "Silver", "Pure white"
    };
    public static final String[] OVERLAY_VALUES = {
            "#FF2E3038", "#FF111216", "#FF565B67", "#FF7F8695",
            "#FFAEB3BE", "#FFD7DBE4", "#FFFFFFFF"
    };

    // ── defaults ─────────────────────────────────────────────────────────
    private static final int C_INK = 0xFF111216;
    private static final int C_CHARCOAL = 0xFF2E3038;
    private static final int C_GRAPHITE = 0xFF343842;
    private static final int C_SMOKED = 0xFF20232B;
    private static final int C_TINT_GRAPHITE = 0xFF565B67;
    private static final int C_STEEL = 0xFF7F8695;
    private static final int C_FOG = 0xFFAEB3BE;
    private static final int C_SILVER = 0xFFD7DBE4;
    private static final int C_SOFT_WHITE = 0xFFF2F3F7;
    private static final int C_PURE_WHITE = 0xFFFFFFFF;
    private static final int C_RIM_SOFT = 0xD9FFFFFF;
    private static final int C_PEARL = 0xFFEFF1F6;

    /**
     * Complete defaults for one preset. Also used as the live global config
     * container after {@link #load(SharedPreferences)} overlays the user's
     * tuning preferences.
     */
    public static final class PresetDefaults {
        public final String key;
        public final int fillColor;
        public final int fillOpacity;
        public final int gradient;
        public final int strokeColor;
        public final int strokeWidthDp;
        public final int cornerScale;
        public final int shadow;
        public final int glow;
        public final int tintColor;
        public final int pressedColor;
        public final int pressedAlpha;
        public final int toggledColor;
        public final int toggledAlpha;
        public final boolean toggleDot;

        PresetDefaults(String key, int fillColor, int fillOpacity, int gradient,
                       int strokeColor, int strokeWidthDp, int cornerScale,
                       int shadow, int glow, int tintColor, int pressedColor,
                       int pressedAlpha, int toggledColor, int toggledAlpha,
                       boolean toggleDot) {
            this.key = key;
            this.fillColor = fillColor;
            this.fillOpacity = fillOpacity;
            this.gradient = gradient;
            this.strokeColor = strokeColor;
            this.strokeWidthDp = strokeWidthDp;
            this.cornerScale = cornerScale;
            this.shadow = shadow;
            this.glow = glow;
            this.tintColor = tintColor;
            this.pressedColor = pressedColor;
            this.pressedAlpha = pressedAlpha;
            this.toggledColor = toggledColor;
            this.toggledAlpha = toggledAlpha;
            this.toggleDot = toggleDot;
        }
    }

    private static final PresetDefaults CLASSIC_DEFAULTS = new PresetDefaults(
            PRESET_CLASSIC, C_INK, 30, 0, C_PURE_WHITE, 0, 100,
            0, 0, C_PURE_WHITE, C_PURE_WHITE, 24, C_PURE_WHITE, 24, false);

    private static final PresetDefaults FROSTED_DEFAULTS = new PresetDefaults(
            PRESET_FROSTED, C_PEARL, 86, 100, C_PURE_WHITE, 1, 360,
            62, 60, C_CHARCOAL, C_CHARCOAL, 16, C_TINT_GRAPHITE, 26, true);

    private static final PresetDefaults SMOKED_DEFAULTS = new PresetDefaults(
            PRESET_SMOKED, C_SMOKED, 80, 100, C_RIM_SOFT, 1, 320,
            72, 50, C_SOFT_WHITE, C_PURE_WHITE, 14, C_PURE_WHITE, 22, true);

    private static final PresetDefaults OUTLINE_DEFAULTS = new PresetDefaults(
            PRESET_OUTLINE, C_PURE_WHITE, 6, 30, C_RIM_SOFT, 2, 380,
            45, 80, C_PURE_WHITE, C_PURE_WHITE, 18, C_PURE_WHITE, 26, true);

    private static final PresetDefaults SOLID_DEFAULTS = new PresetDefaults(
            PRESET_SOLID, C_SILVER, 100, 70, C_PURE_WHITE, 1, 360,
            50, 35, C_CHARCOAL, C_CHARCOAL, 16, C_STEEL, 32, true);

    private static volatile PresetDefaults sConfig = CLASSIC_DEFAULTS;

    private ControlStyle() {}

    // ── load / presets ───────────────────────────────────────────────────

    /** Re-reads the style preferences into the process-wide resolver config. */
    public static void load(@Nullable SharedPreferences prefs) {
        if (prefs == null) {
            sConfig = CLASSIC_DEFAULTS;
            return;
        }
        try {
            String key = validPreset(getString(prefs, KEY_PRESET, PRESET_CLASSIC));
            PresetDefaults d = defaultsFor(key);
            sConfig = new PresetDefaults(
                    key,
                    parseColor(getString(prefs, KEY_FILL, null), d.fillColor),
                    clamp(getInt(prefs, KEY_FILL_OPACITY, d.fillOpacity), 0, 100),
                    clamp(getInt(prefs, KEY_GRADIENT, d.gradient), 0, 100),
                    parseColor(getString(prefs, KEY_STROKE, null), d.strokeColor),
                    clamp(getInt(prefs, KEY_STROKE_WIDTH, d.strokeWidthDp), 0, 8),
                    clamp(getInt(prefs, KEY_CORNER_SCALE, d.cornerScale), 0, 400),
                    clamp(getInt(prefs, KEY_SHADOW, d.shadow), 0, 100),
                    clamp(getInt(prefs, KEY_GLOW, d.glow), 0, 100),
                    parseColor(getString(prefs, KEY_TINT, null), d.tintColor),
                    parseColor(getString(prefs, KEY_PRESSED_COLOR, null), d.pressedColor),
                    clamp(getInt(prefs, KEY_PRESSED_ALPHA, d.pressedAlpha), 0, 100),
                    parseColor(getString(prefs, KEY_TOGGLED_COLOR, null), d.toggledColor),
                    clamp(getInt(prefs, KEY_TOGGLED_ALPHA, d.toggledAlpha), 0, 100),
                    getBoolean(prefs, KEY_TOGGLE_DOT, d.toggleDot)
            );
        } catch (Throwable t) {
            // Never let a malformed preference break the game's control layer.
            sConfig = CLASSIC_DEFAULTS;
        }
    }

    public static String validPreset(@Nullable String key) {
        if (key == null) return PRESET_CLASSIC;
        switch (key.trim().toLowerCase(Locale.US)) {
            case PRESET_FROSTED: return PRESET_FROSTED;
            case PRESET_SMOKED: return PRESET_SMOKED;
            case PRESET_OUTLINE: return PRESET_OUTLINE;
            case PRESET_SOLID: return PRESET_SOLID;
            case PRESET_CLASSIC:
            default: return PRESET_CLASSIC;
        }
    }

    /** @return null when the per-control override is absent/unknown (inherit). */
    @Nullable
    private static String validOverride(@Nullable String key) {
        if (key == null || key.trim().isEmpty()) return null;
        String k = key.trim().toLowerCase(Locale.US);
        for (String valid : PRESET_VALUES) {
            if (valid.equals(k)) return valid;
        }
        return null;
    }

    @NonNull
    public static PresetDefaults defaultsFor(@Nullable String presetKey) {
        String key = validPreset(presetKey);
        switch (key) {
            case PRESET_FROSTED: return FROSTED_DEFAULTS;
            case PRESET_SMOKED: return SMOKED_DEFAULTS;
            case PRESET_OUTLINE: return OUTLINE_DEFAULTS;
            case PRESET_SOLID: return SOLID_DEFAULTS;
            case PRESET_CLASSIC:
            default: return CLASSIC_DEFAULTS;
        }
    }

    public static String presetLabel(@Nullable String presetKey) {
        String key = validPreset(presetKey);
        for (int i = 0; i < PRESET_VALUES.length; i++) {
            if (PRESET_VALUES[i].equals(key)) return PRESET_LABELS[i];
        }
        return PRESET_LABELS[0];
    }

    public static int presetSpinnerIndex(@Nullable String override) {
        String v = validOverride(override);
        if (v == null) return 0;
        for (int i = 1; i < PRESET_SPINNER_VALUES.length; i++) {
            if (PRESET_SPINNER_VALUES[i].equals(v)) return i;
        }
        return 0;
    }

    /** Writes every tuning value of a preset into a settings editor. */
    public static Map<String, Object> presetPreferenceValues(@Nullable String presetKey) {
        PresetDefaults d = defaultsFor(presetKey);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(KEY_PRESET, d.key);
        out.put(KEY_FILL, colorToHex(d.fillColor));
        out.put(KEY_FILL_OPACITY, d.fillOpacity);
        out.put(KEY_GRADIENT, d.gradient);
        out.put(KEY_STROKE, colorToHex(d.strokeColor));
        out.put(KEY_STROKE_WIDTH, d.strokeWidthDp);
        out.put(KEY_CORNER_SCALE, d.cornerScale);
        out.put(KEY_SHADOW, d.shadow);
        out.put(KEY_GLOW, d.glow);
        out.put(KEY_TINT, colorToHex(d.tintColor));
        out.put(KEY_PRESSED_COLOR, colorToHex(d.pressedColor));
        out.put(KEY_PRESSED_ALPHA, d.pressedAlpha);
        out.put(KEY_TOGGLED_COLOR, colorToHex(d.toggledColor));
        out.put(KEY_TOGGLED_ALPHA, d.toggledAlpha);
        out.put(KEY_TOGGLE_DOT, d.toggleDot);
        return out;
    }

    public static void putPreference(SharedPreferences.Editor editor,
                                     String key, Object value) {
        if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
        else if (value instanceof Integer) editor.putInt(key, (Integer) value);
        else if (value instanceof Float) editor.putFloat(key, (Float) value);
        else editor.putString(key, value == null ? "" : String.valueOf(value));
    }

    // ── resolution ───────────────────────────────────────────────────────

    /** Resolved visual parameters for one control, ready for the renderer. */
    public static final class Resolved {
        public boolean styled;
        public String presetKey = PRESET_CLASSIC;
        public int fillColor;
        /** Raw fill colour before opacity/gradient treatment (picker start value). */
        public int fillSourceColor;
        public int fillTopColor;
        public int fillBottomColor;
        public int strokeColor;
        public int strokeWidthDp;
        public int cornerScale;
        public int shadowStrength;
        public int glowStrength;
        public int tintColor;
        public int pressedColor;
        public int pressedAlpha;
        public int toggledColor;
        public int toggledAlpha;
        public boolean toggleDot;
        public int knobColor;
    }

    @NonNull
    public static Resolved resolve(@Nullable ControlData data) {
        Resolved out = new Resolved();
        String override = data == null ? null : validOverride(data.stylePreset);
        PresetDefaults source;
        if (override != null) {
            if (PRESET_CLASSIC.equals(override)) return out; // per-control classic opt-out
            PresetDefaults global = sConfig;
            // A per-control override that names the same preset as the global
            // choice should follow the user's global tuning for that preset;
            // a different preset uses that preset's coherent factory defaults
            // (plus any per-control fill/rim/tint overrides below).
            source = (global != null && override.equals(global.key))
                    ? global : defaultsFor(override);
        } else {
            PresetDefaults cfg = sConfig;
            if (cfg == null || PRESET_CLASSIC.equals(cfg.key)) return out;
            source = cfg;
        }

        out.styled = true;
        out.presetKey = source.key;

        int rawFill = (data != null && data.styleFill != 0) ? data.styleFill : source.fillColor;
        int fillRgb = rawFill | 0xFF000000;
        int rawFillAlpha = (rawFill >>> 24) & 0xFF;
        int fillAlpha = Math.max(0, Math.min(255,
                Math.round(rawFillAlpha * (source.fillOpacity / 100f))));
        float gradient = source.gradient / 100f;
        int topRgb = blendRgb(fillRgb, 0xFFFFFFFF, 0.22f * gradient);
        int bottomRgb = blendRgb(fillRgb, 0xFF000000, 0.16f * gradient);

        out.fillColor = argb(fillAlpha, fillRgb);
        out.fillSourceColor = argb(255, fillRgb);
        out.fillTopColor = argb(fillAlpha, topRgb);
        out.fillBottomColor = argb(fillAlpha, bottomRgb);
        out.strokeColor = (data != null && data.styleStroke != 0)
                ? data.styleStroke : source.strokeColor;
        out.strokeWidthDp = source.strokeWidthDp;
        out.cornerScale = source.cornerScale;
        out.shadowStrength = source.shadow;
        out.glowStrength = source.glow;
        out.tintColor = (data != null && data.styleTint != 0)
                ? data.styleTint : source.tintColor;
        out.pressedColor = source.pressedColor;
        out.pressedAlpha = source.pressedAlpha;
        out.toggledColor = source.toggledColor;
        out.toggledAlpha = source.toggledAlpha;
        out.toggleDot = source.toggleDot;
        out.knobColor = computeKnobColor(out.tintColor, fillRgb);
        return out;
    }

    // ── helpers ──────────────────────────────────────────────────────────

    public static float computeCornerRadiusPx(float width, float height,
                                              float cornerRadiusPercent,
                                              int cornerScalePercent) {
        float scaled = cornerRadiusPercent * (cornerScalePercent / 100f);
        float clamped = Math.max(0f, Math.min(100f, scaled));
        return (Math.min(width, height) / 2f) * (clamped / 100f);
    }

    public static int overlayAlpha(int color, int alphaPercent) {
        int base = (color >>> 24) & 0xFF;
        int a = Math.max(0, Math.min(255,
                Math.round(base * (Math.max(0, Math.min(100, alphaPercent)) / 100f))));
        return (color & 0x00FFFFFF) | (a << 24);
    }

    public static String colorToHex(int color) {
        return String.format(Locale.US, "#%08X", color);
    }

    public static int parseColor(@Nullable String raw, int fallback) {
        if (raw == null) return fallback;
        String s = raw.trim();
        if (s.isEmpty()) return fallback;
        try {
            if (!s.startsWith("#")) s = "#" + s;
            return Color.parseColor(s);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static int argb(int alpha, int color) {
        return ((alpha & 0xFF) << 24) | (color & 0x00FFFFFF);
    }

    private static int blendRgb(int colorA, int colorB, float amount) {
        float t = Math.max(0f, Math.min(1f, amount));
        int rA = (colorA >> 16) & 0xFF, gA = (colorA >> 8) & 0xFF, bA = colorA & 0xFF;
        int rB = (colorB >> 16) & 0xFF, gB = (colorB >> 8) & 0xFF, bB = colorB & 0xFF;
        int r = Math.round(rA + (rB - rA) * t);
        int g = Math.round(gA + (gB - gA) * t);
        int b = Math.round(bA + (bB - bA) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static int computeKnobColor(int tintColor, int fillRgb) {
        int r = (fillRgb >> 16) & 0xFF, g = (fillRgb >> 8) & 0xFF, b = fillRgb & 0xFF;
        float fillLum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f;
        int tr = (tintColor >> 16) & 0xFF, tg = (tintColor >> 8) & 0xFF, tb = tintColor & 0xFF;
        float tintLum = (0.299f * tr + 0.587f * tg + 0.114f * tb) / 255f;
        int alpha = (fillLum > 0.55f && tintLum < 0.60f) ? 200 : 235;
        return (tintColor & 0x00FFFFFF) | (alpha << 24);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static String getString(SharedPreferences p, String key, String def) {
        try {
            return p.getString(key, def);
        } catch (Throwable t) {
            Object o = p.getAll().get(key);
            return o == null ? def : String.valueOf(o);
        }
    }

    private static int getInt(SharedPreferences p, String key, int def) {
        try {
            return p.getInt(key, def);
        } catch (Throwable t) {
            Object o = p.getAll().get(key);
            if (o instanceof Number) return ((Number) o).intValue();
            try {
                return Integer.parseInt(String.valueOf(o).trim());
            } catch (Throwable ignored) {
                return def;
            }
        }
    }

    private static boolean getBoolean(SharedPreferences p, String key, boolean def) {
        try {
            return p.getBoolean(key, def);
        } catch (Throwable t) {
            Object o = p.getAll().get(key);
            if (o instanceof Boolean) return (Boolean) o;
            return o != null && Boolean.parseBoolean(String.valueOf(o));
        }
    }
}
