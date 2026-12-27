package net.kdt.pojavlaunch.recorder;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.util.Log;
import android.view.Surface;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Hardware H.264 encoder fed by an EGL input surface, with optional
 * synchronized AAC audio from the game's own OpenAL Soft output.
 *
 * <p>The capture side drops clean game bitmaps into {@link #mFrames}; this
 * single background thread uploads each bitmap to a texture, draws it into the
 * encoder's input surface, drains encoded samples into a {@link RecorderMuxer},
 * and recycles the bitmap. No full-frame CPU YUV conversion is done: the GPU
 * handles scaling/format conversion and the hardware encoder does the rest,
 * which is what keeps the recording light on the game's frame rate.
 *
 * <p>When the user enables game audio, the same worker thread also pumps the
 * non-blocking {@link RecorderAudio.Capture} (in-process game audio tap + AAC
 * encoder). A second thread is deliberately avoided so both tracks share one
 * timeline and the single-threaded {@link RecorderMuxer}. Any audio failure
 * degrades to a video-only recording with a user-facing warning instead of
 * losing the clip.
 */
final class RecorderEncoder implements Runnable {
    private static final String TAG = "EvaraRecorder";
    private static final String MIME_TYPE = "video/avc";
    private static final int I_FRAME_INTERVAL_SECONDS = 2;
    private static final long DEQUEUE_TIMEOUT_US = 10_000L;
    private static final int MAX_EOS_RETRIES = 750; // ~7.5s safety cap
    private static final long AUDIO_START_TIMEOUT_NANOS = 6_000_000_000L;
    private static final long AUDIO_START_RETRY_WINDOW_NANOS = 3_000_000_000L;

    static final class Frame {
        final Bitmap bitmap;
        final long presentationTimeNanos;

        Frame(Bitmap bitmap, long presentationTimeNanos) {
            this.bitmap = bitmap;
            this.presentationTimeNanos = presentationTimeNanos;
        }
    }

    interface Callback {
        /**
         * Called once the video encoder is ready to accept frames. {@code
         * audioActive} is true when an audio capture pipeline was created (it
         * actually starts with the first rendered frame); {@code
         * audioWarning} is non-null when requested audio could not be set up
         * and the clip will be video-only.
         */
        void onEncoderReady(boolean audioActive, @Nullable String audioWarning);

        /** Called if audio fails or stops mid-recording; the clip continues video-only. */
        void onAudioWarning(@NonNull String warning);

        void onEncoderFinished(@Nullable String savedLocation, @Nullable String error);
    }

    private static final String VERTEX_SHADER =
            "attribute vec4 aPosition;\n" +
            "attribute vec2 aTexCoord;\n" +
            "varying vec2 vTexCoord;\n" +
            "void main() {\n" +
            "  gl_Position = aPosition;\n" +
            "  vTexCoord = aTexCoord;\n" +
            "}\n";

    private static final String FRAGMENT_SHADER =
            "precision mediump float;\n" +
            "uniform sampler2D uTexture;\n" +
            "varying vec2 vTexCoord;\n" +
            "void main() {\n" +
            "  gl_FragColor = texture2D(uTexture, vTexCoord);\n" +
            "}\n";

    /** Triangle strip: bottom-left, bottom-right, top-left, top-right (flips bitmap Y). */
    private static final float[] QUAD = {
            -1f, -1f, 0f, 1f,
            1f, -1f, 1f, 1f,
            -1f, 1f, 0f, 0f,
            1f, 1f, 1f, 0f
    };

    private final int mWidth;
    private final int mHeight;
    private final int mFps;
    private final int mBitrate;
    private final File mTempFile;
    private final Context mAppContext;
    private final ArrayBlockingQueue<Frame> mFrames;
    private final ArrayBlockingQueue<Bitmap> mFreeBitmaps;
    private final boolean mAudioRequested;
    private final Callback mCallback;

    private volatile boolean mStopRequested;
    private Thread mThread;

    // Worker-thread-only state.
    private MediaCodec mCodec;
    private Surface mInputSurface;
    private RecorderMuxer mMuxer;
    private final MediaCodec.BufferInfo mBufferInfo = new MediaCodec.BufferInfo();
    private int mRenderedFrames;
    private long mFirstPtsNanos = -1L;
    private long mLastPtsNanos = -1L;
    private long mFirstFrameRenderNanos = -1L;
    private int mEosRetries;

    // Optional audio state (worker thread only).
    @Nullable private RecorderAudio.Capture mAudio;
    private boolean mAudioStarted;
    private boolean mAudioStartedOnce;
    private boolean mAudioWarningReported;
    private long mAudioStartDeadlineNanos = -1L;
    @Nullable private String mAudioInitialWarning;

    private EGLDisplay mEglDisplay = EGL14.EGL_NO_DISPLAY;
    private EGLContext mEglContext = EGL14.EGL_NO_CONTEXT;
    private EGLSurface mEglSurface = EGL14.EGL_NO_SURFACE;
    private int mProgram;
    private int mTextureId;
    private int mTextureLoc;
    private int mPosLoc;
    private int mTexLoc;
    private boolean mTextureUploaded;
    private FloatBuffer mQuadBuffer;

    RecorderEncoder(int width, int height, int fps, int bitrate, File tempFile,
                    Context appContext, ArrayBlockingQueue<Frame> frames,
                    ArrayBlockingQueue<Bitmap> freeBitmaps, boolean audioRequested,
                    Callback callback) {
        mWidth = width;
        mHeight = height;
        mFps = fps;
        mBitrate = bitrate;
        mTempFile = tempFile;
        mAppContext = appContext;
        mFrames = frames;
        mFreeBitmaps = freeBitmaps;
        mAudioRequested = audioRequested;
        mCallback = callback;
    }

    void start() {
        mThread = new Thread(this, "EvaraGameRecorder");
        mThread.start();
    }

    void requestStop() {
        mStopRequested = true;
    }

    void awaitFinished(long timeoutMs) {
        Thread t = mThread;
        if (t == null || t == Thread.currentThread()) return;
        try {
            t.join(timeoutMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void run() {
        // Stay below the game's render/input threads; the encoder itself is
        // asynchronous hardware, so this thread mostly waits on buffers.
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        String location = null;
        String error = null;
        try {
            prepare();
            mCallback.onEncoderReady(mAudio != null, mAudioInitialWarning);
            encodeLoop();
            if (mMuxer != null) {
                mMuxer.finish();
                reportMissingAudioIfNeeded();
            }
            if (mRenderedFrames > 0) {
                if (mMuxer != null && mMuxer.videoSamplesWritten() > 0) {
                    location = RecorderOutput.publish(mAppContext, mTempFile);
                } else {
                    error = "The encoder produced no frames";
                }
            } else {
                error = "Recording stopped before the game drew a frame";
            }
        } catch (Throwable t) {
            error = describeError(t);
            Log.w(TAG, "recording failed", t);
        } finally {
            releaseAudioInternal();
            if (mMuxer != null) {
                try {
                    mMuxer.abort();
                } catch (Throwable ignored) {
                }
                mMuxer = null;
            }
            cleanupCodecAndEgl();
            if (mTempFile.exists()) {
                try {
                    mTempFile.delete();
                } catch (Throwable ignored) {
                }
            }
            mCallback.onEncoderFinished(location, error);
        }
    }

    private static String describeError(Throwable t) {
        String msg = t.getMessage();
        if (msg == null || msg.trim().isEmpty()) msg = t.getClass().getSimpleName();
        return "Recorder error: " + msg;
    }

    private static String safeMessage(Throwable t) {
        String msg = t.getMessage();
        if (msg == null || msg.trim().isEmpty()) msg = t.getClass().getSimpleName();
        return msg;
    }

    private void prepare() throws IOException {
        mCodec = MediaCodec.createEncoderByType(MIME_TYPE);
        int frameRateHint = mFps;
        int bitrateHint = mBitrate;
        try {
            MediaCodecInfo.CodecCapabilities caps =
                    mCodec.getCodecInfo().getCapabilitiesForType(MIME_TYPE);
            MediaCodecInfo.VideoCapabilities videoCaps =
                    caps != null ? caps.getVideoCapabilities() : null;
            if (videoCaps != null) {
                // Some encoders cap the frame rate or bitrate they accept at a given size.
                // Clamp only the encoder hints: capture timestamps still carry the full rate.
                try {
                    android.util.Range<Double> rates =
                            videoCaps.getSupportedFrameRatesFor(mWidth, mHeight);
                    if (rates != null) {
                        double clamped = rates.clamp((double) frameRateHint);
                        if (clamped >= 1.0) frameRateHint = (int) Math.round(clamped);
                    }
                } catch (Throwable ignored) {
                }
                android.util.Range<Integer> bitrates = videoCaps.getBitrateRange();
                if (bitrates != null) bitrateHint = bitrates.clamp(bitrateHint);
            }
        } catch (Throwable t) {
            Log.w(TAG, "could not read encoder capabilities; using requested fps/bitrate", t);
        }
        MediaFormat format = MediaFormat.createVideoFormat(MIME_TYPE, mWidth, mHeight);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitrateHint);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, frameRateHint);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL_SECONDS);
        mCodec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        mInputSurface = mCodec.createInputSurface();
        mCodec.start();
        setupEgl(mInputSurface);

        if (mAudioRequested) {
            try {
                mAudio = RecorderAudio.create(new RecorderAudio.Sink() {
                    @Override
                    public void onAudioFormat(@NonNull MediaFormat audioFormat)
                            throws IOException {
                        RecorderMuxer muxer = mMuxer;
                        if (muxer != null) muxer.setAudioFormat(audioFormat);
                    }

                    @Override
                    public void onAudioSample(@NonNull ByteBuffer encoded,
                                              @NonNull MediaCodec.BufferInfo info)
                            throws IOException {
                        RecorderMuxer muxer = mMuxer;
                        if (muxer != null) muxer.writeAudio(encoded, info);
                    }
                });
            } catch (Throwable t) {
                mAudio = null;
                mAudioInitialWarning = "Game audio unavailable — recording video only ("
                        + safeMessage(t) + ")";
                Log.w(TAG, "audio capture setup failed", t);
            }
        }
        mMuxer = new RecorderMuxer(mTempFile.getAbsolutePath(), mAudio != null);
    }

    private void encodeLoop() throws IOException {
        boolean inputDone = false;
        while (true) {
            if (!inputDone) {
                Frame frame;
                try {
                    frame = mFrames.poll(10L, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    mStopRequested = true;
                    frame = null;
                }
                if (frame != null) {
                    if (mAudio != null && !mAudioStarted) {
                        startAudioForFrame(frame.presentationTimeNanos / 1000L);
                    }
                    drainEncoder(false);
                    pumpAudioSafely();
                    renderFrame(frame.bitmap, frame.presentationTimeNanos);
                    mRenderedFrames++;
                    if (mFirstPtsNanos < 0) mFirstPtsNanos = frame.presentationTimeNanos;
                    mLastPtsNanos = frame.presentationTimeNanos;
                    if (mFirstFrameRenderNanos < 0) mFirstFrameRenderNanos = System.nanoTime();
                    mFreeBitmaps.offer(frame.bitmap);
                    drainEncoder(false);
                    pumpAudioSafely();
                    checkAudioStarving();
                } else {
                    pumpAudioSafely();
                    checkAudioStarving();
                    drainEncoder(false);
                    if (mStopRequested && mFrames.isEmpty()) {
                        if (mRenderedFrames > 0) {
                            try {
                                mCodec.signalEndOfInputStream();
                            } catch (Throwable t) {
                                throw new IOException("Could not finish encoder input", t);
                            }
                            inputDone = true;
                        } else {
                            break;
                        }
                    }
                }
            } else {
                drainEncoder(true);
                break;
            }
        }
        finishAudioSafely();
    }

    private void startAudioForFrame(long ptsOffsetUs) {
        RecorderAudio.Capture audio = mAudio;
        if (audio == null) return;
        long now = System.nanoTime();
        boolean firstAttempt = mAudioStartDeadlineNanos < 0;
        if (firstAttempt) {
            // OpenAL may not have rendered its first buffer yet (for example while
            // the game is still loading). Keep recording video and retry briefly
            // instead of giving up on audio at the very first frame.
            mAudioStartDeadlineNanos = now + AUDIO_START_RETRY_WINDOW_NANOS;
        }
        try {
            audio.start(ptsOffsetUs);
            mAudioStarted = true;
            mAudioStartedOnce = true;
        } catch (Throwable t) {
            if (now < mAudioStartDeadlineNanos) {
                if (firstAttempt) {
                    Log.i(TAG, "game audio output is not ready yet; retrying briefly: "
                            + safeMessage(t));
                }
                return;
            }
            handleAudioFailure("Audio capture could not start — recording video only", t);
        }
    }

    private void pumpAudioSafely() {
        RecorderAudio.Capture audio = mAudio;
        if (audio == null || !mAudioStarted) return;
        try {
            audio.pump();
        } catch (Throwable t) {
            handleAudioFailure("Audio capture stopped — continuing video only", t);
        }
    }

    private void checkAudioStarving() {
        if (mAudio == null || !mAudioStarted || mMuxer == null) return;
        if (mMuxer.isStarted()) return;
        if (mFirstFrameRenderNanos < 0) return;
        if (mMuxer.hasAudioFormat() && mMuxer.hasAudioSamples()) return;
        if (System.nanoTime() - mFirstFrameRenderNanos < AUDIO_START_TIMEOUT_NANOS) return;
        handleAudioFailure("No game audio data was captured — recording video only", null);
    }

    private void handleAudioFailure(String message, @Nullable Throwable t) {
        if (t != null) Log.w(TAG, message, t);
        else Log.w(TAG, message);
        releaseAudioInternal();
        RecorderMuxer muxer = mMuxer;
        if (muxer != null) {
            try {
                muxer.disableAudio();
            } catch (Throwable muxError) {
                Log.w(TAG, "could not drop audio track", muxError);
            }
        }
        if (!mAudioWarningReported) {
            mAudioWarningReported = true;
            mCallback.onAudioWarning(message);
        }
    }

    private void finishAudioSafely() {
        RecorderAudio.Capture audio = mAudio;
        if (audio == null) return;
        boolean wasStarted = mAudioStarted;
        try {
            if (wasStarted) audio.finish();
            else audio.release();
        } catch (Throwable t) {
            Log.w(TAG, "audio finish failed", t);
            RecorderMuxer muxer = mMuxer;
            boolean hadAudio = muxer != null && muxer.audioSamplesWritten() > 0;
            if (muxer != null) {
                try {
                    muxer.disableAudio();
                } catch (Throwable ignored) {
                }
            }
            if (!mAudioWarningReported) {
                mAudioWarningReported = true;
                mCallback.onAudioWarning(hadAudio
                        ? "Audio ended early — the end of the clip may be silent"
                        : "No game audio data was captured — saved video only");
            }
        } finally {
            mAudioStarted = false;
            mAudio = null;
        }
    }

    /** Never let a clip that requested audio silently ship without any sound. */
    private void reportMissingAudioIfNeeded() {
        if (mAudioWarningReported || mAudioInitialWarning != null || mMuxer == null) return;
        if (!mAudioRequested || mMuxer.audioSamplesWritten() > 0) return;
        if (!mAudioStartedOnce && mAudioStartDeadlineNanos < 0) return;
        mAudioWarningReported = true;
        mCallback.onAudioWarning(mAudioStartedOnce
                ? "No game audio data was captured — saved video only"
                : "Audio capture could not start — recording video only");
    }

    private void releaseAudioInternal() {
        RecorderAudio.Capture audio = mAudio;
        mAudio = null;
        mAudioStarted = false;
        if (audio != null) {
            try {
                audio.release();
            } catch (Throwable ignored) {
            }
        }
    }

    private boolean drainEncoder(boolean endOfStream) throws IOException {
        while (true) {
            // Keep capturing game audio while the video encoder drains its tail.
            if (endOfStream) pumpAudioSafely();
            int status;
            try {
                status = mCodec.dequeueOutputBuffer(mBufferInfo, endOfStream ? DEQUEUE_TIMEOUT_US : 0L);
            } catch (IllegalStateException e) {
                if (endOfStream) return true;
                throw e;
            }
            if (status == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!endOfStream) return false;
                if (++mEosRetries > MAX_EOS_RETRIES) return true;
                continue;
            } else if (status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (mMuxer != null) mMuxer.setVideoFormat(mCodec.getOutputFormat());
            } else if (status == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED) {
                // Deprecated on API 21+; nothing to do.
            } else if (status >= 0) {
                ByteBuffer encoded = mCodec.getOutputBuffer(status);
                if (encoded != null && mBufferInfo.size > 0 && mMuxer != null) {
                    if ((mBufferInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        mBufferInfo.size = 0;
                    }
                    if (mBufferInfo.size > 0) {
                        encoded.position(mBufferInfo.offset);
                        encoded.limit(mBufferInfo.offset + mBufferInfo.size);
                        mMuxer.writeVideo(encoded, mBufferInfo);
                    }
                }
                boolean eos = (mBufferInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                mCodec.releaseOutputBuffer(status, false);
                if (eos) return true;
                // Keep draining while buffers are available; timeout 0 makes the next call non-blocking.
            } else {
                return endOfStream;
            }
        }
    }

    private void renderFrame(Bitmap bitmap, long presentationTimeNanos) throws IOException {
        GLES20.glViewport(0, 0, mWidth, mHeight);
        GLES20.glUseProgram(mProgram);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mTextureId);
        GLES20.glUniform1i(mTextureLoc, 0);
        if (!mTextureUploaded) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0);
            mTextureUploaded = true;
        } else {
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bitmap);
        }
        GLES20.glEnableVertexAttribArray(mPosLoc);
        GLES20.glEnableVertexAttribArray(mTexLoc);
        mQuadBuffer.position(0);
        GLES20.glVertexAttribPointer(mPosLoc, 2, GLES20.GL_FLOAT, false, 16, mQuadBuffer);
        mQuadBuffer.position(2);
        GLES20.glVertexAttribPointer(mTexLoc, 2, GLES20.GL_FLOAT, false, 16, mQuadBuffer);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(mPosLoc);
        GLES20.glDisableVertexAttribArray(mTexLoc);
        int glError = GLES20.glGetError();
        if (glError != GLES20.GL_NO_ERROR) {
            throw new IOException("OpenGL draw failed: 0x" + Integer.toHexString(glError));
        }
        EGLExt.eglPresentationTimeANDROID(mEglDisplay, mEglSurface, presentationTimeNanos);
        if (!EGL14.eglSwapBuffers(mEglDisplay, mEglSurface)) {
            int eglError = EGL14.eglGetError();
            // EGL_BAD_SURFACE / EGL_CONTEXT_LOST mean the encoder surface is gone.
            throw new IOException("Could not queue frame to encoder: 0x" + Integer.toHexString(eglError));
        }
    }

    private void setupEgl(Surface inputSurface) {
        mEglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        if (mEglDisplay == EGL14.EGL_NO_DISPLAY) {
            throw new RuntimeException("eglGetDisplay failed");
        }
        int[] version = new int[2];
        if (!EGL14.eglInitialize(mEglDisplay, version, 0, version, 1)) {
            mEglDisplay = EGL14.EGL_NO_DISPLAY;
            throw new RuntimeException("eglInitialize failed");
        }
        int[] configAttribs = {
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGLExt.EGL_RECORDABLE_ANDROID, 1,
                EGL14.EGL_NONE
        };
        EGLConfig[] configs = new EGLConfig[1];
        int[] numConfigs = new int[1];
        if (!EGL14.eglChooseConfig(mEglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0)
                || numConfigs[0] <= 0) {
            throw new RuntimeException("No recordable EGL config");
        }
        int[] contextAttribs = {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE};
        mEglContext = EGL14.eglCreateContext(mEglDisplay, configs[0], EGL14.EGL_NO_CONTEXT,
                contextAttribs, 0);
        if (mEglContext == EGL14.EGL_NO_CONTEXT) {
            throw new RuntimeException("eglCreateContext failed");
        }
        int[] surfaceAttribs = {EGL14.EGL_NONE};
        mEglSurface = EGL14.eglCreateWindowSurface(mEglDisplay, configs[0], inputSurface,
                surfaceAttribs, 0);
        if (mEglSurface == EGL14.EGL_NO_SURFACE) {
            throw new RuntimeException("eglCreateWindowSurface failed");
        }
        if (!EGL14.eglMakeCurrent(mEglDisplay, mEglSurface, mEglSurface, mEglContext)) {
            throw new RuntimeException("eglMakeCurrent failed");
        }
        setupGl();
    }

    private void setupGl() {
        int vertexShader = loadShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER);
        int fragmentShader = loadShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER);
        int program = GLES20.glCreateProgram();
        if (program == 0) throw new RuntimeException("Could not create GL program");
        GLES20.glAttachShader(program, vertexShader);
        GLES20.glAttachShader(program, fragmentShader);
        GLES20.glBindAttribLocation(program, 0, "aPosition");
        GLES20.glBindAttribLocation(program, 1, "aTexCoord");
        GLES20.glLinkProgram(program);
        int[] linked = new int[1];
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0);
        GLES20.glDeleteShader(vertexShader);
        GLES20.glDeleteShader(fragmentShader);
        if (linked[0] == 0) {
            String log = GLES20.glGetProgramInfoLog(program);
            GLES20.glDeleteProgram(program);
            throw new RuntimeException("GL program link failed: " + log);
        }
        mProgram = program;
        mPosLoc = 0;
        mTexLoc = 1;
        mTextureLoc = GLES20.glGetUniformLocation(program, "uTexture");
        int[] textures = new int[1];
        GLES20.glGenTextures(1, textures, 0);
        mTextureId = textures[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mTextureId);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        mQuadBuffer = ByteBuffer.allocateDirect(QUAD.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        mQuadBuffer.put(QUAD);
        mQuadBuffer.position(0);
    }

    private static int loadShader(int type, String source) {
        int shader = GLES20.glCreateShader(type);
        if (shader == 0) throw new RuntimeException("Could not create GL shader");
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        int[] compiled = new int[1];
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0);
        if (compiled[0] == 0) {
            String log = GLES20.glGetShaderInfoLog(shader);
            GLES20.glDeleteShader(shader);
            throw new RuntimeException("GL shader compile failed: " + log);
        }
        return shader;
    }

    private void cleanupCodecAndEgl() {
        releaseEgl();
        if (mCodec != null) {
            try {
                mCodec.stop();
            } catch (Throwable ignored) {
            }
            try {
                mCodec.release();
            } catch (Throwable ignored) {
            }
            mCodec = null;
        }
        if (mInputSurface != null) {
            try {
                mInputSurface.release();
            } catch (Throwable ignored) {
            }
            mInputSurface = null;
        }
    }

    private void releaseEgl() {
        if (mEglDisplay != EGL14.EGL_NO_DISPLAY) {
            // Delete GL objects while their context is still current; the context
            // teardown below releases anything left behind anyway.
            if (mEglContext != EGL14.EGL_NO_CONTEXT) {
                try {
                    if (mProgram != 0) {
                        GLES20.glDeleteProgram(mProgram);
                        mProgram = 0;
                    }
                    if (mTextureId != 0) {
                        GLES20.glDeleteTextures(1, new int[]{mTextureId}, 0);
                        mTextureId = 0;
                    }
                } catch (Throwable ignored) {
                }
            }
            EGL14.eglMakeCurrent(mEglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT);
            if (mEglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(mEglDisplay, mEglSurface);
                mEglSurface = EGL14.EGL_NO_SURFACE;
            }
            if (mEglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(mEglDisplay, mEglContext);
                mEglContext = EGL14.EGL_NO_CONTEXT;
            }
            EGL14.eglReleaseThread();
            EGL14.eglTerminate(mEglDisplay);
            mEglDisplay = EGL14.EGL_NO_DISPLAY;
        } else {
            mProgram = 0;
            mTextureId = 0;
        }
    }
}
