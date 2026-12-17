package net.kdt.pojavlaunch.v3;

import android.app.Activity;
import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.view.View;

import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.utils.animation.MotionSpeed;

/**
 * Evara Drift: a very small gyro/accelerometer parallax on the launcher backdrop.
 * Sensor updates are smoothed and only registered while the activity is resumed.
 */
public final class DriftController implements SensorEventListener {
    public static final String PREF_KEY = "evara_drift_enabled";
    private static final float BASE_SCALE = 1.045f;
    private static final float SMOOTH = 0.12f;

    private final Context mAppContext;
    private final View mTarget;
    private final SensorManager mSensorManager;
    @Nullable private final Sensor mSensor;
    private boolean mResumed;
    private boolean mUsingRotationVector;
    private float mSmoothX, mSmoothY;

    private DriftController(Activity activity, View target) {
        mAppContext = activity.getApplicationContext();
        mTarget = target;
        mSensorManager = (SensorManager) mAppContext.getSystemService(Context.SENSOR_SERVICE);
        Sensor sensor = null;
        if (mSensorManager != null) {
            sensor = mSensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            if (sensor != null) mUsingRotationVector = true;
            if (sensor == null) sensor = mSensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        }
        mSensor = sensor;
    }

    @Nullable
    public static DriftController attach(Activity activity, @Nullable View target) {
        if (activity == null || target == null) return null;
        DriftController c = new DriftController(activity, target);
        if (c.mSensor != null) target.setScaleX(BASE_SCALE);
        if (c.mSensor != null) target.setScaleY(BASE_SCALE);
        return c;
    }

    public static boolean isEnabled(Context ctx) {
        try {
            boolean pref = LauncherPreferences.DEFAULT_PREF != null
                    ? LauncherPreferences.DEFAULT_PREF.getBoolean(PREF_KEY, true)
                    : ctx.getSharedPreferences("cslauncher_settings", Context.MODE_PRIVATE)
                    .getBoolean(PREF_KEY, true);
            return pref && MotionSpeed.isEnabled();
        } catch (Throwable t) {
            return false;
        }
    }

    public void resume() {
        mResumed = true;
        refresh();
    }

    public void pause() {
        mResumed = false;
        if (mSensorManager != null) {
            try { mSensorManager.unregisterListener(this); } catch (Throwable ignored) {}
        }
        reset();
    }

    public void destroy() {
        pause();
    }

    /** Re-check the preference; called when returning from Settings. */
    public void refresh() {
        if (!mResumed || mTarget == null) return;
        if (!isEnabled(mAppContext) || mSensor == null || mSensorManager == null) {
            if (mSensorManager != null) {
                try { mSensorManager.unregisterListener(this); } catch (Throwable ignored) {}
            }
            reset();
            return;
        }
        try {
            mSensorManager.unregisterListener(this);
            mSensorManager.registerListener(this, mSensor, SensorManager.SENSOR_DELAY_UI);
        } catch (Throwable ignored) {}
    }

    private void reset() {
        mSmoothX = 0f;
        mSmoothY = 0f;
        if (mTarget == null) return;
        mTarget.setTranslationX(0f);
        mTarget.setTranslationY(0f);
        if (mSensor != null) {
            mTarget.setScaleX(BASE_SCALE);
            mTarget.setScaleY(BASE_SCALE);
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (!mResumed || mTarget == null || !isEnabled(mAppContext)) return;
        float nx, ny;
        if (mUsingRotationVector) {
            if (event.values == null || event.values.length < 3) return;
            // Rotation vector x/y components are sin(angle/2) along the axes; scale up
            // so a comfortable 20-30 degree tilt reaches the full parallax range.
            nx = clamp(event.values[0] * 2.4f);
            ny = clamp(event.values[1] * 2.4f);
        } else {
            if (event.values == null || event.values.length < 3) return;
            nx = clamp(event.values[0] / SensorManager.GRAVITY_EARTH);
            ny = clamp(event.values[1] / SensorManager.GRAVITY_EARTH);
        }
        mSmoothX += (nx - mSmoothX) * SMOOTH;
        mSmoothY += (ny - mSmoothY) * SMOOTH;
        int w = mTarget.getWidth();
        int h = mTarget.getHeight();
        if (w <= 0 || h <= 0) return;
        float maxX = Math.max(dp(5f), w * 0.018f);
        float maxY = Math.max(dp(4f), h * 0.018f);
        // Slight inverted mapping reads as the backdrop floating behind the glass.
        mTarget.setTranslationX(-mSmoothX * maxX);
        mTarget.setTranslationY(mSmoothY * maxY);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private float dp(float value) {
        return value * mAppContext.getResources().getDisplayMetrics().density;
    }

    private static float clamp(float v) {
        return Math.max(-1f, Math.min(1f, v));
    }
}
