package net.kdt.pojavlaunch.recorder;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.os.Build;

import androidx.annotation.NonNull;

import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * Version-neutral entry point for optional in-game audio playback capture.
 *
 * <p>Playback capture is only available on Android 10 (API 29) and newer, and
 * needs a user-consented {@link MediaProjection}. The actual implementation
 * lives in {@link RecorderAudioCaptureQ} so older releases never touch API 29
 * classes; when audio is not requested this class does no work at all.
 */
final class RecorderAudio {
    interface Sink {
        void onAudioFormat(@NonNull MediaFormat format) throws IOException;

        void onAudioSample(@NonNull ByteBuffer encoded, @NonNull MediaCodec.BufferInfo info)
                throws IOException;
    }

    interface Capture {
        /** Starts capture; {@code ptsOffsetUs} aligns the first audio frame with the first video frame. */
        void start(long ptsOffsetUs) throws IOException;

        /** Non-blocking: reads available PCM, encodes it and drains ready AAC packets. */
        void pump() throws IOException;

        /** Stops capture, flushes remaining PCM and drains the AAC encoder to EOS. */
        void finish() throws IOException;

        /** Releases the AudioRecord (and its audio policy) and the AAC encoder. */
        void release();
    }

    private RecorderAudio() {}

    static boolean isSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
    }

    @NonNull
    static Capture create(@NonNull MediaProjection projection, @NonNull Sink sink)
            throws Exception {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            throw new UnsupportedOperationException("Game audio capture needs Android 10+");
        }
        return new RecorderAudioCaptureQ(projection, sink);
    }
}
