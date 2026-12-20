package net.kdt.pojavlaunch.customcontrols.macros;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.EfficientAndroidLWJGLKeycode;
import net.kdt.pojavlaunch.LwjglGlfwKeycode;
import org.lwjgl.glfw.CallbackBridge;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Sequential, non-blocking macro runner living on the main looper.
 *
 * <p>No sleeping and no per-action threads: every step is either executed
 * immediately in a bounded time slice or re-posted to the main {@link Handler}.
 * A single shared {@link Runnable} token is reused for every scheduled step so
 * cancelling is an O(1) {@code removeCallbacks}.
 *
 * <p>Input taps are paired down/up events (so no key can stay stuck) and are
 * grouped into the same game tick whenever the game can observe them together.
 * Minecraft reads input once per tick, so batching is what makes {@code 0 ms}
 * actually fast: a key tap followed by a click, or a string of different keys,
 * reaches the client in the same tick instead of one tick apart. The grouping
 * is conservative where Minecraft is order sensitive:
 *
 * <ul>
 *   <li>only one hotbar key (1-9) per tick, because several hotbar presses in
 *       one tick collapse to the last selected slot;</li>
 *   <li>a repeated key or the same mouse button gets its own tick, because
 *       {@code wasPressed()} consumes one press per input pass;</li>
 *   <li>an explicit wait always ends a group. A positive wait is measured from
 *       dispatch and overlaps the tick wait, so it never silently gains a
 *       whole tick; {@code 0 ms} adds no delay at all.</li>
 * </ul>
 *
 * <p>This is what makes sequences such as {@code 1 -> LMB -> 2 -> LMB} switch
 * weapons and attack on consecutive ticks ({@code 1+LMB} together, then
 * {@code 2+LMB} together) instead of taking four ticks. A run is always paced
 * by at least one client tick between groups, so hotbar changes can never
 * collapse across groups.
 *
 * <p>The pump acknowledgement counters keep macros reliable even when the
 * input queue or render thread is briefly busy. If the game-tick bridge is
 * unavailable (an unsupported runtime), the runner falls back to a 50 ms
 * inter-group delay, which is still one Minecraft tick.
 *
 * <p>Each trigger is queued FIFO (snapshotting the macro's ordered actions at
 * press time) and starts as soon as the previous run finishes, so fast
 * repeated taps on a macro button all produce their complete sequences without
 * ever interleaving.
 */
public final class MacroExecutor {
    private static final String TAG = "MacroExecutor";

    /** Upper bound on actions processed per main-loop turn. */
    private static final int MAX_ACTIONS_PER_SLICE = 128;
    private static final long MAX_SLICE_MS = 4L;
    /** Generous cap for queued presses; far above human spamming while bounding memory. */
    private static final int MAX_PENDING_RUNS = 256;
    /** Cap one tick group so a pathological macro cannot flood the input queue. */
    private static final int MAX_TAPS_PER_GROUP = 64;

    /** One Minecraft client tick. Used only when the live tick bridge is unavailable. */
    private static final long FALLBACK_TICK_MS = 50L;
    private static final long SEND_RETRY_MS = 10L;
    private static final long TICK_POLL_MS = 2L;
    /** If the bridge stops advancing, never leave a macro stuck forever. */
    private static final long TICK_TIMEOUT_MS = 250L;

    private static final int PHASE_IDLE = 0;
    private static final int PHASE_DISPATCH = 1;
    private static final int PHASE_AWAIT_ACK = 2;
    private static final int PHASE_AWAIT_TICK = 3;
    private static final int PHASE_FALLBACK_WAIT = 4;

    private static final Handler sHandler = new Handler(Looper.getMainLooper());
    private static final ArrayDeque<MacroDefinition> sPending = new ArrayDeque<>();

    private static boolean sActive = false;
    private static List<MacroAction> sActions = null;
    private static int sIndex = 0;
    private static boolean sWaitingForTarget = false;
    private static long sTargetUptime = 0L;

    /* Current tick group. sIndex only advances once the group has been seen by a tick. */
    private static int sPhase = PHASE_IDLE;
    private static int sGroupEnd = 0;
    private static int sGroupTaps = 0;
    private static long sGroupDelayMs = 0L;
    private static long sGroupDispatchedAt = 0L;
    private static int sDispatchIndex = 0;
    private static int sDispatchHalf = 0; // 0 = down pending, 1 = up pending
    private static long sGroupTicket = 0L;
    private static long sGroupTick = 0L;
    private static long sGroupTickDeadline = 0L;
    private static long sGroupFallbackEnd = 0L;
    private static boolean sTickTimeoutWarned = false;

    /* Tap currently being dispatched; captured once so down and up always match. */
    private static boolean sTapIsMouse = false;
    private static int sTapKeycode = 0;
    private static char sTapKeyChar = 0;
    private static int sTapMouseButton = 0;
    private static int sTapMods = 0;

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
        resetRunState();
        pump();
    }

    private static void cancelInternal() {
        sHandler.removeCallbacks(sStepRunnable);
        // The down half may have been accepted while its release is still
        // waiting for a retry. Emit the paired release with the captured mods.
        if (sPhase == PHASE_DISPATCH && sDispatchHalf == 1) {
            sendTap(false);
        }
        sActive = false;
        sActions = null;
        sIndex = 0;
        sWaitingForTarget = false;
        sTargetUptime = 0L;
        sPending.clear();
        resetRunState();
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
            resetRunState();
            return true;
        }
        sActive = false;
        sActions = null;
        sIndex = 0;
        sWaitingForTarget = false;
        sTargetUptime = 0L;
        resetRunState();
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

            if (processed >= MAX_ACTIONS_PER_SLICE
                    || (processed > 0 && SystemClock.uptimeMillis() - startedAt >= MAX_SLICE_MS)) {
                postStep(0L);
                return;
            }

            switch (sPhase) {
                case PHASE_IDLE:
                    if (sActions == null || sIndex >= sActions.size()) {
                        // Current press finished: immediately start the next
                        // queued press (if any) without interleaving or
                        // dropping inputs.
                        if (!beginNextPending()) {
                            sHandler.removeCallbacks(sStepRunnable);
                            return;
                        }
                        continue;
                    }
                    planGroup();
                    continue;

                case PHASE_DISPATCH:
                    if (sDispatchIndex >= sGroupEnd) {
                        sGroupTicket = CallbackBridge.getInputEventsSent();
                        sGroupDispatchedAt = SystemClock.uptimeMillis();
                        sPhase = PHASE_AWAIT_ACK;
                        continue;
                    }
                    if (!dispatchNextTap()) return;
                    processed++;
                    continue;

                case PHASE_AWAIT_ACK:
                    if (!awaitGroupAck()) return;
                    continue;

                case PHASE_AWAIT_TICK:
                    if (!awaitGroupTick()) return;
                    continue;

                case PHASE_FALLBACK_WAIT:
                    if (!awaitFallback()) return;
                    continue;

                default:
                    resetRunState();
                    continue;
            }
        }
    }

    /**
     * Builds the next tick group starting at {@link #sIndex}. Zero waits are
     * transparent; the first positive wait ends the group and is remembered as
     * the delay before the next one.
     */
    private static void planGroup() {
        final List<MacroAction> actions = sActions;
        final int total = actions == null ? 0 : actions.size();
        int i = sIndex;
        long delay = 0L;
        int taps = 0;
        boolean hasHotbar = false;
        boolean hasMouse = false;
        int mouseMask = 0;
        Set<Integer> keys = new HashSet<>();

        while (i < total && taps < MAX_TAPS_PER_GROUP) {
            MacroAction action = actions.get(i);
            if (action == null) {
                i++;
                continue;
            }
            String type = action.normalizedType();
            if (MacroAction.TYPE_WAIT.equals(type)) {
                long wait = Math.max(0L, action.delayMs);
                i++;
                if (wait == 0L) continue;
                delay = wait;
                break;
            }
            if (MacroAction.TYPE_KEY.equals(type)) {
                int keycode = action.keycode;
                if (!EfficientAndroidLWJGLKeycode.isSupportedKey(keycode)) {
                    i++;
                    continue;
                }
                boolean hotbar = isHotbarKey(keycode);
                // A second hotbar press in the same tick would replace the
                // first selection; a repeated key only produces one press.
                // Minecraft handles hotbar keys before clicks, so a hotbar key
                // written AFTER a click must wait for the next tick or the
                // click would suddenly use the new slot.
                if ((hotbar && (hasHotbar || hasMouse)) || keys.contains(keycode)) break;
                keys.add(keycode);
                if (hotbar) hasHotbar = true;
                taps++;
                i++;
                continue;
            }
            if (MacroAction.TYPE_MOUSE.equals(type)) {
                int button = action.mouseButton;
                if (!MacroAction.isSupportedMouseButton(button)) {
                    i++;
                    continue;
                }
                int bit = 1 << button;
                // One press per button per input pass: a second click of the
                // same button must wait for the next tick.
                if ((mouseMask & bit) != 0) break;
                mouseMask |= bit;
                hasMouse = true;
                taps++;
                i++;
                continue;
            }
            // Unknown action type: skip defensively.
            i++;
        }

        sGroupEnd = i;
        sGroupTaps = taps;
        sGroupDelayMs = delay;

        if (taps == 0) {
            // Wait-only group: consume it now, then sleep the requested time.
            sIndex = sGroupEnd;
            if (delay > 0L) {
                setTargetDelay(delay);
            }
            return;
        }

        sDispatchIndex = sIndex;
        sDispatchHalf = 0;
        sPhase = PHASE_DISPATCH;
    }

    /**
     * Sends the next paired tap of the current group. Returns false only when
     * a half could not be queued and a retry was posted; the caller stops the
     * slice in that case.
     */
    private static boolean dispatchNextTap() {
        while (sDispatchIndex < sGroupEnd) {
            MacroAction action = sActions.get(sDispatchIndex);
            String type = action == null ? "" : action.normalizedType();

            if (MacroAction.TYPE_KEY.equals(type)) {
                if (!EfficientAndroidLWJGLKeycode.isSupportedKey(action.keycode)) {
                    sDispatchIndex++;
                    continue;
                }
                if (sDispatchHalf == 0) {
                    sTapIsMouse = false;
                    sTapKeycode = action.keycode;
                    sTapMouseButton = 0;
                    sTapMods = CallbackBridge.getCurrentMods();
                    sTapKeyChar = EfficientAndroidLWJGLKeycode.getLwjglChar(action.keycode);
                    long sentBefore = CallbackBridge.getInputEventsSent();
                    sendTap(true);
                    if (CallbackBridge.getInputEventsSent() <= sentBefore) {
                        // Input queue unavailable / event dropped: retry the down half.
                        postStep(SEND_RETRY_MS);
                        return false;
                    }
                    sDispatchHalf = 1;
                }
                long sentBefore = CallbackBridge.getInputEventsSent();
                sendTap(false);
                if (CallbackBridge.getInputEventsSent() <= sentBefore) {
                    // Release was not accepted: retry the same release.
                    postStep(SEND_RETRY_MS);
                    return false;
                }
                sDispatchHalf = 0;
                sDispatchIndex++;
                return true;
            }

            if (MacroAction.TYPE_MOUSE.equals(type)) {
                if (!MacroAction.isSupportedMouseButton(action.mouseButton)) {
                    sDispatchIndex++;
                    continue;
                }
                if (sDispatchHalf == 0) {
                    sTapIsMouse = true;
                    sTapKeycode = 0;
                    sTapKeyChar = '\u0000';
                    sTapMouseButton = action.mouseButton;
                    sTapMods = CallbackBridge.getCurrentMods();
                    long sentBefore = CallbackBridge.getInputEventsSent();
                    sendTap(true);
                    if (CallbackBridge.getInputEventsSent() <= sentBefore) {
                        postStep(SEND_RETRY_MS);
                        return false;
                    }
                    sDispatchHalf = 1;
                }
                long sentBefore = CallbackBridge.getInputEventsSent();
                sendTap(false);
                if (CallbackBridge.getInputEventsSent() <= sentBefore) {
                    postStep(SEND_RETRY_MS);
                    return false;
                }
                sDispatchHalf = 0;
                sDispatchIndex++;
                return true;
            }

            // Wait (only the trailing one can be here) or unknown: skip.
            sDispatchIndex++;
        }
        return true;
    }

    /**
     * Waits until every event of the group has been pumped into the JRE, then
     * starts watching the client tick counter.
     */
    private static boolean awaitGroupAck() {
        if (CallbackBridge.getInputEventsDispatched() >= sGroupTicket) {
            if (CallbackBridge.isGameTickAvailable()) {
                sGroupTick = CallbackBridge.getGameTick();
                sGroupTickDeadline = SystemClock.uptimeMillis() + TICK_TIMEOUT_MS;
                sPhase = PHASE_AWAIT_TICK;
                postStep(TICK_POLL_MS);
            } else {
                sGroupFallbackEnd = SystemClock.uptimeMillis() + FALLBACK_TICK_MS;
                sPhase = PHASE_FALLBACK_WAIT;
                postStep(FALLBACK_TICK_MS);
            }
            return true;
        }
        postStep(TICK_POLL_MS);
        return false;
    }

    /**
     * Once the tick counter moves, the client input pass has consumed the
     * group. A stalled bridge is bounded by {@link #TICK_TIMEOUT_MS}.
     */
    private static boolean awaitGroupTick() {
        if (CallbackBridge.getGameTick() != sGroupTick) {
            finishGroup();
            return true;
        }
        if (SystemClock.uptimeMillis() >= sGroupTickDeadline) {
            if (!sTickTimeoutWarned) {
                sTickTimeoutWarned = true;
                Log.w(TAG, "Game tick bridge stalled; continuing with fallback pacing");
            }
            finishGroup();
            return true;
        }
        postStep(TICK_POLL_MS);
        return false;
    }

    private static boolean awaitFallback() {
        long now = SystemClock.uptimeMillis();
        if (now >= sGroupFallbackEnd) {
            finishGroup();
            return true;
        }
        postStep(Math.min(TICK_POLL_MS, Math.max(1L, sGroupFallbackEnd - now)));
        return false;
    }

    /**
     * Marks the group consumed and applies the explicit wait, if any. The wait
     * is measured from dispatch and overlaps the tick wait, so a 0 ms step adds
     * nothing and a 100 ms step really is ~100 ms instead of 100 ms + one tick.
     */
    private static void finishGroup() {
        sIndex = sGroupEnd;
        sPhase = PHASE_IDLE;
        sDispatchIndex = 0;
        sDispatchHalf = 0;
        if (sGroupDelayMs > 0L) {
            long elapsed = Math.max(0L, SystemClock.uptimeMillis() - sGroupDispatchedAt);
            long remaining = sGroupDelayMs - elapsed;
            if (remaining > 0L) setTargetDelay(remaining);
        }
        sGroupDelayMs = 0L;
        sGroupTaps = 0;
    }

    private static void setTargetDelay(long delayMs) {
        long now = SystemClock.uptimeMillis();
        long target = now + delayMs;
        if (target < now) target = Long.MAX_VALUE; // overflow guard
        sTargetUptime = target;
        sWaitingForTarget = true;
    }

    /** GLFW 1-9 are Minecraft's default hotbar slots. */
    private static boolean isHotbarKey(int keycode) {
        return keycode >= LwjglGlfwKeycode.GLFW_KEY_1
                && keycode <= LwjglGlfwKeycode.GLFW_KEY_9;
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

    private static void resetRunState() {
        sPhase = PHASE_IDLE;
        sGroupEnd = 0;
        sGroupTaps = 0;
        sGroupDelayMs = 0L;
        sGroupDispatchedAt = 0L;
        sDispatchIndex = 0;
        sDispatchHalf = 0;
        sGroupTicket = 0L;
        sGroupTick = 0L;
        sGroupTickDeadline = 0L;
        sGroupFallbackEnd = 0L;
        sTickTimeoutWarned = false;
        sTapIsMouse = false;
        sTapKeycode = 0;
        sTapKeyChar = '\u0000';
        sTapMouseButton = 0;
        sTapMods = 0;
    }
}
