package net.kdt.pojavlaunch.v3;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Small storage utilities for Evara v3 features. Everything lives under
 * {@code filesDir/evara_v3/} and is written atomically (temp + rename) so the
 * launcher process and the game process never observe a half-written file.
 */
public final class V3Store {
    private static final String TAG = "EvaraV3";
    private static final String ROOT = "evara_v3";

    private V3Store() {}

    public static File root(Context ctx) {
        File dir = new File(ctx.getApplicationContext().getFilesDir(), ROOT);
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static File file(Context ctx, String... parts) {
        File f = root(ctx);
        for (int i = 0; i < parts.length - 1; i++) f = new File(f, parts[i]);
        File out = new File(f, parts.length == 0 ? "" : parts[parts.length - 1]);
        File parent = out.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        return out;
    }

    public static File dir(Context ctx, String... parts) {
        File f = root(ctx);
        for (String p : parts) f = new File(f, p);
        if (!f.exists()) f.mkdirs();
        return f;
    }

    public static String sanitize(String key) {
        if (key == null || key.isEmpty()) return "default";
        String safe = key.replaceAll("[^A-Za-z0-9._-]", "_");
        if (safe.length() > 80) safe = safe.substring(0, 80);
        return safe.isEmpty() ? "default" : safe;
    }

    public static JSONObject readJson(File f) {
        if (f == null || !f.isFile() || f.length() == 0) return new JSONObject();
        try {
            byte[] data = readBytes(f, 8 * 1024 * 1024);
            if (data.length == 0) return new JSONObject();
            return new JSONObject(new String(data, StandardCharsets.UTF_8));
        } catch (Throwable t) {
            Log.w(TAG, "readJson failed: " + f, t);
            return new JSONObject();
        }
    }

    public static JSONArray readArray(File f) {
        if (f == null || !f.isFile() || f.length() == 0) return new JSONArray();
        try {
            byte[] data = readBytes(f, 8 * 1024 * 1024);
            if (data.length == 0) return new JSONArray();
            return new JSONArray(new String(data, StandardCharsets.UTF_8));
        } catch (Throwable t) {
            Log.w(TAG, "readArray failed: " + f, t);
            return new JSONArray();
        }
    }

    public static void writeJson(File f, JSONObject obj) {
        writeText(f, obj == null ? "{}" : obj.toString());
    }

    public static void writeArray(File f, JSONArray arr) {
        writeText(f, arr == null ? "[]" : arr.toString());
    }

    public static synchronized void writeText(File f, String text) {
        if (f == null) return;
        File parent = f.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        File tmp = new File(parent, f.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.flush();
            try { out.getFD().sync(); } catch (Throwable ignored) {}
        } catch (Throwable t) {
            Log.w(TAG, "writeText failed: " + f, t);
            try { tmp.delete(); } catch (Throwable ignored) {}
            return;
        }
        if (!tmp.renameTo(f)) {
            // Some Android filesystems refuse rename over an existing file.
            //noinspection ResultOfMethodCallIgnored
            f.delete();
            if (!tmp.renameTo(f)) {
                try (FileOutputStream out = new FileOutputStream(f)) {
                    out.write(text.getBytes(StandardCharsets.UTF_8));
                } catch (Throwable t) {
                    Log.w(TAG, "writeText fallback failed: " + f, t);
                }
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }
    }

    public static byte[] readBytes(File f, int max) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > max) break;
            }
            return bos.toByteArray();
        }
    }

    /** Last {@code maxChars} characters of a text file, or "" on failure. */
    public static String tail(File f, int maxChars) {
        if (f == null || !f.isFile()) return "";
        try {
            long len = f.length();
            long start = Math.max(0, len - (maxChars * 2L));
            try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r")) {
                raf.seek(start);
                byte[] buf = new byte[(int) Math.min(len - start, maxChars * 4L)];
                int read = raf.read(buf);
                if (read <= 0) return "";
                String s = new String(buf, 0, read, StandardCharsets.UTF_8);
                if (s.length() > maxChars) s = s.substring(s.length() - maxChars);
                return s;
            }
        } catch (Throwable t) {
            return "";
        }
    }

    public static boolean copyFile(File src, File dst) {
        try {
            File parent = dst.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            try (InputStream in = new FileInputStream(src); OutputStream out = new FileOutputStream(dst)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "copy failed " + src + " -> " + dst, t);
            return false;
        }
    }

    public static boolean copyTree(File src, File dst) {
        if (src == null || !src.exists()) return true;
        if (src.isFile()) return copyFile(src, dst);
        if (!dst.exists() && !dst.mkdirs()) return false;
        File[] children = src.listFiles();
        if (children == null) return true;
        boolean ok = true;
        for (File c : children) ok &= copyTree(c, new File(dst, c.getName()));
        return ok;
    }

    public static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) for (File c : children) deleteTree(c);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    public static void clearDirContents(File dir) {
        if (dir == null || !dir.isDirectory()) return;
        File[] children = dir.listFiles();
        if (children != null) for (File c : children) deleteTree(c);
    }

    public static long dirSize(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        long total = 0;
        File[] children = f.listFiles();
        if (children != null) for (File c : children) total += dirSize(c);
        return total;
    }

    public static String humanSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        return String.format(java.util.Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }
}
