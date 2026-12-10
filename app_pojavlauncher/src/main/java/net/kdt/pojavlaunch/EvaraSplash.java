package net.kdt.pojavlaunch;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.view.View;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.TextView;

import net.kdt.pojavlaunch.utils.animation.MotionSpeed;

/**
 * Evara cold-start title card.
 *
 * <p>Plays once when the launcher process is created: the silver plate and
 * monogram settle in with a short overshoot, the wordmark tracks open, a
 * graphite hairline fills, then the whole card dissolves into the home
 * dashboard. It is intentionally short, decorative and non-blocking — the
 * home fragment is already loading underneath.</p>
 *
 * <p>Warm resumes never replay it, shortcut launches skip it, and the
 * "Animations: off" preference bypasses it completely.</p>
 */
public final class EvaraSplash {

    private EvaraSplash() { }

    /**
     * Starts the title card if it is present and animations are enabled.
     *
     * @return {@code true} when the splash was shown (callers use this to
     *         suppress the tiny "welcome back" chip on the same cold start).
     */
    public static boolean play(Activity activity) {
        if (activity == null || activity.isFinishing()) return false;
        final View overlay = activity.findViewById(R.id.evara_splash);
        if (overlay == null) return false;

        if (!MotionSpeed.isEnabled()) {
            overlay.setVisibility(View.GONE);
            return false;
        }

        final View halo = overlay.findViewById(R.id.splash_halo);
        final View ring = overlay.findViewById(R.id.splash_ring);
        final View plate = overlay.findViewById(R.id.splash_plate);
        final TextView wordmark = overlay.findViewById(R.id.splash_wordmark);
        final View subtitle = overlay.findViewById(R.id.splash_subtitle);
        final View track = overlay.findViewById(R.id.splash_progress_track);
        final View fill = overlay.findViewById(R.id.splash_progress_fill);
        final View status = overlay.findViewById(R.id.splash_status);
        final TextView version = overlay.findViewById(R.id.splash_version);

        if (version != null) {
            version.setText("EVARA LAUNCHER  ·  " + BuildConfig.VERSION_NAME);
        }

        overlay.setVisibility(View.VISIBLE);
        overlay.setAlpha(1f);
        overlay.setClickable(true);

        final float d = activity.getResources().getDisplayMetrics().density;
        prime(halo, 0f, 0.86f, 0f);
        prime(ring, 0.55f, 0.62f, 0f);
        prime(plate, 0f, 0.72f, 16f * d);
        prime(wordmark, 0f, 1f, 14f * d);
        prime(subtitle, 0f, 1f, 10f * d);
        if (track != null) track.setAlpha(0f);
        if (fill != null) {
            fill.setPivotX(0f);
            fill.setScaleX(0f);
        }
        prime(status, 0f, 1f, 8f * d);

        overlay.post(() -> {
            if (overlay.getWindowToken() == null) return;

            // Ambient halo + monogram plate.
            if (halo != null) {
                halo.animate().alpha(1f).scaleX(1f).scaleY(1f)
                        .setDuration(MotionSpeed.scale(720))
                        .setInterpolator(Anime.OUT_EXPO)
                        .start();
            }
            pulseOnce(ring, 40);
            if (plate != null) {
                plate.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                        .setStartDelay(MotionSpeed.scale(70))
                        .setDuration(MotionSpeed.scale(560))
                        .setInterpolator(new OvershootInterpolator(1.35f))
                        .start();
            }

            // Wordmark rises while its tracking opens up.
            if (wordmark != null) {
                wordmark.animate().alpha(1f).translationY(0f)
                        .setStartDelay(MotionSpeed.scale(180))
                        .setDuration(MotionSpeed.scale(620))
                        .setInterpolator(Anime.OUT_EXPO)
                        .start();
                ValueAnimator spacing = ValueAnimator.ofFloat(0.13f, 0.24f);
                spacing.setStartDelay(MotionSpeed.scale(180));
                spacing.setDuration(MotionSpeed.scale(760));
                spacing.setInterpolator(new DecelerateInterpolator(1.4f));
                spacing.addUpdateListener(a -> wordmark.setLetterSpacing((float) a.getAnimatedValue()));
                spacing.start();
            }
            if (subtitle != null) {
                subtitle.animate().alpha(1f).translationY(0f)
                        .setStartDelay(MotionSpeed.scale(320))
                        .setDuration(MotionSpeed.scale(460))
                        .setInterpolator(Anime.OUT_EXPO)
                        .start();
            }

            // Hairline loader: quick in, long confident fill.
            if (track != null) {
                track.animate().alpha(1f)
                        .setStartDelay(MotionSpeed.scale(260))
                        .setDuration(MotionSpeed.scale(280))
                        .start();
            }
            if (fill != null) {
                fill.animate().scaleX(1f)
                        .setStartDelay(MotionSpeed.scale(300))
                        .setDuration(MotionSpeed.scale(940))
                        .setInterpolator(new DecelerateInterpolator(1.5f))
                        .start();
            }
            if (status != null) {
                status.animate().alpha(1f).translationY(0f)
                        .setStartDelay(MotionSpeed.scale(480))
                        .setDuration(MotionSpeed.scale(420))
                        .setInterpolator(Anime.OUT_EXPO)
                        .start();
            }

            overlay.postDelayed(() -> dissolve(activity, overlay), MotionSpeed.scale(1460));
        });

        return true;
    }

    private static void prime(View view, float alpha, float scale, float translationY) {
        if (view == null) return;
        view.animate().cancel();
        view.setAlpha(alpha);
        view.setScaleX(scale);
        view.setScaleY(scale);
        view.setTranslationY(translationY);
    }

    /** One restrained radar pulse behind the monogram plate. */
    private static void pulseOnce(View ring, long delayMs) {
        if (ring == null) return;
        ring.animate().cancel();
        ring.setAlpha(0.5f);
        ring.setScaleX(0.62f);
        ring.setScaleY(0.62f);
        ring.animate().alpha(0f).scaleX(1.5f).scaleY(1.5f)
                .setStartDelay(MotionSpeed.scale(delayMs))
                .setDuration(MotionSpeed.scale(980))
                .setInterpolator(new DecelerateInterpolator(1.2f))
                .start();
    }

    /** Fades the whole card out; the home dashboard is already live underneath. */
    private static void dissolve(Activity activity, View overlay) {
        if (activity == null || activity.isFinishing() || overlay == null) return;
        View column = overlay.findViewById(R.id.splash_column);
        overlay.animate().cancel();
        overlay.animate().alpha(0f)
                .setDuration(MotionSpeed.scale(300))
                .setInterpolator(new AccelerateInterpolator(1.5f))
                .withEndAction(() -> {
                    overlay.setAlpha(1f);
                    overlay.setVisibility(View.GONE);
                })
                .start();
        if (column != null) {
            column.animate().alpha(0f).scaleX(1.015f).scaleY(1.015f)
                    .setDuration(MotionSpeed.scale(300))
                    .setInterpolator(new AccelerateInterpolator(1.5f))
                    .start();
        }
    }
}
