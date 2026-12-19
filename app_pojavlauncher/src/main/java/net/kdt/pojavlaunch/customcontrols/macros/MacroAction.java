package net.kdt.pojavlaunch.customcontrols.macros;

import androidx.annotation.Keep;

import java.util.Locale;

/**
 * One step of a {@link MacroDefinition}: either a single keyboard tap
 * ({@link #TYPE_KEY}) or a wait ({@link #TYPE_WAIT}).
 *
 * <p>Wait durations are stored exactly as entered in milliseconds. There is
 * no hidden default and no rounding: {@code 0} means "continue immediately".
 */
@Keep
public class MacroAction {
    public static final String TYPE_KEY = "key";
    public static final String TYPE_WAIT = "wait";

    public String type = TYPE_KEY;
    /** GLFW key code for {@link #TYPE_KEY} actions. */
    public int keycode;
    /** Duration in milliseconds for {@link #TYPE_WAIT} actions. */
    public long delayMs;

    public MacroAction() {}

    private MacroAction(String type, int keycode, long delayMs) {
        this.type = type;
        this.keycode = keycode;
        this.delayMs = delayMs;
    }

    public static MacroAction key(int keycode) {
        return new MacroAction(TYPE_KEY, keycode, 0L);
    }

    public static MacroAction waitMs(long delayMs) {
        return new MacroAction(TYPE_WAIT, 0, Math.max(0L, delayMs));
    }

    public boolean isWait() {
        return TYPE_WAIT.equals(normalizedType());
    }

    public boolean isKey() {
        return TYPE_KEY.equals(normalizedType());
    }

    public String normalizedType() {
        if (type == null) return "";
        return type.trim().toLowerCase(Locale.US);
    }

    public MacroAction copy() {
        return new MacroAction(type, keycode, delayMs);
    }

    @Override
    public String toString() {
        if (isWait()) return "WAIT " + delayMs + "ms";
        if (isKey()) return "KEY " + keycode;
        return "ACTION(" + type + ")";
    }
}
