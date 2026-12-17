package net.kdt.pojavlaunch.fragments;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import net.kdt.pojavlaunch.PojavApplication;
import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.UiMotion;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.prefs.RendererChooser;
import net.kdt.pojavlaunch.prefs.screens.LauncherPreferenceFragment;
import net.kdt.pojavlaunch.utils.GLInfoUtils;
import net.kdt.pojavlaunch.utils.JREUtils;

/**
 * EVARA 3 — Graphics Renderers page.
 *
 * <p>The dedicated home for the launcher-wide Minecraft renderer choice. Selects
 * through {@link RendererChooser} (the same {@code game_renderer} write path as
 * Home and Settings), reports real device compatibility facts, and routes to
 * the advanced Display and Game settings categories.</p>
 */
public class RenderersFragment extends Fragment {
    public static final String TAG = "RenderersFragment";

    private View mCardAperture, mCardLtw, mCardZink, mCardMobileGlues;
    private View mCheckAperture, mCheckLtw, mCheckZink, mCheckMobileGlues;
    private TextView mSubtitle, mCurrentInfo, mDeviceVulkan, mDeviceGles;

    public RenderersFragment() {
        super(R.layout.fragment_v3_renderers);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        mSubtitle = view.findViewById(R.id.renderers_subtitle);
        mCurrentInfo = view.findViewById(R.id.renderers_current_info);
        mDeviceVulkan = view.findViewById(R.id.renderers_device_vulkan);
        mDeviceGles = view.findViewById(R.id.renderers_device_gles);

        mCardAperture = view.findViewById(R.id.renderers_card_aperture);
        mCardLtw = view.findViewById(R.id.renderers_card_ltw);
        mCardZink = view.findViewById(R.id.renderers_card_zink);
        mCardMobileGlues = view.findViewById(R.id.renderers_card_mobileglues);
        mCheckAperture = view.findViewById(R.id.renderers_check_aperture);
        mCheckLtw = view.findViewById(R.id.renderers_check_ltw);
        mCheckZink = view.findViewById(R.id.renderers_check_zink);
        mCheckMobileGlues = view.findViewById(R.id.renderers_check_mobileglues);

        bindCard(mCardAperture, RendererChooser.APERTURE);
        bindCard(mCardLtw, RendererChooser.LTW);
        bindCard(mCardZink, RendererChooser.ZINK);
        bindCard(mCardMobileGlues, RendererChooser.MOBILEGLUES);

        View displayBtn = view.findViewById(R.id.renderers_display_btn);
        UiMotion.pressFeedback(displayBtn);
        displayBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            openSettingsCategory("Display");
        });
        View rowDisplay = view.findViewById(R.id.renderers_row_display);
        UiMotion.pressFeedback(rowDisplay);
        rowDisplay.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            openSettingsCategory("Display");
        });
        View rowGame = view.findViewById(R.id.renderers_row_game);
        UiMotion.pressFeedback(rowGame);
        rowGame.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            openSettingsCategory("Game");
        });

        UiMotion.revealScreen(view);
        refreshSelection();
        loadDeviceFacts();
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshSelection();
    }

    private void bindCard(@Nullable View card, @NonNull String value) {
        if (card == null) return;
        UiMotion.pressFeedback(card);
        card.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            if (getContext() == null) return;
            RendererChooser.select(requireContext().getApplicationContext(), value);
            refreshSelection();
        });
    }

    private void openSettingsCategory(@NonNull String category) {
        if (!isAdded()) return;
        Bundle args = new Bundle();
        args.putString("category", category);
        Tools.swapFragment(requireActivity(), LauncherPreferenceFragment.class,
                "SETTINGS_" + category, args);
    }

    private void refreshSelection() {
        if (!isAdded()) return;
        String current = RendererChooser.current(requireContext());
        mark(mCardAperture, mCheckAperture, RendererChooser.APERTURE.equals(current));
        mark(mCardLtw, mCheckLtw, RendererChooser.LTW.equals(current));
        mark(mCardZink, mCheckZink, RendererChooser.ZINK.equals(current));
        mark(mCardMobileGlues, mCheckMobileGlues, RendererChooser.MOBILEGLUES.equals(current));

        if (mSubtitle != null) {
            mSubtitle.setText("Active: " + RendererChooser.label(current));
        }
        if (mCurrentInfo != null) {
            mCurrentInfo.setText(descriptionFor(current));
        }
    }

    private static void mark(@Nullable View card, @Nullable View check, boolean selected) {
        if (card != null) card.setSelected(selected);
        if (check != null) check.setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
    }

    @NonNull
    private static String descriptionFor(@NonNull String value) {
        if (RendererChooser.APERTURE.equals(value)) {
            return "Aperture is active — fast, clean OpenGL ES rendering and the safe "
                    + "fallback when another driver is unavailable.";
        }
        if (RendererChooser.LTW.equals(value)) {
            return "LTW is active — translates OpenGL ES 3 calls for higher compatibility. "
                    + "Devices without OpenGL ES 3 fall back to Aperture.";
        }
        if (RendererChooser.ZINK.equals(value)) {
            return "Zink (Vulkan) is active — Mesa's Vulkan driver. Devices without reported "
                    + "Vulkan support fall back to Aperture.";
        }
        return "MobileGlues is active — the stock renderer with the widest game compatibility.";
    }

    /** Reads Vulkan / OpenGL ES facts off the UI thread and publishes them safely. */
    private void loadDeviceFacts() {
        if (!isAdded()) return;
        final Context app = requireContext().getApplicationContext();
        PojavApplication.sExecutorService.execute(() -> {
            boolean vulkan = false;
            int gles = 0;
            String gpu = "";
            try {
                PackageManager pm = app.getPackageManager();
                vulkan = Tools.checkVulkanSupport(pm);
            } catch (Throwable ignored) {}
            try {
                gles = JREUtils.getDetectedVersion();
            } catch (Throwable ignored) {}
            try {
                GLInfoUtils.GLInfo info = GLInfoUtils.getGlInfo();
                if (info != null) {
                    if (gles <= 0) gles = info.glesMajorVersion;
                    gpu = info.renderer == null ? "" : info.renderer.trim();
                }
            } catch (Throwable ignored) {}
            final boolean fVulkan = vulkan;
            final int fGles = gles;
            final String fGpu = gpu;
            Tools.runOnUiThread(() -> {
                if (!isAdded() || mDeviceVulkan == null || mDeviceGles == null) return;
                mDeviceVulkan.setText(fVulkan
                        ? "Vulkan: Supported — Zink is available on this device."
                        : "Vulkan: Not reported — Zink will fall back to Aperture.");
                StringBuilder glesText = new StringBuilder();
                if (fGles > 0) {
                    glesText.append("OpenGL ES: ").append(fGles).append(".x — ")
                            .append(fGles >= 3
                                    ? "LTW is available on this device."
                                    : "LTW needs OpenGL ES 3 and will fall back to Aperture.");
                } else {
                    glesText.append("OpenGL ES: Version undetermined — LTW requires ES 3.");
                }
                if (!fGpu.isEmpty()) {
                    glesText.append("  GPU: ").append(fGpu);
                }
                mDeviceGles.setText(glesText.toString());
            });
        });
    }
}
