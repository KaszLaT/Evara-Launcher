package net.kdt.pojavlaunch.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * V4 design-coordinate host.
 *
 * <p>The V4 reference canvas is 2412x1080. Every V4 layout is authored in those
 * pixel coordinates (px units). This container measures its single child at a
 * virtual width derived from the real screen width divided by the height scale
 * and at a fixed 1080 height, then uniformly scales the child by
 * {@code screenHeight / 1080}. Width-responsive anchors (left/right margins,
 * centred tab strip) therefore behave like the reference while every size
 * tracks screen height.</p>
 */
public class V4ScaledFrame extends FrameLayout {

    public static final float DESIGN_HEIGHT = 1080f;

    private float mScale = 1f;
    private int mDesignWidth = 2412;

    public V4ScaledFrame(@NonNull Context context) {
        super(context);
    }

    public V4ScaledFrame(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public V4ScaledFrame(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public float getDesignScale() {
        return mScale;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int height = MeasureSpec.getSize(heightMeasureSpec);
        if (width <= 0 || height <= 0) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }
        mScale = height / DESIGN_HEIGHT;
        mDesignWidth = Math.max(1, Math.round(width / mScale));
        setMeasuredDimension(width, height);

        int childWidthSpec = MeasureSpec.makeMeasureSpec(mDesignWidth, MeasureSpec.EXACTLY);
        int childHeightSpec = MeasureSpec.makeMeasureSpec((int) DESIGN_HEIGHT, MeasureSpec.EXACTLY);
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            child.measure(childWidthSpec, childHeightSpec);
        }
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int designHeight = (int) DESIGN_HEIGHT;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            child.layout(0, 0, mDesignWidth, designHeight);
            child.setPivotX(0f);
            child.setPivotY(0f);
            child.setScaleX(mScale);
            child.setScaleY(mScale);
        }
    }
}
