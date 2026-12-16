package net.kdt.pojavlaunch;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Copies the renderer's AperturePerf lines out of the launcher's logcat pump
 * into Download/AperturePerf.txt, with the active Minecraft options in a header.
 *
 * The game's real log lives under Android/data/com.evara.launcher/files, which
 * no file manager or adb-less shell can read on Android 14. MediaStore Downloads
 * is the one shared location the launcher can write without any new permission
 * and every file manager can open. Nothing here changes gameplay or the UI: the
 * pump still feeds Logger.appendToLog exactly as before, and this only observes
 * the chunks that pass through it.
 */
public final class AperturePerfExport {
    private static final String FILE_NAME = "AperturePerf.txt";
    private static final String MIME_TYPE = "text/plain";
    private static final String PERF_MARKER = "AperturePerf:";
    private static final int MAX_PENDING_CHARS = 8192;

    private static final StringBuilder pending = new StringBuilder();

    private static Context appContext;
    private static Uri fileUri;
    private static OutputStream stream;
    private static boolean headerWritten;
    private static boolean failed;

    private AperturePerfExport() {}

    /** Called once per launch, before the logcat pump starts. */
    public static synchronized void init(Context context) {
        if (context == null) return;
        appContext = context.getApplicationContext();
        fileUri = null;
        closeQuietly();
        headerWritten = false;
        failed = false;
        pending.setLength(0);
    }

    /** Observe one chunk of logcat output. Only complete AperturePerf lines are kept. */
    public static synchronized void accept(String chunk) {
        if (appContext == null || chunk == null || chunk.isEmpty()) return;
        pending.append(chunk);
        int newline;
        while ((newline = pending.indexOf("\n")) >= 0) {
            String line = pending.substring(0, newline);
            pending.delete(0, newline + 1);
            if (line.contains(PERF_MARKER)) appendLine(line.trim());
        }
        // A chunk can end in the middle of a line, but never keep an unbounded tail.
        if (pending.length() > MAX_PENDING_CHARS) {
            pending.delete(0, pending.length() - MAX_PENDING_CHARS / 2);
        }
    }

    private static void appendLine(String line) {
        try {
            if (failed) return;
            if (!headerWritten) {
                if (!openStream()) return;
                writeHeader();
                headerWritten = true;
            }
            if (stream == null) return;
            stream.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            stream.flush();
        } catch (Throwable t) {
            failed = true;
            closeQuietly();
        }
    }

    private static boolean openStream() {
        try {
            ContentResolver cr = appContext.getContentResolver();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                if (fileUri == null) fileUri = findOrCreateDownload(cr);
                if (fileUri == null) {
                    failed = true;
                    return false;
                }
                try {
                    stream = cr.openOutputStream(fileUri, "wt");
                } catch (Throwable ignored) {
                    stream = cr.openOutputStream(fileUri, "w");
                }
            } else {
                File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                if (!dir.exists()) dir.mkdirs();
                stream = new FileOutputStream(new File(dir, FILE_NAME), false);
            }
            return stream != null;
        } catch (Throwable t) {
            failed = true;
            closeQuietly();
            return false;
        }
    }

    private static Uri findOrCreateDownload(ContentResolver cr) {
        Uri collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        String[] projection = { MediaStore.Downloads._ID };
        // Match by name only: a provider may store a different MIME type on a
        // later run, and a second entry would make the exporter write to
        // AperturePerf(1).txt instead of replacing the file the user opens.
        String selection = MediaStore.Downloads.DISPLAY_NAME + "=?";
        String[] args = { FILE_NAME };
        try (Cursor cursor = cr.query(collection, projection, selection, args, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                long id = cursor.getLong(0);
                return ContentUris.withAppendedId(collection, id);
            }
        } catch (Throwable ignored) {
        }
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, FILE_NAME);
        values.put(MediaStore.Downloads.MIME_TYPE, MIME_TYPE);
        values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
        values.put(MediaStore.Downloads.IS_PENDING, 0);
        try {
            return cr.insert(collection, values);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void writeHeader() throws Exception {
        StringBuilder header = new StringBuilder();
        String when = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
        header.append("# Aperture perf export ").append(when).append('\n');
        header.append("# renderer=Aperture-evara\n");
        header.append("# device=").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" Android ").append(Build.VERSION.RELEASE).append('\n');
        header.append("# options:\n");
        File options = null;
        if (Tools.DIR_GAME_NEW != null) options = new File(Tools.DIR_GAME_NEW, "options.txt");
        if (options == null || !options.isFile()) {
            if (Tools.DIR_GAME_HOME != null) options = new File(Tools.DIR_GAME_HOME + "/.minecraft/options.txt");
        }
        if (options != null && options.isFile()) {
            String[] wanted = {
                    "renderDistance", "simulationDistance", "graphicsMode", "textureFiltering",
                    "maxFps", "vsync", "particles", "clouds", "guiScale", "entityShadows",
                    "ao", "renderClouds", "biomeBlendRadius", "mipmapLevels", "enableVsync",
                    "fullscreen", "resolution"
            };
            java.util.HashSet<String> wantedSet = new java.util.HashSet<>(java.util.Arrays.asList(wanted));
            try (java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(new java.io.FileInputStream(options), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    int colon = line.indexOf(':');
                    if (colon <= 0) continue;
                    String key = line.substring(0, colon).trim();
                    if (wantedSet.contains(key)) {
                        header.append("# ").append(key).append('=').append(line.substring(colon + 1).trim()).append('\n');
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        header.append("# ------------------------------------------------------------\n");
        stream.write(header.toString().getBytes(StandardCharsets.UTF_8));
        stream.flush();
    }

    private static void closeQuietly() {
        if (stream != null) {
            try { stream.close(); } catch (Throwable ignored) {}
            stream = null;
        }
    }
}
