package net.kdt.pojavlaunch.recorder;

import android.media.MediaCodec;
import android.media.MediaFormat;

import androidx.annotation.NonNull;

import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * Version-neutral entry point for optional in-game audio capture.
 *
 * <p>Audio comes from the game's own OpenAL Soft output captured in-process by
 * the native tap built into the bundled {@code libopenal.so}. It only ever
 * contains this game's sound, never the microphone and never other apps'
 * audio, and it needs no runtime permission or screen-capture consent. When
 * the tap cannot be used the recorder simply continues video-only with a
 * notice. When audio is not requested this class does no work at all.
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

        /** Releases the native tap (if still active) and the AAC encoder. */
        void release();
    }

    private RecorderAudio() {}

    @NonNull
    static Capture create(@NonNull Sink sink) throws Exception {
        if (!RecorderAudioTap.ensureLoaded()) {
            throw new IOException("Game audio output tap unavailable ("
                    + RecorderAudioTap.loadError() + ")");
        }
        return new RecorderAudioTapCapture(sink);
    }
}
