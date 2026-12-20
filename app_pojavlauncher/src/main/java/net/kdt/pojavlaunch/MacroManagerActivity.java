package net.kdt.pojavlaunch;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import net.kdt.pojavlaunch.audio.LauncherMusic;
import net.kdt.pojavlaunch.customcontrols.ControlData;
import net.kdt.pojavlaunch.customcontrols.macros.MacroAction;
import net.kdt.pojavlaunch.customcontrols.macros.MacroDefinition;
import net.kdt.pojavlaunch.customcontrols.macros.MacroPrinter;
import net.kdt.pojavlaunch.customcontrols.macros.MacroRepository;
import net.kdt.pojavlaunch.ui.CsConfirmDialog;
import net.kdt.pojavlaunch.utils.interfaces.SimpleItemSelectedListener;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Evara 3.5 — Macro Engine manager.
 *
 * <p>Two screens in one page: the macro library (create / rename / delete
 * independent macros) and the ordered step editor for the selected macro
 * (add / edit / reorder / remove key taps, mouse clicks and millisecond
 * waits). Every change is written straight through {@link MacroRepository} so
 * a macro button in the game always reads the same persisted definitions.
 */
public class MacroManagerActivity extends AppCompatActivity {
    private static final String STATE_EDITING_ID = "macro_editing_id";
    /** 24 hours — plenty for any macro, and keeps Handler delays sane. */
    private static final long MAX_WAIT_MS = 86_400_000L;
    /** Picker-only tokens: the existing mouse-button control ids; keys are > 0. */
    private static final int CHOICE_LMB = ControlData.SPECIALBTN_MOUSEPRI;
    private static final int CHOICE_RMB = ControlData.SPECIALBTN_MOUSESEC;
    private static final String[] WAIT_PRESETS = {
            "0", "1", "5", "10",
            "20", "50", "100", "250",
            "500", "1000", "2000", "5000"
    };

    private final List<MacroDefinition> mMacros = new ArrayList<>();
    private List<MacroAction> mActions = new ArrayList<>();

    private String mEditingId;
    private String mEditingName;
    private int mLastChoice = LwjglGlfwKeycode.GLFW_KEY_SPACE;
    private Dialog mOpenDialog;
    private Dialog mConfirmDialog;

    // list screen
    private View mListScreen;
    private LinearLayout mListContainer;
    private TextView mListEmpty;

    // editor screen
    private View mEditorScreen;
    private ScrollView mEditorScroll;
    private TextView mEditorSummary;
    private LinearLayout mActionList;
    private TextView mEditorEmpty;

    // shared header
    private TextView mTitle;
    private TextView mSubtitle;
    private TextView mHeaderAction;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_macro_manager);
        if (savedInstanceState != null) {
            mEditingId = savedInstanceState.getString(STATE_EDITING_ID);
        }

        mTitle = findViewById(R.id.macro_title);
        mSubtitle = findViewById(R.id.macro_subtitle);
        mHeaderAction = findViewById(R.id.macro_header_action);
        mListScreen = findViewById(R.id.macro_list_screen);
        mListContainer = findViewById(R.id.macro_list_container);
        mListEmpty = findViewById(R.id.macro_list_empty);
        mEditorScreen = findViewById(R.id.macro_editor_screen);
        mEditorScroll = findViewById(R.id.macro_editor_scroll);
        mEditorSummary = findViewById(R.id.macro_editor_summary);
        mActionList = findViewById(R.id.macro_action_list);
        mEditorEmpty = findViewById(R.id.macro_editor_empty);

        View back = findViewById(R.id.macro_back);
        back.setOnClickListener(v -> handleBack());
        mHeaderAction.setOnClickListener(v -> onHeaderAction());
        findViewById(R.id.macro_add_key).setOnClickListener(v -> showKeyDialog(-1, null));
        findViewById(R.id.macro_add_wait).setOnClickListener(v -> showWaitDialog(-1, 0L));

        UiMotion.pressFeedback(back, mHeaderAction,
                findViewById(R.id.macro_add_key), findViewById(R.id.macro_add_wait));
        UiMotion.revealScreen(findViewById(R.id.macro_root));
    }

    @Override
    protected void onStart() {
        super.onStart();
        LauncherMusic.get(this).onActivityStarted(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Re-read on every visit: the game process or the controls editor may
        // have touched the shared macro file while this page was covered.
        refreshFromRepository(true);
    }

    @Override
    protected void onStop() {
        LauncherMusic.get(this).onActivityStopped(this);
        super.onStop();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_EDITING_ID, mEditingId);
    }

    @Override
    protected void onDestroy() {
        dismissOpenDialog();
        if (mConfirmDialog != null) {
            try {
                if (mConfirmDialog.isShowing()) mConfirmDialog.dismiss();
            } catch (Throwable ignored) {}
            mConfirmDialog = null;
        }
        LauncherMusic.get(this).onActivityDestroyed(this);
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        handleBack();
    }

    private void handleBack() {
        if (mEditingId != null) {
            showListScreen();
        } else {
            finish();
        }
    }

    private void onHeaderAction() {
        if (mEditingId == null) {
            showNameDialog(null);
        } else {
            MacroDefinition current = findMacro(mEditingId);
            if (current == null) {
                refreshFromRepository(true);
            } else {
                showNameDialog(current);
            }
        }
    }

    // ─────────────────────────── repository sync ───────────────────────────

    @Nullable
    private MacroDefinition findMacro(@Nullable String id) {
        if (id == null) return null;
        for (MacroDefinition macro : mMacros) {
            if (macro != null && id.equals(macro.id)) return macro;
        }
        return null;
    }

    private static String safeName(@Nullable MacroDefinition macro) {
        if (macro == null || macro.name == null || macro.name.trim().isEmpty()) return "Macro";
        return macro.name.trim();
    }

    private void refreshFromRepository(boolean notifyMissingEditor) {
        mMacros.clear();
        try {
            mMacros.addAll(MacroRepository.getAll());
        } catch (Throwable t) {
            android.util.Log.w("MacroManager", "Unable to load macros", t);
        }
        if (mEditingId != null) {
            MacroDefinition current = findMacro(mEditingId);
            if (current == null) {
                mEditingId = null;
                mEditingName = null;
                mActions = new ArrayList<>();
                if (notifyMissingEditor) {
                    Toast.makeText(this, "That macro no longer exists", Toast.LENGTH_SHORT).show();
                }
            } else {
                mEditingName = safeName(current);
                mActions = current.actions == null
                        ? new ArrayList<>()
                        : new ArrayList<>(current.actions);
            }
        }
        render();
    }

    private void showListScreen() {
        mEditingId = null;
        mEditingName = null;
        mActions = new ArrayList<>();
        if (mEditorScroll != null) mEditorScroll.scrollTo(0, 0);
        refreshFromRepository(false);
    }

    private void openEditor(@Nullable String id) {
        MacroDefinition macro = findMacro(id);
        if (macro == null) {
            refreshFromRepository(false);
            macro = findMacro(id);
        }
        if (macro == null) {
            Toast.makeText(this, "That macro no longer exists", Toast.LENGTH_SHORT).show();
            return;
        }
        mEditingId = macro.id;
        mEditingName = safeName(macro);
        mActions = macro.actions == null
                ? new ArrayList<>()
                : new ArrayList<>(macro.actions);
        if (mEditorScroll != null) mEditorScroll.scrollTo(0, 0);
        render();
    }

    private boolean commitActions(List<MacroAction> updated) {
        if (mEditingId == null) return false;
        if (!MacroRepository.updateActions(mEditingId, updated)) {
            Toast.makeText(this, "Could not save macro — check storage", Toast.LENGTH_SHORT).show();
            return false;
        }
        MacroDefinition fresh = MacroRepository.findById(mEditingId);
        if (fresh != null) {
            mEditingName = safeName(fresh);
            mActions = fresh.actions == null ? new ArrayList<>() : new ArrayList<>(fresh.actions);
        } else {
            mActions = new ArrayList<>(updated);
        }
        renderEditor();
        return true;
    }

    // ───────────────────────────── rendering ─────────────────────────────

    private void render() {
        if (mEditingId == null) {
            mEditorScreen.setVisibility(View.GONE);
            mListScreen.setVisibility(View.VISIBLE);
            renderList();
        } else {
            mListScreen.setVisibility(View.GONE);
            mEditorScreen.setVisibility(View.VISIBLE);
            renderEditor();
        }
    }

    private void renderList() {
        int count = mMacros.size();
        mTitle.setText("Macro Engine");
        mSubtitle.setText(count == 0
                ? "Ordered key taps and millisecond waits"
                : count + (count == 1 ? " macro" : " macros") + " · ordered key taps & waits");
        mHeaderAction.setText("New macro");

        mListContainer.removeAllViews();
        mListEmpty.setVisibility(count == 0 ? View.VISIBLE : View.GONE);

        LayoutInflater inflater = LayoutInflater.from(this);
        for (MacroDefinition macro : mMacros) {
            if (macro == null) continue;
            View row = inflater.inflate(R.layout.item_macro_definition, mListContainer, false);
            bindMacroRow(row, macro);
            mListContainer.addView(row);
        }
    }

    private void bindMacroRow(View row, MacroDefinition macro) {
        final String id = macro.id;
        final String name = safeName(macro);
        final List<MacroAction> actions = macro.actions == null
                ? Collections.<MacroAction>emptyList() : macro.actions;
        final int steps = actions.size();

        TextView nameView = row.findViewById(R.id.macro_row_name);
        TextView summaryView = row.findViewById(R.id.macro_row_summary);
        TextView countView = row.findViewById(R.id.macro_row_count);
        View edit = row.findViewById(R.id.macro_row_edit);
        View rename = row.findViewById(R.id.macro_row_rename);
        View delete = row.findViewById(R.id.macro_row_delete);

        nameView.setText(name);
        summaryView.setText(steps == 0
                ? "No steps yet — tap Edit steps to add key taps, mouse clicks and waits."
                : MacroPrinter.summarize(actions, 4));
        countView.setText(steps + (steps == 1 ? " STEP" : " STEPS"));

        edit.setOnClickListener(v -> openEditor(id));
        rename.setOnClickListener(v -> {
            MacroDefinition current = findMacro(id);
            if (current != null) showNameDialog(current);
        });
        delete.setOnClickListener(v -> {
            MacroDefinition current = findMacro(id);
            if (current != null) confirmDelete(current);
        });
        UiMotion.pressFeedback(edit, rename, delete);
    }

    private void renderEditor() {
        MacroDefinition current = findMacro(mEditingId);
        String name = current != null ? safeName(current)
                : (mEditingName == null || mEditingName.trim().isEmpty() ? "Macro" : mEditingName);
        final int steps = mActions.size();

        mTitle.setText(name);
        mSubtitle.setText(steps + (steps == 1 ? " step" : " steps") + " · exact millisecond waits");
        mHeaderAction.setText("Rename");

        long totalWait = 0L;
        for (MacroAction action : mActions) {
            if (action != null && action.isWait()) {
                long delay = Math.max(0L, action.delayMs);
                if (totalWait > Long.MAX_VALUE - delay) {
                    totalWait = Long.MAX_VALUE;
                } else {
                    totalWait += delay;
                }
            }
        }
        if (steps == 0) {
            mEditorSummary.setText("No steps yet — add key taps, mouse clicks and waits in the exact order they should run.");
        } else {
            mEditorSummary.setText(steps + (steps == 1 ? " step" : " steps")
                    + "  ·  total wait " + totalWait + " ms"
                    + "\n" + MacroPrinter.summarize(mActions, 6));
        }

        final int savedScroll = mEditorScroll != null ? mEditorScroll.getScrollY() : 0;
        mActionList.removeAllViews();
        mEditorEmpty.setVisibility(steps == 0 ? View.VISIBLE : View.GONE);

        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < mActions.size(); i++) {
            MacroAction action = mActions.get(i);
            if (action == null) continue;
            View row = inflater.inflate(R.layout.item_macro_action, mActionList, false);
            bindActionRow(row, action, i, steps);
            mActionList.addView(row);
        }
        if (mEditorScroll != null) {
            mEditorScroll.post(() -> {
                if (mEditorScroll != null) mEditorScroll.scrollTo(0, savedScroll);
            });
        }
    }

    private void bindActionRow(View row, MacroAction action, int index, int total) {
        TextView indexView = row.findViewById(R.id.macro_action_index);
        TextView typeChip = row.findViewById(R.id.macro_action_type);
        TextView title = row.findViewById(R.id.macro_action_title);
        TextView sub = row.findViewById(R.id.macro_action_sub);
        View edit = row.findViewById(R.id.macro_action_edit);
        View up = row.findViewById(R.id.macro_action_up);
        View down = row.findViewById(R.id.macro_action_down);
        View remove = row.findViewById(R.id.macro_action_remove);

        indexView.setText(String.format(Locale.US, "%02d", index + 1));
        if (action.isWait()) {
            long delay = Math.max(0L, action.delayMs);
            typeChip.setText("WAIT");
            title.setText(delay + " ms");
            sub.setText(delay == 0L ? "No added delay · same tick when possible" : "Exact wait · not rounded");
        } else if (action.isMouse()) {
            typeChip.setText("MOUSE");
            title.setText(MacroAction.mouseButtonName(action.mouseButton));
            sub.setText(action.mouseButton == LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_RIGHT
                    ? "Right mouse button · paired down + up click"
                    : "Left mouse button · paired down + up click");
        } else {
            typeChip.setText("KEY");
            title.setText(EfficientAndroidLWJGLKeycode.getKeyName(action.keycode));
            sub.setText("Paired key-down + key-up tap");
        }

        edit.setOnClickListener(v -> {
            if (action.isWait()) showWaitDialog(index, Math.max(0L, action.delayMs));
            else showKeyDialog(index, action);
        });
        up.setAlpha(index == 0 ? 0.3f : 1f);
        down.setAlpha(index >= total - 1 ? 0.3f : 1f);
        up.setOnClickListener(v -> {
            if (index <= 0 || index >= mActions.size()) return;
            List<MacroAction> next = new ArrayList<>(mActions);
            Collections.swap(next, index, index - 1);
            commitActions(next);
        });
        down.setOnClickListener(v -> {
            if (index < 0 || index >= mActions.size() - 1) return;
            List<MacroAction> next = new ArrayList<>(mActions);
            Collections.swap(next, index, index + 1);
            commitActions(next);
        });
        remove.setOnClickListener(v -> {
            if (index < 0 || index >= mActions.size()) return;
            List<MacroAction> next = new ArrayList<>(mActions);
            next.remove(index);
            commitActions(next);
        });
        UiMotion.pressFeedback(edit, up, down, remove);
    }

    // ───────────────────────────── dialogs ─────────────────────────────

    private void dismissOpenDialog() {
        Dialog dialog = mOpenDialog;
        mOpenDialog = null;
        if (dialog != null) {
            try {
                if (dialog.isShowing()) dialog.dismiss();
            } catch (Throwable ignored) {}
        }
    }

    private void showCardDialog(final View content, int widthDp, @Nullable EditText focus) {
        dismissOpenDialog();
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(content);
        dialog.setCanceledOnTouchOutside(true);
        Window pre = dialog.getWindow();
        if (pre != null) {
            pre.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            pre.setDimAmount(0.62f);
            pre.setWindowAnimations(0);
        }
        mOpenDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (mOpenDialog == dialog) mOpenDialog = null;
        });
        dialog.show();

        Window window = dialog.getWindow();
        if (window != null) {
            float density = getResources().getDisplayMetrics().density;
            int screenWidth = getResources().getDisplayMetrics().widthPixels;
            int width = (int) Math.min(widthDp * density, screenWidth - 32 * density);
            window.setLayout(Math.max(1, width), WindowManager.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.CENTER);
            if (focus != null) {
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                        | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
                focus.requestFocus();
            } else {
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            }
        } else if (focus != null) {
            focus.requestFocus();
        }

        content.setAlpha(0f);
        content.setScaleX(0.92f);
        content.setScaleY(0.92f);
        content.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(380)
                .setInterpolator(Anime.OUT_BACK).withLayer().start();
    }

    private static void showError(TextView errorView, View field, String message) {
        errorView.setText(message);
        errorView.setVisibility(View.VISIBLE);
        Anime.shake(field);
    }

    private void showNameDialog(@Nullable final MacroDefinition existing) {
        final boolean renaming = existing != null;
        View content = LayoutInflater.from(this).inflate(R.layout.dialog_macro_name, null, false);
        final TextView title = content.findViewById(R.id.dmn_title);
        final EditText input = content.findViewById(R.id.dmn_input);
        final TextView error = content.findViewById(R.id.dmn_error);
        final TextView cancel = content.findViewById(R.id.dmn_cancel);
        final TextView ok = content.findViewById(R.id.dmn_ok);

        title.setText(renaming ? "Rename macro" : "New macro");
        ok.setText(renaming ? "Save" : "Create");
        if (renaming) {
            String currentName = safeName(existing);
            input.setText(currentName);
            input.setSelection(input.getText().length());
        }

        final Runnable submit = () -> {
            String raw = input.getText() == null ? "" : input.getText().toString();
            String name = raw.trim();
            if (name.isEmpty()) {
                showError(error, input, "Enter a name for this macro");
                return;
            }
            if (name.length() > 64) {
                showError(error, input, "Keep the name to 64 characters or fewer");
                return;
            }
            error.setVisibility(View.GONE);
            if (renaming) {
                if (!MacroRepository.rename(existing.id, name)) {
                    Toast.makeText(this, "Could not save macro — check storage", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (mOpenDialog != null) mOpenDialog.dismiss();
                refreshFromRepository(false);
            } else {
                MacroDefinition created = MacroRepository.create(name);
                if (created == null) {
                    Toast.makeText(this, "Could not save macro — check storage", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (mOpenDialog != null) mOpenDialog.dismiss();
                refreshFromRepository(false);
                openEditor(created.id);
            }
        };

        cancel.setOnClickListener(v -> {
            if (mOpenDialog != null) mOpenDialog.dismiss();
        });
        ok.setOnClickListener(v -> submit.run());
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit.run();
                return true;
            }
            return false;
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (error.getVisibility() == View.VISIBLE) error.setVisibility(View.GONE);
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        UiMotion.pressFeedback(cancel, ok);
        showCardDialog(content, 440, input);
    }

    private void showWaitDialog(final int editIndex, long initialDelay) {
        final boolean editing = editIndex >= 0;
        View content = LayoutInflater.from(this).inflate(R.layout.dialog_macro_wait, null, false);
        final TextView title = content.findViewById(R.id.dmw_title);
        final EditText input = content.findViewById(R.id.dmw_input);
        final TextView error = content.findViewById(R.id.dmw_error);
        final LinearLayout presets = content.findViewById(R.id.dmw_presets);
        final TextView cancel = content.findViewById(R.id.dmw_cancel);
        final TextView ok = content.findViewById(R.id.dmw_ok);

        title.setText(editing ? "Edit wait" : "Add wait");
        ok.setText(editing ? "Save" : "Add");
        if (editing) {
            input.setText(String.valueOf(Math.max(0L, initialDelay)));
            input.setSelection(input.getText().length());
        }
        buildPresetChips(presets, input);

        final Runnable submit = () -> {
            String raw = input.getText() == null ? "" : input.getText().toString().trim();
            if (raw.isEmpty()) {
                showError(error, input, "Enter a delay in milliseconds");
                return;
            }
            boolean digitsOnly = true;
            for (int i = 0; i < raw.length(); i++) {
                char c = raw.charAt(i);
                if (c < '0' || c > '9') {
                    digitsOnly = false;
                    break;
                }
            }
            if (!digitsOnly) {
                showError(error, input, "Use whole milliseconds (0 or more)");
                return;
            }
            long delay;
            try {
                delay = Long.parseLong(raw);
            } catch (NumberFormatException e) {
                showError(error, input, "That delay is too large");
                return;
            }
            if (delay < 0L) {
                showError(error, input, "Use whole milliseconds (0 or more)");
                return;
            }
            if (delay > MAX_WAIT_MS) {
                showError(error, input, "Maximum delay is 86,400,000 ms (24 hours)");
                return;
            }
            error.setVisibility(View.GONE);
            List<MacroAction> next = new ArrayList<>(mActions);
            MacroAction action = MacroAction.waitMs(delay);
            if (editing) {
                if (editIndex < 0 || editIndex >= next.size()) return;
                next.set(editIndex, action);
            } else {
                next.add(action);
            }
            if (commitActions(next) && mOpenDialog != null) {
                mOpenDialog.dismiss();
            }
        };

        cancel.setOnClickListener(v -> {
            if (mOpenDialog != null) mOpenDialog.dismiss();
        });
        ok.setOnClickListener(v -> submit.run());
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit.run();
                return true;
            }
            return false;
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (error.getVisibility() == View.VISIBLE) error.setVisibility(View.GONE);
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        UiMotion.pressFeedback(cancel, ok);
        showCardDialog(content, 440, input);
    }

    private void buildPresetChips(LinearLayout container, final EditText input) {
        container.removeAllViews();
        LinearLayout row = null;
        for (int i = 0; i < WAIT_PRESETS.length; i++) {
            if (i % 4 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                if (i > 0) rowParams.topMargin = dp(6);
                row.setLayoutParams(rowParams);
                container.addView(row);
            }
            final String value = WAIT_PRESETS[i];
            final TextView chip = new TextView(this);
            LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(
                    0, dp(36), 1f);
            chipParams.setMargins(dp(3), 0, dp(3), 0);
            chip.setLayoutParams(chipParams);
            chip.setGravity(Gravity.CENTER);
            chip.setBackgroundResource(R.drawable.bg_au_chip_neutral);
            chip.setTextColor(ContextCompat.getColor(this, R.color.au_text));
            chip.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11f);
            chip.setIncludeFontPadding(false);
            chip.setSingleLine(true);
            chip.setText(value + " ms");
            chip.setClickable(true);
            chip.setFocusable(true);
            chip.setOnClickListener(v -> {
                input.setText(value);
                input.setSelection(input.getText().length());
                Anime.pulse(chip);
            });
            UiMotion.pressFeedback(chip);
            if (row != null) row.addView(chip);
        }
    }

    private void showKeyDialog(final int editIndex, @Nullable MacroAction existing) {
        final boolean editing = editIndex >= 0;
        View content = LayoutInflater.from(this).inflate(R.layout.dialog_macro_key, null, false);
        final TextView title = content.findViewById(R.id.dmk_title);
        final TextView preview = content.findViewById(R.id.dmk_preview);
        final TextView cancel = content.findViewById(R.id.dmk_cancel);
        final TextView ok = content.findViewById(R.id.dmk_ok);
        final Spinner spinner = content.findViewById(R.id.dmk_spinner);

        title.setText(editing ? "Edit tap" : "Add tap");
        ok.setText(editing ? "Save" : "Add");

        // The two primary mouse buttons share the picker with every mapped
        // keyboard key. Their picker tokens are the existing special control
        // ids: SPECIALBTN_MOUSEPRI = LMB, SPECIALBTN_MOUSESEC = RMB.
        final List<Integer> choices = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        choices.add(CHOICE_LMB);
        labels.add("LMB  ·  Left mouse click");
        choices.add(CHOICE_RMB);
        labels.add("RMB  ·  Right mouse click");
        for (int key : EfficientAndroidLWJGLKeycode.getSupportedKeys()) {
            choices.add(key);
            labels.add(EfficientAndroidLWJGLKeycode.getKeyName(key));
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                R.layout.item_centered_textview, labels);
        adapter.setDropDownViewResource(R.layout.item_editor_dropdown);
        spinner.setAdapter(adapter);

        int wanted = mLastChoice;
        if (editing) {
            if (existing != null && existing.isMouse()) {
                wanted = existing.mouseButton == LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_RIGHT
                        ? CHOICE_RMB : CHOICE_LMB;
            } else if (existing != null) {
                wanted = existing.keycode;
            } else {
                wanted = LwjglGlfwKeycode.GLFW_KEY_SPACE;
            }
        }
        int start = choices.indexOf(wanted);
        if (start < 0) start = choices.indexOf(LwjglGlfwKeycode.GLFW_KEY_SPACE);
        if (start < 0) start = 0;
        final int[] chosen = new int[]{choices.get(start)};
        spinner.setSelection(start, false);
        preview.setText(describeChoice(chosen[0]));

        spinner.setOnItemSelectedListener((SimpleItemSelectedListener) (parent, view, position, id) -> {
            if (position < 0 || position >= choices.size()) return;
            chosen[0] = choices.get(position);
            preview.setText(describeChoice(chosen[0]));
        });

        cancel.setOnClickListener(v -> {
            if (mOpenDialog != null) mOpenDialog.dismiss();
        });
        ok.setOnClickListener(v -> {
            int choice = chosen[0];
            MacroAction action = actionForChoice(choice);
            if (action == null) {
                Toast.makeText(this, "Pick a supported key or mouse button", Toast.LENGTH_SHORT).show();
                return;
            }
            List<MacroAction> next = new ArrayList<>(mActions);
            if (editing) {
                if (editIndex < 0 || editIndex >= next.size()) return;
                next.set(editIndex, action);
            } else {
                next.add(action);
            }
            if (commitActions(next)) {
                mLastChoice = choice;
                if (mOpenDialog != null) mOpenDialog.dismiss();
            }
        });
        UiMotion.pressFeedback(cancel, ok);
        showCardDialog(content, 440, null);
    }

    @Nullable
    private static MacroAction actionForChoice(int choice) {
        if (choice == CHOICE_LMB) {
            return MacroAction.mouse(LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_LEFT);
        }
        if (choice == CHOICE_RMB) {
            return MacroAction.mouse(LwjglGlfwKeycode.GLFW_MOUSE_BUTTON_RIGHT);
        }
        if (EfficientAndroidLWJGLKeycode.isSupportedKey(choice)) {
            return MacroAction.key(choice);
        }
        return null;
    }

    private static String describeChoice(int choice) {
        if (choice == CHOICE_LMB) {
            return "Sends LMB (left mouse button) as one paired mouse-down + mouse-up click.";
        }
        if (choice == CHOICE_RMB) {
            return "Sends RMB (right mouse button) as one paired mouse-down + mouse-up click.";
        }
        if (!EfficientAndroidLWJGLKeycode.isSupportedKey(choice)) {
            return "Pick a supported key or mouse button.";
        }
        return "Sends " + EfficientAndroidLWJGLKeycode.getKeyName(choice)
                + " (GLFW " + choice + ") as one paired key-down + key-up tap.";
    }

    private void confirmDelete(final MacroDefinition macro) {
        final String id = macro.id;
        final String name = safeName(macro);
        final int steps = macro.actions == null ? 0 : macro.actions.size();
        CsConfirmDialog confirm = new CsConfirmDialog(this)
                .title("Delete “" + name + "”?")
                .message("Its steps will be removed. Macro buttons still bound to it will do nothing until you bind another macro.")
                .detail(steps + (steps == 1 ? " step" : " steps") + "  ·  " + name)
                .danger("Delete", () -> {
                    if (!MacroRepository.delete(id)) {
                        Toast.makeText(this, "Could not delete macro — check storage",
                                Toast.LENGTH_SHORT).show();
                    }
                    if (id.equals(mEditingId)) {
                        showListScreen();
                    } else {
                        refreshFromRepository(false);
                    }
                });
        mConfirmDialog = confirm.show();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
