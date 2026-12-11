package net.kdt.pojavlaunch.remote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import net.kdt.pojavlaunch.BuildConfig;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Update checks against the official Evara GitHub repository.
 *
 * <p>This replaces the old remote admin panel. Nothing in the launcher can be
 * silently changed or force-updated from a third-party backend: the only
 * update source is the public GitHub release page owned by the project.</p>
 */
public final class EvaraUpdates {

    private static final String API_URL =
            "https://api.github.com/repos/KaszLaT/Evara-Launcher/releases/latest";
    private static final String RELEASES_URL =
            "https://github.com/KaszLaT/Evara-Launcher/releases/latest";
    private static final int TIMEOUT_MS = 12000;
    private static final int MAX_BYTES = 512 * 1024;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private EvaraUpdates() {}

    /** Check the latest GitHub release and tell the user what is available. */
    public static void checkForUpdateManual(Activity act) {
        if (act == null || act.isFinishing()) return;
        Toast.makeText(act, "Checking for updates…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                JSONObject release = fetchLatestRelease();
                String tag = release.optString("tag_name", "").trim();
                String body = release.optString("body", "").trim();
                String page = release.optString("html_url", RELEASES_URL);
                String apkUrl = findApkAsset(release);
                if (apkUrl.isEmpty()) apkUrl = page;

                if (tag.isEmpty()) throw new IllegalStateException("Missing release tag");

                if (!isNewerVersion(tag, BuildConfig.VERSION_NAME)) {
                    MAIN.post(() -> toast(act, "Evara is up to date — " + BuildConfig.VERSION_NAME));
                    return;
                }

                final String fTag = tag;
                final String fBody = trim(body, 1600);
                final String fUrl = apkUrl;
                final String fPage = page;
                MAIN.post(() -> showUpdateDialog(act, fTag, fBody, fUrl, fPage));
            } catch (Throwable t) {
                MAIN.post(() -> showError(act, t));
            }
        }, "EvaraUpdateCheck").start();
    }

    private static JSONObject fetchLatestRelease() throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(API_URL).openConnection();
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setUseCaches(false);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", "Evara-Launcher");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IllegalStateException("GitHub returned HTTP " + code);
            }
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int total = 0, n;
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > MAX_BYTES) throw new IllegalStateException("Release response too large");
                    out.write(buf, 0, n);
                }
                return new JSONObject(out.toString("UTF-8"));
            }
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String findApkAsset(JSONObject release) {
        JSONArray assets = release.optJSONArray("assets");
        if (assets == null) return "";
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) continue;
            String name = asset.optString("name", "");
            String url = asset.optString("browser_download_url", "");
            if (name.toLowerCase().endsWith(".apk") && !url.isEmpty()) return url;
        }
        return "";
    }

    private static void showUpdateDialog(Activity act, String tag, String body,
                                         String downloadUrl, String pageUrl) {
        if (act.isFinishing()) return;
        String message = "Evara " + tag + " is available.\n\n"
                + (body.isEmpty() ? "Performance, stability and launcher fixes." : body);
        new AlertDialog.Builder(act)
                .setTitle("Update available")
                .setMessage(message)
                .setPositiveButton("Download", (d, w) -> open(act, downloadUrl))
                .setNeutralButton("Release page", (d, w) -> open(act, pageUrl))
                .setNegativeButton("Later", null)
                .show();
    }

    private static void showError(Activity act, Throwable t) {
        if (act.isFinishing()) return;
        new AlertDialog.Builder(act)
                .setTitle("Could not check for updates")
                .setMessage("The GitHub release check failed. You can still open the official release page and download the latest APK manually.\n\n"
                        + (t.getMessage() == null ? "" : t.getMessage()))
                .setPositiveButton("Open releases", (d, w) -> open(act, RELEASES_URL))
                .setNegativeButton("Close", null)
                .show();
    }

    private static void open(Activity act, String url) {
        try {
            act.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable t) {
            Toast.makeText(act, "Could not open the release page", Toast.LENGTH_SHORT).show();
        }
    }

    private static void toast(Activity act, String text) {
        if (act.isFinishing()) return;
        Toast.makeText(act, text, Toast.LENGTH_SHORT).show();
    }

    private static String trim(String value, int max) {
        if (value == null) return "";
        String v = value.trim();
        return v.length() <= max ? v : v.substring(0, max) + "…";
    }

    /** Compares dotted versions such as v2.0.1 and 2.0.2. */
    static boolean isNewerVersion(String remote, String local) {
        if (remote == null || local == null) return false;
        String r = remote.trim().replaceAll("(?i)^v", "").trim();
        String l = local.trim().replaceAll("(?i)^v", "").trim();
        if (r.isEmpty() || l.isEmpty() || r.equalsIgnoreCase(l)) return false;
        try {
            String[] rParts = r.split("[^0-9]+");
            String[] lParts = l.split("[^0-9]+");
            int maxLen = Math.max(rParts.length, lParts.length);
            for (int i = 0; i < maxLen; i++) {
                int rVal = (i < rParts.length && !rParts[i].isEmpty()) ? Integer.parseInt(rParts[i]) : 0;
                int lVal = (i < lParts.length && !lParts[i].isEmpty()) ? Integer.parseInt(lParts[i]) : 0;
                if (rVal > lVal) return true;
                if (rVal < lVal) return false;
            }
            return false;
        } catch (Throwable t) {
            return !r.equalsIgnoreCase(l);
        }
    }
}
