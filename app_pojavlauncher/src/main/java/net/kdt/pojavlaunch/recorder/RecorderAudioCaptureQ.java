package net.kdt.pojavlaunch.recorder;

import android.annotation.TargetApi;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Android 10+ playback-capture implementation.
 *
 * <p>Captures only this app's own gameplay audio: the capture rule combines
 * our UID with the three usages playback capture permits (game, media and
 * unknown), so other apps' notifications/music are never included. The audio
 * still comes out of the device speakers because the framework loopback mix
 * keeps the render route enabled.
 *
 * <p>The AudioRecord and AAC encoder are driven from the video encoder's
 * existing worker thread ({@link #pump()}), avoiding a second thread and any
 * cross-thread muxer synchronization. PCM is read non-blocking and queued to
 * the AAC encoder in single-AAC-frame chunks (1024 frames); timestamps are
 * derived from cumulative sample count and offset so audio starts on the same
 * timeline as the first captured video frame.
 */
@TargetApi(Build.VERSION_CODES.Q)
final class RecorderAudioCaptureQ implements RecorderAudio.Capture {
    private static final String TAG = "EvaraRecorder";
    private static final int REQUESTED_SAMPLE_RATE = 48000;
    private static final int REQUESTED_CHANNEL_COUNT = 2;
    private static final int READ_BUFFER_BYTES = 8192;
    private static final int ACCUM_CAPACITY_BYTES = 64 * 1024;
    private static final int AAC_FRAME_SAMPLES = 1024;
    private static final int MAX_READS_PER_PUMP = 4;
    private static final int AUDIO_BITRATE = 128_000;
    private static final long FINISH_TIMEOUT_MS = 4000L;

    private final RecorderAudio.Sink mSink;
    private final AudioRecord mRecord;
    private final MediaCodec mCodec;
    private final int mSampleRate;
    private final int mChannelCount;
    private final int mBytesPerFrame;
    private final int mChunkBytes;
    private final ByteBuffer mReadBuffer;
    private final byte[] mAccum = new byte[ACCUM_CAPACITY_BYTES];
    private final MediaCodec.BufferInfo mBufferInfo = new MediaCodec.BufferInfo();

    private int mAccumLen;
    private long mFramesQueued;
    private long mPtsOffsetUs;
    private boolean mStarted;
    private boolean mInputDone;
    private boolean mOutputDone;
    private boolean mReleased;

    RecorderAudioCaptureQ(@NonNull MediaProjection projection, @NonNull RecorderAudio.Sink sink)
            throws Exception {
        if (projection == null) throw new IllegalArgumentException("MediaProjection is required");
        mSink = sink;

        AudioPlaybackCaptureConfiguration captureConfig =
                new AudioPlaybackCaptureConfiguration.Builder(projection)
                        // Own UID is a separate rule dimension (ANDed with usage), so this
                        // captures the game's sound without pulling in other apps' audio.
                        .addMatchingUid(Process.myUid())
                        .addMatchingUsage(AudioAttributes.USAGE_GAME)
                        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                        .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                        .build();
        AudioFormat pcmFormat = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(REQUESTED_SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build();

        AudioRecord record = null;
        MediaCodec codec = null;
        try {
            int minBuffer = AudioRecord.getMinBufferSize(REQUESTED_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            int captureBufferBytes = Math.max(32 * 1024,
                    minBuffer > 0 ? minBuffer * 2 : 0);
            record = new AudioRecord.Builder()
                    .setAudioFormat(pcmFormat)
                    .setBufferSizeInBytes(captureBufferBytes)
                    .setAudioPlaybackCaptureConfig(captureConfig)
                    .build();
            if (record.getState() != AudioRecord.STATE_INITIALIZED) {
                throw new IOException("AudioRecord could not be initialized");
            }
            int sampleRate = record.getSampleRate();
            int channelCount = record.getChannelCount();
            if (sampleRate <= 0) sampleRate = REQUESTED_SAMPLE_RATE;
            if (channelCount <= 0) channelCount = REQUESTED_CHANNEL_COUNT;
            mRecord = record;
            mSampleRate = sampleRate;
            mChannelCount = channelCount;
            mBytesPerFrame = channelCount * 2; // PCM 16-bit
            mChunkBytes = AAC_FRAME_SAMPLES * mBytesPerFrame;

            MediaFormat aacFormat = MediaFormat.createAudioFormat(
                    MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channelCount);
            aacFormat.setInteger(MediaFormat.KEY_AAC_PROFILE,
                    MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            aacFormat.setInteger(MediaFormat.KEY_BIT_RATE,
                    channelCount >= 2 ? AUDIO_BITRATE : 96_000);
            aacFormat.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024);
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            codec.configure(aacFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            mCodec = codec;
            mReadBuffer = ByteBuffer.allocateDirect(READ_BUFFER_BYTES)
                    .order(ByteOrder.nativeOrder());
        } catch (Throwable t) {
            if (codec != null) {
                try {
                    codec.release();
                } catch (Throwable ignored) {
                }
            }
            if (record != null) {
                try {
                    record.release();
                } catch (Throwable ignored) {
                }
            }
            if (t instanceof Exception) throw (Exception) t;
            throw new IOException("Could not set up audio capture", t);
        }
    }

    @Override
    public void start(long ptsOffsetUs) throws IOException {
        if (mReleased) throw new IOException("Audio capture is already closed");
        mPtsOffsetUs = Math.max(0L, ptsOffsetUs);
        try {
            mCodec.start();
            mRecord.startRecording();
            if (mRecord.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new IOException("AudioRecord did not enter recording state");
            }
            mStarted = true;
        } catch (Throwable t) {
            if (t instanceof IOException) throw (IOException) t;
            throw new IOException("Could not start audio capture: " + safeMessage(t), t);
        }
    }

    @Override
    public void pump() throws IOException {
        if (mReleased || !mStarted) return;
        readAvailablePcm();
        feedEncoder(false);
        drainEncoder(false);
    }

    /** Reads whatever PCM is ready without blocking; returns the number of bytes read. */
    private int readAvailablePcm() {
        int totalRead = 0;
        for (int i = 0; i < MAX_READS_PER_PUMP; i++) {
            int free = ACCUM_CAPACITY_BYTES - mAccumLen;
            if (free < mBytesPerFrame) return totalRead;
            mReadBuffer.clear();
            int want = Math.min(mReadBuffer.capacity(), free);
            want = (want / mBytesPerFrame) * mBytesPerFrame;
            if (want <= 0) return totalRead;
            int read;
            try {
                read = mRecord.read(mReadBuffer, want, AudioRecord.READ_NON_BLOCKING);
            } catch (Throwable t) {
                throw new IllegalStateException("AudioRecord read failed: " + safeMessage(t), t);
            }
            if (read > 0) {
                mReadBuffer.position(0);
                mReadBuffer.limit(read);
                mReadBuffer.get(mAccum, mAccumLen, read);
                mAccumLen += read;
                totalRead += read;
            } else if (read == 0) {
                return totalRead;
            } else {
                throw new IllegalStateException("AudioRecord returned error " + read);
            }
        }
        return totalRead;
    }

    /**
     * Feeds queued PCM into the AAC encoder in 1024-frame chunks. When
     * {@code finishing} is true the remaining complete frames and then an
     * end-of-stream marker are queued.
     */
    private void feedEncoder(boolean finishing) throws IOException {
        while (true) {
            int minimum = finishing ? mBytesPerFrame : mChunkBytes;
            if (mAccumLen < minimum) break;
            if (finishing && mInputDone) break;
            int inIndex = mCodec.dequeueInputBuffer(0L);
            if (inIndex < 0) break;
            ByteBuffer input = mCodec.getInputBuffer(inIndex);
            if (input == null) {
                // Should not happen on a started codec; put the buffer back with no data.
                mCodec.queueInputBuffer(inIndex, 0, 0, currentPtsUs(), 0);
                break;
            }
            input.clear();
            int capacity = input.capacity();
            if (capacity < mBytesPerFrame) {
                mCodec.queueInputBuffer(inIndex, 0, 0, currentPtsUs(), 0);
                break;
            }
            int capacityAligned = (capacity / mBytesPerFrame) * mBytesPerFrame;
            int take = Math.min(Math.min(mAccumLen, capacityAligned), mChunkBytes);
            take = (take / mBytesPerFrame) * mBytesPerFrame;
            if (take <= 0) {
                mCodec.queueInputBuffer(inIndex, 0, 0, currentPtsUs(), 0);
                break;
            }
            input.put(mAccum, 0, take);
            System.arraycopy(mAccum, take, mAccum, 0, mAccumLen - take);
            mAccumLen -= take;
            long ptsUs = currentPtsUs();
            mFramesQueued += take / mBytesPerFrame;
            int flags = 0;
            if (finishing && mAccumLen < mBytesPerFrame) {
                flags = MediaCodec.BUFFER_FLAG_END_OF_STREAM;
                mInputDone = true;
            }
            mCodec.queueInputBuffer(inIndex, 0, take, ptsUs, flags);
            if (mInputDone) return;
        }
        if (finishing && !mInputDone && mAccumLen < mBytesPerFrame) {
            int inIndex = mCodec.dequeueInputBuffer(0L);
            if (inIndex >= 0) {
                long ptsUs = currentPtsUs();
                mCodec.queueInputBuffer(inIndex, 0, 0, ptsUs,
                        MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                mInputDone = true;
            }
        }
    }

    private long currentPtsUs() {
        return mPtsOffsetUs + (mFramesQueued * 1_000_000L / Math.max(1, mSampleRate));
    }

    private void drainEncoder(boolean finishing) throws IOException {
        while (true) {
            int status;
            try {
                status = mCodec.dequeueOutputBuffer(mBufferInfo, finishing ? 10_000L : 0L);
            } catch (IllegalStateException e) {
                throw new IOException("Audio encoder stopped unexpectedly", e);
            }
            if (status == MediaCodec.INFO_TRY_AGAIN_LATER) {
                return;
            } else if (status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                mSink.onAudioFormat(mCodec.getOutputFormat());
                continue;
            } else if (status == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED) {
                continue;
            } else if (status < 0) {
                return;
            }

            boolean eos;
            try {
                ByteBuffer encoded = mCodec.getOutputBuffer(status);
                int flags = mBufferInfo.flags;
                eos = (flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                if (encoded != null) {
                    if ((flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        mBufferInfo.size = 0;
                    }
                    if (mBufferInfo.size > 0) {
                        encoded.position(mBufferInfo.offset);
                        encoded.limit(mBufferInfo.offset + mBufferInfo.size);
                        mSink.onAudioSample(encoded, mBufferInfo);
                    }
                }
            } finally {
                mCodec.releaseOutputBuffer(status, false);
            }
            if (eos) {
                mOutputDone = true;
                return;
            }
            if (!finishing) {
                // Non-blocking drain: keep going until the codec reports try-again-later.
                continue;
            }
        }
    }

    @Override
    public void finish() throws IOException {
        if (mReleased) return;
        if (!mStarted) {
            release();
            return;
        }
        try {
            long deadline = SystemClock.uptimeMillis() + FINISH_TIMEOUT_MS;
            // Drain everything AudioRecord still holds while keeping the AAC encoder fed.
            int idleRounds = 0;
            while (SystemClock.uptimeMillis() < deadline) {
                int read;
                try {
                    read = readAvailablePcm();
                } catch (Throwable t) {
                    Log.w(TAG, "audio read failed while finishing", t);
                    break;
                }
                int accumBefore = mAccumLen;
                try {
                    feedEncoder(false);
                    drainEncoder(false);
                } catch (Throwable t) {
                    Log.w(TAG, "audio encode failed while finishing", t);
                    break;
                }
                if (read > 0 || mAccumLen < accumBefore) {
                    idleRounds = 0;
                } else if (mAccumLen < mChunkBytes) {
                    break; // no PCM left and no full AAC frame waiting
                } else if (++idleRounds >= 8) {
                    break; // encoder input is not freeing up; flush what we have
                } else {
                    SystemClock.sleep(2L);
                }
            }
            try {
                mRecord.stop();
            } catch (Throwable ignored) {
            }
            mAccumLen = (mAccumLen / mBytesPerFrame) * mBytesPerFrame;
            while (!mOutputDone && SystemClock.uptimeMillis() < deadline) {
                feedEncoder(true);
                drainEncoder(true);
            }
        } finally {
            release();
        }
    }

    @Override
    public void release() {
        if (mReleased) return;
        mReleased = true;
        try {
            if (mRecord.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                mRecord.stop();
            }
        } catch (Throwable ignored) {
        }
        try {
            mRecord.release();
        } catch (Throwable ignored) {
        }
        try {
            mCodec.stop();
        } catch (Throwable ignored) {
        }
        try {
            mCodec.release();
        } catch (Throwable ignored) {
        }
        Log.d(TAG, "audio capture released (" + mSampleRate + " Hz, " + mChannelCount + " ch)");
    }

    private static String safeMessage(Throwable t) {
        String msg = t.getMessage();
        if (msg == null || msg.trim().isEmpty()) msg = t.getClass().getSimpleName();
        return msg;
    }
}
