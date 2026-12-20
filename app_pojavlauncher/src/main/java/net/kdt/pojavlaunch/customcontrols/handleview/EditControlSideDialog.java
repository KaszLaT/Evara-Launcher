package net.kdt.pojavlaunch.customcontrols.handleview;

import static android.view.View.GONE;
import static android.view.View.VISIBLE;

import static net.kdt.pojavlaunch.Tools.currentDisplayMetrics;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import com.kdt.SideDialogView;

import net.kdt.pojavlaunch.Anime;
import net.kdt.pojavlaunch.EfficientAndroidLWJGLKeycode;
import net.kdt.pojavlaunch.MacroManagerActivity;
import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.UiMotion;
import net.kdt.pojavlaunch.colorselector.ColorSelector;
import net.kdt.pojavlaunch.customcontrols.ControlData;
import net.kdt.pojavlaunch.customcontrols.ControlDrawerData;
import net.kdt.pojavlaunch.customcontrols.ControlJoystickData;
import net.kdt.pojavlaunch.customcontrols.ControlStyle;
import net.kdt.pojavlaunch.customcontrols.LauncherControlImportHost;
import net.kdt.pojavlaunch.customcontrols.commands.ChatCommandEngine;
import net.kdt.pojavlaunch.customcontrols.commands.CommandScriptHighlighter;
import net.kdt.pojavlaunch.customcontrols.ControlLayout;
import net.kdt.pojavlaunch.customcontrols.buttons.ControlDrawer;
import net.kdt.pojavlaunch.customcontrols.buttons.ControlInterface;
import net.kdt.pojavlaunch.customcontrols.macros.MacroAction;
import net.kdt.pojavlaunch.customcontrols.macros.MacroDefinition;
import net.kdt.pojavlaunch.customcontrols.macros.MacroPrinter;
import net.kdt.pojavlaunch.customcontrols.macros.MacroRepository;
import net.kdt.pojavlaunch.utils.interfaces.SimpleItemSelectedListener;
import net.kdt.pojavlaunch.utils.interfaces.SimpleSeekBarListener;
import net.kdt.pojavlaunch.utils.interfaces.SimpleTextWatcher;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class EditControlSideDialog extends SideDialogView {

    private final View[] mKeycodeSlots = new View[4];
    public boolean internalChanges = false; // True when we programmatically change stuff.
    private final View.OnLayoutChangeListener mLayoutChangedListener = new View.OnLayoutChangeListener() {
        @Override
        public void onLayoutChange(View v, int left, int top, int right, int bottom, int oldLeft, int oldTop, int oldRight, int oldBottom) {
            if (internalChanges) return;
            if (!isSheetBound()) return; // detached: no width/height fields to feed

            internalChanges = true;
            int width = (int) (safeParseFloat(mWidthEditText.getText().toString()));

            if (width >= 0 && Math.abs(right - width) > 1) {
                mWidthEditText.setText(String.valueOf(right - left));
            }
            int height = (int) (safeParseFloat(mHeightEditText.getText().toString()));
            if (height >= 0 && Math.abs(bottom - height) > 1) {
                mHeightEditText.setText(String.valueOf(bottom - top));
            }

            internalChanges = false;
        }
    };
    private EditText mNameEditText, mWidthEditText, mHeightEditText, mCommandEditText;
    private TextView mCommandTextView, mCommandStatusView;
    private View mCommandActionsRow, mCommandTemplatesButton, mCommandHistoryButton,
            mCommandValidateButton, mCommandImportExportButton;
    @SuppressLint("UseSwitchCompatOrMaterialCode")
    private Switch mToggleSwitch, mPassthroughSwitch, mSwipeableSwitch, mForwardLockSwitch, mAbsoluteTrackingSwitch;
    private Spinner mOrientationSpinner;
    private final TextView[] mKeycodeTextviews = new TextView[4];
    private SeekBar mStrokeWidthSeekbar, mCornerRadiusSeekbar, mAlphaSeekbar;
    // Phase 9 — FPS read-out look (only bound for the FPS element)
    private View mGroupFps;
    private Switch mFpsTransparentSwitch, mFpsUnitSwitch;
    private SeekBar mFpsTextSizeSeekbar;
    private TextView mFpsTextSizeValue;
    private int mFpsSavedBgColor = 0;
    private TextView mStrokePercentTextView, mCornerRadiusPercentTextView, mAlphaPercentTextView;
    private TextView mSelectBackgroundColor, mSelectStrokeColor;
    // Evara 3.4 — optional per-control style overrides (inherit global by default)
    private Spinner mStylePresetSpinner;
    private TextView mStyleFillRow, mStyleStrokeRow, mStyleTintRow, mStyleResetRow;
    private List<String> mSpecialArray;
    private Dialog mSlotPickerDialog;
    private CheckBox mDisplayInGameCheckbox, mDisplayInMenuCheckbox;
    private View mLauncherImportSection, mImportImageButton;
    private View mPickAtlasButton, mIconClearButton, mIconTintApplyButton;
    private EditText mIconTintInput;
    // Macro Engine binding (only shown for a control with SPECIALBTN_MACRO)
    private View mGroupMacro, mMacroManageButton;
    private Spinner mMacroSpinner;
    private TextView mMacroHintView;
    private final List<String> mMacroIds = new ArrayList<>();
    private String mMacroDisplayedId;
    private ControlInterface mCurrentlyEditedButton;

    // ── plain sheet (Phase 11: original simple column) ──
    //
    // Lifecycle contract, because this class has a non-obvious host:
    // SideDialogView throws the whole view tree away when the sheet is dismissed
    // (deflateLayout() nulls mDialogContent) while ControlLayout keeps THIS
    // object alive for reuse (mControlDialog is never dropped). So every binding
    // below is only valid between onInflate() and the next deflate, yet
    // ControlLayout.editControlButton() legitimately calls
    // setCurrentlyEditedButton()/loadValues() while nothing is bound: before the
    // very first appear(), and again on the next open after a dismissal. Those
    // calls must be deferred onto the fresh view tree, never dereferenced.
    // Reading mDialogContent straight away is the NPE that killed every reopen.
    private boolean mPendingButtonSync;
    // onDestroy() drops every binding, but the base class only nulls
    // mDialogContent after the slide-out animation ends. ControlLayout can
    // legitimately push a new button into this dialog during that window, so
    // mDialogContent alone is not a reliable "bindings are live" test.
    private boolean mSheetBound;
    private View mHeaderClose;
    private TextView mTitleView, mSubtitleView;
    private View mRowName, mRowSize, mRowOrientation, mRowIngame,
            mRowInMenu, mRowToggle, mRowPassThrough, mRowSwipeable, mRowForwardLock,
            mRowAbsoluteTracking, mSlotRowTop, mSlotRowBottom, mGroupOpacity, mGroupCorner,
            mGroupStroke, mCommandBlock;
    // Decorative textviews
    private TextView mOrientationTextView, mMappingTextView, mNameTextView,
            mCornerRadiusTextView, mVisibilityTextView, mSizeTextview, mSizeXTextView;

    // Color selector related stuff
    private ColorSelector mColorSelector;
    private final ViewGroup mParent;

    public EditControlSideDialog(Context context, ViewGroup parent) {
        super(context, parent, R.layout.dialog_control_button_setting);
        mParent = parent;
    }

    @Override
    protected void onInflate() {
        bindLayout();
        buildColorSelector();
        loadAdapter();
        setupRealTimeListeners();
        if (mHeaderClose != null) mHeaderClose.setOnClickListener(v -> closeLayer());
        setupRowTargets();
        // Header and host-specific rows — setCurrentlyEditedButton() usually runs a
        // frame before this on the very first open, so re-derive them here instead
        // of shipping an unlabelled sheet.
        applyEditedButtonContext();
        if (mPendingButtonSync) {
            mPendingButtonSync = false;
            if (mCurrentlyEditedButton != null)
                mCurrentlyEditedButton.loadEditValues(EditControlSideDialog.this);
        }
        // Rows whose visibility depends on the host (icon import) are re-derived
        // by applyEditedButtonContext() above, so nothing else has to be replayed.
    }

    /** {@code true} while the base class holds an inflated, fully bound tree. */
    private boolean isSheetBound() {
        return mSheetBound && mDialogContent != null;
    }

    /**
     * Close the visible layer exactly the way a tap on empty canvas does: the
     * colour selector first, then the sheet itself — and when the sheet is the
     * last layer, let the ControlLayout tear down the handle + action row with it.
     */
    public void closeLayer() {
        if (mColorSelector != null && mColorSelector.isDisplaying()) {
            disappearColor();
            return;
        }
        if (mParent instanceof ControlLayout) ((ControlLayout) mParent).removeEditWindow();
        else disappear(true);
    }

    /**
     * Rows are the touch targets for their switch / checkbox, so a tap anywhere
     * on the line works and not only on the 30dp control at its end.
     */
    private void setupRowTargets() {
        bindToggleRow(R.id.btnedit_row_toggle, mToggleSwitch);
        bindToggleRow(R.id.btnedit_row_passthru, mPassthroughSwitch);
        bindToggleRow(R.id.btnedit_row_swipeable, mSwipeableSwitch);
        bindToggleRow(R.id.btnedit_row_forwardlock, mForwardLockSwitch);
        bindToggleRow(R.id.btnedit_row_abstrack, mAbsoluteTrackingSwitch);
        bindCheckRow(R.id.btnedit_row_ingame, mDisplayInGameCheckbox);
        bindCheckRow(R.id.btnedit_row_inmenu, mDisplayInMenuCheckbox);
    }

    /** Bigger touch target: the row toggles the switch, the switch keeps the logic. */
    private void bindToggleRow(int rowId, final android.widget.Switch target) {
        View row = mDialogContent.findViewById(rowId);
        if (row == null || target == null) return;
        row.setOnClickListener(v -> {
            if (row.getVisibility() != VISIBLE) return;
            v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            target.setChecked(!target.isChecked());
        });
    }

    private void bindCheckRow(int rowId, final CheckBox target) {
        View row = mDialogContent.findViewById(rowId);
        if (row == null || target == null) return;
        row.setOnClickListener(v -> {
            if (row.getVisibility() != VISIBLE) return;
            v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            target.setChecked(!target.isChecked());
        });
    }

    @Override
    protected void onDestroy() {
        mSheetBound = false;
        dismissSlotPicker();
        if (mColorSelector != null) mColorSelector.disappear(true);
        // The base class deflates right after this: nothing may be painted onto a
        // detached tree, so every binding is dropped and re-taken in onInflate().
        for (int i = 0; i < mKeycodeSlots.length; i++) {
            mKeycodeSlots[i] = null;
            mKeycodeTextviews[i] = null;
        }
        mHeaderClose = null;
        mTitleView = null;
        mSubtitleView = null;
        mGroupMacro = null;
        mMacroManageButton = null;
        mMacroSpinner = null;
        mMacroHintView = null;
        mMacroDisplayedId = null;
        mMacroIds.clear();
    }

    private void buildColorSelector() {
        mColorSelector = new ColorSelector(mParent.getContext(), mParent, null);
    }

    /**
     * Slide the layout into the visible screen area
     */
    public void appearColor(boolean fromRight, int color) {
        if (mColorSelector == null || !isSheetBound()) return;
        mColorSelector.show(fromRight, color == -1 ? Color.WHITE : color);
    }

    /**
     * Slide out the layout
     */
    public void disappearColor() {
        if (mColorSelector == null) return;
        mColorSelector.disappear(false);
    }

    /**
     * Slide out the first visible layer.
     *
     * @return True if the last layer is disappearing
     */
    public boolean disappearLayer() {
        if (mColorSelector != null && mColorSelector.isDisplaying()) {
            disappearColor();
            return false;
        } else {
            disappear(false);
            return true;
        }
    }

    /**
     * Switch the panels position if needed
     */
    public void adaptPanelPosition() {
        if (mDisplaying && mCurrentlyEditedButton != null
                && mCurrentlyEditedButton.getControlView() != null) {
            boolean isAtRight = mCurrentlyEditedButton.getControlView().getX() + mCurrentlyEditedButton.getControlView().getWidth() / 2f < currentDisplayMetrics.widthPixels / 2f;
            appear(isAtRight);
            if (mColorSelector.isDisplaying()) {
                // keep the picker on the edge opposite to the sheet after a re-dock
                Tools.runOnUiThread(() -> appearColor(!isAtRight, mCurrentlyEditedButton.getProperties().bgColor));
            }
        }
    }

    private void renderFpsTextSizeLabel(int sp) {
        if (mFpsTextSizeValue == null) return;
        mFpsTextSizeValue.setText(sp <= 0 ? "Auto" : sp + " sp");
    }

    public static void setPercentageText(TextView textView, int progress) {
        textView.setText(textView.getContext().getString(R.string.percent_format, progress));
    }

    /* LOADING VALUES */

    /**
     * Load values for basic control data
     */
    public void loadValues(ControlData data) {
        if (!isSheetBound()) {
            // ControlLayout pushes values before/around appear(); replaying them
            // from onInflate() keeps the sheet in sync without touching null views.
            mPendingButtonSync = true;
            return;
        }
        setDefaultVisibilitySetting();
        if (mGroupFps != null) mGroupFps.setVisibility(data.isFpsControl() ? VISIBLE : GONE);
        if (data.isFpsControl()) {
            // A read-out has no keys, no script and no press behaviour to tune, so
            // those rows are hidden instead of being shown empty. (This used to
            // also drop the KEYS/MORE tabs; there are no tabs any more.)
            if (mCommandTextView != null) mCommandTextView.setVisibility(GONE);
            if (mCommandEditText != null) mCommandEditText.setVisibility(GONE);
            if (mCommandActionsRow != null) mCommandActionsRow.setVisibility(GONE);
            if (mCommandStatusView != null) mCommandStatusView.setVisibility(GONE);
            if (mCommandBlock != null) mCommandBlock.setVisibility(GONE);
            // keys / press behaviour rows make no sense for a read-out
            mSlotRowTop.setVisibility(GONE);
            mSlotRowBottom.setVisibility(GONE);
            mMappingTextView.setVisibility(GONE);
            mRowToggle.setVisibility(GONE);
            mRowPassThrough.setVisibility(GONE);
            mRowSwipeable.setVisibility(GONE);
            // Phase 9: the element's own look settings
            boolean transparent = ((data.bgColor >>> 24) == 0) && data.strokeWidth <= 0f;
            if (mFpsTransparentSwitch != null) mFpsTransparentSwitch.setChecked(transparent);
            if (mFpsUnitSwitch != null) mFpsUnitSwitch.setChecked(data.fpsShowUnit);
            if (mFpsTextSizeSeekbar != null) {
                int sp = Math.round(data.fpsTextSize);
                mFpsTextSizeSeekbar.setProgress(sp <= 0 ? 0 : Math.max(9, Math.min(28, sp)));
            }
            renderFpsTextSizeLabel(Math.round(data.fpsTextSize));
        }

        mNameEditText.setText(data.name);
        mWidthEditText.setText(String.valueOf(data.getWidth()));
        mHeightEditText.setText(String.valueOf(data.getHeight()));

        mAlphaSeekbar.setProgress((int) (data.opacity * 100));
        mStrokeWidthSeekbar.setProgress((int) data.strokeWidth * 10);
        mCornerRadiusSeekbar.setProgress((int) data.cornerRadius);

        setPercentageText(mAlphaPercentTextView, (int) (data.opacity * 100));
        setPercentageText(mStrokePercentTextView, (int) data.strokeWidth * 10);
        setPercentageText(mCornerRadiusPercentTextView, (int) data.cornerRadius);

        mToggleSwitch.setChecked(data.isToggle);
        mPassthroughSwitch.setChecked(data.passThruEnabled);
        mSwipeableSwitch.setChecked(data.isSwipeable);

        mDisplayInGameCheckbox.setChecked(data.displayInGame);
        mDisplayInMenuCheckbox.setChecked(data.displayInMenu);

        // Automation scripts persist verbatim in ControlData.command.
        String commandText = data.command == null ? "" : data.command;
        if (!commandText.isEmpty()) {
            net.kdt.pojavlaunch.customcontrols.commands.ChatCommandEngine
                    .recordHistory(mDialogContent.getContext(), commandText);
        }

        refreshKeycodeSlots(data);

        // Chat command field is only relevant for the "Command" special button
        mCommandEditText.setText(data.command == null ? "" : data.command);
        updateCommandVisibility();

        // Macro binding block is only relevant for a Macro special control.
        syncMacroBlock(data);

        // Evara 3.4 — reflect this control's optional style overrides.
        if (mStylePresetSpinner != null) {
            boolean previousInternal = internalChanges;
            internalChanges = true;
            int pos = ControlStyle.presetSpinnerIndex(data.stylePreset);
            if (mStylePresetSpinner.getSelectedItemPosition() != pos) {
                mStylePresetSpinner.setSelection(pos, false);
            }
            internalChanges = previousInternal;
        }
        updateStyleRowLabels(data);
    }

    /**
     * Load values for extended control data
     */
    public void loadValues(ControlDrawerData data) {
        if (!isSheetBound()) {
            // ControlLayout pushes values before/around appear(); replaying them
            // from onInflate() keeps the sheet in sync without touching null views.
            mPendingButtonSync = true;
            return;
        }
        loadValues(data.properties);

        mOrientationSpinner.setSelection(
                ControlDrawerData.orientationToInt(data.orientation));

        // A group has no keys of its own — the whole key grid goes away.
        mSlotRowTop.setVisibility(GONE);
        mSlotRowBottom.setVisibility(GONE);
        mMappingTextView.setVisibility(GONE);

        mRowOrientation.setVisibility(VISIBLE);
        mOrientationTextView.setVisibility(VISIBLE);
        mOrientationSpinner.setVisibility(VISIBLE);

        mRowSwipeable.setVisibility(GONE);
        mRowPassThrough.setVisibility(GONE);
        mRowToggle.setVisibility(GONE);

    }

    /**
     * Load values for the joystick
     */
    public void loadJoystickValues(ControlJoystickData data) {
        if (!isSheetBound()) {
            // ControlLayout pushes values before/around appear(); replaying them
            // from onInflate() keeps the sheet in sync without touching null views.
            mPendingButtonSync = true;
            return;
        }
        loadValues(data);

        mSlotRowTop.setVisibility(GONE);
        mSlotRowBottom.setVisibility(GONE);
        mMappingTextView.setVisibility(GONE);

        // A stick has no label to name and no corners to round.
        mRowName.setVisibility(GONE);
        mGroupCorner.setVisibility(GONE);

        mRowSwipeable.setVisibility(GONE);
        mRowPassThrough.setVisibility(GONE);
        mRowToggle.setVisibility(GONE);

        mRowForwardLock.setVisibility(VISIBLE);
        mForwardLockSwitch.setChecked(data.forwardLock);

        mRowAbsoluteTracking.setVisibility(VISIBLE);
        mAbsoluteTrackingSwitch.setChecked(data.absolute);

    }

    /**
     * Load values for sub buttons
     */
    public void loadSubButtonValues(ControlData data, ControlDrawerData.Orientation drawerOrientation) {
        if (!isSheetBound()) {
            // ControlLayout pushes values before/around appear(); replaying them
            // from onInflate() keeps the sheet in sync without touching null views.
            mPendingButtonSync = true;
            return;
        }
        loadValues(data);

        // Size linked to the parent drawer depending on the drawer settings
        if(drawerOrientation != ControlDrawerData.Orientation.FREE){
            mRowSize.setVisibility(GONE);
            mSizeTextview.setVisibility(GONE);
            mSizeXTextView.setVisibility(GONE);
            mWidthEditText.setVisibility(GONE);
            mHeightEditText.setVisibility(GONE);
        }

        // No conditional, already depends on the parent drawer visibility
        mRowIngame.setVisibility(GONE);
        mRowInMenu.setVisibility(GONE);
        mVisibilityTextView.setVisibility(GONE);
        mDisplayInMenuCheckbox.setVisibility(GONE);
        mDisplayInGameCheckbox.setVisibility(GONE);

    }

    private void loadAdapter() {
        // Keycode slot labels are rendered by refreshKeycodeSlots() and changed
        // through the dedicated per-slot picker dialog; no Spinner is involved.
        mSpecialArray = ControlData.buildSpecialButtonArray();

        // Orientation spinner
        ArrayAdapter<ControlDrawerData.Orientation> adapter = new ArrayAdapter<>(mDialogContent.getContext(), android.R.layout.simple_spinner_item);
        adapter.addAll(ControlDrawerData.getOrientations());
        adapter.setDropDownViewResource(R.layout.item_editor_dropdown);

        mOrientationSpinner.setAdapter(adapter);

        // Evara 3.4 — per-control style override spinner (first entry = inherit)
        if (mStylePresetSpinner != null) {
            ArrayAdapter<String> styleAdapter = new ArrayAdapter<>(mDialogContent.getContext(),
                    R.layout.item_centered_textview, ControlStyle.PRESET_SPINNER_LABELS);
            styleAdapter.setDropDownViewResource(R.layout.item_editor_dropdown);
            mStylePresetSpinner.setAdapter(styleAdapter);
        }

        if (mMacroSpinner != null) refreshMacroAdapter(null);
    }

    // ── Mapping slots + dedicated key picker ────────────────────────────────

    /** Paint the four slot labels from the control's current keycodes. */
    private void refreshKeycodeSlots(ControlData data) {
        if (!isSheetBound() || data == null) return;
        for (int i = 0; i < mKeycodeTextviews.length; i++) {
            TextView label = mKeycodeTextviews[i];
            if (label == null) continue;
            int keycode = i < data.keycodes.length ? data.keycodes[i] : 0;
            label.setText(keycodeLabel(keycode));
        }
    }

    private List<String> specialTokens() {
        if (mSpecialArray == null) mSpecialArray = ControlData.buildSpecialButtonArray();
        return mSpecialArray;
    }

    /** Human label for a stored control keycode (special token or GLFW key). */
    private String keycodeLabel(int keycode) {
        List<String> specials = specialTokens();
        if (keycode < 0) {
            int index = keycode + specials.size();
            if (index >= 0 && index < specials.size()) return specials.get(index);
            return "Key " + keycode;
        }
        String[] keyNames = EfficientAndroidLWJGLKeycode.generateKeyName();
        for (int i = 0; i < keyNames.length; i++) {
            if (EfficientAndroidLWJGLKeycode.getValueByIndex(i) == keycode) {
                return keyNames[i];
            }
        }
        return "Key " + keycode;
    }

    private static final class SlotChoice {
        final int keycode;
        final String label;

        SlotChoice(int keycode, String label) {
            this.keycode = keycode;
            this.label = label;
        }
    }

    /** Every special control token followed by every mapped GLFW key. */
    private List<SlotChoice> buildSlotChoices() {
        List<SlotChoice> choices = new ArrayList<>();
        List<String> specials = specialTokens();
        int specialCount = specials.size();
        for (int i = 0; i < specialCount; i++) {
            choices.add(new SlotChoice(i - specialCount, specials.get(i)));
        }
        String[] keyNames = EfficientAndroidLWJGLKeycode.generateKeyName();
        for (int i = 0; i < keyNames.length; i++) {
            choices.add(new SlotChoice(EfficientAndroidLWJGLKeycode.getValueByIndex(i), keyNames[i]));
        }
        return choices;
    }

    private void openSlotPicker(final int slot) {
        if (!isSheetBound() || mCurrentlyEditedButton == null) return;
        final ControlInterface target = mCurrentlyEditedButton;
        ControlData props = target.getProperties();
        if (slot < 0 || slot >= props.keycodes.length || mKeycodeTextviews[slot] == null) return;
        dismissSlotPicker();

        final Context activityContext = findActivityContext(mDialogContent.getContext());
        View content = LayoutInflater.from(activityContext)
                .inflate(R.layout.dialog_control_slot_picker, null, false);
        TextView title = content.findViewById(R.id.dcsp_title);
        TextView subtitle = content.findViewById(R.id.dcsp_subtitle);
        TextView current = content.findViewById(R.id.dcsp_current);
        EditText search = content.findViewById(R.id.dcsp_search);
        LinearLayout grid = content.findViewById(R.id.dcsp_grid);
        TextView cancel = content.findViewById(R.id.dcsp_cancel);

        title.setText("Slot " + (slot + 1) + " mapping");
        subtitle.setText("Tap a key or special control to assign it to slot " + (slot + 1) + ".");
        current.setText("Current: " + keycodeLabel(props.keycodes[slot]));

        final Dialog dialog = new Dialog(activityContext);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(content);
        dialog.setCanceledOnTouchOutside(true);
        Window pre = dialog.getWindow();
        if (pre != null) {
            pre.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            pre.setDimAmount(0.62f);
            pre.setWindowAnimations(0);
        }
        mSlotPickerDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (mSlotPickerDialog == dialog) mSlotPickerDialog = null;
        });

        final List<SlotChoice> allChoices = buildSlotChoices();
        final Runnable rebuild = () -> {
            String query = search.getText() == null ? ""
                    : search.getText().toString().trim().toLowerCase(Locale.ROOT);
            buildSlotGrid(activityContext, grid, allChoices, query, slot, target, dialog);
        };
        search.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void afterTextChanged(android.text.Editable s) {
                rebuild.run();
            }
        });
        cancel.setOnClickListener(v -> dialog.dismiss());
        UiMotion.pressFeedback(cancel);

        rebuild.run();
        dialog.show();

        Window window = dialog.getWindow();
        if (window != null) {
            float density = activityContext.getResources().getDisplayMetrics().density;
            int screenWidth = activityContext.getResources().getDisplayMetrics().widthPixels;
            int width = (int) Math.min(420 * density, screenWidth - 32 * density);
            window.setLayout(Math.max(1, width), WindowManager.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.CENTER);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }

        content.setAlpha(0f);
        content.setScaleX(0.92f);
        content.setScaleY(0.92f);
        content.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(380)
                .setInterpolator(Anime.OUT_BACK).withLayer().start();
    }

    private void buildSlotGrid(Context ctx, LinearLayout grid, List<SlotChoice> choices,
                               String query, int slot, ControlInterface target, Dialog dialog) {
        grid.removeAllViews();
        ControlData liveProps = target.getProperties();
        int currentKeycode = slot < liveProps.keycodes.length ? liveProps.keycodes[slot] : 0;
        String currentLabel = keycodeLabel(currentKeycode);
        LinearLayout row = null;
        int shown = 0;
        for (SlotChoice choice : choices) {
            if (!query.isEmpty() && !matchesSlotChoice(choice, query)) continue;
            if (shown % 2 == 0) {
                row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                if (shown > 0) rowParams.topMargin = dp(ctx, 7);
                row.setLayoutParams(rowParams);
                grid.addView(row);
            }
            final int column = shown % 2;
            final SlotChoice picked = choice;
            final TextView chip = new TextView(ctx);
            LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(0, dp(ctx, 44), 1f);
            if (column == 0) chipParams.setMargins(0, 0, dp(ctx, 4), 0);
            else chipParams.setMargins(dp(ctx, 4), 0, 0, 0);
            chip.setLayoutParams(chipParams);
            chip.setGravity(Gravity.CENTER);
            boolean selected = choice.keycode == currentKeycode && choice.label.equals(currentLabel);
            chip.setBackgroundResource(selected ? R.drawable.bg_au_card_on : R.drawable.bg_au_chip_neutral);
            chip.setTextColor(ContextCompat.getColor(ctx, selected ? R.color.au_accent : R.color.au_text));
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            chip.setIncludeFontPadding(false);
            chip.setSingleLine(true);
            chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
            chip.setPadding(dp(ctx, 8), 0, dp(ctx, 8), 0);
            chip.setText(choice.label);
            chip.setClickable(true);
            chip.setFocusable(true);
            chip.setOnClickListener(v -> {
                if (slot >= target.getProperties().keycodes.length) return;
                target.getProperties().keycodes[slot] = picked.keycode;
                if (isSheetBound() && mKeycodeTextviews[slot] != null) {
                    mKeycodeTextviews[slot].setText(keycodeLabel(picked.keycode));
                }
                updateCommandVisibility();
                syncMacroBlock(target.getProperties());
                Anime.pulse(chip);
                dialog.dismiss();
            });
            UiMotion.pressFeedback(chip);
            if (row != null) row.addView(chip);
            shown++;
        }
        if (shown == 0) {
            TextView empty = new TextView(ctx);
            empty.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 96)));
            empty.setGravity(Gravity.CENTER);
            empty.setText("No keys match \"" + query + "\"");
            empty.setTextColor(ContextCompat.getColor(ctx, R.color.au_text_mid));
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            grid.addView(empty);
        }
    }

    private static boolean matchesSlotChoice(SlotChoice choice, String query) {
        return choice.label.toLowerCase(Locale.ROOT).contains(query)
                || String.valueOf(choice.keycode).equals(query);
    }

    private void dismissSlotPicker() {
        Dialog dialog = mSlotPickerDialog;
        mSlotPickerDialog = null;
        if (dialog != null) {
            try {
                if (dialog.isShowing()) dialog.dismiss();
            } catch (Throwable ignored) {}
        }
    }

    private static Context findActivityContext(Context context) {
        Context current = context;
        int guard = 0;
        while (current instanceof android.content.ContextWrapper && guard++ < 8) {
            if (current instanceof android.app.Activity) return current;
            Context base = ((android.content.ContextWrapper) current).getBaseContext();
            if (base == null || base == current) break;
            current = base;
        }
        return current instanceof android.app.Activity ? current : context;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    /**
     * Re-reads macro definitions and refreshes the spinner binding. Called
     * whenever the inspector becomes visible again (e.g. returning from the
     * Macro Engine manager).
     */
    public void refreshMacros() {
        if (mCurrentlyEditedButton == null) return;
        if (!isSheetBound()) {
            mPendingButtonSync = true;
            return;
        }
        syncMacroBlock(mCurrentlyEditedButton.getProperties());
    }

    private void syncMacroBlock(ControlData data) {
        if (!isSheetBound() || mGroupMacro == null) return;
        boolean isMacro = data != null && data.isMacroControl();
        mGroupMacro.setVisibility(isMacro ? VISIBLE : GONE);
        if (mRowToggle != null) {
            if (isMacro) {
                mRowToggle.setVisibility(GONE);
            } else if (data != null && !data.isFpsControl()) {
                mRowToggle.setVisibility(VISIBLE);
            }
        }
        if (!isMacro) return;
        refreshMacroAdapter(data.macroId);
    }

    private void refreshMacroAdapter(String selectedId) {
        if (!isSheetBound() || mMacroSpinner == null) return;
        Context ctx = mDialogContent.getContext();
        List<MacroDefinition> macros;
        try {
            macros = MacroRepository.getAll();
        } catch (Throwable t) {
            macros = new ArrayList<>();
        }
        mMacroIds.clear();
        List<String> labels = new ArrayList<>();
        mMacroIds.add(null);
        labels.add(macros.isEmpty() ? "No macros yet — tap Manage" : "None");
        String normalized = (selectedId == null || selectedId.trim().isEmpty()) ? null : selectedId;
        boolean found = normalized == null;
        MacroDefinition bound = null;
        for (MacroDefinition macro : macros) {
            if (macro == null) continue;
            int count = macro.actions == null ? 0 : macro.actions.size();
            mMacroIds.add(macro.id);
            labels.add(macro.name + "  ·  " + count + (count == 1 ? " step" : " steps"));
            if (normalized != null && normalized.equals(macro.id)) {
                found = true;
                bound = macro;
            }
        }
        if (!found) {
            mMacroIds.add(normalized);
            labels.add(MacroRepository.describeMissing(normalized));
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(ctx,
                R.layout.item_centered_textview, labels);
        adapter.setDropDownViewResource(R.layout.item_editor_dropdown);
        int selection = 0;
        for (int i = 0; i < mMacroIds.size(); i++) {
            String id = mMacroIds.get(i);
            if (normalized == null ? id == null : normalized.equals(id)) {
                selection = i;
                break;
            }
        }
        boolean previousInternal = internalChanges;
        internalChanges = true;
        mMacroDisplayedId = normalized;
        mMacroSpinner.setAdapter(adapter);
        mMacroSpinner.setSelection(selection, false);
        internalChanges = previousInternal;
        renderMacroHint(bound, normalized);
    }

    private void renderMacroHint(MacroDefinition macro, String selectedId) {
        if (mMacroHintView == null) return;
        if (selectedId == null) {
            mMacroHintView.setText("No macro bound. Pick one or tap Manage to build a sequence.");
            return;
        }
        if (macro == null) {
            mMacroHintView.setText("This macro was deleted. Pick another or tap Manage.");
            return;
        }
        List<MacroAction> actions = macro.actions;
        if (actions == null || actions.isEmpty()) {
            mMacroHintView.setText("No steps yet — tap Manage to add key and wait actions.");
        } else {
            mMacroHintView.setText(actions.size() + (actions.size() == 1 ? " step: " : " steps: ")
                    + MacroPrinter.summarize(actions, 4));
        }
    }

    /**
     * Show the chat-command input row only when the currently edited button
     * uses the {@link ControlData#SPECIALBTN_CHATCOMMAND} special keycode.
     */
    private void updateCommandVisibility() {
        boolean isCommand = false;
        for (int keycode : mCurrentlyEditedButton.getProperties().keycodes) {
            if (keycode == ControlData.SPECIALBTN_CHATCOMMAND) {
                isCommand = true;
                break;
            }
        }
        // A read-out has no script to edit: even a tab switch that asks for this
        // block again must not resurrect the command row for an FPS control.
        if (mCurrentlyEditedButton.getProperties().isFpsControl()) isCommand = false;
        int visibility = isCommand ? View.VISIBLE : View.GONE;
        if (mCommandBlock != null) mCommandBlock.setVisibility(visibility);
        mCommandTextView.setVisibility(visibility);
        mCommandEditText.setVisibility(visibility);
        if (mCommandActionsRow != null) mCommandActionsRow.setVisibility(visibility);
        if (mCommandStatusView != null) mCommandStatusView.setVisibility(visibility);
        if (isCommand) updateCommandStatus(null);
    }

    /**
     * Every grouped row/panel of the new sheet, restored explicitly instead of
     * blindly flipping direct children (the panel swap nests the controls now).
     * The per-control-type methods below then hide what does not apply.
     */
    private void setDefaultVisibilitySetting() {
        if (!isSheetBound()) return;
        View[] reset = { mRowName, mRowSize, mGroupOpacity, mGroupStroke, mGroupCorner,
                mSlotRowTop, mSlotRowBottom, mMappingTextView, mRowIngame, mRowInMenu,
                mVisibilityTextView, mRowToggle, mRowPassThrough, mRowSwipeable,
                mCommandTextView, mCommandEditText, mCommandActionsRow, mCommandStatusView };
        for (View v : reset) {
            if (v != null) v.setVisibility(VISIBLE);
        }
        mRowOrientation.setVisibility(GONE);
        mRowForwardLock.setVisibility(GONE);
        mRowAbsoluteTracking.setVisibility(GONE);
        if (mGroupMacro != null) mGroupMacro.setVisibility(GONE);
        mOrientationSpinner.setVisibility(GONE);
        mOrientationTextView.setVisibility(GONE);
        for (TextView keycodeView : mKeycodeTextviews) {
            if (keycodeView != null) keycodeView.setVisibility(VISIBLE);
        }
    }

    /** Validate silently while typing, loudly when Validate is tapped. */
    private void updateCommandStatus(@androidx.annotation.Nullable String forcedMessage) {
        if (!isSheetBound() || mCommandStatusView == null || mCommandEditText == null) return;
        Context ctx = mDialogContent.getContext();
        String script = mCommandEditText.getText() != null
                ? mCommandEditText.getText().toString() : "";
        ChatCommandEngine.ValidationResult result = ChatCommandEngine.validate(script);

        if (forcedMessage != null) {
            mCommandStatusView.setText(forcedMessage);
            mCommandStatusView.setTextColor(0xFFCFC9BE);
        } else if (!result.isValid()) {
            mCommandStatusView.setText(ctx.getString(R.string.customctrl_command_error_line,
                    result.errorLine, result.error));
            mCommandStatusView.setTextColor(0xFFDE9A96);
        } else if (result.steps.isEmpty()) {
            mCommandStatusView.setText(R.string.customctrl_command_empty);
            mCommandStatusView.setTextColor(0xFF868D97);
        } else {
            mCommandStatusView.setText(ctx.getString(R.string.customctrl_command_ready,
                    result.steps.size()));
            mCommandStatusView.setTextColor(0xFFA9C6B4);
        }
    }

    private void bindLayout() {
        mNameEditText = mDialogContent.findViewById(R.id.editName_editText);
        mWidthEditText = mDialogContent.findViewById(R.id.editSize_editTextX);
        mHeightEditText = mDialogContent.findViewById(R.id.editSize_editTextY);
        mToggleSwitch = mDialogContent.findViewById(R.id.checkboxToggle);
        mPassthroughSwitch = mDialogContent.findViewById(R.id.checkboxPassThrough);
        mSwipeableSwitch = mDialogContent.findViewById(R.id.checkboxSwipeable);
        mForwardLockSwitch = mDialogContent.findViewById(R.id.checkboxForwardLock);
        mAbsoluteTrackingSwitch = mDialogContent.findViewById(R.id.checkboxAbsoluteFingerTracking);
        mKeycodeSlots[0] = mDialogContent.findViewById(R.id.editMapping_slot_1);
        mKeycodeSlots[1] = mDialogContent.findViewById(R.id.editMapping_slot_2);
        mKeycodeSlots[2] = mDialogContent.findViewById(R.id.editMapping_slot_3);
        mKeycodeSlots[3] = mDialogContent.findViewById(R.id.editMapping_slot_4);
        mKeycodeTextviews[0] = mDialogContent.findViewById(R.id.mapping_1_textview);
        mKeycodeTextviews[1] = mDialogContent.findViewById(R.id.mapping_2_textview);
        mKeycodeTextviews[2] = mDialogContent.findViewById(R.id.mapping_3_textview);
        mKeycodeTextviews[3] = mDialogContent.findViewById(R.id.mapping_4_textview);
        mOrientationSpinner = mDialogContent.findViewById(R.id.editOrientation_spinner);
        mStrokeWidthSeekbar = mDialogContent.findViewById(R.id.editStrokeWidth_seekbar);
        mCornerRadiusSeekbar = mDialogContent.findViewById(R.id.editCornerRadius_seekbar);
        mAlphaSeekbar = mDialogContent.findViewById(R.id.editButtonOpacity_seekbar);
        mSelectBackgroundColor = mDialogContent.findViewById(R.id.editBackgroundColor_textView);
        mSelectStrokeColor = mDialogContent.findViewById(R.id.editStrokeColor_textView);
        mStrokePercentTextView = mDialogContent.findViewById(R.id.editStrokeWidth_textView_percent);
        mAlphaPercentTextView = mDialogContent.findViewById(R.id.editButtonOpacity_textView_percent);
        mCornerRadiusPercentTextView = mDialogContent.findViewById(R.id.editCornerRadius_textView_percent);
        mDisplayInGameCheckbox = mDialogContent.findViewById(R.id.visibility_game_checkbox);
        mDisplayInMenuCheckbox = mDialogContent.findViewById(R.id.visibility_menu_checkbox);
        mLauncherImportSection = mDialogContent.findViewById(R.id.launcher_control_import_section);
        mGroupFps = mDialogContent.findViewById(R.id.btnedit_group_fps);
        mFpsTransparentSwitch = mDialogContent.findViewById(R.id.checkboxFpsTransparent);
        mFpsUnitSwitch = mDialogContent.findViewById(R.id.checkboxFpsUnit);
        mFpsTextSizeSeekbar = mDialogContent.findViewById(R.id.editFpsTextSize_seekbar);
        mFpsTextSizeValue = mDialogContent.findViewById(R.id.editFpsTextSize_textView_percent);
        mImportImageButton = mDialogContent.findViewById(R.id.control_import_image);
        mPickAtlasButton = mDialogContent.findViewById(R.id.control_pick_atlas);
        mIconClearButton = mDialogContent.findViewById(R.id.control_icon_clear);
        mIconTintApplyButton = mDialogContent.findViewById(R.id.control_icon_tint_apply);
        mIconTintInput = mDialogContent.findViewById(R.id.control_icon_tint_input);
        mStylePresetSpinner = mDialogContent.findViewById(R.id.editStylePreset_spinner);
        mStyleFillRow = mDialogContent.findViewById(R.id.editStyleFill_textView);
        mStyleStrokeRow = mDialogContent.findViewById(R.id.editStyleStroke_textView);
        mStyleTintRow = mDialogContent.findViewById(R.id.editStyleTint_textView);
        mStyleResetRow = mDialogContent.findViewById(R.id.editStyleReset_textView);
        mGroupMacro = mDialogContent.findViewById(R.id.btnedit_group_macro);
        mMacroSpinner = mDialogContent.findViewById(R.id.editMacro_spinner);
        mMacroManageButton = mDialogContent.findViewById(R.id.editMacro_manage);
        mMacroHintView = mDialogContent.findViewById(R.id.editMacro_hint);

        mCommandTextView = mDialogContent.findViewById(R.id.editCommand_textView);
        mCommandEditText = mDialogContent.findViewById(R.id.editCommand_editText);
        mCommandActionsRow = mDialogContent.findViewById(R.id.editCommand_actions);
        mCommandStatusView = mDialogContent.findViewById(R.id.editCommand_status);
        mCommandTemplatesButton = mDialogContent.findViewById(R.id.editCommand_templates);
        mCommandHistoryButton = mDialogContent.findViewById(R.id.editCommand_history);
        mCommandValidateButton = mDialogContent.findViewById(R.id.editCommand_validate);
        mCommandImportExportButton = mDialogContent.findViewById(R.id.editCommand_import_export);

        // Live automation syntax highlighting (zero text mutation).
        CommandScriptHighlighter.attach(mCommandEditText);

        // header close + row containers
        mHeaderClose = mDialogContent.findViewById(R.id.btnedit_close);
        mTitleView = mDialogContent.findViewById(R.id.btnedit_title);
        mSubtitleView = mDialogContent.findViewById(R.id.btnedit_subtitle);
        mRowName = mDialogContent.findViewById(R.id.btnedit_row_name);
        mRowSize = mDialogContent.findViewById(R.id.btnedit_row_size);
        mRowOrientation = mDialogContent.findViewById(R.id.btnedit_row_orientation);
        mRowIngame = mDialogContent.findViewById(R.id.btnedit_row_ingame);
        mRowInMenu = mDialogContent.findViewById(R.id.btnedit_row_inmenu);
        mRowToggle = mDialogContent.findViewById(R.id.btnedit_row_toggle);
        mRowPassThrough = mDialogContent.findViewById(R.id.btnedit_row_passthru);
        mRowSwipeable = mDialogContent.findViewById(R.id.btnedit_row_swipeable);
        mRowForwardLock = mDialogContent.findViewById(R.id.btnedit_row_forwardlock);
        mRowAbsoluteTracking = mDialogContent.findViewById(R.id.btnedit_row_abstrack);
        mSlotRowTop = mDialogContent.findViewById(R.id.btnedit_slot_row_top);
        mSlotRowBottom = mDialogContent.findViewById(R.id.btnedit_slot_row_bottom);
        mGroupOpacity = mDialogContent.findViewById(R.id.btnedit_group_opacity);
        mGroupCorner = mDialogContent.findViewById(R.id.btnedit_group_corner);
        mGroupStroke = mDialogContent.findViewById(R.id.btnedit_group_stroke);
        mCommandBlock = mDialogContent.findViewById(R.id.btnedit_command_block);

        //Decorative stuff
        mMappingTextView = mDialogContent.findViewById(R.id.editMapping_textView);
        mOrientationTextView = mDialogContent.findViewById(R.id.editOrientation_textView);
        mNameTextView = mDialogContent.findViewById(R.id.editName_textView);
        mCornerRadiusTextView = mDialogContent.findViewById(R.id.editCornerRadius_textView);
        mVisibilityTextView = mDialogContent.findViewById(R.id.visibility_textview);
        mSizeTextview = mDialogContent.findViewById(R.id.editSize_textView);
        mSizeXTextView = mDialogContent.findViewById(R.id.editSize_x_textView);
        // Last statement: isSheetBound() may only turn true once every view the
        // loaders dereference has been bound.
        mSheetBound = true;
    }

    /**
     * A long function linking all the displayed data on the popup and,
     * the currently edited mCurrentlyEditedButton
     * @noinspection SuspiciousNameCombination
     */
    private void setupRealTimeListeners() {
        if (mImportImageButton != null) mImportImageButton.setOnClickListener(v -> {
            Context context = mParent.getContext();
            if (context instanceof LauncherControlImportHost && mCurrentlyEditedButton != null) {
                ((LauncherControlImportHost) context).requestControlImage(mCurrentlyEditedButton);
            }
        });

        // ── Dynamic Button Asset System ──────────────────────────────
        if (mPickAtlasButton != null) mPickAtlasButton.setOnClickListener(v -> {
            if (mCurrentlyEditedButton == null) return;
            McAtlasPickerDialog.show(mParent.getContext(), (source, u, vv, w, h) -> {
                net.kdt.pojavlaunch.customcontrols.ControlData props = mCurrentlyEditedButton.getProperties();
                props.iconType = net.kdt.pojavlaunch.customcontrols.ControlData.ICON_MINECRAFT_ATLAS;
                props.atlasSource = source;
                props.atlasRect = new int[]{u, vv, w, h};
                props.iconPath = null;
                props.customIcon = null;
                mCurrentlyEditedButton.setProperties(props);
            });
        });

        if (mIconTintApplyButton != null) mIconTintApplyButton.setOnClickListener(v -> {
            if (mCurrentlyEditedButton == null) return;
            net.kdt.pojavlaunch.customcontrols.ControlData props = mCurrentlyEditedButton.getProperties();
            String raw = mIconTintInput == null || mIconTintInput.getText() == null
                    ? "" : mIconTintInput.getText().toString().trim();
            if (raw.isEmpty()) {
                props.iconTint = 0;
            } else {
                try {
                    if (!raw.startsWith("#")) raw = "#" + raw;
                    props.iconTint = android.graphics.Color.parseColor(raw);
                } catch (IllegalArgumentException e) {
                    android.widget.Toast.makeText(mParent.getContext(),
                            "Invalid hex color — use #RRGGBB", android.widget.Toast.LENGTH_SHORT).show();
                    return;
                }
            }
            mCurrentlyEditedButton.setProperties(props);
        });

        if (mIconClearButton != null) mIconClearButton.setOnClickListener(v -> {
            if (mCurrentlyEditedButton == null) return;
            net.kdt.pojavlaunch.customcontrols.ControlData props = mCurrentlyEditedButton.getProperties();
            props.iconType = net.kdt.pojavlaunch.customcontrols.ControlData.ICON_NONE;
            props.iconPath = null;
            props.atlasSource = null;
            props.atlasRect = null;
            props.iconTint = 0;
            props.customIcon = null;
            mCurrentlyEditedButton.setProperties(props);
            if (mIconTintInput != null) mIconTintInput.setText("");
        });
        mNameEditText.addTextChangedListener((SimpleTextWatcher) s -> {
            if (internalChanges) return;

            mCurrentlyEditedButton.getProperties().name = s.toString();

            // Cheap and unoptimized, doesn't break the abstraction layer
            mCurrentlyEditedButton.setProperties(mCurrentlyEditedButton.getProperties(), false);
        });

        mWidthEditText.addTextChangedListener((SimpleTextWatcher) s -> {
            if (internalChanges) return;

            float width = safeParseFloat(s.toString());
            if (width >= 0) {
                mCurrentlyEditedButton.getProperties().setWidth(width);
                if (mCurrentlyEditedButton.getProperties() instanceof ControlJoystickData) {
                    // Joysticks are square
                     mCurrentlyEditedButton.getProperties().setHeight(width);
                }
                mCurrentlyEditedButton.updateProperties();
            }
        });

        mHeightEditText.addTextChangedListener((SimpleTextWatcher) s -> {
            if (internalChanges) return;

            float height = safeParseFloat(s.toString());
            if (height >= 0) {
                mCurrentlyEditedButton.getProperties().setHeight(height);
                if (mCurrentlyEditedButton.getProperties() instanceof ControlJoystickData) {
                    // Joysticks are square
                    mCurrentlyEditedButton.getProperties().setWidth(height);
                }
                mCurrentlyEditedButton.updateProperties();
            }
        });

        mSwipeableSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (internalChanges) return;
            mCurrentlyEditedButton.getProperties().isSwipeable = isChecked;
        });
        mToggleSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (internalChanges) return;
            mCurrentlyEditedButton.getProperties().isToggle = isChecked;
        });
        mPassthroughSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (internalChanges) return;
            mCurrentlyEditedButton.getProperties().passThruEnabled = isChecked;
        });
        mForwardLockSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (internalChanges) return;
            if(mCurrentlyEditedButton.getProperties() instanceof ControlJoystickData){
                ((ControlJoystickData) mCurrentlyEditedButton.getProperties()).forwardLock = isChecked;
            }
        });
        mAbsoluteTrackingSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (internalChanges) return;
            if(mCurrentlyEditedButton.getProperties() instanceof ControlJoystickData){
                ((ControlJoystickData) mCurrentlyEditedButton.getProperties()).absolute = isChecked;
            }
        });

        mAlphaSeekbar.setOnSeekBarChangeListener((SimpleSeekBarListener) (seekBar, progress, fromUser) -> {
            if (internalChanges) return;
            mCurrentlyEditedButton.getProperties().opacity = mAlphaSeekbar.getProgress() / 100f;
            mCurrentlyEditedButton.getControlView().setAlpha(mAlphaSeekbar.getProgress() / 100f);
            setPercentageText(mAlphaPercentTextView, progress);
        });

        mStrokeWidthSeekbar.setOnSeekBarChangeListener((SimpleSeekBarListener) (seekBar, progress, fromUser) -> {
            if (internalChanges) return;
            mCurrentlyEditedButton.getProperties().strokeWidth = mStrokeWidthSeekbar.getProgress() / 10F;
            mCurrentlyEditedButton.setBackground();
            setPercentageText(mStrokePercentTextView, progress);
        });

        // ── Phase 9: FPS read-out look ──
        if (mFpsTransparentSwitch != null) {
            mFpsTransparentSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (internalChanges || mCurrentlyEditedButton == null) return;
                ControlData props = mCurrentlyEditedButton.getProperties();
                if (isChecked) {
                    // remember the chip colour so switching back restores it
                    if ((props.bgColor >>> 24) != 0) mFpsSavedBgColor = props.bgColor;
                    props.bgColor = 0x00000000;
                    props.strokeWidth = 0f;
                } else {
                    props.bgColor = mFpsSavedBgColor != 0 ? mFpsSavedBgColor : 0x8C141519;
                }
                internalChanges = true;
                mStrokeWidthSeekbar.setProgress((int) props.strokeWidth * 10);
                setPercentageText(mStrokePercentTextView, (int) props.strokeWidth * 10);
                internalChanges = false;
                mCurrentlyEditedButton.setBackground();
                mCurrentlyEditedButton.setProperties(props, false);
            });
        }
        if (mFpsUnitSwitch != null) {
            mFpsUnitSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (internalChanges || mCurrentlyEditedButton == null) return;
                ControlData props = mCurrentlyEditedButton.getProperties();
                props.fpsShowUnit = isChecked;
                mCurrentlyEditedButton.setProperties(props, false);
            });
        }
        if (mFpsTextSizeSeekbar != null) {
            mFpsTextSizeSeekbar.setOnSeekBarChangeListener((SimpleSeekBarListener) (seekBar, progress, fromUser) -> {
                if (internalChanges || mCurrentlyEditedButton == null) return;
                int sp = progress < 9 ? 0 : progress; // 0..8 → automatic
                ControlData props = mCurrentlyEditedButton.getProperties();
                props.fpsTextSize = sp;
                renderFpsTextSizeLabel(sp);
                mCurrentlyEditedButton.setProperties(props, false);
            });
        }

        mCornerRadiusSeekbar.setOnSeekBarChangeListener((SimpleSeekBarListener) (seekBar, progress, fromUser) -> {
            if (internalChanges) return;
            mCurrentlyEditedButton.getProperties().cornerRadius = mCornerRadiusSeekbar.getProgress();
            mCurrentlyEditedButton.setBackground();
            setPercentageText(mCornerRadiusPercentTextView, progress);
        });


        for (int i = 0; i < mKeycodeSlots.length; ++i) {
            final int slot = i;
            View slotView = mKeycodeSlots[i];
            if (slotView != null) {
                slotView.setOnClickListener(v -> openSlotPicker(slot));
                UiMotion.pressFeedback(slotView);
            }
        }

        if (mMacroSpinner != null) {
            mMacroSpinner.setOnItemSelectedListener((SimpleItemSelectedListener) (parent, view, position, id) -> {
                if (mCurrentlyEditedButton == null || mMacroSpinner == null || internalChanges) return;
                int livePosition = mMacroSpinner.getSelectedItemPosition();
                // Ignore late callbacks that no longer match the live selection.
                if (livePosition < 0 || livePosition != position || livePosition >= mMacroIds.size()) return;
                String selectedId = mMacroIds.get(livePosition);
                boolean same = selectedId == null
                        ? mMacroDisplayedId == null
                        : selectedId.equals(mMacroDisplayedId);
                if (same) return;
                mMacroDisplayedId = selectedId;
                mCurrentlyEditedButton.getProperties().macroId = selectedId;
                MacroDefinition macro = selectedId == null ? null : MacroRepository.findById(selectedId);
                renderMacroHint(macro, selectedId);
            });
        }

        if (mMacroManageButton != null) {
            mMacroManageButton.setOnClickListener(v -> {
                if (!isSheetBound()) return;
                Context ctx = mDialogContent.getContext();
                Intent intent = new Intent(ctx, MacroManagerActivity.class);
                if (!(ctx instanceof android.app.Activity)) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                }
                try {
                    ctx.startActivity(intent);
                } catch (Throwable t) {
                    android.widget.Toast.makeText(ctx, "Unable to open Macro Engine",
                            android.widget.Toast.LENGTH_SHORT).show();
                }
            });
        }


        mOrientationSpinner.setOnItemSelectedListener((SimpleItemSelectedListener) (parent, view, position, id) -> {
            // Side note, spinner listeners are fired later than all the other ones.
            // Meaning the internalChanges bool is useless here.

            if (mCurrentlyEditedButton instanceof ControlDrawer) {
                ((ControlDrawer) mCurrentlyEditedButton).drawerData.orientation = ControlDrawerData.intToOrientation(mOrientationSpinner.getSelectedItemPosition());
                ((ControlDrawer) mCurrentlyEditedButton).syncButtons();
            }
        });

        mDisplayInGameCheckbox.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (internalChanges) return;
            mCurrentlyEditedButton.getProperties().displayInGame = isChecked;
        });

        mDisplayInMenuCheckbox.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (internalChanges) return;
            mCurrentlyEditedButton.getProperties().displayInMenu = isChecked;
        });

        mCommandEditText.addTextChangedListener((SimpleTextWatcher) text -> {
            if (internalChanges) return;
            mCurrentlyEditedButton.getProperties().command = text.toString();
            updateCommandStatus(null);
        });

        if (mCommandTemplatesButton != null) {
            mCommandTemplatesButton.setOnClickListener(v -> showCommandTemplates(v));
        }
        if (mCommandHistoryButton != null) {
            mCommandHistoryButton.setOnClickListener(v -> showCommandHistory(v));
        }
        if (mCommandValidateButton != null) {
            mCommandValidateButton.setOnClickListener(v -> showCommandPreview(v));
        }
        if (mCommandImportExportButton != null) {
            mCommandImportExportButton.setOnClickListener(v -> showCommandImportExport(v));
        }

        mSelectStrokeColor.setOnClickListener(v -> {
            mColorSelector.setAlphaEnabled(false);
            mColorSelector.setColorSelectionListener(color -> {
                mCurrentlyEditedButton.getProperties().strokeColor = color;
                mCurrentlyEditedButton.setBackground();
            });
            // Phase 9 fix: the picker used to slide in on the SAME side as this
            // sheet and cover it. It now takes the opposite edge.
            appearColor(!isAtRight(), mCurrentlyEditedButton.getProperties().strokeColor);
        });

        mSelectBackgroundColor.setOnClickListener(v -> {
            mColorSelector.setAlphaEnabled(true);
            mColorSelector.setColorSelectionListener(color -> {
                mCurrentlyEditedButton.getProperties().bgColor = color;
                mCurrentlyEditedButton.setBackground();
            });
            appearColor(!isAtRight(), mCurrentlyEditedButton.getProperties().bgColor);
        });

        // ── Evara 3.4 — per-control style overrides ────────────────────
        if (mStylePresetSpinner != null) {
            mStylePresetSpinner.setOnItemSelectedListener((SimpleItemSelectedListener) (parent, view, position, id) -> {
                // Spinner notifications can arrive late (after loadValues has
                // already moved the selection), so always read the live position
                // and ignore no-op events instead of trusting `position`.
                if (internalChanges || mCurrentlyEditedButton == null) return;
                if (mStylePresetSpinner.getSelectedItemPosition() < 0) return;
                int selected = mStylePresetSpinner.getSelectedItemPosition();
                if (selected >= ControlStyle.PRESET_SPINNER_VALUES.length) return;
                String value = ControlStyle.PRESET_SPINNER_VALUES[selected];
                String normalized = (value == null || value.isEmpty()) ? null : value;
                ControlData props = mCurrentlyEditedButton.getProperties();
                boolean same = normalized == null
                        ? (props.stylePreset == null || props.stylePreset.isEmpty())
                        : normalized.equals(props.stylePreset);
                if (same) return;
                props.stylePreset = normalized;
                refreshEditedControlStyle();
            });
        }

        if (mStyleFillRow != null) {
            mStyleFillRow.setOnClickListener(v -> {
                if (mCurrentlyEditedButton == null) return;
                ControlData props = mCurrentlyEditedButton.getProperties();
                ControlStyle.Resolved current = ControlStyle.resolve(props);
                int startColor = props.styleFill != 0 ? props.styleFill
                        : (current.styled ? current.fillSourceColor : 0xFFEFF1F6);
                mColorSelector.setAlphaEnabled(true);
                mColorSelector.setColorSelectionListener(color -> {
                    if (mCurrentlyEditedButton == null) return;
                    mCurrentlyEditedButton.getProperties().styleFill = color;
                    refreshEditedControlStyle();
                });
                appearColor(!isAtRight(), startColor);
            });
            mStyleFillRow.setOnLongClickListener(v -> {
                if (mCurrentlyEditedButton == null) return false;
                mCurrentlyEditedButton.getProperties().styleFill = 0;
                refreshEditedControlStyle();
                return true;
            });
        }

        if (mStyleStrokeRow != null) {
            mStyleStrokeRow.setOnClickListener(v -> {
                if (mCurrentlyEditedButton == null) return;
                ControlData props = mCurrentlyEditedButton.getProperties();
                ControlStyle.Resolved current = ControlStyle.resolve(props);
                int startColor = props.styleStroke != 0 ? props.styleStroke
                        : (current.styled ? current.strokeColor : 0xFFFFFFFF);
                mColorSelector.setAlphaEnabled(true);
                mColorSelector.setColorSelectionListener(color -> {
                    if (mCurrentlyEditedButton == null) return;
                    mCurrentlyEditedButton.getProperties().styleStroke = color;
                    refreshEditedControlStyle();
                });
                appearColor(!isAtRight(), startColor);
            });
            mStyleStrokeRow.setOnLongClickListener(v -> {
                if (mCurrentlyEditedButton == null) return false;
                mCurrentlyEditedButton.getProperties().styleStroke = 0;
                refreshEditedControlStyle();
                return true;
            });
        }

        if (mStyleTintRow != null) {
            mStyleTintRow.setOnClickListener(v -> {
                if (mCurrentlyEditedButton == null) return;
                ControlData props = mCurrentlyEditedButton.getProperties();
                ControlStyle.Resolved current = ControlStyle.resolve(props);
                int startColor = props.styleTint != 0 ? props.styleTint
                        : (current.styled ? current.tintColor : 0xFFFFFFFF);
                startColor |= 0xFF000000;
                mColorSelector.setAlphaEnabled(false);
                mColorSelector.setColorSelectionListener(color -> {
                    if (mCurrentlyEditedButton == null) return;
                    mCurrentlyEditedButton.getProperties().styleTint = color | 0xFF000000;
                    refreshEditedControlStyle();
                });
                appearColor(!isAtRight(), startColor);
            });
            mStyleTintRow.setOnLongClickListener(v -> {
                if (mCurrentlyEditedButton == null) return false;
                mCurrentlyEditedButton.getProperties().styleTint = 0;
                refreshEditedControlStyle();
                return true;
            });
        }

        if (mStyleResetRow != null) {
            mStyleResetRow.setOnClickListener(v -> {
                if (mCurrentlyEditedButton == null) return;
                ControlData props = mCurrentlyEditedButton.getProperties();
                props.stylePreset = null;
                props.styleFill = 0;
                props.styleStroke = 0;
                props.styleTint = 0;
                if (mStylePresetSpinner != null) {
                    boolean previousInternal = internalChanges;
                    internalChanges = true;
                    mStylePresetSpinner.setSelection(0, false);
                    internalChanges = previousInternal;
                }
                refreshEditedControlStyle();
            });
        }
    }

    /** Repaint the edited control after a style override changed. */
    private void refreshEditedControlStyle() {
        if (mCurrentlyEditedButton == null) return;
        mCurrentlyEditedButton.setBackground();
        mCurrentlyEditedButton.getControlView().invalidate();
        updateStyleRowLabels(mCurrentlyEditedButton.getProperties());
    }

    private static String shortHexColor(int color) {
        return String.format(java.util.Locale.US, "#%08X", color);
    }

    private void updateStyleRowLabels(ControlData data) {
        if (data == null) return;
        // Colour overrides only do something while the control resolves to a
        // styled preset (global or per-control). Hide them for classic so no
        // row offers a picker that would have no visible effect.
        boolean styled = ControlStyle.resolve(data).styled;
        int overrideVisibility = styled ? View.VISIBLE : View.GONE;
        boolean hasOverride = (data.stylePreset != null && !data.stylePreset.trim().isEmpty())
                || data.styleFill != 0 || data.styleStroke != 0 || data.styleTint != 0;
        if (mStyleFillRow != null) {
            mStyleFillRow.setVisibility(overrideVisibility);
            mStyleFillRow.setText(data.styleFill != 0
                    ? "Fill override (" + shortHexColor(data.styleFill) + ")"
                    : "Fill override (inherit)");
        }
        if (mStyleStrokeRow != null) {
            mStyleStrokeRow.setVisibility(overrideVisibility);
            mStyleStrokeRow.setText(data.styleStroke != 0
                    ? "Rim override (" + shortHexColor(data.styleStroke) + ")"
                    : "Rim override (inherit)");
        }
        if (mStyleTintRow != null) {
            mStyleTintRow.setVisibility(overrideVisibility);
            mStyleTintRow.setText(data.styleTint != 0
                    ? "Tint override (" + shortHexColor(data.styleTint) + ")"
                    : "Tint override (inherit)");
        }
        if (mStyleResetRow != null) {
            // Keep Reset reachable for a classic opt-out or hidden overrides
            // so no stored override can become impossible to clear.
            mStyleResetRow.setVisibility(styled || hasOverride ? View.VISIBLE : View.GONE);
        }
    }

    // ═══════════════ Phase 3 — Command Studio editor ═══════════════

    private void showCommandTemplates(@NonNull View anchor) {
        PopupMenu menu = new PopupMenu(anchor.getContext(), anchor);
        menu.getMenu().add("Welcome message");
        menu.getMenu().add("Teleport home");
        menu.getMenu().add("Speed boost");
        menu.getMenu().add("Kit starter");
        menu.getMenu().add("Variable + condition demo");
        menu.setOnMenuItemClickListener(item -> {
            String template;
            CharSequence title = item.getTitle();
            if ("Teleport home".contentEquals(title)) {
                template = "/spawnpoint ${player}\ndelay:250\n/tp ${player} ~ 80 ~";
            } else if ("Speed boost".contentEquals(title)) {
                template = "/effect give ${player} minecraft:speed 30 1\ndelay:500\n/title ${player} actionbar {\"text\":\"Speed ready\",\"color\":\"aqua\"}";
            } else if ("Kit starter".contentEquals(title)) {
                template = "/give ${player} minecraft:stone_sword 1\n/give ${player} minecraft:bread 8\nrepeat:2 /tell ${player} Starter kit delivered";
            } else if ("Variable + condition demo".contentEquals(title)) {
                template = "var:mode=pro\nif:${mode}==pro\n/say Pro mode active for ${player}";
            } else {
                template = "/say Welcome ${player}!\ndelay:250";
            }
            appendCommandScript(template);
            return true;
        });
        menu.show();
    }

    private void showCommandHistory(@NonNull View anchor) {
        java.util.List<String> history = ChatCommandEngine.getHistory(anchor.getContext());
        PopupMenu menu = new PopupMenu(anchor.getContext(), anchor);
        if (history.isEmpty()) {
            menu.getMenu().add("No saved commands");
        } else {
            int i = 0;
            for (String script : history) {
                String label = script.replace('\n', ' ');
                if (label.length() > 42) label = label.substring(0, 42) + "…";
                menu.getMenu().add(0, i, i, label);
                i++;
            }
            menu.getMenu().add(0, 99, 99, "Clear history");
        }
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 99) {
                ChatCommandEngine.clearHistory(anchor.getContext());
                return true;
            }
            int id = item.getItemId();
            if (id >= 0 && id < history.size()) {
                mCommandEditText.setText(history.get(id));
                mCommandEditText.setSelection(mCommandEditText.getText().length());
            }
            return true;
        });
        menu.show();
    }

    private void showCommandPreview(@NonNull View anchor) {
        String script = mCommandEditText.getText() != null
                ? mCommandEditText.getText().toString() : "";
        updateCommandStatus(null);
        java.util.List<String> lines = ChatCommandEngine.dryRun(anchor.getContext(), script);
        StringBuilder sb = new StringBuilder();
        int max = Math.min(lines.size(), 12);
        for (int i = 0; i < max; i++) {
            if (i > 0) sb.append('\n');
            sb.append("• ").append(lines.get(i));
        }
        if (lines.size() > max) sb.append("\n… ").append(lines.size() - max).append(" more");
        new android.app.AlertDialog.Builder(anchor.getContext())
                .setTitle("Command test preview")
                .setMessage(sb.toString())
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void showCommandImportExport(@NonNull View anchor) {
        PopupMenu menu = new PopupMenu(anchor.getContext(), anchor);
        menu.getMenu().add(0, 1, 0, R.string.customctrl_command_export);
        menu.getMenu().add(0, 2, 1, R.string.customctrl_command_import);
        menu.setOnMenuItemClickListener(item -> {
            Context ctx = anchor.getContext();
            android.content.ClipboardManager clipboard =
                    (android.content.ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null) return true;
            if (item.getItemId() == 1) {
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Evara Command Script",
                        mCommandEditText.getText()));
                updateCommandStatus(ctx.getString(R.string.customctrl_command_exported));
            } else {
                android.content.ClipData clip = clipboard.getPrimaryClip();
                if (clip == null || clip.getItemCount() == 0) {
                    updateCommandStatus(ctx.getString(R.string.customctrl_command_clipboard_empty));
                } else {
                    CharSequence pasted = clip.getItemAt(0).coerceToText(ctx);
                    if (pasted == null || pasted.length() == 0) {
                        updateCommandStatus(ctx.getString(R.string.customctrl_command_clipboard_empty));
                    } else {
                        mCommandEditText.setText(pasted);
                        mCommandEditText.setSelection(mCommandEditText.getText().length());
                        updateCommandStatus(ctx.getString(R.string.customctrl_command_imported));
                    }
                }
            }
            return true;
        });
        menu.show();
    }

    private void appendCommandScript(@NonNull String script) {
        CharSequence current = mCommandEditText.getText();
        String next = current == null || current.length() == 0
                ? script
                : current.toString().replaceAll("[\\s\\n]+$", "") + "\n" + script;
        mCommandEditText.setText(next);
        mCommandEditText.setSelection(mCommandEditText.getText().length());
    }

    private float safeParseFloat(String string) {
        float out = -1; // -1
        try {
            out = Float.parseFloat(string);
        } catch (NumberFormatException e) {
            Log.e("EditControlPopup", e.toString());
        }
        return out;
    }

    public void setCurrentlyEditedButton(ControlInterface button) {
        if (mCurrentlyEditedButton != null && mCurrentlyEditedButton.getControlView() != null)
            mCurrentlyEditedButton.getControlView().removeOnLayoutChangeListener(mLayoutChangedListener);
        mCurrentlyEditedButton = button;
        if (button != null && button.getControlView() != null)
            button.getControlView().addOnLayoutChangeListener(mLayoutChangedListener);
        if (!isSheetBound()) {
            // Nothing to paint on yet — onInflate() replays this for us.
            mPendingButtonSync = true;
            return;
        }
        applyEditedButtonContext();
    }

    /**
     * Header text, host-specific rows and the landing panel for the button that
     * is currently selected. Only safe to run on a bound sheet, and called from
     * both setCurrentlyEditedButton() and onInflate() so the two open orders —
     * "select then appear" and "appear then select" — end up identical.
     */
    private void applyEditedButtonContext() {
        final ControlInterface button = mCurrentlyEditedButton;
        if (button == null || !isSheetBound()) return;
        boolean launcherEditor = mParent.getContext() instanceof LauncherControlImportHost;
        boolean menuControl = false;
        for (int key : button.getProperties().keycodes) {
            if (key == ControlData.SPECIALBTN_MENU) { menuControl = true; break; }
        }
        if (mLauncherImportSection != null) {
            mLauncherImportSection.setVisibility(launcherEditor ? VISIBLE : GONE);
        }
        if (mImportImageButton != null) {
            mImportImageButton.setVisibility(launcherEditor ? VISIBLE : GONE);
        }
        // What am I editing? The header says it, so the sheet is never
        // a mystery box of sliders.
        if (mTitleView != null && button.getProperties() != null) {
            String name = button.getProperties().name;
            mTitleView.setText(name == null || name.trim().isEmpty()
                    ? "Button" : name.trim());
        }
        // Phase 11: the plain sheet has no subtitle line any more.
        if (mSubtitleView != null) mSubtitleView.setVisibility(GONE);
    }

}
