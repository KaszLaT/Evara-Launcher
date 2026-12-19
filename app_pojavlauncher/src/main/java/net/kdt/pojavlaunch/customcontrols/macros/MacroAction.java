package net.kdt.pojavlaunch.customcontrols.macros;

import androidx.annotation.Keep;

import net.kdt.pojavlaunch.LwjglGlfwKeycode;

import java.util.Locale;

/**
 * One step of a {@link MacroDefinition}: a single keyboard tap
 * ({@link #TYPE_KEY}), a single mouse-button tap ({@link #TYPE_MOUSE}) or a
 * wait ({@link #TYPE_WAIT}).
 *
 * <p>Wait durations are stored exactly as entered in milliseconds. There is
 * no hidden default and no rounding: {@code 0} means "continue immediately".
 */
@Keep
public class MacroAction {
    public static final String TYPE_KEY = "key";
    public static final String TYPE_WAIT = "wait";
    public static final String TYPE_MOUSE = "mouse";

    public String type = TYPE_KEY;
    /** GLFW key code for {@link #TYPE_KEY} actions. */
    public int keycode;
    /** GLFW mouse button ({@code GLFW_MOUSE_BUTTON_LEFT/RIGHT}) for {@link #TYPE_MOUSE} actions. */
    public int mouseButton;
    /** Duration in milliseconds for {@link #TYPE_WAIT} actions. */
    public long delayMs;

    public MacroAction() {}

    private MacroAction(String type, int keycode, int mouseButton, long delayMs) {
        this.type = type;
        this.keycode = keycode;
        this.mouseButton = mouseButton;
        this.delayMs = delayMs;
    }

    public static MacroAction key(int keycode) {
        return new MacroAction(TYPE_KEY, keycode, 0, 0L);
    }

    public static MacroAction mouse(int mouseButton) {
        return new MacroAction(TYPE_MOUSE, 0, mouseButton, 0L);
    }

    public static MacroAction waitMs(long delayMs) {
        return new MacroAction(TYPE_WAIT, 0, 0, Math.max(0L, delayMs));
    }

    public boolean isWait() {
        return TYPE_WAIT.equals(normalizedType());
    }

    public boolean isKey() {
        return TYPE_KEY.equals(normalizedType());
    }

    public boolean isMouse() {
        return TYPE_MOUSE.equals(normalizedType());
    }

    /** Only the two primary mouse buttons are exposed as macro taps. */
    public static boolean isSupportedMouseButton(int mouseButton) {
        return mouseButton == LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_LEFT
                || mouseButton == LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_RIGHT;
    }

    public static String mouseButtonName(int mouseButton) {
        if (mouseButton == LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_LEFT) return "LMB";
        if (mouseButton == LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_RIGHT) return "RMB";
        return "MOUSE " + mouseButton;
    }

    public String normalizedType() {
        if (type == null) return "";
        return type.trim().toLowerCase(Locale.US);
    }

    public MacroAction copy() {
        return new MacroAction(type, keycode, mouseButton, delayMs);
    }

    @Override
    public String toString() {
        if (isWait()) return "WAIT " + delayMs + "ms";
        if (isKey()) return "KEY " + keycode;
        if (isMouse()) return "MOUSE " + mouseButtonName(mouseButton);
        return "ACTION(" + type + ")";
    }
}
