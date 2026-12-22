package net.kdt.pojavlaunch.fragments;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import net.kdt.pojavlaunch.PojavApplication;
import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.UiMotion;
import net.kdt.pojavlaunch.extra.ExtraConstants;
import net.kdt.pojavlaunch.extra.ExtraCore;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.shortcuts.ShortcutIconPickerFragment;
import net.kdt.pojavlaunch.ui.CsConfirmDialog;
import net.kdt.pojavlaunch.utils.CsPopup;
import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * EVARA 3 — Minecraft Versions page.
 *
 * <p>Full instance library management behind the Home strip's "View All" and
 * the dock's "Versions" entry: play any instance, set the primary instance,
 * edit, favourite, drag-reorder, create shortcuts, open game folders, download
 * resources, create new instances and delete — every action writes through
 * the same {@link LauncherProfiles} backend the rest of the launcher uses.</p>
 */
public class VersionsFragment extends Fragment {
    public static final String TAG = "VersionsFragment";

    private RecyclerView mList;
    private VersionAdapter mAdapter;
    private View mEmptyView;
    private TextView mSubtitle;

    private final List<String> mKeys = new ArrayList<>();
    private final List<MinecraftProfile> mProfiles = new ArrayList<>();
    private ItemTouchHelper mTouchHelper;
    private PopupWindow mMenu;

    private final Runnable mProfilesChangedListener = () -> {
        if (isAdded()) loadFromMemory();
    };

    public VersionsFragment() {
        super(R.layout.fragment_v3_versions);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        mList = view.findViewById(R.id.versions_list);
        mEmptyView = view.findViewById(R.id.versions_empty);
        mSubtitle = view.findViewById(R.id.versions_subtitle);

        mAdapter = new VersionAdapter();
        mList.setLayoutManager(new LinearLayoutManager(requireContext()));
        mList.setAdapter(mAdapter);

        mTouchHelper = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) {
            @Override
            public boolean onMove(@NonNull RecyclerView rv, @NonNull RecyclerView.ViewHolder vh,
                                  @NonNull RecyclerView.ViewHolder target) {
                int from = vh.getBindingAdapterPosition();
                int to = target.getBindingAdapterPosition();
                if (from < 0 || to < 0 || from >= mKeys.size() || to >= mKeys.size()) return false;
                // Favourite and normal groups keep independent persisted order.
                if (mProfiles.get(from).favorite != mProfiles.get(to).favorite) return false;
                Collections.swap(mKeys, from, to);
                Collections.swap(mProfiles, from, to);
                mAdapter.notifyItemMoved(from, to);
                return true;
            }

            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder vh, int direction) {}

            @Override
            public boolean isLongPressDragEnabled() {
                return true;
            }

            @Override
            public void clearView(@NonNull RecyclerView rv, @NonNull RecyclerView.ViewHolder vh) {
                super.clearView(rv, vh);
                LauncherProfiles.applyProfileOrder(new ArrayList<>(mKeys));
                loadFromMemory();
            }
        });
        mTouchHelper.attachToRecyclerView(mList);

        View newBtn = view.findViewById(R.id.versions_new_btn);
        UiMotion.pressFeedback(newBtn);
        newBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            CreationTypeDialog.show(VersionsFragment.this);
        });
        View emptyCreate = view.findViewById(R.id.versions_empty_create);
        UiMotion.pressFeedback(emptyCreate);
        emptyCreate.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            CreationTypeDialog.show(VersionsFragment.this);
        });

        UiMotion.revealScreen(view);
        loadFromDisk();
    }

    @Override
    public void onResume() {
        super.onResume();
        LauncherProfiles.addUpdateListener(mProfilesChangedListener);
        loadFromDisk();
    }

    @Override
    public void onPause() {
        LauncherProfiles.removeUpdateListener(mProfilesChangedListener);
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        dismissMenu();
        if (mTouchHelper != null) {
            mTouchHelper.attachToRecyclerView(null);
            mTouchHelper = null;
        }
        mList = null;
        mAdapter = null;
        mEmptyView = null;
        mSubtitle = null;
        super.onDestroyView();
    }

    // ── Data ────────────────────────────────────────────────────────────────

    private void loadFromDisk() {
        LauncherProfiles.loadAsync(() -> {
            if (isAdded()) loadFromMemory();
        });
    }

    private void loadFromMemory() {
        List<String> keys = new ArrayList<>();
        List<MinecraftProfile> profiles = new ArrayList<>();
        try {
            for (Map.Entry<String, MinecraftProfile> e : LauncherProfiles.getOrderedEntries()) {
                String key = e.getKey();
                MinecraftProfile p = e.getValue();
                if (key == null || key.isEmpty()) continue;
                if (p == null || p.name == null || p.name.trim().isEmpty()) continue;
                keys.add(key);
                profiles.add(p);
            }
        } catch (Throwable ignored) {}
        Tools.runOnUiThread(() -> {
            if (!isAdded() || mAdapter == null) return;
            mKeys.clear();
            mKeys.addAll(keys);
            mProfiles.clear();
            mProfiles.addAll(profiles);
            mAdapter.notifyDataSetChanged();
            refreshChrome();
        });
    }

    private void refreshChrome() {
        if (mList == null || mEmptyView == null) return;
        boolean empty = mKeys.isEmpty();
        mEmptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        mList.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (mSubtitle != null) {
            if (empty) {
                mSubtitle.setText("Create your first instance to get started");
            } else {
                String primary = mProfiles.get(0).name;
                mSubtitle.setText(mKeys.size() + (mKeys.size() == 1 ? " instance" : " instances")
                        + (primary != null && !primary.trim().isEmpty() ? "  •  Primary: " + primary : ""));
            }
        }
    }

    // ── Actions ─────────────────────────────────────────────────────────────

    private boolean hasFavorite() {
        for (MinecraftProfile p : mProfiles) if (p.favorite) return true;
        return false;
    }

    /** Mirror of Home's promote rule: favourite → first overall; normal → first normal. */
    private void promoteToPrimary(@NonNull String key, @NonNull MinecraftProfile profile) {
        if (mKeys.isEmpty()) return;
        if (key.equals(mKeys.get(0))) {
            openEditor(key);
            return;
        }
        List<String> order = new ArrayList<>(mKeys);
        order.remove(key);
        if (profile.favorite) {
            order.add(0, key);
        } else {
            int favCount = 0;
            for (MinecraftProfile p : mProfiles) if (p.favorite) favCount++;
            order.add(Math.min(favCount, order.size()), key);
        }
        LauncherProfiles.applyProfileOrder(order);
        boolean leads = !profile.favorite && !hasFavorite();
        loadFromMemory();
        try {
            CsPopup.show(requireContext(), leads || profile.favorite ? "Primary instance set" : "Moved to top");
        } catch (Throwable ignored) {}
    }

    private void launchInstance(@NonNull String key) {
        if (!isAdded()) return;
        LauncherPreferences.DEFAULT_PREF.edit()
                .putString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, key).apply();
        ExtraCore.setValue(ExtraConstants.LAUNCH_GAME, true);
    }

    private void openEditor(@NonNull String key) {
        if (!isAdded()) return;
        LauncherPreferences.DEFAULT_PREF.edit()
                .putString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, key).apply();
        Tools.swapFragment(requireActivity(), ProfileEditorFragment.class,
                ProfileEditorFragment.TAG, null);
    }

    private void openFolder(@NonNull MinecraftProfile profile) {
        File dir = profile.resolveGameDir();
        if (dir == null) return;
        Tools.prepareInstanceDir(dir);
        Tools.openPath(requireContext(), dir, false);
    }

    private void openResources(@NonNull String key) {
        if (!isAdded()) return;
        LauncherPreferences.DEFAULT_PREF.edit()
                .putString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, key).apply();
        Bundle args = new Bundle(1);
        args.putString(ManageModsFragment.BUNDLE_PROFILE_KEY, key);
        Tools.swapFragment(requireActivity(), ModsSearchFragment.class, ModsSearchFragment.TAG, args);
    }

    private void createShortcut(@NonNull String key) {
        if (!isAdded()) return;
        Bundle args = new Bundle(1);
        args.putString(ShortcutIconPickerFragment.ARG_PROFILE_KEY, key);
        Tools.swapFragment(requireActivity(), ShortcutIconPickerFragment.class,
                ShortcutIconPickerFragment.TAG, args);
    }

    private void toggleFavorite(@NonNull String key, @NonNull MinecraftProfile profile) {
        LauncherProfiles.setFavorite(key, !profile.favorite);
        loadFromMemory();
    }

    private void confirmDelete(@NonNull String key, @NonNull MinecraftProfile profile) {
        if (!isAdded()) return;
        String name = profile.name != null ? profile.name : key;
        new CsConfirmDialog(requireContext())
                .title("Delete Instance?")
                .message("Are you sure you want to delete \"" + name + "\"?\nThis action cannot be undone.")
                .danger("DELETE", () -> deleteInstance(key))
                .show();
    }

    private void deleteInstance(@NonNull String key) {
        final Context ctx = getContext() == null ? null : getContext().getApplicationContext();
        if (ctx == null) return;
        PojavApplication.sExecutorService.execute(() -> {
            try {
                LauncherProfiles.load();
                if (LauncherProfiles.mainProfileJson != null
                        && LauncherProfiles.mainProfileJson.profiles != null) {
                    LauncherProfiles.mainProfileJson.profiles.remove(key);
                    LauncherProfiles.write();
                }
                try {
                    net.kdt.pojavlaunch.shortcuts.ProfileShortcutHelper
                            .removeShortcutsForProfile(ctx, key);
                } catch (Throwable ignored) {}
                String current = LauncherPreferences.DEFAULT_PREF.getString(
                        LauncherPreferences.PREF_KEY_CURRENT_PROFILE, "");
                String next = null;
                for (Map.Entry<String, MinecraftProfile> e : LauncherProfiles.getOrderedEntries()) {
                    if (e.getKey() != null && !e.getKey().isEmpty()
                            && e.getValue() != null && e.getValue().name != null) {
                        next = e.getKey();
                        break;
                    }
                }
                if (key.equals(current)) {
                    LauncherPreferences.DEFAULT_PREF.edit()
                            .putString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE,
                                    next == null ? "" : next)
                            .apply();
                }
                ExtraCore.setValue(ExtraConstants.REFRESH_VERSION_SPINNER,
                        next != null ? next : ProfileEditorFragment.DELETED_PROFILE);
            } catch (Throwable ignored) {}
            Tools.runOnUiThread(() -> {
                if (!isAdded()) return;
                try { CsPopup.show(requireContext(), "Instance deleted"); } catch (Throwable ignored) {}
                loadFromMemory();
            });
        });
    }

    // ── Contextual action sheet (light glass, dark labels) ─────────────────

    private void showRowMenu(@NonNull View anchor, @NonNull String key,
                             @NonNull MinecraftProfile profile) {
        if (!isAdded() || mMenu != null) return;
        final Context ctx = requireContext();
        final LinearLayout panel = new LinearLayout(ctx);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundResource(R.drawable.bg_v3_menu_panel);
        int pad = dp(6);
        panel.setPadding(pad, pad, pad, pad);

        boolean isPrimary = key.equals(mKeys.isEmpty() ? null : mKeys.get(0));
        boolean leads = profile.favorite || !hasFavorite();

        if (!isPrimary) {
            if (leads) {
                panel.addView(menuRow(ctx, R.drawable.ic_layers, "Set as Primary", false,
                        () -> promoteToPrimary(key, profile)));
            } else {
                panel.addView(menuRow(ctx, R.drawable.ic_layers, "Move to Top", false,
                        () -> promoteToPrimary(key, profile)));
            }
        }
        panel.addView(menuRow(ctx, R.drawable.ic_play_arrow, "Play", false,
                () -> launchInstance(key)));
        panel.addView(menuRow(ctx, R.drawable.ic_edit_profile, "Edit Instance", false,
                () -> openEditor(key)));
        panel.addView(menuRow(ctx, R.drawable.ic_folder, "Open Folder", false,
                () -> openFolder(profile)));
        panel.addView(menuRow(ctx, R.drawable.ic_search, "Download Resources", false,
                () -> openResources(key)));
        panel.addView(menuRow(ctx, R.drawable.ic_shortcut_add, "Create Shortcut", false,
                () -> createShortcut(key)));
        panel.addView(menuRow(ctx,
                profile.favorite ? R.drawable.ic_csp_star_filled : R.drawable.ic_csp_star_outline,
                profile.favorite ? "Remove from Favorites" : "Add to Favorites", false,
                () -> toggleFavorite(key, profile)));
        panel.addView(menuRow(ctx, R.drawable.ic_menu_delete_forever, "Delete", true,
                () -> confirmDelete(key, profile)));

        panel.measure(View.MeasureSpec.makeMeasureSpec(dp(230), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int w = Math.max(panel.getMeasuredWidth(), dp(196));
        int h = panel.getMeasuredHeight();

        PopupWindow popup = new PopupWindow(panel, w, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setOutsideTouchable(true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setElevation(14 * getResources().getDisplayMetrics().density);
        popup.setClippingEnabled(true);
        popup.setOnDismissListener(() -> {
            if (mMenu == popup) mMenu = null;
        });
        mMenu = popup;

        int[] loc = new int[2];
        anchor.getLocationOnScreen(loc);
        android.graphics.Rect screen = new android.graphics.Rect();
        requireActivity().getWindow().getDecorView().getWindowVisibleDisplayFrame(screen);
        int margin = dp(6);

        int x = loc[0] + anchor.getWidth() / 2 - w;
        x = Math.max(screen.left + margin, Math.min(x, screen.right - margin - w));
        int y = loc[1] + anchor.getHeight() + dp(4);
        if (y + h > screen.bottom - margin) y = loc[1] - h - dp(4);
        y = Math.max(screen.top + margin, Math.min(y, screen.bottom - margin - h));

        popup.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y);

        panel.setPivotX(w);
        panel.setPivotY(0f);
        panel.setAlpha(0f);
        panel.setScaleX(0.9f);
        panel.setScaleY(0.9f);
        panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(170)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
    }

    private void dismissMenu() {
        if (mMenu != null) {
            try { mMenu.dismiss(); } catch (Throwable ignored) {}
            mMenu = null;
        }
    }

    private View menuRow(Context ctx, int iconRes, String label, boolean danger, Runnable action) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.bg_v3_menu_row);
        row.setClickable(true);
        row.setFocusable(true);
        row.setPadding(dp(10), dp(9), dp(10), dp(9));

        ImageView icon = new ImageView(ctx);
        icon.setImageResource(iconRes);
        icon.setColorFilter(danger ? 0xFFFF7B84 : 0xFFD2D3D6);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(16), dp(16));
        ilp.rightMargin = dp(9);
        row.addView(icon, ilp);

        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextSize(11.5f);
        tv.setIncludeFontPadding(false);
        tv.setTextColor(danger ? 0xFFFF7B84 : 0xFFF4F5F7);
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        row.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            dismissMenu();
            v.post(action);
        });
        return row;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ── List adapter ────────────────────────────────────────────────────────

    private class VersionAdapter extends RecyclerView.Adapter<VersionAdapter.Holder> {

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_v3_version_row, parent, false);
            return new Holder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder h, int position) {
            final String key = mKeys.get(position);
            final MinecraftProfile profile = mProfiles.get(position);
            final boolean primary = position == 0;

            String version = profile.lastVersionId != null ? profile.lastVersionId.trim() : "";
            String loader = loaderName(version);
            String name = profile.name != null && !profile.name.trim().isEmpty()
                    ? profile.name.trim()
                    : (!version.isEmpty() ? version : "Instance");

            h.name.setText(name);
            h.meta.setText((version.isEmpty() ? "Unknown version" : version)
                    + "  •  " + (loader != null ? loader : "Vanilla"));
            h.badge.setVisibility(primary ? View.VISIBLE : View.GONE);
            h.root.setSelected(primary);
            h.root.setContentDescription(primary
                    ? name + ", primary instance. Tap to edit, long-press to drag."
                    : name + ". Tap to set as primary.");

            h.fav.setImageResource(profile.favorite
                    ? R.drawable.ic_csp_star_filled : R.drawable.ic_csp_star_outline);
            h.fav.setColorFilter(profile.favorite ? 0xFFF4F5F7 : 0xFFA3A3A6);
            h.fav.setContentDescription(profile.favorite
                    ? "Remove " + name + " from favourites" : "Add " + name + " to favourites");

            h.root.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                if (primary) openEditor(key);
                else promoteToPrimary(key, profile);
            });
            h.root.setOnLongClickListener(v -> {
                if (mTouchHelper == null) return false;
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                mTouchHelper.startDrag(h);
                return true;
            });
            h.fav.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                toggleFavorite(key, profile);
            });
            h.play.setContentDescription("Play " + name);
            h.play.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                net.kdt.pojavlaunch.Anime.pop(v);
                launchInstance(key);
            });
            h.more.setContentDescription("Actions for " + name);
            h.more.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                showRowMenu(v, key, profile);
            });
        }

        @Override
        public int getItemCount() {
            return mKeys.size();
        }

        class Holder extends RecyclerView.ViewHolder {
            final View root;
            final TextView name, meta, badge;
            final ImageButton fav, play, more;

            Holder(@NonNull View v) {
                super(v);
                root = v;
                name = v.findViewById(R.id.version_row_name);
                meta = v.findViewById(R.id.version_row_meta);
                badge = v.findViewById(R.id.version_row_badge);
                fav = v.findViewById(R.id.version_row_fav);
                play = v.findViewById(R.id.version_row_play);
                more = v.findViewById(R.id.version_row_more);
            }
        }
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private static String loaderName(@Nullable String versionId) {
        if (versionId == null) return null;
        String v = versionId.toLowerCase(Locale.ROOT);
        if (v.contains("neoforge")) return "NeoForge";
        if (v.contains("forge")) return "Forge";
        if (v.contains("fabric")) return "Fabric";
        if (v.contains("quilt")) return "Quilt";
        if (v.contains("optifine")) return "OptiFine";
        return null;
    }
}
