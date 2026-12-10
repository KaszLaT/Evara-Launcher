package net.kdt.pojavlaunch;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import androidx.annotation.NonNull;

/**
 * The launcher's remaining public links.
 *
 * <p>Third-party Discord and website entry points were intentionally removed
 * from the UI. The About page points at the upstream open-source project; the
 * home cluster keeps the Evara channel. {@link #open} tries the native app
 * first and falls back to the browser.</p>
 */
public final class CsLinks {

    /** Evara's own channel, used by the home brand cluster. */
    public static final String YOUTUBE = "https://youtube.com/@craft-studio-official";
    /** Upstream lineage: the open-source project Evara is built on. */
    public static final String GITHUB = "https://github.com/PojavLauncherTeam/PojavLauncher";

    private CsLinks() {}

    public static void open(@NonNull Context ctx, @NonNull String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(ctx, "No app can open this link", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(ctx, "Could not open link", Toast.LENGTH_SHORT).show();
        }
    }
}
