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
    public static final String PREF_AUDIO = "recorder_audio";
    public static final String PREF_ARM = "recorder_arm";

    public static final String DEFAULT_QUALITY = "720p";
    public static final String DEFAULT_FPS = "30";
    public static final boolean DEFAULT_AUDIO = true;

    public static final String[] QUALITY_VALUES = {"540p", "720p", "1080p"};
    public static final String[] QUALITY_LABELS = {
            "540p — lightest, best performance",
            "720p — balanced (recommended)",
            "1080p — sharpest"
    };
    public static final String[] FPS_VALUES = {"30", "60", "120"};
    public static final String[] FPS_LABELS = {
            "30 fps — lightest, smoothest performance",
            "60 fps — high frame rate",
            "120 fps — extreme frame rate (heaviest)"
    };

    public final int qualityHeight;
    public final int fps;
    public final String qualityValue;
    public final String fpsValue;
    public final boolean audio;

    private RecorderConfig(int qualityHeight, int fps, String qualityValue, String fpsValue,
                           boolean audio) {
        this.qualityHeight = qualityHeight;
        this.fps = fps;
        this.qualityValue = qualityValue;
        this.fpsValue = fpsValue;
        this.audio = audio;
    }

    public static RecorderConfig fromPreferences(@Nullable SharedPreferences prefs) {
        String quality = prefs != null ? prefs.getString(PREF_QUALITY, DEFAULT_QUALITY) : DEFAULT_QUALITY;
        String fps = prefs != null ? prefs.getString(PREF_FPS, DEFAULT_FPS) : DEFAULT_FPS;
        boolean audio = prefs != null && prefs.getBoolean(PREF_AUDIO, DEFAULT_AUDIO);
        return parse(quality, fps, audio);
    }

    public static RecorderConfig parse(@Nullable String quality, @Nullable String fpsValue) {
        return parse(quality, fpsValue, DEFAULT_AUDIO);
    }

    public static RecorderConfig parse(@Nullable String quality, @Nullable String fpsValue,
                                       boolean audio) {
        String q = quality;
        if (!"540p".equals(q) && !"720p".equals(q) && !"1080p".equals(q)) q = DEFAULT_QUALITY;
        int height;
        if ("540p".equals(q)) height = 540;
        else if ("1080p".equals(q)) height = 1080;
        else height = 720;

        String f = DEFAULT_FPS;
        int framesPerSecond = 30;
        if ("60".equals(fpsValue)) {
            f = "60";
            framesPerSecond = 60;
        } else if ("120".equals(fpsValue)) {
            f = "120";
            framesPerSecond = 120;
        }
        return new RecorderConfig(height, framesPerSecond, q, f, audio);
    }

    public RecorderConfig withAudio(boolean audio) {
        return new RecorderConfig(qualityHeight, fps, qualityValue, fpsValue, audio);
    }

    public String label() {
        return qualityValue + " · " + fps + " fps";
    }

    /** Short audio wording used in recorder summaries. */
    public String audioLabel() {
        return audio ? "with audio" : "video only";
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
        double bitsPerPixel = fps >= 100 ? 0.13 : (fps >= 50 ? 0.15 : 0.17);
        long raw = Math.round((double) width * (double) height * fps * bitsPerPixel);
        return (int) Math.max(2_000_000L, Math.min(28_000_000L, raw));
    }

    @NonNull
    @Override
    public String toString() {
        return "RecorderConfig{" + label() + " · " + audioLabel() + "}";
    }
}
