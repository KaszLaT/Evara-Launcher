package net.kdt.pojavlaunch.audio;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaPlayer;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.R;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * Looping background music for the launcher ({@code res/raw/bgmlauncher.mp3}).
 *
 * <p>Plays only while a launcher screen is in the foreground. The pause button in the
 * Home header flips and persists the user's own pause preference; leaving the launcher
 * for the game, another app or external links only suspends playback temporarily.
 */
public final class LauncherMusic {
    private static final String TAG = "LauncherMusic";
    private static final String PREFS = "evara_launcher_music";
    private static final String KEY_USER_PAUSED = "user_paused";
    private static final float BACKGROUND_VOLUME = 0.65f;

    private static volatile LauncherMusic sInstance;

    private final Context mApp;
    private final SharedPreferences mPrefs;
    private final Object mLock = new Object();
    /** Identity set so recreation / duplicate start-stop pairs cannot unbalance a plain counter. */
    private final Set<Object> mStarted = Collections.newSetFromMap(new IdentityHashMap<>());
    private MediaPlayer mPlayer;
    private boolean mUserPaused;

    public static LauncherMusic get(@NonNull Context context) {
        LauncherMusic local = sInstance;
        if (local == null) {
            synchronized (LauncherMusic.class) {
                local = sInstance;
                if (local == null) {
                    local = new LauncherMusic(context.getApplicationContext());
                    sInstance = local;
                }
            }
        }
        return local;
    }

    private LauncherMusic(Context app) {
        mApp = app;
        mPrefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        mUserPaused = mPrefs.getBoolean(KEY_USER_PAUSED, false);
    }

    /** Call from a launcher Activity's onStart(). */
    public void onActivityStarted(@NonNull Object token) {
        boolean hasForeground;
        synchronized (mLock) {
            mStarted.add(token);
            hasForeground = !mStarted.isEmpty();
        }
        if (hasForeground && !isUserPaused()) ensurePlayerPlaying();
    }

    /** Call from a launcher Activity's onStop(). Pauses only when no launcher screen is left. */
    public void onActivityStopped(@NonNull Object token) {
        boolean noneLeft;
        synchronized (mLock) {
            mStarted.remove(token);
            noneLeft = mStarted.isEmpty();
        }
        if (noneLeft) pausePlayer();
    }

    /** Call from an Activity's onDestroy(): releases the player when the launcher is truly closed. */
    public void onActivityDestroyed(@Nullable Activity activity) {
        boolean noneLeft;
        synchronized (mLock) {
            if (activity != null) mStarted.remove(activity);
            noneLeft = mStarted.isEmpty();
        }
        if (noneLeft && (activity == null || activity.isFinishing())) releasePlayer();
    }

    public boolean isUserPaused() {
        synchronized (mLock) {
            return mUserPaused;
        }
    }

    /** Flips the user's pause choice and persists it across launcher starts. */
    public boolean toggleUserPaused() {
        boolean paused;
        boolean hasForeground;
        synchronized (mLock) {
            mUserPaused = !mUserPaused;
            paused = mUserPaused;
            hasForeground = !mStarted.isEmpty();
        }
        mPrefs.edit().putBoolean(KEY_USER_PAUSED, paused).apply();
        if (paused) pausePlayer();
        else if (hasForeground) ensurePlayerPlaying();
        return paused;
    }

    private void ensurePlayerPlaying() {
        synchronized (mLock) {
            if (mUserPaused || mStarted.isEmpty()) return;
            try {
                if (mPlayer == null) {
                    mPlayer = MediaPlayer.create(mApp, R.raw.bgmlauncher);
                    if (mPlayer == null) {
                        Log.w(TAG, "background music resource could not be opened");
                        return;
                    }
                    mPlayer.setLooping(true);
                    mPlayer.setVolume(BACKGROUND_VOLUME, BACKGROUND_VOLUME);
                    mPlayer.setOnErrorListener((mp, what, extra) -> {
                        Log.w(TAG, "background music playback error " + what + "/" + extra);
                        releasePlayerLocked();
                        return true;
                    });
                    mPlayer.start();
                } else if (!mPlayer.isPlaying()) {
                    mPlayer.start();
                }
            } catch (Throwable t) {
                Log.w(TAG, "background music start failed", t);
                releasePlayerLocked();
            }
        }
    }

    private void pausePlayer() {
        synchronized (mLock) {
            if (mPlayer == null) return;
            try {
                if (mPlayer.isPlaying()) mPlayer.pause();
            } catch (Throwable t) {
                Log.w(TAG, "background music pause failed", t);
            }
        }
    }

    private void releasePlayer() {
        synchronized (mLock) {
            releasePlayerLocked();
        }
    }

    private void releasePlayerLocked() {
        if (mPlayer == null) return;
        try {
            mPlayer.stop();
        } catch (Throwable ignored) {}
        try {
            mPlayer.release();
        } catch (Throwable ignored) {}
        mPlayer = null;
    }
}
