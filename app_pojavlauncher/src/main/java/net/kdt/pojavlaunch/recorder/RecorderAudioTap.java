package net.kdt.pojavlaunch.recorder;

import android.util.Log;

import androidx.annotation.NonNull;

import net.kdt.pojavlaunch.Tools;

import java.io.File;
import java.nio.ByteBuffer;

/**
 * JNI bridge to the in-game audio tap compiled into the bundled OpenAL Soft
 * library.
 *
 * <p>The tap copies the final stereo mix that OpenAL renders for the game
 * itself (after mixing, effects, limiting and dithering) into a lock-free
 * ring buffer. Reading it needs no microphone permission and no screen-capture
 * consent: the samples are the game's own output inside the game process.
 */
final class RecorderAudioTap {
    private static final String TAG = "EvaraRecorder";

    private static boolean sLoadAttempted;
    private static volatile boolean sLoaded;
    private static volatile String sLoadError = "Game audio output is not initialized";

    private RecorderAudioTap() {}

    /** Loads the bundled patched OpenAL Soft library once; never throws. */
    static synchronized boolean ensureLoaded() {
        if (sLoadAttempted) return sLoaded;
        sLoadAttempted = true;
        String dir = Tools.lwjglNativesDir;
        if (dir == null || dir.isEmpty()) {
            sLoadError = "Game audio library directory is unavailable";
            return false;
        }
        File library = new File(dir, "libopenal.so");
        if (!library.isFile()) {
            sLoadError = "Game audio library was not found";
            return false;
        }
        try {
            System.load(library.getAbsolutePath());
            sLoaded = true;
            sLoadError = "";
        } catch (Throwable t) {
            String msg = t.getMessage();
            if (msg == null || msg.trim().isEmpty()) msg = t.getClass().getSimpleName();
            sLoadError = msg;
            Log.w(TAG, "could not load patched OpenAL for game audio capture", t);
        }
        return sLoaded;
    }

    @NonNull
    static String loadError() {
        String error = sLoadError;
        return error != null ? error : "";
    }

    /** Starts mirroring the game's OpenAL stereo mix; false if the game is not rendering audio. */
    static boolean start() {
        if (!ensureLoaded()) return false;
        return nativeStart();
    }

    /** Stops mirroring; samples already in the ring remain readable until drained. */
    static void stop() {
        if (!sLoaded) return;
        try {
            nativeStop();
        } catch (Throwable t) {
            Log.w(TAG, "could not stop game audio tap", t);
        }
    }

    static int sampleRate() {
        return sLoaded ? nativeSampleRate() : 0;
    }

    static int channelCount() {
        return sLoaded ? nativeChannelCount() : 0;
    }

    /** Non-blocking: copies up to {@code maxBytes} of interleaved little-endian PCM16 into {@code buffer}. */
    static int read(@NonNull ByteBuffer buffer, int maxBytes) {
        if (!sLoaded || maxBytes < 4 || !buffer.isDirect()) return 0;
        return nativeRead(buffer, maxBytes);
    }

    private static native boolean nativeStart();
    private static native void nativeStop();
    private static native int nativeSampleRate();
    private static native int nativeChannelCount();
    private static native int nativeRead(ByteBuffer buffer, int maxBytes);
}
