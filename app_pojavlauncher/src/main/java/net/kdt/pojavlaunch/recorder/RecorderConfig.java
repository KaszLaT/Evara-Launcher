package net.kdt.pojavlaunch.recorder;

import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Small, dependency-free description of one clean-recording configuration.
 * Shared by launcher Settings, the in-game quick settings sheet and the
 * capture/encode pipeline so every screen agrees on defaults and dimensions.
 */
public final class RecorderConfig {
    public static final String PREF_QUALITY = "recorder_quality";
    public static final String PREF_FPS = "recorder_fps";
    public static final String PREF_ARM = "recorder_arm";

    public static final String DEFAULT_QUALITY = "720p";
    public static final String DEFAULT_FPS = "30";

    public static final String[] QUALITY_VALUES = {"540p", "720p", "1080p"};
    public static final String[] QUALITY_LABELS = {
            "540p — lightest, best performance",
            "720p — balanced (recommended)",
            "1080p — sharpest"
    };
    public static final String[] FPS_VALUES = {"30", "60"};
    public static final String[] FPS_LABELS = {
            "30 fps — smoother performance",
            "60 fps — high frame rate"
    };

    public final int qualityHeight;
    public final int fps;
    public final String qualityValue;
    public final String fpsValue;

    private RecorderConfig(int qualityHeight, int fps, String qualityValue, String fpsValue) {
        this.qualityHeight = qualityHeight;
        this.fps = fps;
        this.qualityValue = qualityValue;
        this.fpsValue = fpsValue;
    }

    public static RecorderConfig fromPreferences(@Nullable SharedPreferences prefs) {
        String quality = prefs != null ? prefs.getString(PREF_QUALITY, DEFAULT_QUALITY) : DEFAULT_QUALITY;
        String fps = prefs != null ? prefs.getString(PREF_FPS, DEFAULT_FPS) : DEFAULT_FPS;
        return parse(quality, fps);
    }

    public static RecorderConfig parse(@Nullable String quality, @Nullable String fpsValue) {
        String q = quality;
        if (!"540p".equals(q) && !"720p".equals(q) && !"1080p".equals(q)) q = DEFAULT_QUALITY;
        int height;
        if ("540p".equals(q)) height = 540;
        else if ("1080p".equals(q)) height = 1080;
        else height = 720;

        String f = "60".equals(fpsValue) ? "60" : DEFAULT_FPS;
        int framesPerSecond = "60".equals(f) ? 60 : 30;
        return new RecorderConfig(height, framesPerSecond, q, f);
    }

    public String label() {
        return qualityValue + " · " + fps + " fps";
    }

    /**
     * Scales the game's actual surface down (never up) so its short side matches
     * the chosen quality tier. Dimensions are rounded down to even values
     * because H.264 encoders require even width and height.
     */
    public static int[] computeTargetSize(int sourceWidth, int sourceHeight, int targetShortSide) {
        if (sourceWidth <= 0 || sourceHeight <= 0 || targetShortSide <= 0) {
            return new int[]{0, 0};
        }
        int sourceShort = Math.min(sourceWidth, sourceHeight);
        double scale = Math.min(1.0, targetShortSide / (double) sourceShort);
        int width = (int) Math.round(sourceWidth * scale);
        int height = (int) Math.round(sourceHeight * scale);
        width = Math.min(width, sourceWidth);
        height = Math.min(height, sourceHeight);
        width = (width / 2) * 2;
        height = (height / 2) * 2;
        if (width < 2) width = 2;
        if (height < 2) height = 2;
        return new int[]{width, height};
    }

    /** Bitrate budget: enough to stay crisp, capped so old phones stay cool and responsive. */
    public static int computeBitrate(int width, int height, int fps) {
        double bitsPerPixel = fps >= 50 ? 0.15 : 0.17;
        long raw = Math.round((double) width * (double) height * fps * bitsPerPixel);
        return (int) Math.max(2_000_000L, Math.min(28_000_000L, raw));
    }

    @NonNull
    @Override
    public String toString() {
        return "RecorderConfig{" + label() + "}";
    }
}
