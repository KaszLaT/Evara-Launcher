package net.kdt.pojavlaunch.customcontrols.buttons;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ForegroundColorSpan;
import android.text.style.MetricAffectingSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.res.ResourcesCompat;

import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.customcontrols.ControlData;
import net.kdt.pojavlaunch.customcontrols.ControlLayout;
import net.kdt.pojavlaunch.utils.FpsCounter;
import net.kdt.pojavlaunch.utils.animation.MotionSpec;

/**
 * The canvas FPS read-out — a real control, not a floating label.
 *
 * <p>It is deliberately built on top of {@link ControlButton}, so everything the
 * editor already does for a control works here for free and nothing has to be
 * special-cased:
 * <ul>
 *   <li><b>persistence</b> — it is one {@link ControlData} inside
 *       {@code CustomControls.mControlDataList}, saved/exported/imported with the
 *       layout JSON like any button (the marker is
 *       {@link ControlData#SPECIALBTN_FPS}, no new schema field);</li>
 *   <li><b>move / resize</b> — the existing handle + action row drive it, and
 *       dynamic {@code ${...}} position equations apply unchanged;</li>
 *   <li><b>undo / redo</b> — {@code ControlLayout.pushUndoSnapshot()} already ran
 *       in {@code addControlButton};</li>
 *   <li><b>look</b> — opacity, background, stroke colour/width and corner radius
 *       are the real {@code ControlData} values, applied by
 *       {@code ControlInterface.setBackground()};</li>
 *   <li><b>visibility</b> — display-in-game / display-in-menu and hideability come
 *       from {@link ControlInterface#onGrabState}.</li>
 * </ul>
 *
 * <p>The number itself is never simulated: it is read from
 * {@link FpsCounter#getFps()}, the frame rate measured at the real swap boundary.
 * Its documented contract — {@code >0} a reading, {@code 0} warming up,
 * {@code -1} native bridge not linked yet — is mapped onto three visible states,
 * so the editor (where no game is presenting frames) honestly shows
 * {@code -- FPS} instead of a made-up figure.
 */
public class ControlFps extends ControlButton {

    /** Reads the continuous native sample; the value is never smoothed or capped. */
    private static final long TICK_INTERVAL_MS = 400L;

    private int mShownValue = -1;
    private int mState = STATE_EMPTY;

    private static final int STATE_EMPTY = 0;     // no bridge yet  -> "--"
    private static final int STATE_WARMING = 1;   // 0 presented     -> "0"
    private static final int STATE_LIVE = 2;      // real reading    -> "123"

    private final Paint mPulsePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int mPulseAlpha = 0;
    private ValueAnimator mPulseAnimator;
    @Nullable private Typeface mUnitTypeface;

    private final Runnable mTicker = new Runnable() {
        @Override
        public void run() {
            sample();
            removeCallbacks(this);
            postDelayed(this, TICK_INTERVAL_MS);
        }
    };

    public ControlFps(ControlLayout layout, ControlData properties) {
        super(layout, properties);
        setGravity(Gravity.CENTER);
        setSingleLine(true);
        setIncludeFontPadding(false);
        setTextColor(0xFFF7F4EE);
        // Use the bundled Mojangles bold face for the read-out; its digits share
        // one advance width, so the counter keeps steady as the value ticks. The
        // quiet unit keeps the regular Mojangles face.
        Typeface bold = ResourcesCompat.getFont(getContext(), R.font.mojangles_bold);
        if (bold != null) {
            setTypeface(bold);
            mUnitTypeface = ResourcesCompat.getFont(getContext(), R.font.mojangles_regular);
        } else {
            setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            mUnitTypeface = null;
        }
        mPulsePaint.setColor(0xFFFFFFFF);
        render();
    }

    // ───────────────────────── the read-out never presses a key ─────────────

    @Override
    public void sendKeyPresses(boolean isDown) {
        // FPS is a report, not an input: no key and no special action is sent.
    }

    @Override
    public boolean triggerToggle() {
        return false;
    }

    // ─────────────────────────────── lifecycle ──────────────────────────────

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        removeCallbacks(mTicker);
        postDelayed(mTicker, TICK_INTERVAL_MS);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(mTicker);
        cancelPulse();
        super.onDetachedFromWindow();
    }

    @Override
    public void setProperties(ControlData properties, boolean changePos) {
        super.setProperties(properties, changePos);
        render();
    }

    @Override
    protected void applyBaseTextTint() {
        // ControlFps paints its own number/unit colours (classic warm white or
        // the styled preset's glyph tint) inside render()/applyLook().
    }

    @Override
    protected void onStyleChanged() {
        render();
    }

    @Override
    protected void onVisibilityChanged(android.view.View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE) {
            removeCallbacks(mTicker);
            postDelayed(mTicker, 0L);
        } else {
            removeCallbacks(mTicker);
        }
    }

    // ─────────────────────────────── sampling ───────────────────────────────

    private void sample() {
        int raw = FpsCounter.getFps();
        int state;
        int value;
        if (raw > 0) {
            state = STATE_LIVE;
            // Raw measured rate — no easing, no averaging in the UI layer.
            value = raw;
        } else if (raw == 0) {
            // frames not presented yet — show the truth, not a placeholder number
            state = STATE_WARMING;
            value = 0;
        } else {
            state = STATE_EMPTY;
            value = -1;
        }
        int previous = mShownValue;
        boolean changed = state != mState || value != mShownValue;
        // Only a real move deserves a highlight: a chip that flickers on every
        // tick would be more interesting to look at than the number itself.
        boolean worthHighlighting = state == STATE_LIVE
                && (mState != STATE_LIVE || Math.abs(value - previous) >= 3);
        mState = state;
        mShownValue = value;
        if (changed) {
            render();
            if (worthHighlighting) pulse();
        }
    }

    /** "123 FPS" — the number leads, the unit is quiet; "-- FPS" when idle. */
    private void render() {
        String number = mShownValue > 0 ? String.valueOf(mShownValue)
                : mState == STATE_WARMING ? "0" : "--";
        ControlData props = getProperties();
        boolean showUnit = props == null || props.fpsShowUnit;
        boolean styled = mStyle != null && mStyle.styled;
        setTextColor(styled ? mStyle.tintColor : 0xFFF7F4EE);
        applyLook(props);
        if (!showUnit) {
            setText(number);
            return;
        }
        String text = number + " FPS";
        SpannableString out = new SpannableString(text);
        int unitStart = number.length();
        out.setSpan(new RelativeSizeSpan(0.66f), unitStart, text.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        int unitColor = styled
                ? ((mStyle.tintColor & 0x00FFFFFF) | (0x9A << 24))
                : 0x9AF2F3F5;
        out.setSpan(new ForegroundColorSpan(unitColor), unitStart, text.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        Typeface unitTypeface = mUnitTypeface;
        if (unitTypeface != null) {
            out.setSpan(new TypefaceSpanCompat(unitTypeface), unitStart, text.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        } else {
            out.setSpan(new StyleSpan(Typeface.NORMAL), unitStart, text.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        setText(out);
    }

    /** Applies an already-resolved typeface to a span on every supported API level. */
    private static final class TypefaceSpanCompat extends MetricAffectingSpan {
        @NonNull private final Typeface mTypeface;

        TypefaceSpanCompat(@NonNull Typeface typeface) {
            mTypeface = typeface;
        }

        @Override
        public void updateMeasureState(@NonNull TextPaint paint) {
            apply(paint);
        }

        @Override
        public void updateDrawState(TextPaint paint) {
            apply(paint);
        }

        private void apply(@NonNull TextPaint paint) {
            paint.setTypeface(mTypeface);
        }
    }

    /**
     * Phase 9 — per-control look. Text size follows {@code fpsTextSize} (sp),
     * or auto-fits the control height when 0. A transparent background
     * (bgColor alpha 0, no stroke — set from the editor's toggle) gets a soft
     * text shadow so the number stays readable over any world.
     */
    private void applyLook(ControlData props) {
        if (props == null) return;
        float sp = props.fpsTextSize;
        if (sp <= 0f) {
            float d = getResources().getDisplayMetrics().density;
            float hPx = props.getHeight();
            sp = Math.max(9f, Math.min(28f, (hPx / d) * 0.42f));
        }
        if (Math.abs(getTextSize() / getResources().getDisplayMetrics().scaledDensity - sp) > 0.4f) {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp);
        }
        boolean styled = mStyle != null && mStyle.styled;
        boolean transparent = !styled && ((props.bgColor >>> 24) == 0) && props.strokeWidth <= 0f;
        if (transparent) setShadowLayer(6f, 0f, 1f, 0xCC000000);
        else setShadowLayer(0f, 0f, 0f, 0);
    }

    // ─────────────────────────────── motion ─────────────────────────────────

    /**
     * A short sheen across the chip whenever the value moves. It paints over the
     * control instead of touching alpha, because {@code ControlLayout} owns the
     * view alpha for the user's opacity setting.
     */
    private void pulse() {
        if (!MotionSpec.enabled()) return;
        cancelPulse();
        mPulseAnimator = ValueAnimator.ofInt(26, 0);
        mPulseAnimator.setDuration(380L);
        mPulseAnimator.addUpdateListener(animation -> {
            mPulseAlpha = (int) animation.getAnimatedValue();
            invalidate();
        });
        mPulseAnimator.start();
    }

    private void cancelPulse() {
        if (mPulseAnimator != null) {
            mPulseAnimator.cancel();
            mPulseAnimator = null;
        }
        mPulseAlpha = 0;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (mPulseAlpha <= 0) return;
        mPulsePaint.setAlpha(mPulseAlpha);
        boolean styled = mStyle != null && mStyle.styled;
        float inset = styled ? getStyledInsetPx() : 0f;
        float radius = styled ? getStyledRadiusPx(mStyle, inset)
                : computeCornerRadius(getProperties().cornerRadius);
        float left = inset, top = inset;
        float right = getWidth() - inset, bottom = getHeight() - inset;
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, mPulsePaint);
        // one brighter hairline along the top edge, so the flash reads as glass
        mPulsePaint.setAlpha(Math.min(255, mPulseAlpha * 3));
        float edge = 1.6f * getResources().getDisplayMetrics().density;
        canvas.drawRoundRect(left, top, right, top + edge * 2f, radius, radius, mPulsePaint);
    }
}
