package net.kdt.pojavlaunch.services;

import android.content.Context;

import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.progresskeeper.TaskCountListener;

public class ProgressServiceKeeper implements TaskCountListener {
    private final Context context;
    public ProgressServiceKeeper(Context ctx) {
        this.context = ctx;
    }

    @Override
    public void onUpdateTaskCount(int taskCount) {
        if (taskCount <= 0) return;
        // Task-count callbacks fire on download worker threads, while the
        // ProgressKeeper monitor is held. Starting a foreground service there
        // can block on binder/AMS and, on OEM builds, stall the UI thread that
        // is waiting for the same monitor — the "download start freeze".
        // Hand the start to the main queue outside that critical section.
        Tools.MAIN_HANDLER.post(() -> {
            try {
                ProgressService.startService(context);
            } catch (Throwable ignored) {
                // A refused foreground-service start must never break the download.
            }
        });
    }
}
