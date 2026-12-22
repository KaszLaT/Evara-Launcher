package net.kdt.pojavlaunch;

import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.content.res.Configuration;
import android.graphics.SurfaceTexture;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import net.kdt.pojavlaunch.utils.animation.MotionSpeed;

/**
 * Evara V4 startup intro: plays {@code res/raw/evara_intro.mp4} with sound,
 * centre-cropped to fill the stage, then fades into {@link LauncherActivity}.
 *
 * <p>The film keeps its aspect ratio and is scaled up to fill the screen with a
 * slight extra zoom, so there are no letterbox bars; the overflow is cropped
 * evenly. Skippable at any time (button, back gesture); both natural completion
 * and skipping fade the stage out before the home screen appears, and any
 * playback failure falls straight through.</p>
 */
public class IntroActivity extends BaseActivity implements TextureView.SurfaceTextureListener {

    /** Marks the hand-off to {@link LauncherActivity} so no second splash plays. */
    public static final String EXTRA_FROM_INTRO = "net.kdt.pojavlaunch.extra.FROM_INTRO";

    private TextureView mVideo;
    private View mSkip;
    private MediaPlayer mPlayer;
    private Surface mSurface;
    private boolean mPrepared;
    private boolean mFinished;
    private boolean mLaunched;
    private boolean mPausedByLifecycle;
    private int mVideoWidth;
    private int mVideoHeight;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_evara_intro);

        mVideo = findViewById(R.id.intro_video);
        mSkip = findViewById(R.id.intro_skip);
        mVideo.setSurfaceTextureListener(this);
        mVideo.setAlpha(0f);

        mSkip.setOnClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
            finishWithFade();
        });
        if (MotionSpeed.isEnabled()) {
            mSkip.setAlpha(0f);
            mSkip.animate().alpha(1f).setStartDelay(450).setDuration(260).start();
        }

        // Keep the skip pill clear of display cutouts on landscape phones.
        View root = findViewById(R.id.intro_root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets cut = insets.getInsets(WindowInsetsCompat.Type.displayCutout());
            mSkip.setTranslationX(-cut.right);
            mSkip.setTranslationY(-cut.bottom);
            return insets;
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                finishWithFade();
            }
        });
    }

    // ── TextureView.SurfaceTextureListener ───────────────────────────────

    @Override
    public void onSurfaceTextureAvailable(@NonNull SurfaceTexture surface, int width, int height) {
        if (mFinished) return;
        openPlayer(surface);
    }

    @Override
    public void onSurfaceTextureSizeChanged(@NonNull SurfaceTexture surface, int width, int height) {
        fitVideo();
    }

    @Override
    public boolean onSurfaceTextureDestroyed(@NonNull SurfaceTexture surface) {
        releasePlayer();
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(@NonNull SurfaceTexture surface) {
    }

    // ── Playback ─────────────────────────────────────────────────────────

    private void openPlayer(@NonNull SurfaceTexture texture) {
        releasePlayer();
        AssetFileDescriptor afd = null;
        try {
            afd = getResources().openRawResourceFd(R.raw.evara_intro);
            if (afd == null) {
                openLauncher();
                return;
            }
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build());
            mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            mSurface = new Surface(texture);
            mp.setSurface(mSurface);
            mp.setOnPreparedListener(this::onPrepared);
            mp.setOnCompletionListener(p -> finishWithFade());
            mp.setOnErrorListener((p, what, extra) -> {
                openLauncher();
                return true;
            });
            mPlayer = mp;
            mp.prepareAsync();
        } catch (Throwable t) {
            openLauncher();
        } finally {
            if (afd != null) {
                try {
                    afd.close();
                } catch (Throwable ignored) {}
            }
        }
    }

    private void onPrepared(MediaPlayer mp) {
        if (mFinished || mp != mPlayer) return;
        mPrepared = true;
        mPausedByLifecycle = false;
        mVideoWidth = mp.getVideoWidth();
        mVideoHeight = mp.getVideoHeight();
        fitVideo();
        try {
            mp.start();
        } catch (Throwable t) {
            openLauncher();
            return;
        }
        if (MotionSpeed.isEnabled()) {
            mVideo.animate().alpha(1f).setDuration(280).start();
        } else {
            mVideo.setAlpha(1f);
        }
    }

    /** Size the TextureView to fill the stage edge-to-edge, centre-cropping the film. */
    private void fitVideo() {
        if (mFinished || mVideo == null || mVideoWidth <= 0 || mVideoHeight <= 0) return;
        if (!(mVideo.getParent() instanceof View)) return;
        View parent = (View) mVideo.getParent();
        int availW = parent.getWidth();
        int availH = parent.getHeight();
        if (availW <= 0 || availH <= 0) {
            mVideo.post(this::fitVideo);
            return;
        }
        // Slight extra zoom keeps the picture full-bleed with no letterbox bars.
        float scale = Math.max(availW / (float) mVideoWidth, availH / (float) mVideoHeight) * 1.04f;
        int width = Math.max(1, Math.round(mVideoWidth * scale));
        int height = Math.max(1, Math.round(mVideoHeight * scale));
        if (mVideo.getLayoutParams() != null
                && mVideo.getLayoutParams().width == width
                && mVideo.getLayoutParams().height == height) {
            return;
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(width, height, Gravity.CENTER);
        mVideo.setLayoutParams(lp);
    }

    private void releasePlayer() {
        MediaPlayer mp = mPlayer;
        mPlayer = null;
        mPrepared = false;
        mPausedByLifecycle = false;
        if (mp != null) {
            try { mp.setOnPreparedListener(null); } catch (Throwable ignored) {}
            try { mp.setOnCompletionListener(null); } catch (Throwable ignored) {}
            try { mp.setOnErrorListener(null); } catch (Throwable ignored) {}
            try { mp.stop(); } catch (Throwable ignored) {}
            try { mp.release(); } catch (Throwable ignored) {}
        }
        if (mSurface != null) {
            try { mSurface.release(); } catch (Throwable ignored) {}
            mSurface = null;
        }
    }

    // ── Lifecycle ────────────────────────────────────────────────────────

    @Override
    protected void onResume() {
        super.onResume();
        if (mPausedByLifecycle && mPlayer != null && mPrepared && !mFinished) {
            mPausedByLifecycle = false;
            try {
                mPlayer.start();
            } catch (Throwable ignored) {}
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mPlayer != null && mPrepared && !mFinished) {
            try {
                if (mPlayer.isPlaying()) {
                    mPlayer.pause();
                    mPausedByLifecycle = true;
                }
            } catch (Throwable ignored) {}
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (mVideo != null) mVideo.post(this::fitVideo);
    }

    @Override
    protected void onDestroy() {
        mFinished = true;
        releasePlayer();
        if (mVideo != null) mVideo.setSurfaceTextureListener(null);
        super.onDestroy();
    }

    // ── Hand-off ─────────────────────────────────────────────────────────

    /** Failure / unrecoverable error: go straight to the launcher. */
    private void openLauncher() {
        if (mFinished) return;
        mFinished = true;
        launchLauncher();
    }

    /** Natural end or Skip: dissolve the film before the launcher opens. */
    private void finishWithFade() {
        if (mFinished) return;
        mFinished = true;
        mPausedByLifecycle = false;
        if (mSkip != null) mSkip.animate().cancel();
        if (mSkip != null) mSkip.animate().alpha(0f).setDuration(140).start();
        if (MotionSpeed.isEnabled() && mVideo != null) {
            mVideo.animate().cancel();
            mVideo.animate().alpha(0f).setDuration(240).withEndAction(this::launchLauncher).start();
            // Failsafe: never leave the intro stuck if the animator is interrupted.
            mVideo.postDelayed(this::launchLauncher, 420L);
        } else {
            launchLauncher();
        }
    }

    private void launchLauncher() {
        if (mLaunched || isFinishing() || isDestroyed()) return;
        mLaunched = true;
        startActivity(new Intent(this, LauncherActivity.class)
                .putExtra(EXTRA_FROM_INTRO, true));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }
}
