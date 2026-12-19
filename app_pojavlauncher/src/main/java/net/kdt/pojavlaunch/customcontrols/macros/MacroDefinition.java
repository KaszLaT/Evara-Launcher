package net.kdt.pojavlaunch.customcontrols.macros;

import androidx.annotation.Keep;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A named, ordered list of {@link MacroAction}s. Macro buttons reference the
 * stable {@link #id}, never the display name, so renaming a macro never breaks
 * an existing layout binding.
 */
@Keep
public class MacroDefinition {
    public String id;
    public String name;
    public List<MacroAction> actions = new ArrayList<>();

    public MacroDefinition() {}

    public MacroDefinition(String id, String name, List<MacroAction> actions) {
        this.id = id;
        this.name = name;
        this.actions = actions == null ? new ArrayList<>() : new ArrayList<>(actions);
    }

    public static String generateId() {
        return "macro_" + UUID.randomUUID().toString().replace("-", "");
    }

    public MacroDefinition copy() {
        List<MacroAction> copyActions = new ArrayList<>();
        if (actions != null) {
            for (MacroAction action : actions) {
                if (action != null) copyActions.add(action.copy());
            }
        }
        return new MacroDefinition(id, name, copyActions);
    }

    public static List<MacroDefinition> copyAll(List<MacroDefinition> source) {
        List<MacroDefinition> out = new ArrayList<>();
        if (source == null) return out;
        for (MacroDefinition macro : source) {
            if (macro != null) out.add(macro.copy());
        }
        return out;
    }
}
