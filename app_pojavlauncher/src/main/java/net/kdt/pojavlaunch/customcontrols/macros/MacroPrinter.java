package net.kdt.pojavlaunch.customcontrols.macros;

import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.EfficientAndroidLWJGLKeycode;

import java.util.List;

/** Shared human-readable formatting for macro steps in the editor and manager. */
public final class MacroPrinter {
    private MacroPrinter() {}

    public static String describeAction(@Nullable MacroAction action) {
        if (action == null) return "—";
        if (action.isWait()) return "WAIT " + action.delayMs + " ms";
        if (action.isKey()) return "KEY " + EfficientAndroidLWJGLKeycode.getKeyName(action.keycode);
        if (action.isMouse()) return "MOUSE " + MacroAction.mouseButtonName(action.mouseButton);
        return "ACTION(" + action.normalizedType() + ")";
    }

    /** Compact "KEY 2 → WAIT 10 ms → KEY 3" summary, optionally capped. */
    public static String summarize(@Nullable List<MacroAction> actions, int maxSteps) {
        if (actions == null || actions.isEmpty()) return "No steps yet";
        StringBuilder sb = new StringBuilder();
        int limit = maxSteps > 0 ? Math.min(actions.size(), maxSteps) : actions.size();
        for (int i = 0; i < limit; i++) {
            if (i > 0) sb.append("  →  ");
            sb.append(describeAction(actions.get(i)));
        }
        if (actions.size() > limit) sb.append("  … +").append(actions.size() - limit);
        return sb.toString();
    }
}
