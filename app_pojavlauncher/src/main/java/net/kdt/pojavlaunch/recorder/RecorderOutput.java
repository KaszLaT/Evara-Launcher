package net.kdt.pojavlaunch.recorder;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Publishes a finished recorder temp file into shared storage.
 *
 * <p>Android 10+ goes straight into {@code Movies/Evara} through MediaStore
 * (no permission needed for our own videos). Older releases use the public
 * Movies directory (the launcher already holds WRITE_EXTERNAL_STORAGE there)
 * and fall back to the app's external Movies folder if that directory cannot
 * be written. The temp file is always deleted afterwards; a failed publish is
 * reported as an error so the UI never claims a clip was saved when it was not.
 */
final class RecorderOutput {
    private static final String TAG = "EvaraRecorder";
    private static final String ALBUM = "Evara";
    private static final String MIME_TYPE = "video/mp4";

    private RecorderOutput() {}

    static String publish(Context appContext, File tempFile) throws IOException {
        if (tempFile == null || !tempFile.isFile() || tempFile.length() < 512L) {
            throw new IOException("The recording produced no video data");
        }
        String baseName = buildBaseName(tempFile);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    return publishToMediaStore(appContext, tempFile, baseName);
                } catch (Throwable t) {
                    Log.w(TAG, "MediaStore publish failed, falling back to app Movies folder", t);
                }
            }
            try {
                return publishToPublicMovies(appContext, tempFile, baseName);
            } catch (Throwable t) {
                Log.w(TAG, "Public Movies publish failed, falling back to app Movies folder", t);
            }
            return publishToAppMovies(appContext, tempFile, baseName);
        } finally {
            try {
                if (tempFile.exists()) tempFile.delete();
            } catch (Throwable ignored) {
            }
        }
    }

    private static String buildBaseName(File tempFile) {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        File dir = tempFile != null ? tempFile.getParentFile() : null;
        String candidate = "Evara-" + stamp + ".mp4";
        if (dir != null) {
            int suffix = 2;
            while (new File(dir, candidate).exists() && suffix < 1000) {
                candidate = "Evara-" + stamp + "-" + suffix + ".mp4";
                suffix++;
            }
        }
        return candidate;
    }

    private static String publishToMediaStore(Context ctx, File tempFile, String baseName)
            throws IOException {
        ContentResolver cr = ctx.getContentResolver();
        Uri collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        ContentValues values = new ContentValues();
        values.put(MediaStore.Video.Media.DISPLAY_NAME, baseName);
        values.put(MediaStore.Video.Media.MIME_TYPE, MIME_TYPE);
        values.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/" + ALBUM);
        values.put(MediaStore.Video.Media.IS_PENDING, 1);
        values.put(MediaStore.Video.Media.DATE_TAKEN, System.currentTimeMillis());
        Uri uri = null;
        boolean ok = false;
        try {
            uri = cr.insert(collection, values);
            if (uri == null) throw new IOException("MediaStore refused the recording");
            try (InputStream in = new FileInputStream(tempFile);
                 OutputStream out = cr.openOutputStream(uri, "w")) {
                if (out == null) throw new IOException("MediaStore output stream unavailable");
                copy(in, out);
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.Video.Media.IS_PENDING, 0);
            if (cr.update(uri, done, null, null) <= 0) {
                throw new IOException("MediaStore could not publish the recording");
            }
            ok = true;
            return "Movies/" + ALBUM + "/" + baseName;
        } finally {
            if (!ok && uri != null) {
                try {
                    cr.delete(uri, null, null);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String publishToPublicMovies(Context ctx, File tempFile, String baseName) throws IOException {
        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), ALBUM);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("Cannot create Movies/" + ALBUM);
        }
        File dest = uniqueFile(dir, baseName);
        try (InputStream in = new FileInputStream(tempFile);
             OutputStream out = new FileOutputStream(dest)) {
            copy(in, out);
        }
        scan(ctx, dest);
        return "Movies/" + ALBUM + "/" + dest.getName();
    }

    private static String publishToAppMovies(Context ctx, File tempFile, String baseName) throws IOException {
        File dir = ctx.getExternalFilesDir(Environment.DIRECTORY_MOVIES);
        if (dir == null) dir = new File(ctx.getFilesDir(), "recordings");
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("Cannot create recordings folder");
        File dest = uniqueFile(dir, baseName);
        try (InputStream in = new FileInputStream(tempFile);
             OutputStream out = new FileOutputStream(dest)) {
            copy(in, out);
        }
        scan(ctx, dest);
        return dest.getAbsolutePath();
    }

    private static File uniqueFile(File dir, String baseName) {
        File dest = new File(dir, baseName);
        if (!dest.exists()) return dest;
        int dot = baseName.lastIndexOf('.');
        String stem = dot > 0 ? baseName.substring(0, dot) : baseName;
        String ext = dot > 0 ? baseName.substring(dot) : "";
        for (int i = 2; i < 1000; i++) {
            File candidate = new File(dir, stem + "-" + i + ext);
            if (!candidate.exists()) return candidate;
        }
        return new File(dir, stem + "-" + System.currentTimeMillis() + ext);
    }

    private static void scan(Context ctx, File file) {
        try {
            MediaScannerConnection.scanFile(ctx.getApplicationContext(),
                    new String[]{file.getAbsolutePath()}, new String[]{MIME_TYPE}, null);
        } catch (Throwable ignored) {
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[128 * 1024];
        int n;
        while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
        out.flush();
    }
}
