package net.kdt.pojavlaunch.recorder;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.media.projection.MediaProjection;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import net.kdt.pojavlaunch.prefs.CrossProcessState;
import net.kdt.pojavlaunch.services.RecorderProjectionService;

import org.json.JSONObject;

import java.io.File;
import java.util.concurrent.ArrayBlockingQueue;

/**
 * Lightweight built-in recorder for the clean game picture.
 *
 * <p><b>What it captures:</b> only the game's own rendering surface — the
 * {@code SurfaceView} (API 24+, via {@link PixelCopy}) or {@code TextureView}
 * (all supported versions, via {@link TextureView#getBitmap(Bitmap)}) owned by
 * {@code MinecraftGLSurface}. On-screen buttons, touch indicators, the FPS HUD,
 * the drawer and Settings live in sibling Android views, so they are never part
 * of the bitmap at all. Nothing is hidden or toggled to fake a clean capture.
 *
 * <p><b>Why it stays light:</b> capture is demand-driven by a fixed-rate tick
 * that immediately drops a frame when the previous copy is still in flight, the
 * encoder queue is full, or no pooled bitmap is free. Bitmaps are preallocated
 * once per session and recycled into a two-slot pool. Encoding uses a hardware
 * H.264 encoder fed from an EGL input surface (GPU scaling/colour conversion),
 * with the muxing/drain loop on its own low-priority worker thread.
 *
 * <p><b>Lifecycle:</b> the activity stops recording on pause/destroy, and
 * {@code MinecraftGLSurface} notifies us when its surface is destroyed. Stop is
 * asynchronous: queued frames are drained, the MP4 is finalized and published to
 * Movies/Evara (or the app's Movies folder fallback), then the listener is told.
 */
public final class GameViewRecorder {
    private static final String TAG = "EvaraRecorder";

    public static final String STATUS_STATE = "recorder_runtime_state";
    public static final String STATUS_MESSAGE = "recorder_runtime_message";
    public static final String STATUS_SAVED = "recorder_last_saved";
    public static final String STATUS_ERROR = "recorder_last_error";

    private static final int BITMAP_POOL_SIZE = 2;
    private static final int ENCODER_QUEUE_CAPACITY = 2;
    private static final int MAX_CONSECUTIVE_COPY_ERRORS = 8;

    public enum State { IDLE, STARTING, RECORDING, STOPPING }

    public interface Listener {
        /** State transition on the main thread. */
        void onStateChanged();

        /**
         * User-facing notice about optional audio capture (e.g. audio capture
         * is unavailable and the clip is being recorded video-only). Main thread.
         */
        void onAudioNotice(@NonNull String message);

        /**
         * Final result on the main thread. {@code savedLocation} is non-null
         * when an MP4 was published; {@code error} is non-null when recording
         * failed. Both are null when a not-yet-started recording was cancelled.
         */
        void onFinished(@Nullable String savedLocation, @Nullable String error);
    }

    private final Context mAppContext;
    private final Handler mMainHandler;
    private Listener mListener;
    private volatile State mState = State.IDLE;
    private String mLastError;
    private String mLastSavedLocation;
    private Session mSession;
    private int mSessionCounter;

    public GameViewRecorder(@NonNull Context context, @Nullable Listener listener) {
        mAppContext = context.getApplicationContext();
        mMainHandler = new Handler(Looper.getMainLooper());
        mListener = listener;
    }

    public void setListener(@Nullable Listener listener) {
        mListener = listener;
    }

    public State getState() {
        return mState;
    }

    public boolean isActive() {
        return mState != State.IDLE;
    }

    public boolean isStarting() {
        return mState == State.STARTING;
    }

    public boolean isRecording() {
        return mState == State.RECORDING;
    }

    public boolean isStopping() {
        return mState == State.STOPPING;
    }

    @Nullable
    public String getLastError() {
        return mLastError;
    }

    @Nullable
    public String getLastSavedLocation() {
        return mLastSavedLocation;
    }

    /** True while the active recording is actually capturing game audio. */
    public boolean isActiveAudio() {
        Session session = mSession;
        return session != null && session.audioActive && session.audioWarning == null;
    }

    @Nullable
    public String getActiveAudioWarning() {
        Session session = mSession;
        return session != null ? session.audioWarning : null;
    }

    /**
     * Starts a recording session. Must be called on the main thread.
     *
     * @param sourceView  the game's own surface view (not the control layout)
     * @param sourceWidth  game surface width in pixels
     * @param sourceHeight game surface height in pixels
     * @param config       chosen quality/fps/audio options
     * @param projection   user-consented MediaProjection when config.audio is true
     * @return true if the session was created and the encoder is starting
     */
    public boolean start(@NonNull View sourceView, int sourceWidth, int sourceHeight,
                         @NonNull RecorderConfig config, @Nullable MediaProjection projection) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            throw new IllegalStateException("GameViewRecorder.start must run on the main thread");
        }
        if (mState != State.IDLE) {
            mLastError = "A recording is already in progress";
            return false;
        }
        mLastError = null;

        if (config.audio) {
            if (!RecorderAudio.isSupported()) {
                mLastError = "Game audio recording needs Android 10+. "
                        + "Turn off Record game audio in Recorder settings for video only.";
                return false;
            }
            if (projection == null) {
                mLastError = "Screen capture permission is required to record game audio";
                return false;
            }
            if (ContextCompat.checkSelfPermission(mAppContext, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                mLastError = "Microphone permission is required to record game audio";
                return false;
            }
        }

        final boolean surfaceView = sourceView instanceof SurfaceView;
        if (surfaceView) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
                mLastError = "Clean game recording needs Android 7.0+ with Alternate Surface. "
                        + "Turn off Alternate Surface in Display settings for TextureView capture.";
                return false;
            }
            SurfaceView sv = (SurfaceView) sourceView;
            SurfaceHolder holder = sv.getHolder();
            Surface surface = holder != null ? holder.getSurface() : null;
            if (surface == null || !surface.isValid()) {
                mLastError = "The game view is not ready yet";
                return false;
            }
        } else if (sourceView instanceof TextureView) {
            TextureView tv = (TextureView) sourceView;
            if (!tv.isAvailable()) {
                mLastError = "The game view is not ready yet";
                return false;
            }
        } else {
            mLastError = "Unsupported game view for recording";
            return false;
        }

        if (sourceWidth <= 0 || sourceHeight <= 0) {
            sourceWidth = sourceView.getWidth();
            sourceHeight = sourceView.getHeight();
        }
        if (sourceWidth <= 0 || sourceHeight <= 0) {
            mLastError = "The game view size is not ready yet";
            return false;
        }

        int[] size = RecorderConfig.computeTargetSize(
                sourceWidth, sourceHeight, config.qualityHeight);
        int targetWidth = size[0];
        int targetHeight = size[1];
        if (targetWidth < 16 || targetHeight < 16) {
            mLastError = "The game view resolution is too small to record";
            return false;
        }
        int bitrate = RecorderConfig.computeBitrate(targetWidth, targetHeight, config.fps);

        File cacheDir = mAppContext.getCacheDir();
        if (cacheDir == null) cacheDir = mAppContext.getFilesDir();
        File tempFile = new File(cacheDir,
                "evara_recording_" + System.currentTimeMillis() + "_" + (++mSessionCounter) + ".mp4");

        Session session = new Session(sourceView, surfaceView, targetWidth, targetHeight,
                config.fps, bitrate, tempFile, config.audio, projection);
        try {
            session.initialize();
        } catch (Throwable t) {
            session.abortBeforeStart();
            mLastError = "Could not start the recorder: " + safeMessage(t);
            Log.w(TAG, "session initialization failed", t);
            return false;
        }

        mSession = session;
        mState = State.STARTING;
        mLastSavedLocation = null;
        writeStatus("starting", "Starting clean recording…");
        notifyStateChanged();
        session.encoder.start();
        return true;
    }

    /** Stops an active session; finalization/publishing happens asynchronously. Main thread. */
    public void stop() {
        if (mSession == null || mState == State.IDLE || mState == State.STOPPING) return;
        Session session = mSession;
        if (mState == State.STARTING) session.cancelled = true;
        mState = State.STOPPING;
        session.requestStop();
        writeStatus("stopping", "Finishing clip…");
        notifyStateChanged();
    }

    /** Stop if active and detach the listener (activity destruction). Main thread. */
    public void release() {
        if (mSession != null && mState != State.IDLE && mState != State.STOPPING) {
            stop();
        }
        mListener = null;
    }

    private void handleEncoderReady(Session session, boolean audioActive,
                                    @Nullable String audioWarning) {
        if (mSession != session) return;
        if (mState != State.STARTING) return; // stop requested while starting
        mState = State.RECORDING;
        session.audioActive = audioActive && audioWarning == null;
        session.audioWarning = audioWarning;
        session.startTicks();
        writeStatus("recording", session.describeActive());
        notifyStateChanged();
        if (audioWarning != null && !audioWarning.trim().isEmpty()) {
            notifyAudioNotice(audioWarning);
        }
    }

    private void handleAudioWarning(Session session, @NonNull String warning) {
        if (mSession != session) return;
        if (mState != State.RECORDING) return;
        session.audioActive = false;
        session.audioWarning = warning;
        writeStatus("recording", session.describeActive());
        notifyStateChanged();
        notifyAudioNotice(warning);
    }

    private void handleEncoderFinished(Session session, @Nullable String savedLocation,
                                       @Nullable String error) {
        if (mSession != session) return;
        session.shutdownCapture();
        session.releaseProjection();
        mSession = null;
        mState = State.IDLE;
        mLastSavedLocation = savedLocation;

        String userError = null;
        if (savedLocation != null) {
            mLastError = null;
            writeStatus("idle", "Saved to " + savedLocation);
            try {
                JSONObject changes = new JSONObject();
                changes.put(STATUS_SAVED, savedLocation);
                changes.put(STATUS_ERROR, "");
                CrossProcessState.merge(mAppContext, changes);
            } catch (Throwable ignored) {}
        } else if (session.cancelled) {
            mLastError = null;
            writeStatus("idle", "Recording cancelled");
        } else {
            userError = error != null ? error
                    : (session.captureFailure != null ? session.captureFailure
                    : "Recording failed");
            mLastError = userError;
            writeStatus("idle", "Recorder idle · last error: " + userError);
            try {
                JSONObject changes = new JSONObject();
                changes.put(STATUS_ERROR, userError);
                changes.put(STATUS_SAVED, "");
                CrossProcessState.merge(mAppContext, changes);
            } catch (Throwable ignored) {}
        }

        notifyStateChanged();
        Listener listener = mListener;
        if (listener != null) listener.onFinished(savedLocation, userError);
    }

    private void notifyStateChanged() {
        Listener listener = mListener;
        if (listener != null) listener.onStateChanged();
    }

    private void notifyAudioNotice(@NonNull String message) {
        Listener listener = mListener;
        if (listener != null) listener.onAudioNotice(message);
    }

    private void writeStatus(String state, String message) {
        try {
            JSONObject changes = new JSONObject();
            changes.put(STATUS_STATE, state);
            changes.put(STATUS_MESSAGE, message);
            CrossProcessState.merge(mAppContext, changes);
        } catch (Throwable ignored) {}
    }

    /**
     * Human-readable status for launcher Settings (reads cross-process state
     * written by the game process; never blocks on the game).
     */
    public static String describeStatus(@Nullable Context context) {
        if (context == null) return "Idle · clips save to Movies/Evara";
        JSONObject state = CrossProcessState.readAll(context);
        String runtime = state.optString(STATUS_STATE, "idle");
        String message = state.optString(STATUS_MESSAGE, null);
        if ("recording".equals(runtime) || "starting".equals(runtime) || "stopping".equals(runtime)) {
            if (message != null && !message.trim().isEmpty()) return message;
            return "Recorder active";
        }
        String error = state.optString(STATUS_ERROR, null);
        if (error != null && !error.trim().isEmpty()) {
            return "Idle · last error: " + error;
        }
        String saved = state.optString(STATUS_SAVED, null);
        if (saved != null && !saved.trim().isEmpty()) {
            return "Idle · last clip: " + saved;
        }
        return "Idle · clips save to Movies/Evara";
    }

    private static String safeMessage(Throwable t) {
        String msg = t.getMessage();
        if (msg == null || msg.trim().isEmpty()) msg = t.getClass().getSimpleName();
        return msg;
    }

    private final class Session {
        final View sourceView;
        final boolean isSurfaceView;
        final int width;
        final int height;
        final int fps;
        final int bitrate;
        final File tempFile;
        final long frameIntervalMs;
        final boolean audioRequested;
        @Nullable MediaProjection projection;
        boolean projectionReleased;
        volatile boolean audioActive;
        @Nullable volatile String audioWarning;

        final ArrayBlockingQueue<RecorderEncoder.Frame> frames =
                new ArrayBlockingQueue<>(ENCODER_QUEUE_CAPACITY);
        final ArrayBlockingQueue<Bitmap> bitmapPool =
                new ArrayBlockingQueue<>(BITMAP_POOL_SIZE);

        HandlerThread captureThread;
        Handler captureHandler;
        RecorderEncoder encoder;

        volatile boolean stopping;
        boolean cancelled;
        volatile String captureFailure;

        // Capture-thread-only state.
        long startNanos;
        long nextTickUptimeMs;
        boolean copyInFlight;
        int consecutiveCopyErrors;
        Bitmap pendingBitmap;
        long pendingPtsNanos;

        final Runnable captureTick = new Runnable() {
            @Override
            public void run() {
                onCaptureTick();
            }
        };

        final PixelCopySource.Callback copyListener = new PixelCopySource.Callback() {
            @Override
            public void onFinished(boolean success, int result) {
                onPixelCopyFinished(success, result);
            }
        };

        Session(View sourceView, boolean isSurfaceView, int width, int height, int fps,
                int bitrate, File tempFile, boolean audioRequested,
                @Nullable MediaProjection projection) {
            this.sourceView = sourceView;
            this.isSurfaceView = isSurfaceView;
            this.width = width;
            this.height = height;
            this.fps = fps;
            this.bitrate = bitrate;
            this.tempFile = tempFile;
            this.frameIntervalMs = Math.max(1L, 1000L / Math.max(1, fps));
            this.audioRequested = audioRequested;
            this.projection = projection;
        }

        void initialize() throws Exception {
            // Preallocate both bitmaps once; steady-state capture allocates nothing.
            for (int i = 0; i < BITMAP_POOL_SIZE; i++) {
                Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                if (bitmap == null) throw new OutOfMemoryError("Bitmap allocation failed");
                bitmapPool.offer(bitmap);
            }
            captureThread = new HandlerThread("EvaraRecorderCapture",
                    android.os.Process.THREAD_PRIORITY_BACKGROUND);
            captureThread.start();
            captureHandler = new Handler(captureThread.getLooper());

            encoder = new RecorderEncoder(width, height, fps, bitrate, tempFile, mAppContext,
                    frames, bitmapPool, audioRequested, projection, new RecorderEncoder.Callback() {
                @Override
                public void onEncoderReady(final boolean audioActive,
                                           @Nullable final String audioWarning) {
                    mMainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            handleEncoderReady(Session.this, audioActive, audioWarning);
                        }
                    });
                }

                @Override
                public void onAudioWarning(@NonNull final String warning) {
                    mMainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            handleAudioWarning(Session.this, warning);
                        }
                    });
                }

                @Override
                public void onEncoderFinished(@Nullable final String savedLocation,
                                              @Nullable final String error) {
                    mMainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            handleEncoderFinished(Session.this, savedLocation, error);
                        }
                    });
                }
            });
        }

        void abortBeforeStart() {
            stopping = true;
            if (captureThread != null) {
                try {
                    captureThread.quitSafely();
                } catch (Throwable ignored) {}
            }
            Bitmap bitmap;
            while ((bitmap = bitmapPool.poll()) != null) {
                try {
                    bitmap.recycle();
                } catch (Throwable ignored) {}
            }
            if (tempFile.exists()) {
                try {
                    tempFile.delete();
                } catch (Throwable ignored) {}
            }
        }

        String describeActive() {
            String audio = (audioRequested && audioActive && audioWarning == null)
                    ? "with audio" : "video only";
            return "Recording clean game view · " + width + "×" + height + " · " + fps
                    + " fps · " + audio;
        }

        void releaseProjection() {
            if (projectionReleased) return;
            projectionReleased = true;
            MediaProjection p = projection;
            projection = null;
            if (p == null) return;
            try {
                p.stop();
            } catch (Throwable ignored) {
            }
            try {
                RecorderProjectionService.stop(mAppContext);
            } catch (Throwable ignored) {
            }
        }

        void startTicks() {
            startNanos = System.nanoTime();
            nextTickUptimeMs = SystemClock.uptimeMillis();
            Handler handler = captureHandler;
            if (handler != null) handler.postAtTime(captureTick, nextTickUptimeMs);
        }

        void requestStop() {
            stopping = true;
            Handler handler = captureHandler;
            if (handler != null) handler.removeCallbacks(captureTick);
            RecorderEncoder enc = encoder;
            if (enc != null) enc.requestStop();
        }

        void shutdownCapture() {
            stopping = true;
            final Handler handler = captureHandler;
            if (handler == null) return;
            handler.removeCallbacks(captureTick);
            handler.post(new Runnable() {
                private int waited;
                @Override
                public void run() {
                    // Let an in-flight PixelCopy callback land before tearing down;
                    // never recycle a bitmap while the framework may still write to it.
                    if (copyInFlight && waited < 200) {
                        waited++;
                        handler.postDelayed(this, 25L);
                        return;
                    }
                    Bitmap bitmap;
                    while ((bitmap = bitmapPool.poll()) != null) {
                        try {
                            bitmap.recycle();
                        } catch (Throwable ignored) {}
                    }
                    // A failed encoder can leave queued frames behind; recycle their buffers.
                    RecorderEncoder.Frame frame;
                    while ((frame = frames.poll()) != null) {
                        try {
                            frame.bitmap.recycle();
                        } catch (Throwable ignored) {}
                    }
                    if (!copyInFlight && pendingBitmap != null) {
                        try {
                            pendingBitmap.recycle();
                        } catch (Throwable ignored) {}
                        pendingBitmap = null;
                    }
                    if (captureThread != null) captureThread.quitSafely();
                }
            });
        }

        void onCaptureTick() {
            if (stopping || mState != State.RECORDING) return;
            try {
                tryCapture();
            } catch (Throwable t) {
                Log.w(TAG, "capture tick failed", t);
                onCopyError(t);
            }
            if (stopping || mState != State.RECORDING) return;
            Handler handler = captureHandler;
            if (handler == null) return;
            long now = SystemClock.uptimeMillis();
            nextTickUptimeMs += frameIntervalMs;
            if (nextTickUptimeMs <= now) nextTickUptimeMs = now + frameIntervalMs;
            handler.postAtTime(captureTick, nextTickUptimeMs);
        }

        void tryCapture() {
            if (isSurfaceView) {
                if (copyInFlight) return;
                if (frames.remainingCapacity() == 0) return;
                SurfaceView surfaceView = (SurfaceView) sourceView;
                SurfaceHolder holder = surfaceView.getHolder();
                Surface surface = holder != null ? holder.getSurface() : null;
                if (surface == null || !surface.isValid()) {
                    onCopyError(new IllegalStateException("Game surface is no longer available"));
                    return;
                }
                Bitmap bitmap = bitmapPool.poll();
                if (bitmap == null) return; // encoder still owns both buffers; drop frame
                pendingBitmap = bitmap;
                pendingPtsNanos = Math.max(0L, System.nanoTime() - startNanos);
                copyInFlight = true;
                try {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
                        throw new IllegalStateException("PixelCopy needs Android 7.0+");
                    }
                    PixelCopySource.request(surfaceView, bitmap, captureHandler, copyListener);
                } catch (Throwable t) {
                    copyInFlight = false;
                    pendingBitmap = null;
                    recycleOrPool(bitmap);
                    onCopyError(t);
                }
            } else {
                if (frames.remainingCapacity() == 0) return;
                Bitmap bitmap = bitmapPool.poll();
                if (bitmap == null) return;
                try {
                    if (((TextureView) sourceView).getBitmap(bitmap) == null) {
                        recycleOrPool(bitmap);
                        onCopyError(new IllegalStateException("TextureView copy failed"));
                        return;
                    }
                } catch (Throwable t) {
                    recycleOrPool(bitmap);
                    onCopyError(t);
                    return;
                }
                consecutiveCopyErrors = 0;
                long pts = Math.max(0L, System.nanoTime() - startNanos);
                enqueueFrame(bitmap, pts);
            }
        }

        void onPixelCopyFinished(boolean success, int copyResult) {
            copyInFlight = false;
            Bitmap bitmap = pendingBitmap;
            pendingBitmap = null;
            if (bitmap == null) return;
            if (!success) {
                recycleOrPool(bitmap);
                onCopyError(new IllegalStateException("PixelCopy failed (" + copyResult + ")"));
                return;
            }
            consecutiveCopyErrors = 0;
            enqueueFrame(bitmap, pendingPtsNanos);
        }

        void enqueueFrame(Bitmap bitmap, long presentationTimeNanos) {
            if (stopping || mState != State.RECORDING) {
                recycleOrPool(bitmap);
                return;
            }
            RecorderEncoder.Frame frame =
                    new RecorderEncoder.Frame(bitmap, presentationTimeNanos);
            if (!frames.offer(frame)) {
                // Encoder is behind: drop this frame instead of queueing latency.
                recycleOrPool(bitmap);
            }
        }

        void recycleOrPool(Bitmap bitmap) {
            if (bitmap == null || bitmap.isRecycled()) return;
            if (stopping || !bitmapPool.offer(bitmap)) {
                try {
                    bitmap.recycle();
                } catch (Throwable ignored) {}
            }
        }

        void onCopyError(Throwable t) {
            consecutiveCopyErrors++;
            if (consecutiveCopyErrors == 1) {
                Log.w(TAG, "capture copy error", t);
            }
            if (consecutiveCopyErrors >= MAX_CONSECUTIVE_COPY_ERRORS) {
                final String reason = "Could not read the game view: " + safeMessage(t);
                captureFailure = reason;
                mMainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (mSession != Session.this || mState == State.IDLE
                                || mState == State.STOPPING) return;
                        mLastError = reason;
                        stop();
                    }
                });
            }
        }
    }
}
