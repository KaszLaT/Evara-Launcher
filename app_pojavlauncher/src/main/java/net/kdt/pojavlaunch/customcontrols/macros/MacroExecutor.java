package net.kdt.pojavlaunch.customcontrols.macros;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.EfficientAndroidLWJGLKeycode;
import org.lwjgl.glfw.CallbackBridge;

import java.util.List;

/**
 * Sequential, non-blocking macro runner living on the main looper.
 *
 * <p>No sleeping and no per-action threads: every step is either executed
 * immediately in a bounded time slice (0 ms waits and key taps chain right
 * away) or re-posted to the main {@link Handler} at the absolute uptime target
 * of the next wait. A single shared {@link Runnable} token is reused for every
 * scheduled step so cancelling is an O(1) {@code removeCallbacks}.
 *
 * <p>Policy: at most one run is active at a time. Triggering any macro cancels
 * and releases the previous run before the new sequence starts, so two
 * sequences can never interleave or overlap. Keys are always sent as paired
 * down/up taps inside one step, so cancellation can never leave a key stuck
 * down.
 */
public final class MacroExecutor {
    private static final String TAG = "MacroExecutor";

    /** Upper bound on work per main-loop turn; remaining actions yield to a fresh message. */
    private static final int MAX_ACTIONS_PER_SLICE = 96;
    private static final long MAX_SLICE_MS = 4L;

    private static final Handler sHandler = new Handler(Looper.getMainLooper());

    private static long sGeneration = 0L;
    private static boolean sActive = false;
    private static List<MacroAction> sActions = null;
    private static int sIndex = 0;
    private static boolean sWaitingForTarget = false;
    private static long sTargetUptime = 0L;
    private static boolean sStepPosted = false;

    private static final Runnable sStepRunnable = new Runnable() {
        @Override
        public void run() {
            sStepPosted = false;
            pump();
        }
    };

    private MacroExecutor() {}

    /**
     * Starts a macro run, cancelling any run that is already in progress.
     * Unknown / unbound / deleted macro ids are a safe no-op.
     */
    public static void trigger(@Nullable String macroId) {
        if (macroId == null || macroId.trim().isEmpty()) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            final String id = macroId;
            sHandler.post(() -> trigger(id));
            return;
        }
        MacroDefinition macro = MacroRepository.findById(macroId);
        if (macro == null) return; // stale button binding: do nothing
        startRun(macro);
    }

    /**
     * Cancels the active run (if any). Safe to call from lifecycle hooks; any
     * key tap already in progress completes its paired up before returning, so
     * no modifier or game key remains stuck down.
     */
    public static void cancelAll() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            sHandler.post(MacroExecutor::cancelAll);
            return;
        }
        cancelInternal();
    }

    public static boolean isRunning() {
        return sActive;
    }

    private static void startRun(MacroDefinition macro) {
        // Any new trigger replaces the previous run — never overlap.
        cancelInternal();
        List<MacroAction> actions = macro.actions;
        if (actions == null || actions.isEmpty()) return;
        sActive = true;
        sActions = actions;
        sIndex = 0;
        sWaitingForTarget = false;
        sTargetUptime = 0L;
        pump();
    }

    private static void cancelInternal() {
        sGeneration++;
        sHandler.removeCallbacks(sStepRunnable);
        sStepPosted = false;
        sActive = false;
        sActions = null;
        sIndex = 0;
        sWaitingForTarget = false;
        sTargetUptime = 0L;
    }

    private static void finishRun() {
        sGeneration++;
        sHandler.removeCallbacks(sStepRunnable);
        sStepPosted = false;
        sActive = false;
        sActions = null;
        sIndex = 0;
        sWaitingForTarget = false;
        sTargetUptime = 0L;
    }

    private static void postStep(long delayMs) {
        sHandler.removeCallbacks(sStepRunnable);
        sStepPosted = true;
        if (delayMs <= 0L) sHandler.post(sStepRunnable);
        else sHandler.postDelayed(sStepRunnable, delayMs);
    }

    /** Main-thread pump: executes due actions in order within a bounded slice. */
    private static void pump() {
        if (!sActive) return;
        final long startedAt = SystemClock.uptimeMillis();
        int processed = 0;

        while (sActive) {
            if (sWaitingForTarget) {
                long now = SystemClock.uptimeMillis();
                long remaining = sTargetUptime - now;
                if (remaining > 0L) {
                    postStep(remaining);
                    return;
                }
                sWaitingForTarget = false;
            }

            if (sActions == null || sIndex >= sActions.size()) {
                finishRun();
                return;
            }

            // Always make forward progress on at least one action before
            // yielding, and keep immediate chains on the same frame.
            if (processed >= MAX_ACTIONS_PER_SLICE
                    || (processed > 0 && SystemClock.uptimeMillis() - startedAt >= MAX_SLICE_MS)) {
                postStep(0L);
                return;
            }

            final MacroAction action = sActions.get(sIndex);
            if (action == null) {
                sIndex++;
                processed++;
                continue;
            }

            final String type = action.normalizedType();
            if (MacroAction.TYPE_WAIT.equals(type)) {
                long delay = action.delayMs;
                if (delay < 0L) delay = 0L;
                sIndex++;
                processed++;
                if (delay > 0L) {
                    long now = SystemClock.uptimeMillis();
                    long target = now + delay;
                    if (target < now) target = Long.MAX_VALUE; // overflow guard
                    sTargetUptime = target;
                    sWaitingForTarget = true;
                    postStep(delay);
                    return;
                }
                // 0 ms wait: fall through immediately without yielding.
                continue;
            }

            if (MacroAction.TYPE_KEY.equals(type)) {
                final int keycode = action.keycode;
                sIndex++;
                processed++;
                dispatchKeyTap(keycode);
                continue;
            }

            if (MacroAction.TYPE_MOUSE.equals(type)) {
                final int mouseButton = action.mouseButton;
                sIndex++;
                processed++;
                dispatchMouseTap(mouseButton);
                continue;
            }

            // Unknown action type: skip defensively.
            sIndex++;
            processed++;
        }
    }

    /**
     * Sends one complete key tap (down then up) synchronously so every action
     * boundary is atomic with respect to cancellation. Modifier flags held by
     * the player are captured once and restored even if a macro taps a
     * modifier key itself.
     */
    private static void dispatchKeyTap(int keycode) {
        if (!EfficientAndroidLWJGLKeycode.isSupportedKey(keycode)) return;

        final boolean savedShift = CallbackBridge.holdingShift;
        final boolean savedCtrl = CallbackBridge.holdingCtrl;
        final boolean savedAlt = CallbackBridge.holdingAlt;
        final boolean savedCaps = CallbackBridge.holdingCapslock;
        final boolean savedNum = CallbackBridge.holdingNumlock;
        final int mods = CallbackBridge.getCurrentMods();
        final char keyChar = EfficientAndroidLWJGLKeycode.getLwjglChar(keycode);

        try {
            try {
                CallbackBridge.sendKeyPress(keycode, keyChar, mods, true);
            } catch (Throwable downError) {
                Log.w(TAG, "Macro key down failed for key " + keycode, downError);
            }
        } finally {
            try {
                CallbackBridge.sendKeyPress(keycode, keyChar, mods, false);
            } catch (Throwable upError) {
                Log.w(TAG, "Macro key up failed for key " + keycode, upError);
            } finally {
                CallbackBridge.holdingShift = savedShift;
                CallbackBridge.holdingCtrl = savedCtrl;
                CallbackBridge.holdingAlt = savedAlt;
                CallbackBridge.holdingCapslock = savedCaps;
                CallbackBridge.holdingNumlock = savedNum;
            }
        }
    }

    /**
     * Sends one complete mouse-button click (down then up) through the same
     * CallbackBridge path on-screen mouse buttons use. Modifiers are captured
     * once and player-held modifier flags are restored afterwards.
     */
    private static void dispatchMouseTap(int mouseButton) {
        if (!MacroAction.isSupportedMouseButton(mouseButton)) return;

        final boolean savedShift = CallbackBridge.holdingShift;
        final boolean savedCtrl = CallbackBridge.holdingCtrl;
        final boolean savedAlt = CallbackBridge.holdingAlt;
        final boolean savedCaps = CallbackBridge.holdingCapslock;
        final boolean savedNum = CallbackBridge.holdingNumlock;
        final int mods = CallbackBridge.getCurrentMods();

        try {
            try {
                CallbackBridge.sendMouseKeycode(mouseButton, mods, true);
            } catch (Throwable downError) {
                Log.w(TAG, "Macro mouse down failed for button " + mouseButton, downError);
            }
        } finally {
            try {
                CallbackBridge.sendMouseKeycode(mouseButton, mods, false);
            } catch (Throwable upError) {
                Log.w(TAG, "Macro mouse up failed for button " + mouseButton, upError);
            } finally {
                CallbackBridge.holdingShift = savedShift;
                CallbackBridge.holdingCtrl = savedCtrl;
                CallbackBridge.holdingAlt = savedAlt;
                CallbackBridge.holdingCapslock = savedCaps;
                CallbackBridge.holdingNumlock = savedNum;
            }
        }
    }
}
