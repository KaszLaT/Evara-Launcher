package net.kdt.pojavlaunch.tutorial;

import android.app.Activity;

import androidx.annotation.Nullable;

/**
 * V3-era Home tutorial sequence, retired in Evara V4.
 *
 * <p>The V4 home screen is a static measured canvas without the old carousel
 * drag targets ({@code lh_library}, {@code lh_player}, ...), so the auto-start
 * flow is intentionally a no-op. The interactive tutorial engine and overlay
 * classes remain in the tree for the account-creation screens; they simply
 * never auto-start on Home.</p>
 */
public final class HomeTutorial {

    private HomeTutorial() { }

    public static final String PREFS_KEY = "tutorial.home.completed";
    public static final String ID        = "home";

    /** Never auto-starts on the V4 home screen. */
    public static boolean maybeStart(@Nullable Activity activity) {
        return false;
    }
}
