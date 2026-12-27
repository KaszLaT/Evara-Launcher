package net.kdt.pojavlaunch;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import androidx.annotation.NonNull;

/**
 * The launcher's public links.
 *
 * <p>Every link points at the Evara project. Third-party community and
 * commercial entry points are intentionally not part of the launcher.</p>
 */
public final class CsLinks {

    /** Official Evara source, releases and issue tracker. */
    public static final String GITHUB = "https://github.com/KaszLaT/Evara-Launcher";
    /** Official Evara community Discord invite. */
    public static final String DISCORD = "https://discord.gg/ufQ8uysRBU";
    /** Official Evara website. */
    public static final String WEBSITE = "https://official.evaralauncher.workers.dev/";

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
