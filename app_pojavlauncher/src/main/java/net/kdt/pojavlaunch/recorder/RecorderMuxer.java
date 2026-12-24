package net.kdt.pojavlaunch.recorder;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

/**
 * Small single-threaded MPEG-4 muxer that can carry a video track and an
 * optional audio track.
 *
 * <p>Both encoders run on the recorder's single worker thread, so no locking
 * is needed here. The muxer waits until it has seen a format and at least one
 * encoded sample for the video track (and for the audio track when audio is
 * expected), then starts the underlying {@link MediaMuxer} with the complete
 * track set. While waiting, the few early encoded packets are buffered in
 * memory and flushed in timestamp order when the muxer starts.
 *
 * <p>If the optional audio track never produces data, {@link #disableAudio()}
 * (or {@link #finish()}) drops the empty audio expectation so the clip is
 * still finalized as a valid video-only MP4 instead of handing a track with
 * zero samples to {@link MediaMuxer}.
 */
final class RecorderMuxer {
    private static final class Sample {
        final boolean audio;
        final byte[] data;
        final long presentationTimeUs;
        final int flags;

        Sample(boolean audio, byte[] data, long presentationTimeUs, int flags) {
            this.audio = audio;
            this.data = data;
            this.presentationTimeUs = presentationTimeUs;
            this.flags = flags;
        }
    }

    private final String mPath;
    private boolean mExpectAudio;
    private boolean mAudioDisabled;
    @Nullable private MediaFormat mVideoFormat;
    @Nullable private MediaFormat mAudioFormat;
    @Nullable private MediaMuxer mMuxer;
    private int mVideoTrack = -1;
    private int mAudioTrack = -1;
    private boolean mStarted;
    private boolean mClosed;
    private int mVideoSamplesWritten;
    private int mAudioSamplesWritten;

    private final ArrayDeque<Sample> mPending = new ArrayDeque<>();
    private long mPendingBytes;

    RecorderMuxer(String path, boolean expectAudio) {
        mPath = path;
        mExpectAudio = expectAudio;
    }

    void setVideoFormat(@Nullable MediaFormat format) throws IOException {
        if (mClosed || format == null) return;
        if (mVideoFormat != null) throw new IOException("Video encoder format changed twice");
        mVideoFormat = format;
    }

    void setAudioFormat(@Nullable MediaFormat format) {
        if (mClosed || mAudioDisabled || format == null) return;
        if (mAudioFormat == null) mAudioFormat = format;
    }

    void writeVideo(ByteBuffer encoded, MediaCodec.BufferInfo info) throws IOException {
        if (mClosed || info == null || info.size <= 0) return;
        if (mStarted) {
            writeDirect(false, encoded, info);
            return;
        }
        enqueueCopy(false, encoded, info);
        tryStart();
    }

    void writeAudio(ByteBuffer encoded, MediaCodec.BufferInfo info) throws IOException {
        if (mClosed || mAudioDisabled || info == null || info.size <= 0) return;
        if (mStarted) {
            if (mAudioTrack < 0) return;
            writeDirect(true, encoded, info);
            return;
        }
        enqueueCopy(true, encoded, info);
        tryStart();
    }

    private void enqueueCopy(boolean audio, ByteBuffer encoded, MediaCodec.BufferInfo info) {
        int size = info.size;
        byte[] copy = new byte[size];
        ByteBuffer dup = encoded.duplicate();
        int start = Math.max(0, info.offset);
        int end = Math.min(dup.limit(), start + size);
        if (end < start) end = start;
        dup.position(start);
        dup.limit(end);
        int toCopy = Math.min(size, end - start);
        if (toCopy > 0) dup.get(copy, 0, toCopy);
        mPending.addLast(new Sample(audio, copy, info.presentationTimeUs, info.flags));
        mPendingBytes += size;
    }

    private void writeDirect(boolean audio, ByteBuffer encoded, MediaCodec.BufferInfo info)
            throws IOException {
        MediaMuxer muxer = mMuxer;
        if (muxer == null) throw new IOException("Muxer is not open");
        int track = audio ? mAudioTrack : mVideoTrack;
        if (track < 0) return;
        encoded.position(info.offset);
        encoded.limit(info.offset + info.size);
        muxer.writeSampleData(track, encoded, info);
        if (audio) mAudioSamplesWritten++;
        else mVideoSamplesWritten++;
    }

    private boolean hasPending(boolean audio) {
        for (Sample sample : mPending) {
            if (sample.audio == audio) return true;
        }
        return false;
    }

    private void dropPending(boolean audio) {
        Iterator<Sample> it = mPending.iterator();
        while (it.hasNext()) {
            Sample sample = it.next();
            if (sample.audio == audio) {
                mPendingBytes -= sample.data.length;
                it.remove();
            }
        }
        if (mPendingBytes < 0) mPendingBytes = 0;
    }

    private void tryStart() throws IOException {
        if (mStarted || mClosed) return;
        if (mVideoFormat == null || mVideoTrack >= 0) return;
        if (!hasPending(false)) return;
        if (mExpectAudio) {
            if (mAudioFormat == null || !hasPending(true)) return;
        } else if (mAudioFormat != null) {
            // No audio expectation: ignore any stale audio format.
            mAudioFormat = null;
        }

        MediaMuxer muxer = new MediaMuxer(mPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        try {
            int videoTrack = muxer.addTrack(mVideoFormat);
            int audioTrack = -1;
            if (mExpectAudio && mAudioFormat != null) {
                audioTrack = muxer.addTrack(mAudioFormat);
            }
            muxer.start();
            mMuxer = muxer;
            mVideoTrack = videoTrack;
            mAudioTrack = audioTrack;
            mStarted = true;
            flushPending();
        } catch (Throwable t) {
            try {
                muxer.release();
            } catch (Throwable ignored) {
            }
            mMuxer = null;
            mVideoTrack = -1;
            mAudioTrack = -1;
            mStarted = false;
            if (t instanceof IOException) throw (IOException) t;
            throw new IOException("Could not start the MP4 muxer", t);
        }
    }

    private void flushPending() throws IOException {
        List<Sample> batch = new ArrayList<>(mPending);
        mPending.clear();
        mPendingBytes = 0;
        Collections.sort(batch, new Comparator<Sample>() {
            @Override
            public int compare(Sample a, Sample b) {
                return Long.compare(a.presentationTimeUs, b.presentationTimeUs);
            }
        });
        MediaMuxer muxer = mMuxer;
        if (muxer == null) throw new IOException("Muxer is not open");
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        for (Sample sample : batch) {
            ByteBuffer buffer = ByteBuffer.wrap(sample.data);
            info.set(0, sample.data.length, sample.presentationTimeUs, sample.flags);
            if (sample.audio) {
                if (mAudioTrack >= 0) {
                    muxer.writeSampleData(mAudioTrack, buffer, info);
                    mAudioSamplesWritten++;
                }
            } else {
                muxer.writeSampleData(mVideoTrack, buffer, info);
                mVideoSamplesWritten++;
            }
        }
    }

    /**
     * Drops the audio track when audio capture is unavailable or produced no
     * data. Before the muxer has started the audio expectation is removed and
     * the pending video is started as a video-only MP4. After the muxer has
     * started the existing (non-empty) audio track is kept, simply receiving
     * no more samples.
     */
    void disableAudio() throws IOException {
        if (mClosed || mAudioDisabled) return;
        mAudioDisabled = true;
        mExpectAudio = false;
        if (!mStarted) {
            dropPending(true);
            mAudioFormat = null;
            tryStart();
        }
    }

    boolean isStarted() {
        return mStarted;
    }

    boolean hasAudioFormat() {
        return mAudioFormat != null;
    }

    boolean hasAudioSamples() {
        return mAudioSamplesWritten > 0 || hasPending(true);
    }

    int videoSamplesWritten() {
        return mVideoSamplesWritten;
    }

    int audioSamplesWritten() {
        return mAudioSamplesWritten;
    }

    /**
     * Starts a video-only muxer if audio never arrived, then stops and releases
     * the underlying muxer. Call only after all encoder output has been fed.
     */
    void finish() throws IOException {
        if (mClosed) return;
        try {
            if (!mStarted) {
                if (mExpectAudio && (mAudioFormat == null || !hasPending(true))) {
                    mAudioDisabled = true;
                    mExpectAudio = false;
                    dropPending(true);
                    mAudioFormat = null;
                }
                tryStart();
            }
        } catch (IOException e) {
            mClosed = true;
            releaseMuxerQuietly();
            throw e;
        }
        mClosed = true;
        MediaMuxer muxer = mMuxer;
        boolean started = mStarted;
        mMuxer = null;
        mStarted = false;
        if (muxer == null) return;
        try {
            if (started) muxer.stop();
        } catch (Throwable t) {
            throw new IOException("Could not finish the MP4", t);
        } finally {
            try {
                muxer.release();
            } catch (Throwable ignored) {
            }
        }
    }

    /** Releases everything after an error; safe to call after finish(). */
    void abort() {
        mClosed = true;
        mExpectAudio = false;
        mAudioDisabled = true;
        mPending.clear();
        mPendingBytes = 0;
        releaseMuxerQuietly();
    }

    private void releaseMuxerQuietly() {
        MediaMuxer muxer = mMuxer;
        mMuxer = null;
        mStarted = false;
        mVideoTrack = -1;
        mAudioTrack = -1;
        if (muxer == null) return;
        try {
            muxer.stop();
        } catch (Throwable ignored) {
        }
        try {
            muxer.release();
        } catch (Throwable ignored) {
        }
    }
}
