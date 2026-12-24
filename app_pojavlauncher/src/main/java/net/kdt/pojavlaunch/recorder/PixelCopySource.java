package net.kdt.pojavlaunch.recorder;

import android.graphics.Bitmap;
import android.os.Build;
import android.os.Handler;
import android.view.PixelCopy;
import android.view.SurfaceView;

import androidx.annotation.RequiresApi;

/**
 * API 24+ indirection for {@link PixelCopy}. Keeping every PixelCopy reference
 * in this tiny class means the recorder can still load and run its TextureView
 * fallback on Android 5–6, where {@code android.view.PixelCopy} does not exist.
 */
@RequiresApi(Build.VERSION_CODES.N)
final class PixelCopySource {
    interface Callback {
        void onFinished(boolean success, int result);
    }

    private PixelCopySource() {}

    static void request(SurfaceView source, Bitmap destination, Handler callbackHandler,
                        final Callback callback) {
        PixelCopy.request(source, destination, new PixelCopy.OnPixelCopyFinishedListener() {
            @Override
            public void onPixelCopyFinished(int copyResult) {
                callback.onFinished(copyResult == PixelCopy.SUCCESS, copyResult);
            }
        }, callbackHandler);
    }
}
