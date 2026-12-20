package net.kdt.pojavlaunch.customcontrols.macros;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.EfficientAndroidLWJGLKeycode;
import org.lwjgl.glfw.CallbackBridge;

import java.util.ArrayDeque;
import java.util.List;

/**
 * Sequential, non-blocking macro runner living on the main looper.
 *
 * <p>No sleeping and no per-action threads: every step is either executed
 * immediately in a bounded time slice or re-posted to the main {@link Handler}.
 * A single shared {@link Runnable} token is reused for every scheduled step so
 * cancelling is an O(1) {@code removeCallbacks}.
 *
 * <p>Input taps are paired down/up events (so no key can stay stuck) and are
 * paced to real game ticks. Minecraft records a tap through
 * {@code KeyBinding.wasPressed()}, which survives an immediate release, so the
 * down and up events can be queued together in one input pump. After that tap
 * has been delivered, the runner waits for the client tick counter to advance
 * once before sending the next action. Zero-delay sequences therefore execute
 * exactly one action per game tick - the fastest timing Minecraft can observe -
 * instead of collapsing several hotbar presses into one tick or waiting an
 * arbitrary frame interval between actions. This is what makes sequences such
 * as {@code 1 -> LMB -> 2 -> LMB} switch weapons and attack on consecutive
 * ticks.
 *
 * <p>The pump acknowledgement counters keep macros reliable even when the
 * input queue or render thread is briefly busy. If the game-tick bridge is
 * unavailable (an unsupported runtime), the runner falls back to a 50 ms
 * inter-action delay, which is still one Minecraft tick.
 *
 * <p>Each trigger is queued FIFO (snapshotting the macro's ordered actions at
 * press time) and starts as soon as the previous run finishes, so fast
 * repeated taps on a macro button all produce their complete sequences without
 * ever interleaving.
 */
public final class MacroExecutor {
    private static final String TAG = "MacroExecutor";

    /** Upper bound on immediate actions per main-loop turn. */
    private static final int MAX_ACTIONS_PER_SLICE = 96;
    private static final long MAX_SLICE_MS = 4L;
    /** Generous cap for queued presses; far above human spamming while bounding memory. */
    private static final int MAX_PENDING_RUNS = 256;

    /** One Minecraft client tick. Used only when the live tick bridge is unavailable. */
    private static final long FALLBACK_TICK_MS = 50L;
    private static final long SEND_RETRY_MS = 10L;
    private static final long TICK_POLL_MS = 2L;

    private static final int PHASE_IDLE = 0;
    private static final int PHASE_TRY_DOWN = 1;
    private static final int PHASE_TRY_UP = 2;
    private static final int PHASE_AWAIT_TAP = 3;
    private static final int PHASE_AWAIT_TICK = 4;
    private static final int PHASE_FALLBACK_WAIT = 5;

    private static final Handler sHandler = new Handler(Looper.getMainLooper());
    private static final ArrayDeque<MacroDefinition> sPending = new ArrayDeque<>();

    private static boolean sActive = false;
    private static List<MacroAction> sActions = null;
    private static int sIndex = 0;
    private static boolean sWaitingForTarget = false;
    private static long sTargetUptime = 0L;

    /* Per-tap state; captured once when a key/mouse action starts. */
    private static int sTapPhase = PHASE_IDLE;
    private static boolean sTapIsMouse = false;
    private static int sTapKeycode = 0;
    private static char sTapKeyChar = 0;
    private static int sTapMouseButton = 0;
    private static int sTapMods = 0;
    private static long sTapUpTicket = 0L;
    private static long sTapDispatchTick = 0L;
    private static long sTapFallbackEnd = 0L;

    private MacroExecutor() {}

    /**
     * Starts a macro run now if idle, otherwise queues this press behind runs
     * already in flight. Every accepted trigger eventually runs in full, in
     * FIFO order. Unknown / unbound / deleted macro ids are a safe no-op.
     */
    public static void trigger(@Nullable String macroId) {
        if (macroId == null || macroId.trim().isEmpty()) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            final String id = macroId;
            sHandler.post(() -> trigger(id));
            return;
        }
        MacroDefinition macro = MacroRepository.findById(macroId);
        if (macro == null || macro.actions == null || macro.actions.isEmpty()) {
            return; // stale button binding or empty macro: do nothing
        }
        MacroDefinition snapshot = macro.copy();
        if (snapshot.actions == null || snapshot.actions.isEmpty()) return;
        if (sActive) {
            if (sPending.size() < MAX_PENDING_RUNS) sPending.addLast(snapshot);
            return;
        }
        startRun(snapshot);
    }

    /**
     * Cancels the active run and discards all queued presses. Safe to call
     * from lifecycle hooks; if a down half was accepted but its release has not
     * been queued yet, a paired release is emitted immediately with the
     * captured modifiers before state is cleared, so no input remains stuck
     * down.
     */
    public static void cancelAll() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            sHandler.post(MacroExecutor::cancelAll);
            return;
        }
        cancelInternal();
    }

    public static boolean isRunning() {
        return sActive || !sPending.isEmpty();
    }

    private static void startRun(MacroDefinition macro) {
        List<MacroAction> actions = macro.actions;
        if (actions == null || actions.isEmpty()) return;
        sActive = true;
        sActions = actions;
        sIndex = 0;
        sWaitingForTarget = false;
        sTargetUptime = 0L;
        resetTapState();
        pump();
    }

    private static void cancelInternal() {
        sHandler.removeCallbacks(sStepRunnable);
        // The down half may have been accepted while its release is still
        // waiting for a retry. Emit the paired release with the captured mods.
        if (sTapPhase == PHASE_TRY_UP) {
            sendTap(false);
        }
        sActive = false;
        sActions = null;
        sIndex = 0;
        sWaitingForTarget = false;
        sTargetUptime = 0L;
        sPending.clear();
        resetTapState();
    }

    /**
     * Moves from a finished run to the next queued press (if any) using the
     * same main-loop slice. Returns false when the queue is empty and idle.
     */
    private static boolean beginNextPending() {
        while (!sPending.isEmpty()) {
            MacroDefinition next = sPending.pollFirst();
            if (next == null || next.actions == null || next.actions.isEmpty()) continue;
            sActive = true;
            sActions = next.actions;
            sIndex = 0;
            sWaitingForTarget = false;
            sTargetUptime = 0L;
            resetTapState();
            return true;
        }
        sActive = false;
        sActions = null;
        sIndex = 0;
        sWaitingForTarget = false;
        sTargetUptime = 0L;
        resetTapState();
        return false;
    }

    private static final Runnable sStepRunnable = new Runnable() {
        @Override
        public void run() {
            pump();
        }
    };

    private static void postStep(long delayMs) {
        sHandler.removeCallbacks(sStepRunnable);
        if (delayMs <= 0L) sHandler.post(sStepRunnable);
        else sHandler.postDelayed(sStepRunnable, delayMs);
    }

    /** Main-thread pump: advances ordered actions within a bounded slice. */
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
                // Current press finished: immediately start the next queued
                // press (if any) without interleaving or dropping inputs.
                if (!beginNextPending()) {
                    sHandler.removeCallbacks(sStepRunnable);
                    return;
                }
                continue;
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
                // 0 ms wait: continue immediately. The tap pacing below still
                // keeps each tap on its own game tick (the fastest possible).
                continue;
            }

            if (MacroAction.TYPE_KEY.equals(type)) {
                if (sTapPhase == PHASE_IDLE) {
                    if (!EfficientAndroidLWJGLKeycode.isSupportedKey(action.keycode)) {
                        sIndex++;
                        processed++;
                        continue;
                    }
                    sTapIsMouse = false;
                    sTapKeycode = action.keycode;
                    sTapMouseButton = 0;
                    sTapMods = CallbackBridge.getCurrentMods();
                    sTapKeyChar = EfficientAndroidLWJGLKeycode.getLwjglChar(action.keycode);
                    sTapPhase = PHASE_TRY_DOWN;
                }
                if (stepTap()) {
                    resetTapState();
                    sIndex++;
                    processed++;
                    continue;
                }
                return;
            }

            if (MacroAction.TYPE_MOUSE.equals(type)) {
                if (sTapPhase == PHASE_IDLE) {
                    if (!MacroAction.isSupportedMouseButton(action.mouseButton)) {
                        sIndex++;
                        processed++;
                        continue;
                    }
                    sTapIsMouse = true;
                    sTapKeycode = 0;
                    sTapKeyChar = '\u0000';
                    sTapMouseButton = action.mouseButton;
                    sTapMods = CallbackBridge.getCurrentMods();
                    sTapPhase = PHASE_TRY_DOWN;
                }
                if (stepTap()) {
                    resetTapState();
                    sIndex++;
                    processed++;
                    continue;
                }
                return;
            }

            // Unknown action type: skip defensively.
            sIndex++;
            processed++;
        }
    }

    /**
     * Advances the current tap state machine. Returns true only once the tap
     * has been delivered and its game tick has passed; otherwise schedules the
     * next poll/retry and returns false.
     */
    private static boolean stepTap() {
        switch (sTapPhase) {
            case PHASE_TRY_DOWN: {
                long sentBefore = CallbackBridge.getInputEventsSent();
                sendTap(true);
                long sentAfter = CallbackBridge.getInputEventsSent();
                if (sentAfter <= sentBefore) {
                    // Input queue unavailable / event dropped: retry the tap.
                    postStep(SEND_RETRY_MS);
                    return false;
                }
                sTapPhase = PHASE_TRY_UP;
                return stepTap();
            }
            case PHASE_TRY_UP: {
                long sentBefore = CallbackBridge.getInputEventsSent();
                sendTap(false);
                long sentAfter = CallbackBridge.getInputEventsSent();
                if (sentAfter <= sentBefore) {
                    // Release was not accepted: retry the same release.
                    postStep(SEND_RETRY_MS);
                    return false;
                }
                sTapUpTicket = sentAfter;
                sTapPhase = PHASE_AWAIT_TAP;
                return awaitTap();
            }
            case PHASE_AWAIT_TAP:
                return awaitTap();
            case PHASE_AWAIT_TICK: {
                // The tap was delivered before a game tick. Once the client
                // tick counter moves, that tick's input handler has consumed
                // the tap, so the next action can be queued for the next tick.
                if (CallbackBridge.getGameTick() != sTapDispatchTick) {
                    sTapPhase = PHASE_IDLE;
                    return true;
                }
                postStep(TICK_POLL_MS);
                return false;
            }
            case PHASE_FALLBACK_WAIT: {
                long now = SystemClock.uptimeMillis();
                if (now >= sTapFallbackEnd) {
                    sTapPhase = PHASE_IDLE;
                    return true;
                }
                postStep(Math.min(TICK_POLL_MS, Math.max(1L, sTapFallbackEnd - now)));
                return false;
            }
            default:
                return false;
        }
    }

    private static boolean awaitTap() {
        if (CallbackBridge.getInputEventsDispatched() >= sTapUpTicket) {
            if (CallbackBridge.isGameTickAvailable()) {
                sTapDispatchTick = CallbackBridge.getGameTick();
                sTapPhase = PHASE_AWAIT_TICK;
                postStep(TICK_POLL_MS);
            } else {
                sTapFallbackEnd = SystemClock.uptimeMillis() + FALLBACK_TICK_MS;
                sTapPhase = PHASE_FALLBACK_WAIT;
                postStep(FALLBACK_TICK_MS);
            }
            return false;
        }
        postStep(TICK_POLL_MS);
        return false;
    }

    /**
     * Sends the down or up half of the current tap with the modifiers captured
     * once at tap start. Holding flags are never touched; failures are logged
     * and retried by the state machine.
     */
    private static void sendTap(boolean isDown) {
        try {
            if (sTapIsMouse) {
                CallbackBridge.sendMouseKeycode(sTapMouseButton, sTapMods, isDown);
            } else {
                CallbackBridge.sendKeyPress(sTapKeycode, sTapKeyChar, sTapMods, isDown);
            }
        } catch (Throwable error) {
            Log.w(TAG, "Macro " + (isDown ? "down" : "up") + " failed", error);
        }
    }

    private static void resetTapState() {
        sTapPhase = PHASE_IDLE;
        sTapIsMouse = false;
        sTapKeycode = 0;
        sTapKeyChar = '\u0000';
        sTapMouseButton = 0;
        sTapMods = 0;
        sTapUpTicket = 0L;
        sTapDispatchTick = 0L;
        sTapFallbackEnd = 0L;
    }
}
