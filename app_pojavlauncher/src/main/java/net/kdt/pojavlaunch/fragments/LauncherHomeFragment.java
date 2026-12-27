package net.kdt.pojavlaunch.fragments;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import net.kdt.pojavlaunch.CsLinks;
import net.kdt.pojavlaunch.PojavApplication;
import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.discord.DiscordPresenceManager;
import net.kdt.pojavlaunch.extra.ExtraConstants;
import net.kdt.pojavlaunch.extra.ExtraCore;
import net.kdt.pojavlaunch.multirt.MultiRTUtils;
import net.kdt.pojavlaunch.multirt.Runtime;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.prefs.RendererChooser;
import net.kdt.pojavlaunch.sound.CsSoundPlayer;
import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * EVARA LAUNCHER V4 — home screen.
 *
 * <p>The visual layer is the measured 2412x1080 V4 canvas
 * ({@code fragment_launcher_home.xml}, scaled in {@code V4ScaledFrame}). This
 * fragment keeps the real launcher logic wired to it: ordered profiles and
 * primary-instance selection, real Minecraft/loader version + runtime + RAM,
 * the shared renderer preference, fullscreen preference, Evara Client version
 * picker and the real launch hand-off.</p>
 */
public class LauncherHomeFragment extends Fragment {

    public static final String TAG = "LauncherHomeFragment";

    private static final int[] RENDERER_TAB_IDS = {
            R.id.lh_renderer_aperture,
            R.id.lh_renderer_ltw,
            R.id.lh_renderer_zink,
            R.id.lh_renderer_mobileglues
    };
    private static final String[] RENDERER_VALUES = {
            RendererChooser.APERTURE,
            RendererChooser.LTW,
            RendererChooser.ZINK,
            RendererChooser.MOBILEGLUES
    };
    private static final int[] RENDERER_TAB_WIDTHS = {170, 89, 114, 145};
    private static final int[] RENDERER_TAB_LEFTS = {4, 174, 263, 377};
    private static final int COLOR_TAB_SELECTED = 0xFF000000;
    private static final int COLOR_TAB_UNSELECTED = 0xFF949597;
    private static final int TOGGLE_KNOB_OFF_X = 5;
    private static final int TOGGLE_KNOB_ON_X = 39;

    private static final Pattern MC_VERSION = Pattern.compile("(\\d+\\.\\d+(?:\\.\\d+)?)");

    private final List<String> mKeys = new ArrayList<>();
    private final List<MinecraftProfile> mProfiles = new ArrayList<>();
    @Nullable private String mPrimaryKey;
    private boolean mLaunching = false;

    private TextView mVersionValue;
    private TextView mRuntimeValue;
    private TextView mLaunchLabel;
    private View mLaunchButton;

    private final TextView[] mRendererTabs = new TextView[4];
    private View mRendererIndicator;
    private int mShownRendererIndex = -1;

    private View mFullscreenRow;
    private View mFullscreenSwitch;
    private View mFullscreenTrack;
    private View mFullscreenKnob;
    private boolean mShownFullscreen = true;

    private final Runnable mProfilesWrittenListener = () -> {
        if (!isAdded() || getView() == null) return;
        // LauncherProfiles.load() fires this listener too, so only read memory here.
        rebindProfilesFromMemory();
    };

    public LauncherHomeFragment() {
        super(R.layout.fragment_launcher_home);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        mVersionValue = view.findViewById(R.id.lh_version_value);
        mRuntimeValue = view.findViewById(R.id.lh_runtime_value);
        mLaunchButton = view.findViewById(R.id.lh_launch_button);
        mLaunchLabel = view.findViewById(R.id.lh_launch_label);

        for (int i = 0; i < RENDERER_TAB_IDS.length; i++) {
            final int index = i;
            TextView tab = view.findViewById(RENDERER_TAB_IDS[i]);
            mRendererTabs[i] = tab;
            if (tab != null) {
                tab.setOnClickListener(v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    CsSoundPlayer.playClick(v.getContext());
                    RendererChooser.select(requireContext(), RENDERER_VALUES[index]);
                    refreshRendererState(true);
                });
            }
        }
        mRendererIndicator = view.findViewById(R.id.lh_renderer_indicator);

        mFullscreenRow = view.findViewById(R.id.lh_extras_fullscreen_row);
        mFullscreenSwitch = view.findViewById(R.id.lh_fullscreen_switch);
        mFullscreenTrack = view.findViewById(R.id.lh_fullscreen_track);
        mFullscreenKnob = view.findViewById(R.id.lh_fullscreen_knob);
        View.OnClickListener fullscreenClick = v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            CsSoundPlayer.playClick(v.getContext());
            setFullscreenPref(!isFullscreenPref());
        };
        if (mFullscreenRow != null) mFullscreenRow.setOnClickListener(fullscreenClick);
        if (mFullscreenSwitch != null) mFullscreenSwitch.setOnClickListener(fullscreenClick);

        View clientRow = view.findViewById(R.id.lh_extras_client_row);
        if (clientRow != null) {
            clientRow.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                CsSoundPlayer.playClick(v.getContext());
                navigateTo(CsClientVersionsFragment.class, CsClientVersionsFragment.TAG, null);
            });
        }

        View communityLink = view.findViewById(R.id.lh_community_link);
        if (communityLink != null) {
            communityLink.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                CsSoundPlayer.playClick(v.getContext());
                CsLinks.open(v.getContext(), CsLinks.DISCORD);
            });
        }

        View websiteLink = view.findViewById(R.id.lh_website_link);
        if (websiteLink != null) {
            websiteLink.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                CsSoundPlayer.playClick(v.getContext());
                CsLinks.open(v.getContext(), CsLinks.WEBSITE);
            });
        }

        View versionRow = view.findViewById(R.id.lh_version_row);
        if (versionRow != null) {
            versionRow.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                CsSoundPlayer.playClick(v.getContext());
                navigateTo(VersionsFragment.class, VersionsFragment.TAG, null);
            });
        }
        View runtimeRow = view.findViewById(R.id.lh_runtime_row);
        if (runtimeRow != null) {
            runtimeRow.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                CsSoundPlayer.playClick(v.getContext());
                openSettingsCategory("Java Runtime");
            });
        }

        if (mLaunchButton != null) {
            mLaunchButton.setOnClickListener(this::onLaunchClicked);
        }

        refreshRendererState(false);
        refreshFullscreenState(false);

        // Keep the one-time Plus welcome flow, but not the retired V3 carousel
        // tutorial whose drag-demo targets no longer exist on the V4 stage.
        view.post(() -> {
            if (!isAdded() || getActivity() == null) return;
            PlusWelcomeDialog.maybeShow(getActivity());
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        resetLaunchVisuals();
        LauncherProfiles.addUpdateListener(mProfilesWrittenListener);
        loadData();
        refreshRendererState(false);
        refreshFullscreenState(false);
        DiscordPresenceManager.get(requireContext()).setBrowsing();

        final View root = getView();
        if (root != null) {
            root.post(() -> {
                if (!isAdded() || getActivity() == null) return;
                PlusWelcomeDialog.maybeShow(getActivity());
            });
        }
    }

    @Override
    public void onPause() {
        LauncherProfiles.removeUpdateListener(mProfilesWrittenListener);
        super.onPause();
    }

    // ── Profiles / real state ────────────────────────────────────────────────

    private void loadData() {
        LauncherProfiles.loadAsync(() -> {
            if (!isAdded()) return;
            try {
                net.kdt.pojavlaunch.profiles.PendingProfileRename.apply(requireContext());
            } catch (Throwable ignored) {}
            rebindProfilesFromMemory();
        });
    }

    private void rebindProfilesFromMemory() {
        List<String> keys = new ArrayList<>();
        List<MinecraftProfile> profiles = new ArrayList<>();
        if (LauncherProfiles.mainProfileJson != null) {
            for (Map.Entry<String, MinecraftProfile> e : LauncherProfiles.getOrderedEntries()) {
                String key = e.getKey();
                MinecraftProfile p = e.getValue();
                if (key == null || key.isEmpty()) continue;
                if (p == null || p.name == null || p.name.trim().isEmpty()) continue;
                keys.add(key);
                profiles.add(p);
            }
        }
        Tools.runOnUiThread(() -> {
            if (!isAdded() || getView() == null) return;
            mKeys.clear();
            mKeys.addAll(keys);
            mProfiles.clear();
            mProfiles.addAll(profiles);
            bindStage();
        });
    }

    private void bindStage() {
        MinecraftProfile primary = mKeys.isEmpty() ? null : mProfiles.get(0);
        mPrimaryKey = primary == null ? null : mKeys.get(0);

        if (mVersionValue != null) {
            mVersionValue.setText(primary == null ? "No version" : formatVersion(primary));
        }
        if (mRuntimeValue != null) {
            String java = resolveJavaVersion(primary);
            String ram = resolveAllocatedRam();
            mRuntimeValue.setText(java + ", " + ram);
        }
        if (mLaunchButton != null) {
            String desc = primary == null
                    ? "Create a Minecraft instance"
                    : "Launch " + (primary.name != null ? primary.name : "Minecraft");
            mLaunchButton.setContentDescription(desc);
        }
        if (mLaunchLabel != null) {
            // Keep the reference label stable; no profile opens the creation sheet.
            mLaunchLabel.setText("Launch");
        }
    }

    // ── Launch ───────────────────────────────────────────────────────────────

    private void onLaunchClicked(View v) {
        if (mLaunching) return;
        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        CsSoundPlayer.playClick(v.getContext());
        if (mPrimaryKey == null) {
            Activity act = getActivity();
            if (act != null) CreationTypeDialog.show(this);
            return;
        }
        mLaunching = true;
        if (mLaunchButton != null) {
            mLaunchButton.animate().cancel();
            mLaunchButton.animate()
                    .scaleX(0.97f).scaleY(0.97f).setDuration(80)
                    .withEndAction(() -> {
                        if (mLaunchButton == null) return;
                        mLaunchButton.animate().scaleX(1f).scaleY(1f)
                                .setDuration(180)
                                .setInterpolator(new android.view.animation.OvershootInterpolator(1.4f))
                                .start();
                    }).start();
        }
        final String key = mPrimaryKey;
        final View root = getView();
        if (root != null) {
            root.postDelayed(() -> {
                if (!isAdded() || key == null) return;
                launchTo(key);
            }, 220L);
        }
    }

    private void resetLaunchVisuals() {
        mLaunching = false;
        if (mLaunchButton != null) {
            mLaunchButton.animate().cancel();
            mLaunchButton.setScaleX(1f);
            mLaunchButton.setScaleY(1f);
            mLaunchButton.setAlpha(1f);
        }
    }

    private void launchTo(@NonNull String key) {
        Context ctx = getContext();
        if (ctx != null) {
            try {
                net.kdt.pojavlaunch.v3.ContinuityStore.clearPending(ctx);
            } catch (Throwable ignored) {}
        }
        LauncherPreferences.DEFAULT_PREF.edit()
                .putString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, key)
                .apply();
        ExtraCore.setValue(ExtraConstants.LAUNCH_GAME, true);
    }

    // ── Renderer segmented control ───────────────────────────────────────────

    private void refreshRendererState(boolean animate) {
        View root = getView();
        if (root == null || !isAdded()) return;
        String current = RendererChooser.current(requireContext());
        int index = 3;
        for (int i = 0; i < RENDERER_VALUES.length; i++) {
            if (RENDERER_VALUES[i].equals(current)) {
                index = i;
                break;
            }
        }
        for (int i = 0; i < mRendererTabs.length; i++) {
            TextView tab = mRendererTabs[i];
            if (tab == null) continue;
            boolean selected = i == index;
            tab.setSelected(selected);
            tab.setTextColor(selected ? COLOR_TAB_SELECTED : COLOR_TAB_UNSELECTED);
        }
        if (mRendererIndicator != null) {
            int targetLeft = RENDERER_TAB_LEFTS[index];
            int targetWidth = RENDERER_TAB_WIDTHS[index];
            int oldLeft = mShownRendererIndex >= 0 ? RENDERER_TAB_LEFTS[mShownRendererIndex] : targetLeft;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) mRendererIndicator.getLayoutParams();
            lp.width = targetWidth;
            lp.leftMargin = targetLeft;
            lp.gravity = Gravity.TOP | Gravity.START;
            mRendererIndicator.setLayoutParams(lp);
            if (animate && mShownRendererIndex >= 0 && mShownRendererIndex != index) {
                mRendererIndicator.animate().cancel();
                mRendererIndicator.setTranslationX(oldLeft - targetLeft);
                mRendererIndicator.animate().translationX(0f)
                        .setDuration(220L)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                        .start();
            } else {
                mRendererIndicator.setTranslationX(0f);
            }
        }
        mShownRendererIndex = index;
    }

    // ── Fullscreen toggle ────────────────────────────────────────────────────

    private boolean isFullscreenPref() {
        try {
            if (LauncherPreferences.DEFAULT_PREF != null) {
                return LauncherPreferences.DEFAULT_PREF.getBoolean("game_fullscreen", true);
            }
        } catch (Throwable ignored) {}
        return LauncherPreferences.PREF_FULLSCREEN;
    }

    private void setFullscreenPref(boolean enabled) {
        Context ctx = getContext();
        if (ctx == null) return;
        net.kdt.pojavlaunch.prefs.SharedSettings.putBoolean(ctx, "game_fullscreen", enabled);
        LauncherPreferences.PREF_FULLSCREEN = enabled;
        try {
            net.kdt.pojavlaunch.prefs.SettingsSaveManager.getDraftPrefs(ctx)
                    .edit().putBoolean("game_fullscreen", enabled).apply();
        } catch (Throwable ignored) {}
        refreshFullscreenState(true);
    }

    private void refreshFullscreenState(boolean animate) {
        boolean checked = isFullscreenPref();
        if (mFullscreenTrack != null) {
            mFullscreenTrack.setBackgroundResource(checked
                    ? R.drawable.bg_v4_toggle_on : R.drawable.bg_v4_toggle_off);
        }
        if (mFullscreenKnob != null) {
            mFullscreenKnob.setBackgroundResource(checked
                    ? R.drawable.bg_v4_knob_dark : R.drawable.bg_v4_knob_light);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) mFullscreenKnob.getLayoutParams();
            lp.gravity = Gravity.CENTER_VERTICAL | Gravity.START;
            lp.leftMargin = checked ? TOGGLE_KNOB_ON_X : TOGGLE_KNOB_OFF_X;
            lp.rightMargin = 0;
            mFullscreenKnob.setLayoutParams(lp);
            if (animate && mShownFullscreen != checked) {
                mFullscreenKnob.setScaleX(0.88f);
                mFullscreenKnob.setScaleY(0.88f);
                mFullscreenKnob.animate().scaleX(1f).scaleY(1f)
                        .setDuration(180L)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(1.6f))
                        .start();
            }
        }
        if (mFullscreenRow != null) {
            mFullscreenRow.setContentDescription(checked
                    ? "Fullscreen enabled" : "Fullscreen disabled");
        }
        if (mFullscreenSwitch != null) {
            mFullscreenSwitch.setContentDescription(checked
                    ? "Fullscreen enabled" : "Fullscreen disabled");
        }
        mShownFullscreen = checked;
    }

    // ── Navigation ───────────────────────────────────────────────────────────

    private void openSettingsCategory(@NonNull String category) {
        if (!isAdded()) return;
        Bundle args = new Bundle();
        args.putString("category", category);
        Tools.swapFragment(requireActivity(),
                net.kdt.pojavlaunch.prefs.screens.LauncherPreferenceFragment.class,
                "SETTINGS_" + category, args);
    }

    private void navigateTo(Class<? extends Fragment> cls, String tag, @Nullable Bundle args) {
        if (!isAdded()) return;
        Tools.swapFragment(requireActivity(), cls, tag, args);
    }

    // ── Real profile / runtime formatting ────────────────────────────────────

    @NonNull
    private static String formatVersion(@NonNull MinecraftProfile p) {
        String raw = p.lastVersionId;
        if (raw == null || raw.trim().isEmpty() || "Unknown".equalsIgnoreCase(raw)) {
            return "No version";
        }
        raw = raw.trim();
        String lower = raw.toLowerCase(Locale.ROOT);
        if ("latest-release".equals(lower)) return "Latest release";
        if ("latest-snapshot".equals(lower)) return "Latest snapshot";

        String loader = loaderName(lower);
        if (loader != null) {
            Matcher m = MC_VERSION.matcher(raw);
            String first = null;
            String last = null;
            while (m.find()) {
                if (first == null) first = m.group(1);
                last = m.group(1);
            }
            String mc = null;
            if ("Fabric".equals(loader) || "Quilt".equals(loader)) {
                mc = last;
            } else {
                if (first != null && (first.startsWith("1.") || first.startsWith("2."))) mc = first;
                else if (first != null && last != null && last.startsWith("1.")) mc = last;
            }
            if (mc != null) return mc + " " + loader;
            return raw + " " + loader;
        }
        return raw;
    }

    @Nullable
    private static String loaderName(@NonNull String lowerVersionId) {
        if (lowerVersionId.contains("neoforge")) return "NeoForge";
        if (lowerVersionId.contains("forge")) return "Forge";
        if (lowerVersionId.contains("fabric")) return "Fabric";
        if (lowerVersionId.contains("quilt")) return "Quilt";
        if (lowerVersionId.contains("optifine")) return "OptiFine";
        return null;
    }

    @NonNull
    private String resolveJavaVersion(@Nullable MinecraftProfile p) {
        if (p != null && p.javaDir != null && !p.javaDir.isEmpty()) {
            String runtimeName = Tools.getRuntimeName(p.javaDir);
            if (runtimeName != null && !runtimeName.isEmpty()) {
                try {
                    Runtime rt = MultiRTUtils.read(runtimeName);
                    if (rt != null && rt.javaVersion > 0) return "Java " + rt.javaVersion;
                } catch (Throwable ignored) {}
                if (runtimeName.contains("21")) return "Java 21";
                if (runtimeName.contains("17")) return "Java 17";
                if (runtimeName.contains("8")) return "Java 8";
                return runtimeName;
            }
        }
        try {
            String defRt = LauncherPreferences.PREF_DEFAULT_RUNTIME;
            if (defRt != null && !defRt.isEmpty()) {
                Runtime rt = MultiRTUtils.read(defRt);
                if (rt != null && rt.javaVersion > 0) return "Java " + rt.javaVersion;
            }
        } catch (Throwable ignored) {}
        String ver = p == null ? null : p.lastVersionId;
        if (ver != null) {
            String v = ver.toLowerCase(Locale.ROOT);
            if (v.contains("1.20.5") || v.contains("1.20.6") || v.contains("1.21")) return "Java 21";
            if (v.contains("1.17") || v.contains("1.18") || v.contains("1.19") || v.contains("1.20")) return "Java 17";
            if (v.contains("1.7") || v.contains("1.8") || v.contains("1.12") || v.contains("1.16")) return "Java 8";
        }
        return "Java 21";
    }

    @NonNull
    private String resolveAllocatedRam() {
        int ram = LauncherPreferences.PREF_RAM_ALLOCATION;
        if (ram <= 0 && getContext() != null) {
            ram = LauncherPreferences.DEFAULT_PREF.getInt("allocation", 1024);
        }
        return (ram > 0 ? ram : 1024) + " MB";
    }
}
