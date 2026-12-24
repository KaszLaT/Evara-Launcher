package net.kdt.pojavlaunch.services;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import net.kdt.pojavlaunch.MainActivity;
import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.utils.NotificationUtils;

/**
 * Minimal foreground service that exists only to satisfy Android 10+'s
 * requirement that a {@code mediaProjection}-type foreground service is
 * already running before {@code MediaProjectionManager.getMediaProjection()}
 * starts a projection (needed for playback capture of game audio on Android
 * 10+, and mandatory for apps targeting Android 14+).
 *
 * <p>It runs in the {@code :game} process alongside MainActivity so the start
 * callback fires on the same main thread. It is started only after the user
 * grants screen-capture consent and is stopped as soon as the audio recording
 * session ends. It never requests or creates a projection itself.
 */
public class RecorderProjectionService extends Service {
    private static final String TAG = "EvaraRecorder";

    public interface StartCallback {
        void onStarted(boolean success);
    }

    @Nullable private static StartCallback sStartCallback;
    private static volatile boolean sRunning;

    public static boolean isRunning() {
        return sRunning;
    }

    /**
     * Starts the projection foreground service. The callback is invoked on the
     * main thread once {@code startForeground} has completed (or failed).
     */
    public static boolean start(@NonNull Context context, @Nullable StartCallback callback) {
        sStartCallback = callback;
        try {
            Context app = context.getApplicationContext();
            Intent intent = new Intent(app, RecorderProjectionService.class);
            ContextCompat.startForegroundService(app, intent);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "could not start recorder projection service", t);
            sStartCallback = null;
            return false;
        }
    }

    /** Stops the service and removes its notification; safe to call when not running. */
    public static void stop(@NonNull Context context) {
        sStartCallback = null;
        try {
            Context app = context.getApplicationContext();
            app.stopService(new Intent(app, RecorderProjectionService.class));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Tools.buildNotificationChannel(getApplicationContext());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            Notification notification = buildNotification();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NotificationUtils.NOTIFICATION_ID_RECORDER_SERVICE,
                        notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            } else {
                startForeground(NotificationUtils.NOTIFICATION_ID_RECORDER_SERVICE, notification);
            }
            sRunning = true;
            StartCallback callback = sStartCallback;
            sStartCallback = null;
            if (callback != null) callback.onStarted(true);
        } catch (Throwable t) {
            Log.w(TAG, "could not enter foreground for recorder audio capture", t);
            sRunning = false;
            StartCallback callback = sStartCallback;
            sStartCallback = null;
            if (callback != null) callback.onStarted(false);
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private Notification buildNotification() {
        Intent openIntent = new Intent(this, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, openIntent,
                PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, getString(R.string.notif_channel_id))
                .setContentTitle(getString(R.string.cs_notif_recorder_title))
                .setContentText(getString(R.string.cs_notif_recorder_text))
                .setContentIntent(contentIntent)
                .setSmallIcon(R.drawable.notif_icon)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setColor(0xFFCFC9BE)
                .setOngoing(true)
                .setShowWhen(false)
                .setNotificationSilent()
                .build();
    }

    @Override
    public void onDestroy() {
        sRunning = false;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
