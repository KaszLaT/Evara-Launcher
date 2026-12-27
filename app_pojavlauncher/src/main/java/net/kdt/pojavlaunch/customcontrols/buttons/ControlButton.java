package net.kdt.pojavlaunch.customcontrols.buttons;

import static net.kdt.pojavlaunch.LwjglGlfwKeycode.GLFW_KEY_UNKNOWN;
import static org.lwjgl.glfw.CallbackBridge.sendKeyPress;
import static org.lwjgl.glfw.CallbackBridge.sendMouseButton;

import android.annotation.SuppressLint;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.LinearGradient;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.Base64;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.core.content.res.ResourcesCompat;

import net.kdt.pojavlaunch.EfficientAndroidLWJGLKeycode;
import net.kdt.pojavlaunch.LwjglGlfwKeycode;
import net.kdt.pojavlaunch.MainActivity;
import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.customcontrols.ControlData;
import net.kdt.pojavlaunch.customcontrols.ControlLayout;
import net.kdt.pojavlaunch.customcontrols.CustomControls;
import net.kdt.pojavlaunch.customcontrols.ControlStyle;
import net.kdt.pojavlaunch.customcontrols.commands.ChatCommandEngine;
import net.kdt.pojavlaunch.customcontrols.handleview.EditControlSideDialog;
import net.kdt.pojavlaunch.customcontrols.macros.MacroExecutor;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;

import org.lwjgl.glfw.CallbackBridge;

@SuppressLint({"ViewConstructor", "AppCompatCustomView"})
public class ControlButton extends TextView implements ControlInterface {
    private final Paint mRectPaint = new Paint();
    protected ControlData mProperties;
    private final ControlLayout mControlLayout;

    /* Cache value from the ControlData radius for drawing purposes */
    private float mComputedRadius;

    protected boolean mIsToggled = false;
    protected boolean mIsPointerOutOfBounds = false;

    /* ── Dynamic Button Asset System (foreground icon pass) ─────────── */
    private Bitmap mIconBitmap;
    private pl.droidsonroids.gif.GifDrawable mGifDrawable;
    private final Paint mIconPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final RectF mIconDst = new RectF();
    /** fitCenter auto-padding: fraction of the button kept clear around the icon. */
    private static final float ICON_INSET = 0.14f;

    /* ── Evara 3.4 switchable control style (frosted glass) ─────────── */
    protected ControlStyle.Resolved mStyle = new ControlStyle.Resolved();
    private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mStatePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mStylePill = new RectF();
    private final RectF mStyleRect = new RectF();
    private LinearGradient mFillGradient;
    private int mGradientTopColor, mGradientBottomColor;
    private float mGradientTopY, mGradientBottomY;

    public ControlButton(ControlLayout layout, ControlData properties) {
        super(layout.getContext());
        mControlLayout = layout;
        setGravity(Gravity.CENTER);
        setAllCaps(LauncherPreferences.PREF_BUTTON_ALL_CAPS);
        setTextColor(Color.WHITE);
        setPadding(4, 4, 4, 4);
        setTextSize(14); // Nullify the default size setting
        Typeface mojangles = ResourcesCompat.getFont(getContext(), R.font.mojangles_regular);
        if (mojangles != null) setTypeface(mojangles);
        setOutlineProvider(null); // Disable shadow casting, removing one drawing pass

        //setOnLongClickListener(this);

        //When a button is created, the width/height has yet to be processed to fit the scaling.
        setProperties(preProcessProperties(properties, layout));

        injectBehaviors();
    }

    @Override
    public View getControlView() {return this;}

    public ControlData getProperties() {
        return mProperties;
    }

    public void setProperties(ControlData properties, boolean changePos) {
        mProperties = properties;
        ControlInterface.super.setProperties(properties, changePos);
        mComputedRadius = ControlInterface.super.computeCornerRadius(mProperties.cornerRadius);
        mStyle = ControlStyle.resolve(mProperties);

        if (mProperties.isToggle) {
            //For the toggle layer
            final TypedValue value = new TypedValue();
            getContext().getTheme().resolveAttribute(R.attr.colorAccent, value, true);
            mRectPaint.setColor(value.data);
            mRectPaint.setAlpha(128);
        } else {
            mRectPaint.setColor(Color.WHITE);
            mRectPaint.setAlpha(60);
        }

        applyBaseTextTint();
        applyCustomIcon(properties);
    }

    /**
     * Re-resolves the global/per-control style, applies the right background
     * and repaints. Used on layout changes, live settings sync and editor
     * previews without touching positions, sizes or key handling.
     */
    @Override
    public void setBackground() {
        mStyle = ControlStyle.resolve(mProperties);
        applyBaseTextTint();
        ControlInterface.super.setBackground();
        invalidate();
        onStyleChanged();
    }

    protected void applyBaseTextTint() {
        if (mStyle != null && mStyle.styled) setTextColor(mStyle.tintColor);
        else setTextColor(Color.WHITE);
    }

    /** Hook for subclasses whose text is painted separately (e.g. FPS). */
    protected void onStyleChanged() {}

    private void applyCustomIcon(ControlData properties) {
        setCompoundDrawables(null, null, null, null);
        setText(properties.name);
        releaseIconState();
        if (!properties.hasIcon()) { invalidate(); return; }
        // Foreground icon replaces the label — background layer stays intact.
        setText("");
        if (ControlIconStore.isGif(properties)) {
            try {
                mGifDrawable = new pl.droidsonroids.gif.GifDrawable(properties.iconPath);
                mGifDrawable.setCallback(this);
                if (getVisibility() == VISIBLE && getWindowVisibility() == VISIBLE) mGifDrawable.start();
            } catch (Throwable ignored) { mGifDrawable = null; }
        } else {
            requestIconBitmap();
        }
        invalidate();
    }

    /** Ask the shared store for the icon at this button's pixel bounds. */
    private void requestIconBitmap() {
        if (mProperties == null || !mProperties.hasIcon() || ControlIconStore.isGif(mProperties)) return;
        int w = getWidth() > 0 ? getWidth() : Math.max(1, Math.round(Tools.dpToPx(mProperties.getWidth())));
        int h = getHeight() > 0 ? getHeight() : Math.max(1, Math.round(Tools.dpToPx(mProperties.getHeight())));
        mIconBitmap = ControlIconStore.getIcon(getContext(), mProperties, w, h, () -> {
            // Decoded async — pick it out of the cache and repaint.
            mIconBitmap = ControlIconStore.getIcon(getContext(), mProperties, w, h, null);
            invalidate();
        });
    }

    private void releaseIconState() {
        mIconBitmap = null;
        if (mGifDrawable != null) {
            try { mGifDrawable.stop(); mGifDrawable.recycle(); } catch (Throwable ignored) {}
            mGifDrawable = null;
        }
    }

    /** fitCenter destination box, aspect-preserving, with auto padding. */
    private void computeIconDst(float srcW, float srcH) {
        float availW = getWidth() * (1f - 2f * ICON_INSET);
        float availH = getHeight() * (1f - 2f * ICON_INSET);
        float scale = Math.min(availW / srcW, availH / srcH);
        float w = srcW * scale, h = srcH * scale;
        float l = (getWidth() - w) / 2f, t = (getHeight() - h) / 2f;
        mIconDst.set(l, t, l + w, t + h);
    }

    @Override
    protected boolean verifyDrawable(Drawable who) {
        return who == mGifDrawable || super.verifyDrawable(who);
    }

    @Override
    public void invalidateDrawable(Drawable drawable) {
        if (drawable == mGifDrawable) invalidate();
        else super.invalidateDrawable(drawable);
    }

    /** Performance guardrail: GIF playback halts whenever the control layer hides. */
    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (mGifDrawable == null) return;
        if (visibility == VISIBLE) { if (!mGifDrawable.isRunning()) mGifDrawable.start(); }
        else if (mGifDrawable.isRunning()) mGifDrawable.stop();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (mGifDrawable == null) return;
        if (visibility == VISIBLE) { if (!mGifDrawable.isRunning()) mGifDrawable.start(); }
        else if (mGifDrawable.isRunning()) mGifDrawable.stop();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (mGifDrawable != null && mGifDrawable.isRunning()) mGifDrawable.stop();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        // Re-request at the new pixel bounds so the cache serves the right size.
        if (w > 0 && h > 0 && mProperties != null && mProperties.hasIcon()
                && !ControlIconStore.isGif(mProperties)) requestIconBitmap();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final ControlStyle.Resolved style = mStyle;
        final boolean styled = style != null && style.styled && mProperties != null
                && getWidth() > 0 && getHeight() > 0;
        float inset = 0f, radius = 0f;
        if (styled) {
            inset = getStyledInsetPx();
            radius = getStyledRadiusPx(style, inset);
            drawStyledGlass(canvas, style, inset, radius);
        }

        super.onDraw(canvas);

        // ── Foreground icon pass (fitCenter, aspect ratio kept) ──
        final int iconTint = mProperties == null || mProperties.iconTint == 0
                ? (styled ? style.tintColor : 0)
                : mProperties.iconTint;
        if (mGifDrawable != null) {
            computeIconDst(mGifDrawable.getIntrinsicWidth(), mGifDrawable.getIntrinsicHeight());
            mGifDrawable.setBounds((int) mIconDst.left, (int) mIconDst.top,
                    (int) mIconDst.right, (int) mIconDst.bottom);
            if (iconTint != 0)
                mGifDrawable.setColorFilter(new PorterDuffColorFilter(iconTint, PorterDuff.Mode.SRC_IN));
            else mGifDrawable.setColorFilter(null);
            mGifDrawable.draw(canvas);
        } else if (mProperties != null && mProperties.hasIcon()) {
            if (mIconBitmap == null) requestIconBitmap();
            if (mIconBitmap != null && !mIconBitmap.isRecycled()) {
                computeIconDst(mIconBitmap.getWidth(), mIconBitmap.getHeight());
                mIconPaint.setColorFilter(iconTint != 0
                        ? new PorterDuffColorFilter(iconTint, PorterDuff.Mode.SRC_IN) : null);
                canvas.drawBitmap(mIconBitmap, null, mIconDst, mIconPaint);
            }
        }

        if (styled) {
            drawStyledState(canvas, style, inset, radius);
        } else if (mProperties != null && (mIsToggled || (!mProperties.isToggle && isActivated()))) {
            canvas.drawRoundRect(0, 0, getWidth(), getHeight(), mComputedRadius, mComputedRadius, mRectPaint);
        }
    }

    private static int cl(int value) {
        return Math.max(0, Math.min(255, value));
    }

    protected float getStyledInsetPx() {
        float base = Tools.dpToPx(3f);
        return Math.max(1f, Math.min(base, Math.min(getWidth(), getHeight()) * 0.08f));
    }

    protected float getStyledRadiusPx(ControlStyle.Resolved style, float inset) {
        if (mProperties == null) return 0f;
        return ControlStyle.computeCornerRadiusPx(
                Math.max(0f, getWidth() - inset * 2f),
                Math.max(0f, getHeight() - inset * 2f),
                mProperties.cornerRadius, style.cornerScale);
    }

    /**
     * Paints the frosted-white glass body: inset capsule/rounded tile with a
     * soft diffuse shadow, a faint luminous halo, translucent top-to-bottom
     * gradient fill and a thin rim stroke. Everything stays inside the view's
     * own bounds so the touch box, layout and neighbours never move.
     */
    private void drawStyledGlass(Canvas canvas, ControlStyle.Resolved style, float inset, float radius) {
        final float w = getWidth(), h = getHeight();
        mStylePill.set(inset, inset, w - inset, h - inset);
        final float pillW = mStylePill.width(), pillH = mStylePill.height();
        if (pillW <= 0f || pillH <= 0f) return;

        // Soft diffuse drop shadow. Kept inside the inset so the view's own
        // clip bounds never cut it into a hard edge.
        float shadow = style.shadowStrength / 100f;
        if (shadow > 0f) {
            mShadowPaint.setStyle(Paint.Style.FILL);
            float maxGrow = inset * 0.55f;
            float maxDy = inset * 0.45f;
            for (int i = 4; i >= 1; i--) {
                float t = i / 4f;
                float grow = maxGrow * t;
                float dy = maxDy * t;
                int alpha = Math.round(74f * shadow * (1.08f - t));
                mShadowPaint.setColor(Color.argb(Math.max(0, Math.min(255, alpha)), 0, 0, 0));
                mStyleRect.set(mStylePill.left - grow, mStylePill.top - grow + dy,
                        mStylePill.right + grow, mStylePill.bottom + grow + dy);
                canvas.drawRoundRect(mStyleRect, radius + grow, radius + grow, mShadowPaint);
            }
        }

        // Luminous halo hugging the rim.
        float glow = style.glowStrength / 100f;
        if (glow > 0f) {
            mShadowPaint.setStyle(Paint.Style.STROKE);
            int glowRgb = style.strokeColor & 0x00FFFFFF;
            float unit = Tools.dpToPx(1.8f);
            for (int i = 2; i >= 1; i--) {
                float t = i / 2f;
                float grow = inset * 0.45f * t;
                int alpha = Math.round(58f * glow * (1.25f - t));
                mShadowPaint.setStrokeWidth(unit * t);
                mShadowPaint.setColor((cl(alpha) << 24) | glowRgb);
                mStyleRect.set(mStylePill.left - grow, mStylePill.top - grow,
                        mStylePill.right + grow, mStylePill.bottom + grow);
                canvas.drawRoundRect(mStyleRect, radius + grow, radius + grow, mShadowPaint);
            }
        }

        // Translucent gradient fill.
        if (style.fillTopColor != style.fillBottomColor) {
            if (mFillGradient == null
                    || mGradientTopColor != style.fillTopColor
                    || mGradientBottomColor != style.fillBottomColor
                    || mGradientTopY != mStylePill.top
                    || mGradientBottomY != mStylePill.bottom) {
                mFillGradient = new LinearGradient(0f, mStylePill.top, 0f, mStylePill.bottom,
                        style.fillTopColor, style.fillBottomColor, Shader.TileMode.CLAMP);
                mGradientTopColor = style.fillTopColor;
                mGradientBottomColor = style.fillBottomColor;
                mGradientTopY = mStylePill.top;
                mGradientBottomY = mStylePill.bottom;
            }
            mFillPaint.setShader(mFillGradient);
        } else {
            mFillPaint.setShader(null);
            mFillPaint.setColor(style.fillColor);
        }
        mFillPaint.setStyle(Paint.Style.FILL);
        canvas.drawRoundRect(mStylePill, radius, radius, mFillPaint);

        // Thin luminous rim.
        if (style.strokeWidthDp > 0) {
            ControlLayout parent = getControlLayoutParent();
            float scale = parent == null ? 1f : Math.max(0.2f, parent.getLayoutScale() / 100f);
            float stroke = Math.max(1f, Tools.dpToPx(style.strokeWidthDp) * scale);
            mStrokePaint.setStyle(Paint.Style.STROKE);
            mStrokePaint.setStrokeWidth(stroke);
            mStrokePaint.setColor(style.strokeColor);
            canvas.drawRoundRect(mStylePill, radius, radius, mStrokePaint);
        }
    }

    /** Pressed/toggled overlay plus the small circular toggle indicator dot. */
    private void drawStyledState(Canvas canvas, ControlStyle.Resolved style, float inset, float radius) {
        boolean toggle = mProperties.isToggle;
        boolean active = toggle ? mIsToggled : isActivated();
        if (active) {
            int color = toggle ? style.toggledColor : style.pressedColor;
            int alpha = toggle ? style.toggledAlpha : style.pressedAlpha;
            mStatePaint.setStyle(Paint.Style.FILL);
            mStatePaint.setShader(null);
            mStatePaint.setColor(ControlStyle.overlayAlpha(color, alpha));
            canvas.drawRoundRect(mStylePill, radius, radius, mStatePaint);
        }
        if (toggle && mIsToggled && style.toggleDot) {
            float minSize = Math.min(getWidth(), getHeight());
            float dotR = Math.max(Tools.dpToPx(1.8f), Math.min(Tools.dpToPx(3.5f), minSize * 0.065f));
            float margin = Math.max(dotR * 1.6f, inset * 1.15f);
            float cx = mStylePill.right - margin;
            float cy = mStylePill.top + margin;
            mDotPaint.setStyle(Paint.Style.FILL);
            if (style.strokeWidthDp > 0) {
                mDotPaint.setColor(style.strokeColor);
                canvas.drawCircle(cx, cy, dotR + Tools.dpToPx(1.3f), mDotPaint);
            }
            mDotPaint.setColor(style.tintColor);
            canvas.drawCircle(cx, cy, dotR, mDotPaint);
        }
    }


    public void loadEditValues(EditControlSideDialog editControlPopup){
        editControlPopup.loadValues(getProperties());
    }

    /** Add another instance of the ControlButton to the parent layout */
    public void cloneButton(){
        ControlData cloneData = new ControlData(getProperties());
        cloneData.dynamicX = "0.5 * ${screen_width}";
        cloneData.dynamicY = "0.5 * ${screen_height}";
        ((ControlLayout) getParent()).addControlButton(cloneData);
    }

    /** Remove any trace of this button from the layout */
    public void removeButton() {
        // Be idempotent: a stale editor action row can call this a second time
        // after the view has already been detached, in which case getParent()
        // is null. Use the layout captured at construction as a safe fallback.
        ControlLayout layout = getControlLayoutParent();
        if(layout == null) layout = mControlLayout;
        if(layout != null){
            CustomControls controls = layout.getLayout();
            if(controls != null && controls.mControlDataList != null){
                controls.mControlDataList.remove(getProperties());
            }
        }
        if(getParent() instanceof ViewGroup){
            ((ViewGroup) getParent()).removeView(this);
        }
    }


    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()){
            case MotionEvent.ACTION_MOVE:
                //Send the event to be taken as a mouse action
                if(getProperties().passThruEnabled && CallbackBridge.isGrabbing()){
                    View gameSurface = getControlLayoutParent().getGameSurface();
                    if(gameSurface != null) gameSurface.dispatchTouchEvent(event);
                }

                //If out of bounds
                if(event.getX() < getControlView().getLeft() || event.getX() > getControlView().getRight() ||
                        event.getY() < getControlView().getTop()  || event.getY() > getControlView().getBottom()){
                    if(getProperties().isSwipeable && !mIsPointerOutOfBounds){
                        //Remove keys
                        if(!triggerToggle()) {
                            sendKeyPresses(false);
                        }
                    }
                    mIsPointerOutOfBounds = true;
                    getControlLayoutParent().onTouch(this, event);
                    break;
                }

                //Else if we now are in bounds
                if(mIsPointerOutOfBounds) {
                    getControlLayoutParent().onTouch(this, event);
                    //RE-press the button (macro buttons fire once per gesture)
                    if(getProperties().isSwipeable && !getProperties().isToggle
                            && !getProperties().isMacroControl()){
                        sendKeyPresses(true);
                    }
                }
                mIsPointerOutOfBounds = false;
                break;

            case MotionEvent.ACTION_DOWN: // 0
            case MotionEvent.ACTION_POINTER_DOWN: // 5
                if(!getProperties().isToggle || getProperties().isMacroControl()){
                    sendKeyPresses(true);
                }
                break;

            case MotionEvent.ACTION_UP: // 1
            case MotionEvent.ACTION_CANCEL: // 3
            case MotionEvent.ACTION_POINTER_UP: // 6
                if(getProperties().passThruEnabled){
                    View gameSurface = getControlLayoutParent().getGameSurface();
                    if(gameSurface != null) gameSurface.dispatchTouchEvent(event);
                }
                if(mIsPointerOutOfBounds) getControlLayoutParent().onTouch(this, event);
                mIsPointerOutOfBounds = false;

                if(!triggerToggle()) {
                    sendKeyPresses(false);
                }
                break;

            default:
                return false;
        }

        return super.onTouchEvent(event);
    }



    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    public boolean triggerToggle(){
        //returns true a the toggle system is triggered
        // Macro buttons are press-edge actions: a toggle flag must never turn
        // them into "fire every other tap" or fire again on release.
        if(mProperties.isToggle && !mProperties.isMacroControl()){
            mIsToggled = !mIsToggled;
            invalidate();
            sendKeyPresses(mIsToggled);
            return true;
        }
        return false;
    }

    public void sendKeyPresses(boolean isDown){
        setActivated(isDown);
        // Styled controls paint their pressed overlay from isActivated(); make
        // sure a state flip always schedules a repaint even without a drawable
        // background to propagate the state change through.
        if (mStyle != null && mStyle.styled) invalidate();
        for(int keycode : mProperties.keycodes){
            if(keycode >= GLFW_KEY_UNKNOWN){
                sendKeyPress(keycode, EfficientAndroidLWJGLKeycode.getLwjglChar(keycode), CallbackBridge.getCurrentMods(), isDown);
                CallbackBridge.setModifiers(keycode, isDown);
            }else{
                Log.i("punjabilauncher", "sendSpecialKey("+keycode+","+isDown+")");
                sendSpecialKey(keycode, isDown);
            }
        }
    }

    private void sendSpecialKey(int keycode, boolean isDown){
        switch (keycode) {
            case ControlData.SPECIALBTN_KEYBOARD:
                if(isDown) MainActivity.switchKeyboardState();
                break;

            case ControlData.SPECIALBTN_TOGGLECTRL:
                if(isDown)getControlLayoutParent().toggleControlVisible();
                break;

            case ControlData.SPECIALBTN_VIRTUALMOUSE:
                if(isDown) MainActivity.toggleMouse(getContext());
                break;

            case ControlData.SPECIALBTN_MOUSEPRI:
                sendMouseButton(LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_LEFT, isDown);
                break;

            case ControlData.SPECIALBTN_MOUSEMID:
                sendMouseButton(LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_MIDDLE, isDown);
                break;

            case ControlData.SPECIALBTN_MOUSESEC:
                sendMouseButton(LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_RIGHT, isDown);
                break;

            case ControlData.SPECIALBTN_SCROLLDOWN:
                if (!isDown) CallbackBridge.sendScroll(0, 1d);
                break;

            case ControlData.SPECIALBTN_SCROLLUP:
                if (!isDown) CallbackBridge.sendScroll(0, -1d);
                break;
            case ControlData.SPECIALBTN_MENU:
                mControlLayout.notifyAppMenu();
                break;
            case ControlData.SPECIALBTN_CHATCOMMAND:
                if (isDown) sendChatCommand(mProperties.command);
                break;
            case ControlData.SPECIALBTN_FPS:
                // Read-only control: ControlFps paints it, a press does nothing.
                break;
            case ControlData.SPECIALBTN_MACRO:
                // Fire on the press edge only; release does nothing. The
                // executor owns sequencing and cancellation, and a missing or
                // cleared macro binding is a safe no-op there.
                if (isDown) MacroExecutor.trigger(mProperties.macroId);
                break;
        }
    }

    /**
     * Opens chat/command input, waits a frame for the UI to actually appear,
     * types the payload, then submits it. This avoids the old behaviour where
     * commands only worked when chat was already open or chat stayed stuck.
     */
    private void sendChatCommand(String command) {
        if (command == null) return;
        final String raw = command.trim();
        if (raw.isEmpty()) return;

        // Phase 3 Command Studio: the same old field can now carry a
        // multi-step script (multiple commands, delays, variables, conditions,
        // repeat:) while single-line legacy commands behave exactly as before.
        ChatCommandEngine.execute(getContext(), raw, chatLine -> {
            final boolean useCommandBar = chatLine.startsWith("/");
            final String payload = useCommandBar ? chatLine.substring(1) : chatLine;
            final int openerKey = useCommandBar
                    ? LwjglGlfwKeycode.GLFW_KEY_SLASH
                    : LwjglGlfwKeycode.GLFW_KEY_T;

            CallbackBridge.sendKeyPress(openerKey);
            Tools.MAIN_HANDLER.postDelayed(() -> {
                for (int i = 0; i < payload.length(); i++) {
                    CallbackBridge.sendChar(payload.charAt(i), 0);
                }
                Tools.MAIN_HANDLER.postDelayed(
                        () -> CallbackBridge.sendKeyPress(LwjglGlfwKeycode.GLFW_KEY_ENTER),
                        28
                );
            }, 42);
        });
    }

    @Override
    public boolean hasOverlappingRendering() {
        return false;
    }
}
