package net.kdt.pojavlaunch.progresskeeper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

public class ProgressKeeper {
    private static final HashMap<String, List<ProgressListener>> sProgressListeners = new HashMap<>();
    private static final HashMap<String, ProgressState> sProgressStates = new HashMap<>();
    private static final List<TaskCountListener> sTaskCountListeners = new ArrayList<>();

    /**
     * Record a progress update and fan it out to the registered listeners.
     *
     * <p>The state mutation is guarded by the class monitor, but listener
     * callbacks run <em>after</em> it is released. Callbacks frequently post to
     * the main thread, start services or read the task count; invoking them
     * while holding this lock used to let a slow listener (foreground-service
     * startup on an OEM build) block the UI thread on the same monitor — the
     * launcher froze exactly when a download began.</p>
     */
    public static void submitProgress(String progressRecord, int progress, int resid, Object... va) {
        List<ProgressListener> progressListeners;
        List<TaskCountListener> taskCountListeners = null;
        int taskCount = 0;
        boolean shouldCallStarted;
        boolean shouldCallEnded;

        synchronized (ProgressKeeper.class) {
            ProgressState progressState = sProgressStates.get(progressRecord);
            shouldCallStarted = progressState == null;
            shouldCallEnded = resid == -1 && progress == -1;
            if (shouldCallEnded) {
                shouldCallStarted = false;
                sProgressStates.remove(progressRecord);
                taskCountListeners = new ArrayList<>(sTaskCountListeners);
                taskCount = sProgressStates.size();
            } else if (shouldCallStarted) {
                progressState = new ProgressState();
                sProgressStates.put(progressRecord, progressState);
                taskCountListeners = new ArrayList<>(sTaskCountListeners);
                taskCount = sProgressStates.size();
            }
            if (progressState != null) {
                progressState.progress = progress;
                progressState.resid = resid;
                progressState.varArg = va;
            }

            List<ProgressListener> registered = sProgressListeners.get(progressRecord);
            progressListeners = registered == null ? null : new ArrayList<>(registered);
        }

        // Snapshot iteration: a listener is allowed to add/remove listeners or
        // remove itself (ProgressKeeper.waitUntilDone does exactly that).
        if (taskCountListeners != null) {
            for (TaskCountListener listener : taskCountListeners) {
                listener.onUpdateTaskCount(taskCount);
            }
        }
        if (progressListeners != null) {
            for (ProgressListener listener : progressListeners) {
                if (shouldCallStarted) listener.onProgressStarted();
                else if (shouldCallEnded) listener.onProgressEnded();
                else listener.onProgressUpdated(progress, resid, va);
            }
        }
    }

    public static void addListener(String progressRecord, ProgressListener listener) {
        final int progress;
        final int resid;
        final Object[] va;
        synchronized (ProgressKeeper.class) {
            ProgressState state = sProgressStates.get(progressRecord);
            if (state == null) {
                progress = -1;
                resid = -1;
                va = null;
            } else {
                progress = state.progress;
                resid = state.resid;
                va = state.varArg;
            }
            List<ProgressListener> listenerList = sProgressListeners.get(progressRecord);
            if (listenerList == null) {
                listenerList = new ArrayList<>();
                sProgressListeners.put(progressRecord, listenerList);
            }
            listenerList.add(listener);
        }

        if (resid != -1 || progress != -1) {
            listener.onProgressStarted();
            listener.onProgressUpdated(progress, resid, va);
        } else {
            listener.onProgressEnded();
        }
    }

    public static void removeListener(String progressRecord, ProgressListener listener) {
        synchronized (ProgressKeeper.class) {
            List<ProgressListener> listenerList = sProgressListeners.get(progressRecord);
            if (listenerList != null) listenerList.remove(listener);
        }
    }

    public static void addTaskCountListener(TaskCountListener listener) {
        addTaskCountListener(listener, true);
    }

    public static void addTaskCountListener(TaskCountListener listener, boolean runUpdate) {
        final int taskCount;
        synchronized (ProgressKeeper.class) {
            taskCount = sProgressStates.size();
            if (!sTaskCountListeners.contains(listener)) sTaskCountListeners.add(listener);
        }
        if (runUpdate) listener.onUpdateTaskCount(taskCount);
    }

    public static void removeTaskCountListener(TaskCountListener listener) {
        synchronized (ProgressKeeper.class) {
            sTaskCountListeners.remove(listener);
        }
    }

    /**
     * Waits until all tasks are done and runs the runnable, or if there were no pending process remaining
     * The runnable runs from the thread that updated the task count last, and it might be the UI thread,
     * so don't put long running processes in it
     * @param runnable the runnable to run when no tasks are remaining
     */
    public static void waitUntilDone(final Runnable runnable) {
        // If we do it the other way the listener would be removed before it was added, which will cause a listener object leak
        if(getTaskCount() == 0) {
            runnable.run();
            return;
        }
        TaskCountListener listener = new TaskCountListener() {
            @Override
            public void onUpdateTaskCount(int taskCount) {
                if(taskCount == 0) {
                    runnable.run();
                    removeTaskCountListener(this);
                }
            }
        };
        addTaskCountListener(listener);
    }

    public static int getTaskCount() {
        synchronized (ProgressKeeper.class) {
            return sProgressStates.size();
        }
    }

    public static boolean hasOngoingTasks() {
        return getTaskCount() > 0;
    }

    /** Read-only snapshot of every currently tracked record key (system notification layer). */
    public static java.util.Set<String> getActiveRecords() {
        synchronized (ProgressKeeper.class) {
            return new java.util.HashSet<>(sProgressStates.keySet());
        }
    }

    /**
     * The last percentage a record reported, without handing out the state object.
     * The notification heartbeat reads this instead of relying on being called:
     * the number is always available even if the events that produced it were
     * coalesced away while the app sat in the background.
     *
     * @return 0..100, or -1 when the record is unknown/finished
     */
    public static int peekProgress(String progressRecord) {
        synchronized (ProgressKeeper.class) {
            ProgressState state = sProgressStates.get(progressRecord);
            if (state == null) return -1;
            return state.progress;
        }
    }

    /** Resource id behind the record's current status line, or -1. */
    public static int peekResid(String progressRecord) {
        synchronized (ProgressKeeper.class) {
            ProgressState state = sProgressStates.get(progressRecord);
            return state == null ? -1 : state.resid;
        }
    }

    /** Whether the record's last state still carries moving byte figures. */
    public static boolean peekHasLiveBytePayload(String progressRecord) {
        synchronized (ProgressKeeper.class) {
            ProgressState state = sProgressStates.get(progressRecord);
            return state != null && state.hasLiveBytePayload();
        }
    }

    /** Formatting arguments for the record's status line, or null. */
    public static Object[] peekVarArgs(String progressRecord) {
        synchronized (ProgressKeeper.class) {
            ProgressState state = sProgressStates.get(progressRecord);
            return state == null ? null : state.varArg;
        }
    }

    /** Read-only copy of a record's last submitted state; null when unknown/finished. */
    public static ProgressState getProgressState(String progressRecord) {
        synchronized (ProgressKeeper.class) {
            ProgressState state = sProgressStates.get(progressRecord);
            if (state == null) return null;
            ProgressState copy = new ProgressState();
            copy.progress = state.progress;
            copy.resid = state.resid;
            copy.varArg = state.varArg;
            return copy;
        }
    }
}
