package com.kdt;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.DashPathEffect;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.annotation.Nullable;

/**
 * The Evara mark of the animated launch console — a dawn-lit E with a coral
 * spark.
 *
 * <p>The letter is real vector geometry (a single contour that draws the top
 * arm, middle arm and spine in one continuous stroke), so nothing depends on a
 * font. The spark is a four-point star that blooms in after the E lands.
 *
 * <p>Animation timeline, replayed by {@link #startReveal()}:
 * <ol>
 *   <li><b>Draw-on</b> — the E is stroked into existence with a bright tip
 *       travelling ahead of the ink.</li>
 *   <li><b>Bloom</b> — the E flashes a soft gold halo; the coral spark pops in
 *       a beat later.</li>
 *   <li><b>Idle</b> — a warm diagonal light band keeps sweeping across the
 *       mark, the glow breathes, and the whole logo floats by a hair, so the
 *       console never looks frozen while the game loads.</li>
 * </ol>
 */
public final class CsBlockLogoView extends View {

    /** Canonical design space; everything is authored here and scaled to the view. */
    private static final float DESIGN_W = 260f;
    private static final float DESIGN_H = 120f;
    private static final float STROKE = 14f;

    private static final long DRAW_MARK_MS = 780L;
    private static final long SPARK_DELAY_MS = 360L;
    private static final long SPARK_MS = 320L;
    private static final long BLOOM_MS = 420L;
    private static final long IDLE_PERIOD_MS = 3200L;

    /** Spark centre in design coordinates, used for its scale-in. */
    private static final float SPARK_CX = 192f;
    private static final float SPARK_CY = 32f;

    private final Path mPathMark = new Path();
    private final Path mPathSpark = new Path();
    private final Path mScaledMark = new Path();
    private final Path mScaledSpark = new Path();

    private final Paint mInkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mShinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mTipPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mSparkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mSparkGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final PathMeasure mMeasure = new PathMeasure();
    private final Matrix mScaleMatrix = new Matrix();
    private final Matrix mShineMatrix = new Matrix();
    private final float[] mTipPos = new float[2];

    private LinearGradient mInkGradient;
    private LinearGradient mShineGradient;
    private RadialGradient mHaloGradient;

    private float mMarkLength;
    private float mScale = 1f, mOffsetX, mOffsetY;

    private ValueAnimator mAnimator;
    private long mRevealStartedAt = -1L;
    private float mIdlePhase;
    private boolean mInstant;

    public CsBlockLogoView(Context context) { this(context, null); }
    public CsBlockLogoView(Context context, @Nullable AttributeSet attrs) { this(context, attrs, 0); }
    public CsBlockLogoView(Context context, @Nullable AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
        buildMark();

        mInkPaint.setStyle(Paint.Style.STROKE);
        mInkPaint.setStrokeCap(Paint.Cap.ROUND);
        mInkPaint.setStrokeJoin(Paint.Join.ROUND);

        mGlowPaint.setStyle(Paint.Style.STROKE);
        mGlowPaint.setStrokeCap(Paint.Cap.ROUND);
        mGlowPaint.setStrokeJoin(Paint.Join.ROUND);
        mGlowPaint.setColor(0xFFF0B35E);

        mShinePaint.setStyle(Paint.Style.STROKE);
        mShinePaint.setStrokeCap(Paint.Cap.ROUND);
        mShinePaint.setStrokeJoin(Paint.Join.ROUND);

        mTipPaint.setStyle(Paint.Style.FILL);
        mTipPaint.setColor(0xFFFFF4E6);

        mHaloPaint.setStyle(Paint.Style.FILL);

        mSparkPaint.setStyle(Paint.Style.FILL);
        mSparkPaint.setColor(0xFFE8756F);

        mSparkGlowPaint.setStyle(Paint.Style.FILL);
        mSparkGlowPaint.setColor(0xFFE8756F);

        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    // ───────────────────────── geometry ─────────────────────────

    private void buildMark() {
        // E — one continuous contour: top arm, back to the spine, out along the
        // middle arm, back again, then down to the bottom arm. Retracing the
        // middle bar keeps everything in a single contour so the dash-based
        // draw-on travels smoothly from the first terminal to the last.
        mPathMark.reset();
        mPathMark.moveTo(150f, 15f);
        mPathMark.lineTo(52f, 15f);
        mPathMark.lineTo(52f, 60f);
        mPathMark.lineTo(132f, 60f);
        mPathMark.lineTo(52f, 60f);
        mPathMark.lineTo(52f, 105f);
        mPathMark.lineTo(150f, 105f);

        // Four-point spark, filled in coral after the E lands.
        mPathSpark.reset();
        mPathSpark.moveTo(SPARK_CX, SPARK_CY - 20f);
        mPathSpark.lineTo(SPARK_CX + 5.5f, SPARK_CY - 5.5f);
        mPathSpark.lineTo(SPARK_CX + 20f, SPARK_CY);
        mPathSpark.lineTo(SPARK_CX + 5.5f, SPARK_CY + 5.5f);
        mPathSpark.lineTo(SPARK_CX, SPARK_CY + 20f);
        mPathSpark.lineTo(SPARK_CX - 5.5f, SPARK_CY + 5.5f);
        mPathSpark.lineTo(SPARK_CX - 20f, SPARK_CY);
        mPathSpark.lineTo(SPARK_CX - 5.5f, SPARK_CY - 5.5f);
        mPathSpark.close();

        mMeasure.setPath(mPathMark, false);
        mMarkLength = mMeasure.getLength();
    }

    // ───────────────────────── public API ─────────────────────────

    /** Replays the full draw-on. */
    public void startReveal() {
        mInstant = false;
        mRevealStartedAt = -1L;
        ensureAnimator();
        invalidate();
    }

    /** Shows the finished mark without replaying the draw-on. */
    public void showInstantly() {
        mInstant = true;
        ensureAnimator();
        invalidate();
    }

    // ───────────────────────── animation ─────────────────────────

    private void ensureAnimator() {
        if (mAnimator != null && mAnimator.isRunning()) return;
        mAnimator = ValueAnimator.ofFloat(0f, 1f);
        mAnimator.setDuration(IDLE_PERIOD_MS);
        mAnimator.setRepeatCount(ValueAnimator.INFINITE);
        mAnimator.setInterpolator(new LinearInterpolator());
        mAnimator.addUpdateListener(a -> {
            mIdlePhase = (float) a.getAnimatedValue();
            if (mRevealStartedAt < 0L) mRevealStartedAt = SystemClock.uptimeMillis();
            invalidate();
        });
        mAnimator.start();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ensureAnimator();
    }

    @Override protected void onDetachedFromWindow() {
        if (mAnimator != null) { mAnimator.cancel(); mAnimator = null; }
        super.onDetachedFromWindow();
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = resolveSize(Math.round(dp(150)), widthMeasureSpec);
        int desiredHeight = Math.round(width * (DESIGN_H / DESIGN_W));
        int height = resolveSize(desiredHeight, heightMeasureSpec);
        setMeasuredDimension(width, height);
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (w <= 0 || h <= 0) return;

        // Leave room for the stroke and its glow so nothing clips at the edges.
        float pad = STROKE * 0.9f;
        mScale = Math.min(w / (DESIGN_W + pad), h / (DESIGN_H + pad));
        mOffsetX = (w - DESIGN_W * mScale) * 0.5f;
        mOffsetY = (h - DESIGN_H * mScale) * 0.5f;

        mScaleMatrix.reset();
        mScaleMatrix.setScale(mScale, mScale);
        mScaleMatrix.postTranslate(mOffsetX, mOffsetY);
        mPathMark.transform(mScaleMatrix, mScaledMark);
        mPathSpark.transform(mScaleMatrix, mScaledSpark);

        float stroke = STROKE * mScale;
        mInkPaint.setStrokeWidth(stroke);
        mGlowPaint.setStrokeWidth(stroke * 1.05f);
        mShinePaint.setStrokeWidth(stroke * 0.9f);
        mGlowPaint.setMaskFilter(new BlurMaskFilter(Math.max(1f, stroke * 0.55f), BlurMaskFilter.Blur.NORMAL));
        mSparkGlowPaint.setMaskFilter(new BlurMaskFilter(Math.max(1f, stroke * 0.8f), BlurMaskFilter.Blur.NORMAL));

        float top = mOffsetY, bottom = mOffsetY + DESIGN_H * mScale;
        mInkGradient = new LinearGradient(0, top, 0, bottom,
                new int[]{0xFFFFF4E6, 0xFFF6C177, 0xFFC98A3C},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        mInkPaint.setShader(mInkGradient);

        // Narrow travelling band; its position is animated through a local matrix.
        float band = Math.max(24f, w * 0.28f);
        mShineGradient = new LinearGradient(0, 0, band, 0,
                new int[]{0x00FFF4E6, 0x66FFF4E6, 0xFFFFF4E6, 0x66FFF4E6, 0x00FFF4E6},
                new float[]{0f, 0.35f, 0.5f, 0.65f, 1f}, Shader.TileMode.CLAMP);
        mShinePaint.setShader(mShineGradient);

        mHaloGradient = new RadialGradient(w * 0.5f, h * 0.5f, Math.max(1f, Math.min(w, h) * 0.8f),
                new int[]{0x2EF6C177, 0x12E8756F, 0x00E8756F},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
        mHaloPaint.setShader(mHaloGradient);
    }

    @Override protected void onDraw(Canvas canvas) {
        if (getWidth() <= 0 || getHeight() <= 0 || mScale <= 0f) return;

        long elapsed = mInstant || mRevealStartedAt < 0L
                ? Long.MAX_VALUE / 4
                : SystemClock.uptimeMillis() - mRevealStartedAt;

        float pMark = easeOut(clamp01(elapsed / (float) DRAW_MARK_MS));
        float pSpark = easeOut(clamp01((elapsed - SPARK_DELAY_MS) / (float) SPARK_MS));
        float bloom = clamp01((elapsed - DRAW_MARK_MS) / (float) BLOOM_MS);
        boolean settled = pMark >= 1f && pSpark >= 1f;

        // Gentle breathing + float once the mark has landed.
        float breath = (float) Math.sin(mIdlePhase * Math.PI * 2f) * 0.5f + 0.5f;
        float floatY = settled ? (breath - 0.5f) * dp(1.6f) : 0f;

        canvas.save();
        canvas.translate(0f, floatY);

        // Backdrop halo — very faint, gives the mark some air on the black console.
        if (mHaloPaint.getShader() != null) {
            mHaloPaint.setAlpha((int) (46 + 26 * breath * (settled ? 1f : 0.3f)));
            canvas.drawRect(0, 0, getWidth(), getHeight(), mHaloPaint);
        }

        drawMark(canvas, pMark, bloom, breath, settled);
        drawSpark(canvas, pSpark, breath, settled);

        if (settled) drawShine(canvas);

        canvas.restore();
    }

    private void drawMark(Canvas canvas, float progress, float bloom, float breath, boolean settled) {
        float length = mMarkLength * mScale;
        if (progress <= 0f || length <= 0f) return;

        boolean partial = progress < 1f;
        DashPathEffect effect = null;
        if (partial) {
            // One dash as long as the path, offset so only the drawn part shows.
            effect = new DashPathEffect(new float[]{length, length},
                    length * (1f - progress));
        }

        // Glow underlay: strong while the letter lands, then a calm breathing halo.
        float glowAlpha = settled ? 26f + 22f * breath : 30f + 70f * bloom;
        mGlowPaint.setPathEffect(effect);
        mGlowPaint.setAlpha((int) Math.min(255f, glowAlpha));
        canvas.drawPath(mScaledMark, mGlowPaint);

        mInkPaint.setPathEffect(effect);
        mInkPaint.setAlpha(255);
        canvas.drawPath(mScaledMark, mInkPaint);

        // Bright tip riding ahead of the ink while the letter is being drawn.
        if (partial) {
            float target = length * progress;
            mMeasure.setPath(mScaledMark, false);
            float walked = 0f;
            do {
                float segment = mMeasure.getLength();
                if (walked + segment >= target) {
                    if (mMeasure.getPosTan(target - walked, mTipPos, null)) {
                        float r = mInkPaint.getStrokeWidth() * 0.62f;
                        mTipPaint.setAlpha(210);
                        canvas.drawCircle(mTipPos[0], mTipPos[1], r, mTipPaint);
                        mTipPaint.setAlpha(60);
                        canvas.drawCircle(mTipPos[0], mTipPos[1], r * 2.1f, mTipPaint);
                    }
                    break;
                }
                walked += segment;
            } while (mMeasure.nextContour());
        }
    }

    private void drawSpark(Canvas canvas, float progress, float breath, boolean settled) {
        if (progress <= 0f) return;

        float alpha = progress * (settled ? 0.92f + 0.08f * breath : 1f);
        float scale = 0.55f + 0.45f * progress;
        float cx = mOffsetX + SPARK_CX * mScale;
        float cy = mOffsetY + SPARK_CY * mScale;

        canvas.save();
        canvas.scale(scale, scale, cx, cy);
        mSparkGlowPaint.setAlpha((int) (70 * alpha));
        canvas.drawPath(mScaledSpark, mSparkGlowPaint);
        mSparkPaint.setAlpha((int) (255 * alpha));
        canvas.drawPath(mScaledSpark, mSparkPaint);
        canvas.restore();
    }

    /** Diagonal light band travelling across the mark. */
    private void drawShine(Canvas canvas) {
        if (mShineGradient == null) return;
        float w = getWidth();
        float travel = -w * 0.4f + (mIdlePhase * (w * 1.8f));
        mShineMatrix.reset();
        mShineMatrix.setTranslate(travel, 0f);
        mShineMatrix.postRotate(18f, travel, getHeight() * 0.5f);
        mShineGradient.setLocalMatrix(mShineMatrix);

        mShinePaint.setPathEffect(null);
        mShinePaint.setAlpha(150);
        canvas.drawPath(mScaledMark, mShinePaint);
        canvas.drawPath(mScaledSpark, mShinePaint);
    }

    private static float clamp01(float v) { return v < 0f ? 0f : Math.min(v, 1f); }

    private static float easeOut(float t) {
        float inv = 1f - t;
        return 1f - inv * inv * inv;
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }
}
