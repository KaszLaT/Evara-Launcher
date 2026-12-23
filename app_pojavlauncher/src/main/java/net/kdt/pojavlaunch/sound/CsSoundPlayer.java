package net.kdt.pojavlaunch.sound;

import android.content.Context;
import android.content.res.Resources;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.os.SystemClock;
import android.util.Log;

import net.kdt.pojavlaunch.R;

/**
 * Evara sound system.
 *
 * <p>One shared {@link SoundPool} for short UI sounds: the welcome chime and
 * the main-menu button click. Sounds live in {@code res/raw/}; the pool is
 * built lazily on first use and never touched on the render path.
 *
 * <p>Rules kept from the codebase: no work on the game path, everything
 * wrapped so a broken OEM audio stack cannot take the UI down, click cues are
 * throttled and stop their own previous stream so they never stack, and the
 * pool is released with the launcher activity.
 */
public final class CsSoundPlayer {
    private static final String TAG = "CsSound";

    /** Raw resource name the welcome popup plays. Drop the file at res/raw/cs_plus_welcome.* */
    private static final String WELCOME_SOUND_NAME = "cs_plus_welcome";
    private static final long CLICK_MIN_INTERVAL_MS = 80L;
    private static final float CLICK_VOLUME = 1f;

    private static SoundPool sPool;
    private static Integer sWelcomeId;

    private static Integer sClickSampleId;
    private static boolean sClickReady;
    private static boolean sClickPending;
    private static int sClickStreamId;
    private static long sLastClickAt;

    private CsSoundPlayer() { /* no instances */ }

    /** Play the Evara welcome chime, if the sound file is bundled. */
    public static void playWelcome(Context ctx) {
        try {
            int id = welcomeId(ctx);
            if (id <= 0) return;
            SoundPool pool = pool();
            if (pool == null) return;
            pool.play(id, 0.9f, 0.9f, 1, 0, 1f);
        } catch (Throwable t) {
            Log.i(TAG, "welcome sound unavailable (" + t.getClass().getSimpleName() + ")");
        }
    }

    /** Warm the click sample before the first tap so feedback is instant. */
    public static void preloadClick(Context ctx) {
        if (ctx == null) return;
        try {
            Context app = ctx.getApplicationContext();
            if (app == null) app = ctx;
            synchronized (CsSoundPlayer.class) {
                SoundPool pool = pool();
                if (pool == null) return;
                ensureClickLoadedLocked(app, pool);
            }
        } catch (Throwable t) {
            Log.i(TAG, "click preload unavailable (" + t.getClass().getSimpleName() + ")");
        }
    }

    /**
     * Play the main-menu click cue. Only wire this to actual button/option
     * click callbacks; never to rendering, loading, popups, dialogs or lists.
     */
    public static void playClick(Context ctx) {
        if (ctx == null) return;
        try {
            Context app = ctx.getApplicationContext();
            if (app == null) app = ctx;
            synchronized (CsSoundPlayer.class) {
                long now = SystemClock.elapsedRealtime();
                if (sLastClickAt != 0L && now - sLastClickAt < CLICK_MIN_INTERVAL_MS) return;
                sLastClickAt = now;

                SoundPool pool = pool();
                if (pool == null) return;

                ensureClickLoadedLocked(app, pool);
                if (sClickSampleId == null || sClickSampleId <= 0) return;

                if (sClickReady) {
                    playClickSampleLocked();
                } else {
                    // First tap arrived while the sample was still decoding:
                    // remember one pending cue and let the load listener play it.
                    sClickPending = true;
                }
            }
        } catch (Throwable t) {
            Log.i(TAG, "click sound unavailable (" + t.getClass().getSimpleName() + ")");
        }
    }

    private static void ensureClickLoadedLocked(Context app, SoundPool pool) {
        if (sClickSampleId != null) return;
        try {
            sClickPending = false;
            sClickReady = false;
            sClickSampleId = pool.load(app, R.raw.clickbutton, 1);
        } catch (Throwable t) {
            sClickSampleId = 0;
            Log.i(TAG, "click sound unavailable (" + t.getClass().getSimpleName() + ")");
        }
    }

    /** Stops a click cue that is still ringing (e.g. when leaving the launcher). */
    public static synchronized void stopClick() {
        if (sPool != null && sClickStreamId != 0) {
            try { sPool.stop(sClickStreamId); } catch (Throwable ignored) {}
        }
        sClickStreamId = 0;
        sClickPending = false;
    }

    private static void playClickSampleLocked() {
        SoundPool pool = sPool;
        Integer id = sClickSampleId;
        if (pool == null || id == null || id <= 0) return;
        if (sClickStreamId != 0) {
            try { pool.stop(sClickStreamId); } catch (Throwable ignored) {}
            sClickStreamId = 0;
        }
        try {
            sClickStreamId = pool.play(id, CLICK_VOLUME, CLICK_VOLUME, 2, 0, 1f);
        } catch (Throwable t) {
            sClickStreamId = 0;
        }
    }

    /** Registers the welcome sound once; resolves to 0 when the file is not bundled yet. */
    private static synchronized int welcomeId(Context ctx) {
        if (sWelcomeId != null) return sWelcomeId;
        sWelcomeId = 0;
        try {
            Resources res = ctx.getResources();
            int raw = res.getIdentifier(WELCOME_SOUND_NAME, "raw", ctx.getPackageName());
            if (raw == 0) {
                Log.i(TAG, "welcome sound not bundled yet — add res/raw/" + WELCOME_SOUND_NAME);
                return 0;
            }
            SoundPool pool = pool();
            if (pool != null) sWelcomeId = pool.load(ctx, raw, 1);
        } catch (Throwable ignored) {
            sWelcomeId = 0;
        }
        return sWelcomeId;
    }

    private static synchronized SoundPool pool() {
        if (sPool != null) return sPool;
        try {
            AudioAttributes attrs = new AudioAttributes.Builder()
                    // USAGE_GAME routes to the media stream, so the click is audible
                    // whenever launcher BGM/video audio is audible (system/touch volume
                    // can be muted independently on many phones).
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
            SoundPool created = new SoundPool.Builder()
                    .setMaxStreams(4)
                    .setAudioAttributes(attrs)
                    .build();
            created.setOnLoadCompleteListener((soundPool, sampleId, status) -> {
                synchronized (CsSoundPlayer.class) {
                    if (sPool != soundPool) return;
                    if (sClickSampleId == null || sClickSampleId != sampleId) return;
                    if (status == 0) {
                        sClickReady = true;
                        if (sClickPending) {
                            sClickPending = false;
                            playClickSampleLocked();
                        }
                    } else {
                        sClickReady = false;
                        sClickPending = false;
                        sClickSampleId = null;
                    }
                }
            });
            sPool = created;
        } catch (Throwable t) {
            Log.w(TAG, "SoundPool unavailable", t);
            return null;
        }
        return sPool;
    }

    /** Release the pool (activity teardown / low memory). Safe to call any time. */
    public static synchronized void release() {
        if (sPool != null) {
            try { sPool.release(); } catch (Throwable ignored) {}
            sPool = null;
        }
        sWelcomeId = null;
        sClickSampleId = null;
        sClickReady = false;
        sClickPending = false;
        sClickStreamId = 0;
        sLastClickAt = 0L;
    }
}
