package net.kdt.pojavlaunch;

import static net.kdt.pojavlaunch.Tools.currentDisplayMetrics;
import static net.kdt.pojavlaunch.Tools.dialogForceClose;
import static net.kdt.pojavlaunch.Tools.hasMods;
import static net.kdt.pojavlaunch.Tools.runMethodbyReflection;
import static net.kdt.pojavlaunch.prefs.LauncherPreferences.PREF_ENABLE_GYRO;
import static net.kdt.pojavlaunch.prefs.LauncherPreferences.PREF_USE_ALTERNATE_SURFACE;
import static net.kdt.pojavlaunch.prefs.LauncherPreferences.PREF_VIRTUAL_MOUSE_START;
import static org.lwjgl.glfw.CallbackBridge.sendKeyPress;
import static org.lwjgl.glfw.CallbackBridge.windowHeight;
import static org.lwjgl.glfw.CallbackBridge.windowWidth;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.os.IBinder;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.content.ContextCompat;
import androidx.drawerlayout.widget.DrawerLayout;

import com.kdt.LoggerView;

import net.kdt.pojavlaunch.customcontrols.ControlButtonMenuListener;
import net.kdt.pojavlaunch.customcontrols.ControlData;
import net.kdt.pojavlaunch.customcontrols.ControlDrawerData;
import net.kdt.pojavlaunch.customcontrols.ControlJoystickData;
import net.kdt.pojavlaunch.customcontrols.ControlLayout;
import net.kdt.pojavlaunch.customcontrols.CustomControls;
import net.kdt.pojavlaunch.customcontrols.EditorExitable;
import net.kdt.pojavlaunch.customcontrols.macros.MacroExecutor;
import net.kdt.pojavlaunch.customcontrols.macros.MacroRepository;
import net.kdt.pojavlaunch.customcontrols.keyboard.LwjglCharSender;
import net.kdt.pojavlaunch.customcontrols.keyboard.TouchCharInput;
import net.kdt.pojavlaunch.customcontrols.mouse.GyroControl;
import net.kdt.pojavlaunch.customcontrols.mouse.HotbarView;
import net.kdt.pojavlaunch.customcontrols.mouse.Touchpad;
import net.kdt.pojavlaunch.discord.DiscordPresenceManager;
import net.kdt.pojavlaunch.lifecycle.ContextExecutor;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import android.content.SharedPreferences;
import android.widget.TextView;
import net.kdt.pojavlaunch.prefs.QuickSettingSideDialog;
import net.kdt.pojavlaunch.prefs.SharedSettings;
import net.kdt.pojavlaunch.recorder.GameViewRecorder;
import net.kdt.pojavlaunch.recorder.RecorderConfig;
import net.kdt.pojavlaunch.services.GameService;
import net.kdt.pojavlaunch.services.RecorderProjectionService;
import net.kdt.pojavlaunch.utils.JREUtils;
import net.kdt.pojavlaunch.utils.MCOptionUtils;
import net.kdt.pojavlaunch.utils.TouchControllerUtils;
import net.kdt.pojavlaunch.value.MinecraftAccount;
import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import org.libsdl.app.SDL;
import org.libsdl.app.SDLSurface;
import org.lwjgl.glfw.CallbackBridge;

import java.io.File;
import java.io.IOException;
import java.util.Objects;

public class MainActivity extends BaseActivity implements ControlButtonMenuListener, EditorExitable, ServiceConnection {
    public static volatile ClipboardManager GLOBAL_CLIPBOARD;
    public static final String TAG = "MainActivity";
    public static final String INTENT_MINECRAFT_VERSION = "intent_version";
    public static final String EXTRA_PROFILE_KEY = "cs_launch_profile_key";
    public static final String EXTRA_ACCOUNT_NAME = "cs_launch_account_name";
    /** Extra marking a shortcut-booted launch: open straight onto the launch logs. */
    public static final String EXTRA_AUTO_SHOW_LOGS = "cs_auto_show_logs";
    /** One-shot flag armed by the shortcut router for the next game start. */
    public static volatile boolean sAutoShowLogsOnce = false;

    volatile public static boolean isInputStackCall;

    public static TouchCharInput touchCharInput;
    private MinecraftGLSurface minecraftGLView;
    public static Touchpad touchpad;
    private LoggerView loggerView;
    /** Phase 8: left-side mini boot log (auto-hides on the first presented frame). */
    private net.kdt.pojavlaunch.launch.BootLogOverlay mBootLog;
    private DrawerLayout drawerLayout;
    private ListView navDrawer;
    private View mDrawerPullButton;
    private GyroControl mGyroControl = null;
    private ControlLayout mControlLayout;
    private HotbarView mHotbarView;

    MinecraftProfile minecraftProfile;
    private String mLaunchAccountName;

    private ArrayAdapter<String> gameActionArrayAdapter;
    private AdapterView.OnItemClickListener gameActionClickListener;
    public ArrayAdapter<String> ingameControlsEditorArrayAdapter;
    public AdapterView.OnItemClickListener ingameControlsEditorListener;
    private GameService.LocalBinder mServiceBinder;

    private QuickSettingSideDialog mQuickSettingSideDialog;
    private net.kdt.pojavlaunch.performance.AndroidGameStateController mGameStateController;
    private boolean mFirstGameFramePresented;
    private GameViewRecorder mGameRecorder;
    private GameViewRecorder.State mLastRecorderState = GameViewRecorder.State.IDLE;
    private ActivityResultLauncher<String> mRecorderAudioPermissionLauncher;
    private ActivityResultLauncher<Intent> mRecorderProjectionLauncher;
    private MediaProjection mRecorderProjection;
    private MediaProjection.Callback mRecorderProjectionCallback;
    private boolean mRecorderStartPending;
    private boolean mRecorderAwaitingProjectionService;
    @Nullable private RecorderConfig mPendingRecorderConfig;
    private int mPendingProjectionResultCode = Activity.RESULT_CANCELED;
    @Nullable private Intent mPendingProjectionData;
    private final Runnable mRecorderServiceStartTimeout = new Runnable() {
        @Override
        public void run() {
            if (!mRecorderAwaitingProjectionService) return;
            mRecorderAwaitingProjectionService = false;
            resetRecorderStartFlow(true);
            showRecorderAudioDialog("Audio recording unavailable",
                    "Android did not allow the audio capture service to start. Recording was cancelled. "
                            + "Turn off Record game audio in Recorder settings to record video only.",
                    false);
        }
    };
    private final Runnable mFirstFrameWatcher=new Runnable(){@Override public void run(){if(isFinishing()||isDestroyed()||mFirstGameFramePresented)return;long frames=net.kdt.pojavlaunch.utils.FpsCounter.getTotalPresents();if(frames>0){mFirstGameFramePresented=true;if(mGameStateController!=null)mGameStateController.playing();if(mBootLog!=null)mBootLog.onGameVisible();maybeStartArmedRecording();return;}Tools.MAIN_HANDLER.postDelayed(this,250L);}};

    @Override
    public void onCreate(Bundle savedInstanceState) {
        // The game runs in its own :game process. BaseActivity applies the
        // fullscreen flag in super.onCreate(), so refresh the preferences (and
        // pull settings changed by the launcher process) before that happens.
        LauncherPreferences.loadPreferences(getApplicationContext());
        super.onCreate(savedInstanceState);
        net.kdt.pojavlaunch.performance.GameSessionState.markActive(this);
        mGameStateController=new net.kdt.pojavlaunch.performance.AndroidGameStateController(this);mGameStateController.loading();
        net.kdt.pojavlaunch.performance.PerformanceEngine.onSessionCreate(this);
        mRecorderAudioPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                this::onRecorderAudioPermissionResult);
        mRecorderProjectionLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> onRecorderProjectionResult(result.getResultCode(), result.getData()));
        mGameRecorder = new GameViewRecorder(getApplicationContext(), new GameViewRecorder.Listener() {
            @Override
            public void onStateChanged() {
                onGameRecorderStateChanged();
            }

            @Override
            public void onAudioNotice(@NonNull String message) {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
            }

            @Override
            public void onFinished(@androidx.annotation.Nullable String savedLocation,
                                   @androidx.annotation.Nullable String error) {
                onGameRecorderFinished(savedLocation, error);
            }
        });
        Tools.MAIN_HANDLER.post(mFirstFrameWatcher);
        if (LauncherPreferences.PREF_GAMEPAD_SDL_PASSTHRU) {
            // TODO: Use lower level HID capture that needs a dialogue box from the user for the
            // app to fully take focus of the input devices. Might cause issues with older android
            // versions so we don't use that right now. Needs testing.
            // Currently tried but only identification works OOTB, inputs aren't being sent.

            // TODO: Use a hook to load SDL logic depending on whether libSDL3.so is loaded.
            try {
                // Note: This doesn't dlopen it for the mod, they still have to do it themselves
                // Why? https://github.com/android/ndk/issues/201#issuecomment-248060092
                // Just in case that gets deleted off the internet:
                // "On Android only the main executable and LD_PRELOADs are considered to be
                // RTLD_GLOBAL, all the dependencies of the main executable remain RTLD_LOCAL." - dimitry
                SDL.loadLibrary("SDL3", this);
                SDL.loadLibrary("SDL2", this);
                SDL.initialize();
                SDL.setupJNI();
                SDL.setContext(this);
                new SDLSurface(this);
                if (LauncherPreferences.PREF_GAMEPAD_FORCEDSDL_PASSTHRU) Tools.SDL.initializeControllerSubsystems();
            } catch (UnsatisfiedLinkError ignored) {
                // Ignore because if SDL.setupJNI(); fails, SDL wasn't loaded.
            }
        }

        minecraftProfile = LauncherProfiles.getCurrentProfile();
        DiscordPresenceManager.get(this).attach(this);
        if (minecraftProfile != null) {
            DiscordPresenceManager.get(this).setPlaying(
                    minecraftProfile.name, minecraftProfile.lastVersionId);
        }
        mLaunchAccountName = getIntent().getStringExtra(EXTRA_ACCOUNT_NAME);
        if (mLaunchAccountName == null || mLaunchAccountName.isEmpty()) {
            mLaunchAccountName = PojavProfile.getCurrentProfileName(this);
        }
        String launchProfileKey = getIntent().getStringExtra(EXTRA_PROFILE_KEY);
        if (launchProfileKey == null || launchProfileKey.isEmpty()) {
            launchProfileKey = LauncherPreferences.DEFAULT_PREF.getString(
                    LauncherPreferences.PREF_KEY_CURRENT_PROFILE, "default");
        }
        net.kdt.pojavlaunch.profiles.ProfileLogStore.setActiveProfileKey(launchProfileKey);

        File gameDirFile = Tools.getGameDirPath(minecraftProfile);
        // Every launch guarantees the profile's folders (mods/, resourcepacks/,
        // shaderpacks/, saves/, …) exist, even for older profiles created before
        // the instances/ layout existed.
        Tools.prepareInstanceDir(gameDirFile);
        String gameDirPath = gameDirFile.getAbsolutePath();
        MCOptionUtils.load(gameDirPath);
        if (Tools.hasTouchController(new File(gameDirPath)) || LauncherPreferences.PREF_FORCE_ENABLE_TOUCHCONTROLLER) {
            TouchControllerUtils.initialize(this);
        }

        Intent gameServiceIntent = new Intent(this, GameService.class);
        // Start the service a bit early
        ContextCompat.startForegroundService(this, gameServiceIntent);
        initLayout(R.layout.activity_basemain);
        if (minecraftGLView != null) minecraftGLView.setSurfaceLostListener(this::onGameSurfaceLost);
        CallbackBridge.addGrabListener(touchpad);
        CallbackBridge.addGrabListener(minecraftGLView);

        mGyroControl = new GyroControl(this);

        // Enabling this on TextureView results in a broken white result
        if(PREF_USE_ALTERNATE_SURFACE) getWindow().setBackgroundDrawable(null);
        else getWindow().setBackgroundDrawable(new ColorDrawable(Color.BLACK));

        // CS PERFORMANCE ENGINE: no window-level performance flags are set at all. Sustained
        // performance mode used to be applied from here and it is a frame-rate ceiling in disguise,
        // so the game window is left to the system and to Minecraft's own video settings.

        String[] inGameMenuItems = getResources().getStringArray(R.array.menu_customcontrol);
        int[] inGameIcons = new int[]{
                android.R.drawable.ic_menu_add, // Add Button
                android.R.drawable.ic_menu_gallery, // Add Drawer
                android.R.drawable.ic_menu_compass, // Add Joystick
                android.R.drawable.ic_menu_upload, // Load
                android.R.drawable.ic_menu_save, // Save
                android.R.drawable.ic_menu_myplaces, // Default
                android.R.drawable.ic_menu_close_clear_cancel // Exit
        };
        ingameControlsEditorArrayAdapter = new ArrayAdapter<String>(this,
                R.layout.item_custom_control_menu, R.id.menu_item_text, inGameMenuItems) {
            @androidx.annotation.NonNull
            @Override
            public View getView(int position, @androidx.annotation.Nullable View convertView, @androidx.annotation.NonNull ViewGroup parent) {
                View view = super.getView(position, convertView, parent);
                ImageView icon = view.findViewById(R.id.menu_item_icon);
                if (icon != null && position < inGameIcons.length) {
                    icon.setImageResource(inGameIcons[position]);
                }
                return view;
            }
        };
        ingameControlsEditorListener = (parent, view, position, id) -> {
            position -= navDrawer.getHeaderViewsCount(); // Phase 9 header row
            if (position < 0) return;
            switch(position) {
                case 0: mControlLayout.addControlButton(new ControlData("New")); break;
                case 1: mControlLayout.addDrawer(new ControlDrawerData()); break;
                case 2: mControlLayout.addJoystickButton(new ControlJoystickData()); break;
                case 3: mControlLayout.openLoadDialog(); break;
                case 4: mControlLayout.openSaveDialog(this); break;
                case 5: mControlLayout.openSetDefaultDialog(); break;
                case 6: mControlLayout.openExitDialog(this);
            }
        };

        // Recompute the gui scale when options are changed
        MCOptionUtils.MCOptionListener optionListener = MCOptionUtils::getMcScale;
        MCOptionUtils.addMCOptionListener(optionListener);
        mControlLayout.setModifiable(false);

        // Set the activity for the executor. Must do this here, or else Tools.showErrorRemote() may not
        // execute the correct method
        ContextExecutor.setActivity(this);
        //Now, attach to the service. The game will only start when this happens, to make sure that we know the right state.
        bindService(gameServiceIntent, this, 0);
    }

    protected void initLayout(int resId) {
        setContentView(resId);
        bindValues();
        // Shortcut-booted launches land on the Game Launch Logs screen first;
        // the normal game start continues right behind it.
        if (getIntent().getBooleanExtra(EXTRA_AUTO_SHOW_LOGS, false)) {
            getIntent().removeExtra(EXTRA_AUTO_SHOW_LOGS);
            loggerView.post(() -> loggerView.setVisibility(View.VISIBLE));
        }
        mControlLayout.setMenuListener(this);

        mDrawerPullButton.setOnClickListener(v -> onClickedMenu());
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED);

        try {
            // Exactly one latest launch log is retained for each profile.
            // Logger.begin truncates this profile's previous session without
            // touching logs belonging to any other instance.
            File latestLogFile = net.kdt.pojavlaunch.profiles.ProfileLogStore
                    .prepareForCurrentProfile(this);
            Logger.begin(latestLogFile.getAbsolutePath());
            // FIXME: is it safe for multi thread?
            GLOBAL_CLIPBOARD = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            touchCharInput.setCharacterSender(new LwjglCharSender());

            // Renderer priority: per-profile selection, then the launcher-wide
            // Display setting, then the legacy per-profile backup, then auto.
            // Reset first so a previous launch in this process cannot leak a
            // renderer into a profile that asks for Auto.
            Tools.LOCAL_RENDERER = null;
            String profileRenderer = Tools.normalizeRendererId(minecraftProfile.pojavRendererName);
            String selectedRenderer = profileRenderer;
            if (selectedRenderer.isEmpty()) {
                selectedRenderer = Tools.normalizeRendererId(LauncherPreferences.PREF_GAME_RENDERER);
            }
            if (selectedRenderer.isEmpty()) {
                try {
                    String backup = getSharedPreferences("pojav_renderer_backup", MODE_PRIVATE)
                        .getString("renderer_" + minecraftProfile.name, null);
                    selectedRenderer = Tools.normalizeRendererId(backup);
                } catch (Throwable ignored) {}
            }
            if (!selectedRenderer.isEmpty()) {
                Log.i("RdrDebug","__P_renderer="+selectedRenderer);
                Tools.LOCAL_RENDERER = selectedRenderer;
                if (!profileRenderer.isEmpty()) {
                    try {
                        getSharedPreferences("pojav_renderer_backup", MODE_PRIVATE).edit()
                            .putString("renderer_" + minecraftProfile.name, selectedRenderer).apply();
                    } catch (Throwable ignored) {}
                }
            }

            setTitle("Minecraft " + minecraftProfile.lastVersionId);

            // Minecraft 1.13+

            String version = getIntent().getStringExtra(INTENT_MINECRAFT_VERSION);
            version = version == null ? minecraftProfile.lastVersionId : version;

            JMinecraftVersionList.Version mVersionInfo = Tools.getVersionInfo(version);
            isInputStackCall = mVersionInfo.arguments != null;
            CallbackBridge.nativeSetUseInputStackQueue(isInputStackCall);

            Tools.getDisplayMetrics(this);
            windowWidth = Tools.getDisplayFriendlyRes(currentDisplayMetrics.widthPixels, 1f);
            windowHeight = Tools.getDisplayFriendlyRes(currentDisplayMetrics.heightPixels, 1f);


            // Menu
            // Phase 9: action cards (icon · title · subtitle · key-cap) with a
            // staggered reveal on every drawer open. Row 0 = force close (danger).
            gameActionArrayAdapter = new net.kdt.pojavlaunch.ui.InGameMenuAdapter(this,
                    getResources().getStringArray(R.array.menu_ingame),
                    new String[]{
                            "Kill the game and return to the launcher",
                            "Live console, copy & share",
                            "Type a key the on-screen pad lacks",
                            "Resolution, gyro, mouse, gestures",
                            "Edit / move / resize on-screen controls",
                            "Resource packs & shaders without leaving",
                            "Record only the clean game picture, no buttons or overlays"
                    },
                    new int[]{
                            R.drawable.ic_igm_power, R.drawable.ic_igm_terminal, R.drawable.ic_igm_keyboard,
                            R.drawable.ic_igm_sliders, R.drawable.ic_igm_controls, R.drawable.ic_igm_packs,
                            R.drawable.ic_setting_cat_recorder
                    }, 0);
            setupInGameDrawerChrome();
            gameActionClickListener = (parent, view, position, id) -> {
                position -= navDrawer.getHeaderViewsCount(); // Phase 9 header row
                if (position < 0) return;
                switch(position) {
                    case 0: dialogForceClose(MainActivity.this); break;
                    case 1: openLogOutput(); break;
                    case 2: dialogSendCustomKey(); break;
                    case 3: openQuickSettings(); break;
                    case 4: openCustomControls(); break;
                    case 5: openResourceBrowser(); break; // user req: packs/shaders without leaving the game
                    case 6: toggleGameRecording(); break; // built-in clean game-view recorder
                }
                drawerLayout.closeDrawers();
            };
            navDrawer.setAdapter(gameActionArrayAdapter);
            navDrawer.setOnItemClickListener(gameActionClickListener);
            drawerLayout.closeDrawers();

            final String finalVersion = version;
            // Phase 8: the mini boot log appears as soon as the game screen is
            // up (pref-gated, default ON) and follows the JVM start below.
            if (mBootLog != null && LauncherPreferences.DEFAULT_PREF.getBoolean("boot_log_overlay", true)
                    && (loggerView == null || loggerView.getVisibility() != View.VISIBLE)) {
                mBootLog.post(() -> { if (!isFinishing()) mBootLog.start(); });
            }
            minecraftGLView.setSurfaceReadyListener(() -> {
                try {
                    // Game render starts now: stop any streaming loading video
                    // on this exact frame (Remote Config feature, req: no delay).
                    net.kdt.pojavlaunch.launch.LaunchStageView.onGameRenderStarted();

                    // Setup virtual mouse right before launching
                    if (PREF_VIRTUAL_MOUSE_START) {
                        touchpad.post(() -> touchpad.switchState());
                    }

                    runCraft(finalVersion, mVersionInfo);
                }catch (Throwable e){
                    Tools.showErrorRemote(e);
                }
            });
        } catch (Throwable e) {
            Tools.showError(this, e, true);
        }
    }

    private void loadControls() {
        try {
            // Load keys
            mControlLayout.loadLayout(
                    minecraftProfile.controlFile == null
                            ? LauncherPreferences.PREF_DEFAULTCTRL_PATH
                            : Tools.CTRLMAP_PATH + "/" + minecraftProfile.controlFile);
        } catch(IOException e) {
            try {
                Log.w("MainActivity", "Unable to load the control file, loading the default now", e);
                mControlLayout.loadLayout(Tools.CTRLDEF_FILE);
            } catch (IOException ioException) {
                Tools.showError(this, ioException);
            }
        } catch (Throwable th) {
            Tools.showError(this, th);
        }
        mDrawerPullButton.setVisibility(mControlLayout.hasMenuButton() ? View.GONE : View.VISIBLE);
        mControlLayout.toggleControlVisible();
    }

    @Override
    public void onAttachedToWindow() {
        // Post to get the correct display dimensions after layout.
        LauncherPreferences.computeNotchSize(this);
        mControlLayout.post(()->{
            Tools.getDisplayMetrics(this);
            loadControls();
        });
    }

    /** Boilerplate binding */
    private void bindValues(){
        mControlLayout = findViewById(R.id.main_control_layout);
        minecraftGLView = findViewById(R.id.main_game_render_view);
        touchpad = findViewById(R.id.main_touchpad);
        drawerLayout = findViewById(R.id.main_drawer_options);
        navDrawer = findViewById(R.id.main_navigation_view);
        loggerView = findViewById(R.id.mainLoggerView);
        mBootLog = findViewById(R.id.boot_log_overlay);
        if (mBootLog != null) mBootLog.setHost(() -> {
            // EXPAND: open the full log view; the mini overlay steps aside.
            if (loggerView != null) loggerView.setVisibility(View.VISIBLE);
            mBootLog.dismiss(true);
        });
        mControlLayout = findViewById(R.id.main_control_layout);
        touchCharInput = findViewById(R.id.mainTouchCharInput);
        mDrawerPullButton = findViewById(R.id.drawer_button);
        mHotbarView = findViewById(R.id.hotbar_view);
    }

    @Override
    public void onResume() {
        super.onResume();
        DiscordPresenceManager.get(this).attach(this);
        // Evara 3.4 — settings live in the launcher process; pull any changed
        // control style/shared values and restyle the live controls in place.
        try {
            if (LauncherPreferences.DEFAULT_PREF != null) {
                net.kdt.pojavlaunch.prefs.SharedSettings
                        .syncIntoPreferences(getApplicationContext());
                net.kdt.pojavlaunch.customcontrols.ControlStyle
                        .load(LauncherPreferences.DEFAULT_PREF);
            }
            if (mControlLayout != null) mControlLayout.refreshControlStyles();
        } catch (Throwable ignored) {}
        // Macro definitions may have been edited in the launcher process while
        // the game was paused; pick up the new file and refresh any open
        // macro-binding editor.
        try {
            MacroRepository.reloadIfChanged();
            if (mControlLayout != null) mControlLayout.refreshMacroBindings();
        } catch (Throwable ignored) {}
        // CS PERFORMANCE ENGINE: raise the game threads for as long as the session is
        // foregrounded, attach the thermal governor to the same heartbeat, and start measuring.
        net.kdt.pojavlaunch.performance.PerformanceEngine.onResume(this);
        net.kdt.pojavlaunch.customcontrols.mouse.CustomCursorRenderer.setHostResumed(true);
        if (minecraftGLView != null) minecraftGLView.onHostResume();
        if(mGameStateController!=null){if(mFirstGameFramePresented)mGameStateController.playing();else mGameStateController.loading();}
        if(PREF_ENABLE_GYRO) mGyroControl.enable();
        CallbackBridge.nativeSetWindowAttrib(LwjglGlfwKeycode.GLFW_FOCUSED, 1);
        CallbackBridge.nativeSetWindowAttrib(LwjglGlfwKeycode.GLFW_HOVERED, 1);
    }

    @Override
    protected void onPause() {
        // Finalize any active clean recording when the game leaves the foreground.
        stopGameRecording();
        // Never let a macro sequence keep injecting keys once the game loses
        // foreground focus or the activity is torn down.
        MacroExecutor.cancelAll();
        net.kdt.pojavlaunch.performance.PerformanceEngine.onBackground(this);
        stopFpsTicker();
        if(mGameStateController!=null)mGameStateController.paused();
        net.kdt.pojavlaunch.customcontrols.mouse.CustomCursorRenderer.setHostResumed(false);
        if (minecraftGLView != null) minecraftGLView.onHostPause();
        mGyroControl.disable();
        if (CallbackBridge.isGrabbing()){
            sendKeyPress(LwjglGlfwKeycode.GLFW_KEY_ESCAPE);
        }
        if(mQuickSettingSideDialog != null) {
            mQuickSettingSideDialog.cancel();
        }
        CallbackBridge.nativeSetWindowAttrib(LwjglGlfwKeycode.GLFW_FOCUSED, 0);
        CallbackBridge.nativeSetWindowAttrib(LwjglGlfwKeycode.GLFW_HOVERED, 0);

        super.onPause();
    }

    @Override
    protected void onStart() {
        super.onStart();
        CallbackBridge.nativeSetWindowAttrib(LwjglGlfwKeycode.GLFW_VISIBLE, 1);
    }

    @Override
    protected void onStop() {
        MacroExecutor.cancelAll();
        net.kdt.pojavlaunch.performance.PerformanceEngine.onBackground(this);
        stopFpsTicker();
        net.kdt.pojavlaunch.customcontrols.mouse.CustomCursorRenderer.setHostResumed(false);
        if (minecraftGLView != null) minecraftGLView.onHostPause();
        CallbackBridge.nativeSetWindowAttrib(LwjglGlfwKeycode.GLFW_VISIBLE, 0);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        Tools.MAIN_HANDLER.removeCallbacks(mRecorderServiceStartTimeout);
        mRecorderStartPending = false;
        mRecorderAwaitingProjectionService = false;
        mPendingRecorderConfig = null;
        mPendingProjectionData = null;
        boolean recorderActive = mGameRecorder != null && mGameRecorder.isActive();
        if (recorderActive) {
            // The recorder finalizes asynchronously and releases the projection/service itself.
            detachRecorderProjectionCallback();
            mGameRecorder.release();
        } else {
            if (mGameRecorder != null) mGameRecorder.release();
            if (mRecorderProjection != null) releaseRecorderProjection(mRecorderProjection);
            else RecorderProjectionService.stop(getApplicationContext());
        }
        MacroExecutor.cancelAll();
        super.onDestroy();
        DiscordPresenceManager.get(this).setBrowsing();
        net.kdt.pojavlaunch.performance.GameSessionState.clear();
        Tools.MAIN_HANDLER.removeCallbacks(mFirstFrameWatcher);
        net.kdt.pojavlaunch.performance.PerformanceEngine.onSessionEnd(this);
        stopFpsTicker(); // CS Perf
        net.kdt.pojavlaunch.customcontrols.mouse.CustomCursorRenderer.setHostResumed(false);
        if (minecraftGLView != null) minecraftGLView.releaseHostResources();
        CallbackBridge.removeGrabListener(touchpad);
        CallbackBridge.removeGrabListener(minecraftGLView);
        ContextExecutor.clearActivity();
    }

    @Override
    public boolean setFullscreen() {
        // The game honours the Display settings switch; the launcher UI itself
        // stays edge-to-edge regardless of this preference.
        return LauncherPreferences.PREF_FULLSCREEN;
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if(mGyroControl != null) mGyroControl.updateOrientation();
        // Layout resize is practically guaranteed on a configuration change, and `onConfigurationChanged`
        // does not implicitly start a layout. So, request a layout and expect the screen dimensions to be valid after the]
        // post.
        mControlLayout.requestLayout();
        mControlLayout.post(()->{
            // Child of mControlLayout, so refreshing size here is correct
            Tools.setFullscreen(this, setFullscreen());
            minecraftGLView.refreshSize();
            Tools.updateWindowSize(this);
            mControlLayout.refreshControlButtonPositions();
        });
    }

    @Override
    protected void onPostResume() {
        super.onPostResume();
        if(minecraftGLView != null)  // Useful when backing out of the app
            Tools.MAIN_HANDLER.postDelayed(() -> minecraftGLView.refreshSize(), 500);
        // Some OxygenOS/ColorOS builds re-show the bars once the window has
        // finished its first layout. Re-apply after that pass, not just during
        // onCreate/onPostResume.
        getWindow().getDecorView().postDelayed(() -> {
            if (!isFinishing() && !isDestroyed()) {
                Tools.setFullscreen(this, setFullscreen());
            }
        }, 700L);
        startFpsTicker(); // CS Perf: live FPS overlay (pref-gated, cosmetic only)
    }

    // ── CS Perf: FPS overlay chip — purely cosmetic, launch chain untouched ──
    private TextView mFpsChip;
    private final Runnable mFpsTicker = new Runnable() {
        @Override public void run() { tickFpsOverlay(); }
    };

    private TextView mMemChip;
    private long mLastMemorySampleUptime;
    private String mLastMemoryText = "RAM —";
    private static final long FPS_HUD_INTERVAL_MS = 750L;
    private static final long MEMORY_HUD_INTERVAL_MS = 2500L;

    private boolean isDiagnosticHudEnabled(String key) {
        try {
            SharedPreferences p = LauncherPreferences.DEFAULT_PREF != null
                    ? LauncherPreferences.DEFAULT_PREF
                    : getSharedPreferences("cslauncher_settings", MODE_PRIVATE);
            return p.getBoolean(key, false);
        } catch (Throwable ignored) { return false; }
    }

    // ── Advanced FPS HUD ────────────────────────────────────────────────
    // Big animated number + small unit, colour-graded by frame rate, a soft
    // pulse on meaningful changes, and an optional fully transparent skin
    // (pref "fpsCounterTransparent") with a text shadow for readability.
    private int mLastShownFps = -1;
    private int mDisplayedFps = -1;               // raw sample currently on screen
    private boolean mFpsTransparentApplied;
    private boolean mFpsSkinInitialized;
    private android.graphics.drawable.GradientDrawable mFpsDot, mMemDot;
    private long mLastMemoryMb = -1;
    private long mLastShownMemMb = -1;
    private long mDeviceTotalMemMb = -1;

    /** Small luminous status dot rendered as a compound drawable. */
    private android.graphics.drawable.GradientDrawable makeHudDot(TextView chip) {
        android.graphics.drawable.GradientDrawable dot = new android.graphics.drawable.GradientDrawable();
        dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        int px = (int) (7 * getResources().getDisplayMetrics().density);
        dot.setSize(px, px);
        dot.setBounds(0, 0, px, px);
        chip.setCompoundDrawables(dot, null, null, null);
        chip.setCompoundDrawablePadding((int) (6 * getResources().getDisplayMetrics().density));
        return dot;
    }

    private boolean mHudSkinChipsDone;
    private void applyHudSkin(TextView chip) {
        boolean transparent = isDiagnosticHudEnabled("fpsCounterTransparent");
        if (!mFpsSkinInitialized || transparent != mFpsTransparentApplied) {
            // Commit the flag after both chips have had a chance to restyle this tick.
            if (mHudSkinChipsDone) { mFpsSkinInitialized = true; mFpsTransparentApplied = transparent; mHudSkinChipsDone = false; }
            else mHudSkinChipsDone = true;
            // (skin flag is shared — both chips restyle together on toggle)
            if (transparent) {
                chip.setBackground(null);
                chip.setShadowLayer(6f, 0f, 1f, 0xCC000000);
            } else {
                chip.setBackgroundResource(R.drawable.bg_fps_chip);
                chip.setShadowLayer(0f, 0f, 0f, 0);
            }
        }
    }

    private void renderFpsText(TextView chip, int fps, int color) {
        android.text.SpannableString text = new android.text.SpannableString(fps + " FPS");
        int numLen = String.valueOf(fps).length();
        text.setSpan(new android.text.style.RelativeSizeSpan(1.45f),
                0, numLen, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new android.text.style.ForegroundColorSpan(color),
                0, numLen, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new android.text.style.ForegroundColorSpan(0xFFA19C92),
                numLen, text.length(), android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                0, numLen, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        chip.setText(text);
    }

    private void updateFpsChipAdvanced(TextView chip, int fps) {
        applyHudSkin(chip);
        if (mFpsDot == null) mFpsDot = makeHudDot(chip);

        // Colour grade: platinum ≥60, soft amber 30–59, soft red <30.
        final int color = fps >= 60 ? 0xFFF7F4EE : (fps >= 30 ? 0xFFC8CBD0 : 0xFFF26D6D);
        final int dotColor = fps >= 60 ? 0xFF6FD6A8 : (fps >= 30 ? 0xFFC8CBD0 : 0xFFF26D6D);
        mFpsDot.setColor(dotColor);

        // ── Raw reading: paint the exact native sample. The counter is a
        // measurement, so it must not glide, smooth or cap the number.
        if (mDisplayedFps != fps || !chip.isShown()) {
            mDisplayedFps = fps;
            renderFpsText(chip, fps, color);
        }

        // Soft breathing pulse on meaningful jumps (≥5 fps).
        if (mLastShownFps >= 0 && Math.abs(fps - mLastShownFps) >= 5) {
            chip.animate().cancel();
            chip.setScaleX(1.06f); chip.setScaleY(1.06f);
            chip.animate().scaleX(1f).scaleY(1f).setDuration(260)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f))
                    .start();
        }
        mLastShownFps = fps;
    }

    /** RAM HUD v2 — big MB number, usage-graded dot, pulse on real movement. */
    private void updateMemChipAdvanced(TextView chip, long mb) {
        applyHudSkin(chip);
        if (mMemDot == null) mMemDot = makeHudDot(chip);
        if (mb < 0) { chip.setText("RAM —"); return; }

        if (mDeviceTotalMemMb <= 0) {
            try {
                android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
                android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
                if (am != null) { am.getMemoryInfo(mi); mDeviceTotalMemMb = mi.totalMem / (1024L * 1024L); }
            } catch (Throwable ignored) { mDeviceTotalMemMb = 0; }
        }
        float frac = mDeviceTotalMemMb > 0 ? (float) mb / mDeviceTotalMemMb : 0f;
        int numColor = frac < 0.45f ? 0xFFF7F4EE : (frac < 0.7f ? 0xFFC8CBD0 : 0xFFF26D6D);
        mMemDot.setColor(frac < 0.45f ? 0xFF6FD6A8 : (frac < 0.7f ? 0xFFC8CBD0 : 0xFFF26D6D));

        String num = String.valueOf(mb);
        android.text.SpannableString text = new android.text.SpannableString(num + " MB");
        text.setSpan(new android.text.style.RelativeSizeSpan(1.45f),
                0, num.length(), android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new android.text.style.ForegroundColorSpan(numColor),
                0, num.length(), android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new android.text.style.ForegroundColorSpan(0xFFA19C92),
                num.length(), text.length(), android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                0, num.length(), android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        chip.setText(text);

        if (mLastShownMemMb >= 0 && Math.abs(mb - mLastShownMemMb) >= 24) {
            chip.animate().cancel();
            chip.setScaleX(1.06f); chip.setScaleY(1.06f);
            chip.animate().scaleX(1f).scaleY(1f).setDuration(260)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f))
                    .start();
        }
        mLastShownMemMb = mb;
    }

    private void startFpsTicker() {
        if (mFpsChip == null) mFpsChip = findViewById(R.id.fps_counter_chip);
        if (mMemChip == null) mMemChip = findViewById(R.id.mem_counter_chip);
        if (mFpsChip != null) armFpsChipDrag(mFpsChip, "fpsChipTx", "fpsChipTy");
        if (mMemChip != null) armFpsChipDrag(mMemChip, "memChipTx", "memChipTy");
        Tools.MAIN_HANDLER.removeCallbacks(mFpsTicker);
        boolean showFps = isDiagnosticHudEnabled("showFpsCounter");
        boolean showMem = isDiagnosticHudEnabled("showMemoryChip");
        if (!showFps && !showMem) {
            if (mFpsChip != null) mFpsChip.setVisibility(View.GONE);
            if (mMemChip != null) mMemChip.setVisibility(View.GONE);
            return; // No hidden heartbeat while both diagnostics are disabled.
        }
        Tools.MAIN_HANDLER.post(mFpsTicker);
    }

    /** Re-evaluate HUD scheduling immediately after the in-game toggle changes. */
    public void refreshDiagnosticHudTicker() {
        if (hasWindowFocus()) startFpsTicker();
    }

    // Item-2: the live FPS overlay is user-draggable anywhere on screen.
    // Position persists per device (cslauncher_settings → fpsChipTx/Ty) and is
    // restored the next time the chip appears. Clamp keeps the chip fully
    // inside the content frame; a light press-scale gives premium feedback.
    private boolean mFpsDragArmed;
    private boolean mMemDragArmed;

    /** Long-press-free drag for the HUD chips (user req: place them anywhere).
     *  @param keyX/keyY per-chip persistence keys so every chip remembers its spot. */
    private void armFpsChipDrag(final TextView chip, final String keyX, final String keyY) {
        if ("fpsChipTx".equals(keyX)) {
            if (mFpsDragArmed) return;
            mFpsDragArmed = true;
        } else {
            if (mMemDragArmed) return;
            mMemDragArmed = true;
        }
        chip.setOnTouchListener(new View.OnTouchListener() {
            private float mDx, mDy;
            @Override public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        mDx = ev.getRawX() - v.getTranslationX();
                        mDy = ev.getRawY() - v.getTranslationY();
                        v.animate().scaleX(1.06f).scaleY(1.06f).setDuration(110).start();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        View parent = (View) v.getParent();
                        if (parent == null) return true;
                        float tx = ev.getRawX() - mDx;
                        float ty = ev.getRawY() - mDy;
                        tx = Math.max(-v.getLeft(), Math.min(tx, parent.getWidth() - v.getWidth() - v.getLeft()));
                        ty = Math.max(-v.getTop(), Math.min(ty, parent.getHeight() - v.getHeight() - v.getTop()));
                        v.setTranslationX(tx);
                        v.setTranslationY(ty);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        v.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
                        try {
                            SharedPreferences p = LauncherPreferences.DEFAULT_PREF != null
                                    ? LauncherPreferences.DEFAULT_PREF
                                    : getSharedPreferences("cslauncher_settings", MODE_PRIVATE);
                            p.edit()
                                    .putInt(keyX, (int) v.getTranslationX())
                                    .putInt(keyY, (int) v.getTranslationY())
                                    .apply();
                            // Game process write: mirror it so the launcher cannot revert it.
                            net.kdt.pojavlaunch.prefs.SharedSettings.mirror(
                                    MainActivity.this, keyX, (int) v.getTranslationX());
                            net.kdt.pojavlaunch.prefs.SharedSettings.mirror(
                                    MainActivity.this, keyY, (int) v.getTranslationY());
                        } catch (Throwable ignored) {}
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    /** Restore the saved chip offset (clamped to the current frame) once laid out. */
    private void restoreFpsChipPosition(final TextView chip, final String keyX, final String keyY) {
        chip.post(() -> {
            try {
                SharedPreferences p = LauncherPreferences.DEFAULT_PREF != null
                        ? LauncherPreferences.DEFAULT_PREF
                        : getSharedPreferences("cslauncher_settings", MODE_PRIVATE);
                float tx = p.getInt(keyX, 0);
                float ty = p.getInt(keyY, 0);
                View parent = (View) chip.getParent();
                if (parent != null) {
                    tx = Math.max(-chip.getLeft(), Math.min(tx, parent.getWidth() - chip.getWidth() - chip.getLeft()));
                    ty = Math.max(-chip.getTop(), Math.min(ty, parent.getHeight() - chip.getHeight() - chip.getTop()));
                }
                chip.setTranslationX(tx);
                chip.setTranslationY(ty);
            } catch (Throwable ignored) {}
        });
    }

    private void stopFpsTicker() {
        Tools.MAIN_HANDLER.removeCallbacks(mFpsTicker);
    }

    private void tickFpsOverlay() {
        TextView chip = mFpsChip;
        if (chip == null || isFinishing() || isDestroyed()) return;
        boolean showFps = false, showMem = false;
        try {
            SharedPreferences p = LauncherPreferences.DEFAULT_PREF != null
                    ? LauncherPreferences.DEFAULT_PREF
                    : getSharedPreferences("cslauncher_settings", MODE_PRIVATE);
            showFps = p.getBoolean("showFpsCounter", false);
            showMem = p.getBoolean("showMemoryChip", false);
        } catch (Throwable ignored) {}

        if (!showFps) {
            if (chip.getVisibility() != View.GONE) chip.setVisibility(View.GONE);
        } else {
            if (chip.getVisibility() != View.VISIBLE) {
                chip.setVisibility(View.VISIBLE);
                restoreFpsChipPosition(chip, "fpsChipTx", "fpsChipTy");
            }
            int fps = net.kdt.pojavlaunch.utils.FpsCounter.getFps();
            if (fps >= 0) updateFpsChipAdvanced(chip, fps);
        }

        // RAM/PSS is a diagnostic query, not a frame metric. Sample it much
        // slower than FPS even when both chips are visible.
        TextView mem = mMemChip;
        if (mem != null) {
            if (!showMem) {
                if (mem.getVisibility() != View.GONE) mem.setVisibility(View.GONE);
            } else {
                if (mem.getVisibility() != View.VISIBLE) {
                    mem.setVisibility(View.VISIBLE);
                    restoreFpsChipPosition(mem, "memChipTx", "memChipTy");
                }
                long now = android.os.SystemClock.uptimeMillis();
                if (mLastMemorySampleUptime == 0
                        || now - mLastMemorySampleUptime >= MEMORY_HUD_INTERVAL_MS) {
                    mLastMemoryText = buildMemoryText();
                    mLastMemorySampleUptime = now;
                }
                updateMemChipAdvanced(mem, mLastMemoryMb);
            }
        }

        if (!showFps && !showMem) {
            return; // Completely stop until a toggle explicitly restarts it.
        }
        Tools.MAIN_HANDLER.postDelayed(mFpsTicker,
                showFps ? FPS_HUD_INTERVAL_MS : MEMORY_HUD_INTERVAL_MS);
    }

    /** "RAM 1234 MB" — real total PSS of the game process (includes everything). */
    private String buildMemoryText() {
        long mb = -1;
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am != null) {
                android.os.Debug.MemoryInfo[] mi =
                        am.getProcessMemoryInfo(new int[]{android.os.Process.myPid()});
                if (mi != null && mi.length > 0 && mi[0] != null)
                    mb = mi[0].getTotalPss() / 1024L;
            }
        } catch (Throwable ignored) {}
        mLastMemoryMb = mb;
        return mb < 0 ? "RAM —" : "RAM " + mb + " MB";
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == 1 && resultCode == Activity.RESULT_OK) {
            // Reload PREF_DEFAULTCTRL_PATH
            // If the storage root got unmounted/unreadable we won't be able to load the file anyway,
            // and MissingStorageActivity will be started.
            if(!Tools.checkStorageRoot(this)) return;
            LauncherPreferences.loadPreferences(getApplicationContext());
            try {
                mControlLayout.loadLayout(LauncherPreferences.PREF_DEFAULTCTRL_PATH);
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
    }

    private void runCraft(String versionId, JMinecraftVersionList.Version version) throws Throwable {
        String assetVersion;
        try {
            if (version.inheritsFrom != null) { // We are almost definitely modded if this runs
                File vanillaJsonFile = new File(Tools.DIR_HOME_VERSION + "/" + version.inheritsFrom + "/" + version.inheritsFrom + ".json");
                JMinecraftVersionList.Version vanillaJson;
                try { // Get the vanilla json from modded instance
                    vanillaJson = Tools.GLOBAL_GSON.fromJson(Tools.read(vanillaJsonFile.getAbsolutePath()), JMinecraftVersionList.Version.class);
                } catch (IOException ignored) { // Should never happen, we check for this in MinecraftDownloader().start()
                    throw new RuntimeException(getString(R.string.error_vanilla_json_corrupt));
                }
                // Something went wrong if this is somehow not the case anymore
                if (!Objects.equals(vanillaJson.assets, vanillaJson.assetIndex.id))
                    Tools.showErrorRemote(new RuntimeException(getString(R.string.error_vanilla_json_corrupt)));
                assetVersion = vanillaJson.assets;
            } else {
                // Else assume we are vanilla
                if (!Objects.equals(version.assets, version.assetIndex.id))
                    Tools.showErrorRemote(new RuntimeException(getString(R.string.error_vanilla_json_corrupt)));
                assetVersion = version.assets;
            }
       } catch (RuntimeException ignored){
            assetVersion = "legacy";
       } // If this fails.. oh well.

        // FIXME: Automatic detection should be based on provided hint GLFW_CONTEXT_VERSION_MAJOR and GLFW_CONTEXT_VERSION_MINOR
        // Autoselect renderer
        if (Tools.LOCAL_RENDERER == null) {
            // Preferably we could detect when it is modded and swap to zink however that would also
            // cover optifine and vanilla+ configurations which are relatively common, degrading their
            // experience for no reason. We will compromise with just having users do it themselves.
            Tools.LOCAL_RENDERER = "opengles2";
            // Aperture is Evara's MobileGlues fork and keeps the same post-1.17
            // compatibility. The compatibility probe below falls back to stock
            // MobileGlues when the arm64 Aperture library is absent.
            if(assetVersion.matches("\\d+") || // Should match all digits, which is the modern assetVersioning
               "1.17".equals(assetVersion) ||
               "1.18".equals(assetVersion) ||
               "1.19".equals(assetVersion) ||
                // Angelica gives us GL3.3core on 1.7.10, it's a unique case.
                hasMods("angelica")) Tools.LOCAL_RENDERER = "opengles_aperture";
        }
        if(!Tools.checkRendererCompatible(this, Tools.LOCAL_RENDERER)) {
            Tools.RenderersList renderersList = Tools.getCompatibleRenderers(this);
            if (renderersList.rendererIds.isEmpty()) {
                throw new IllegalStateException("No compatible renderer libraries are installed");
            }
            boolean modernVersion = assetVersion.matches("\\d+")
                    || "1.17".equals(assetVersion) || "1.18".equals(assetVersion)
                    || "1.19".equals(assetVersion) || "1.20".equals(assetVersion)
                    || "1.21".equals(assetVersion);
            String safeRenderer = null;
            if (modernVersion && renderersList.rendererIds.contains("opengles_aperture"))
                safeRenderer = "opengles_aperture";
            else if (modernVersion && renderersList.rendererIds.contains("opengles_mobileglues"))
                safeRenderer = "opengles_mobileglues";
            else if (renderersList.rendererIds.contains("opengles3_ltw"))
                safeRenderer = "opengles3_ltw";
            else if (renderersList.rendererIds.contains("opengles3_KW"))
                safeRenderer = "opengles3_KW";
            else if (renderersList.rendererIds.contains("opengles2"))
                safeRenderer = "opengles2";
            else safeRenderer = renderersList.rendererIds.get(0);
            Log.w("runCraft","Incompatible renderer "+Tools.LOCAL_RENDERER+ " will be replaced with "+safeRenderer);
            Tools.LOCAL_RENDERER = safeRenderer;
            runOnUiThread(() -> Toast.makeText(this, R.string.autorendererselectfailed, Toast.LENGTH_LONG).show());
            Tools.releaseRenderersCache();
        }

        // The renderer may have been auto-selected above, after preferences were
        // loaded. Apply Aperture's internal render scale now, before the GLFW
        // window size and the JVM are created, and resize the game surface to
        // match. Stock MobileGlues and every other renderer keep the player's
        // exact resolution choice.
        LauncherPreferences.refreshRenderScale();
        if (minecraftGLView != null) {
            // runCraft() runs on the game/JVM thread. setFixedSize() ends in
            // View.requestLayout(), which Android only permits on the thread that
            // created the view hierarchy, so hand the resize to the UI thread.
            minecraftGLView.post(() -> minecraftGLView.refreshSize(true));
        }

        // MCL-3732 Mitigation
        // I don't trust the bug tracker. 'server-resource-pack" was removed in 1.20.3-pre3
        // so we use 12 to detect that. We still generate till 1.20.5 else we don't cover
        // 1.20.3-pre2 and such. Better to over than to under.
        File folder = new File(Tools.getGameDirPath(minecraftProfile), "server-resource-pack");
        try {
            if (Integer.parseInt(assetVersion) <= 12) folder.mkdir();
        } catch (NumberFormatException e) { folder.mkdir(); }

        if (hasMods("sodium"))
            Logger.appendToLog("WARNING: Sodium is being used. EVARA supports it, but if you encounter visual glitches or crashes, report them in our community!");
        Tools.printLauncherInfo(versionId, Tools.isValidString(minecraftProfile.javaArgs) ? minecraftProfile.javaArgs : LauncherPreferences.PREF_CUSTOM_JAVA_ARGS, Tools.getTotalDeviceMemory(this));
        if(Tools.LOCAL_RENDERER.equals("opengles_mobileglues")
                || Tools.LOCAL_RENDERER.equals("opengles_aperture")) {
            try {
                // Both MobileGlues-family renderers read config.json before every
                // context creation. Rewrite both profiles so a per-profile switch
                // never runs with stale tuning.
                LauncherPreferences.writeMGRendererSettings();
            } catch (java.io.IOException e) {
                Log.w("runCraft", "Failed to write MobileGlues/Aperture renderer settings", e);
            }
        }

        // Minecraft owns every graphics/quality default. The launcher does not
        // create a performance preset or mutate render distance, simulation
        // distance, VSync, FPS limit, particles, clouds, shadows, or related
        // visual settings. Existing options.txt remains user/Minecraft-owned.

        // Use the exact account carried across the launcher → game process
        // boundary. Re-reading async SharedPreferences here could select a stale
        // local account and wrongly enable the offline skin injector.
        MinecraftAccount minecraftAccount = PojavProfile.getCurrentProfileContent(this, mLaunchAccountName);
        try { if(net.kdt.pojavlaunch.csclient.CsClientManagedFiles.ensureForProfile(this,minecraftProfile)) Log.i("CSClient","Bundled managed core verified before launch"); } catch(Exception updateError){ throw new RuntimeException("Unable to verify bundled Evara Client",updateError); }
        JREUtils.redirectAndPrintJRELog(this);
        LauncherProfiles.load();
        int requiredJavaVersion = 8;
        if(version.javaVersion != null) requiredJavaVersion = version.javaVersion.majorVersion;
        Tools.launchMinecraft(this, minecraftAccount, minecraftProfile, versionId, requiredJavaVersion);
        //Note that we actually stall in the above function, even if the game crashes. But let's be safe.
        Tools.runOnUiThread(()-> mServiceBinder.isActive = false);
    }

    private void dialogSendCustomKey() {
        AlertDialog.Builder dialog = new AlertDialog.Builder(this);
        dialog.setTitle(R.string.control_customkey);
        dialog.setItems(EfficientAndroidLWJGLKeycode.generateKeyName(), (dInterface, position) -> EfficientAndroidLWJGLKeycode.execKeyIndex(position));
        dialog.show();
    }

    boolean isInEditor;

    /** User req: browse & install resource/shader packs from INSIDE the game
     *  (in-game drawer) into the current profile — never leave the session. */
    private void openResourceBrowser() {
        try {
            net.kdt.pojavlaunch.fragments.ResourceBrowserDialog.show(this);
        } catch (Throwable t) {
            Tools.showError(this, t);
        }
    }

    private void setDrawerKicker(String text) {
        try {
            TextView k = navDrawer.findViewById(R.id.igm_hdr_kicker);
            if (k != null) k.setText(text);
        } catch (Throwable ignored) {}
    }

    /** Phase 9: drawer header (profile · version) + replayed stagger on each open. */
    private void setupInGameDrawerChrome() {
        try {
            if (navDrawer.getHeaderViewsCount() == 0) {
                View header = getLayoutInflater().inflate(R.layout.view_ingame_menu_header, navDrawer, false);
                TextView t = header.findViewById(R.id.igm_hdr_title);
                TextView sub = header.findViewById(R.id.igm_hdr_sub);
                View dot = header.findViewById(R.id.igm_hdr_dot);
                String name = minecraftProfile != null && minecraftProfile.name != null && !minecraftProfile.name.isEmpty()
                        ? minecraftProfile.name : "Minecraft";
                String ver = minecraftProfile != null && minecraftProfile.lastVersionId != null
                        ? minecraftProfile.lastVersionId : "";
                t.setText(name);
                sub.setText(ver.isEmpty() ? "in game" : ver + "  ·  running");
                if (dot != null) dot.setSelected(true);
                navDrawer.addHeaderView(header, null, false);
            }
            drawerLayout.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
                @Override public void onDrawerSlide(View drawerView, float slideOffset) {
                    if (slideOffset > 0f && slideOffset < 0.05f && !isInEditor
                            && gameActionArrayAdapter instanceof net.kdt.pojavlaunch.ui.InGameMenuAdapter) {
                        ((net.kdt.pojavlaunch.ui.InGameMenuAdapter) gameActionArrayAdapter).armEntrance();
                    }
                }
                @Override public void onDrawerOpened(View drawerView) {
                    if (!isInEditor && gameActionArrayAdapter instanceof net.kdt.pojavlaunch.ui.InGameMenuAdapter) {
                        gameActionArrayAdapter.notifyDataSetChanged();
                    }
                }
            });
        } catch (Throwable t) {
            Log.w("MainActivity", "drawer chrome failed", t);
        }
    }

    private void openCustomControls() {
        if(ingameControlsEditorListener == null || ingameControlsEditorArrayAdapter == null) return;

        // Entering the in-game editor is a teardown boundary for macro runs.
        MacroExecutor.cancelAll();
        mControlLayout.setModifiable(true);
        navDrawer.setAdapter(ingameControlsEditorArrayAdapter);
        navDrawer.setOnItemClickListener(ingameControlsEditorListener);
        mDrawerPullButton.setVisibility(View.VISIBLE);
        isInEditor = true;
        setDrawerKicker("CONTROL EDITOR");
    }

    private void openLogOutput() {
        loggerView.setVisibility(View.VISIBLE);
        if (mBootLog != null) mBootLog.dismiss(true);
    }

    /**
     * Phase 10: the first touch on the game (not on the drawer/overlays) also
     * retires the mini boot console — the "line across half the screen" was
     * this overlay outliving a boot whose frames were never counted.
     */
    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        if (ev != null && ev.getActionMasked() == android.view.MotionEvent.ACTION_DOWN
                && mBootLog != null && !mBootLog.isDismissed()
                && (drawerLayout == null || !drawerLayout.isDrawerOpen(android.view.Gravity.RIGHT))) {
            mBootLog.onGameVisible();
        }
        return super.dispatchTouchEvent(ev);
    }

    private void openQuickSettings() {
        if(mQuickSettingSideDialog == null) {
            mQuickSettingSideDialog = new QuickSettingSideDialog(this, mControlLayout) {
                @Override
                public void onResolutionChanged() {
                    minecraftGLView.refreshSize();
                    mHotbarView.onResolutionChanged();
                }

                @Override
                public void onGyroStateChanged() {
                    mGyroControl.updateOrientation();
                    if (PREF_ENABLE_GYRO) {
                        mGyroControl.enable();
                    } else {
                        mGyroControl.disable();
                    }
                }

                @Override
                public void onLoadControlsRequested() {
                    mControlLayout.openLoadDialog(() ->
                            mDrawerPullButton.setVisibility(mControlLayout.hasMenuButton() ? View.GONE : View.VISIBLE));
                }

                @Override
                public void onRecorderToggleRequested() {
                    toggleGameRecording();
                }

                @Override
                public String getRecorderPillText() {
                    if (mRecorderStartPending) return "\u2026";
                    GameViewRecorder.State state = mGameRecorder != null
                            ? mGameRecorder.getState() : GameViewRecorder.State.IDLE;
                    switch (state) {
                        case STARTING: return "\u2026";
                        case RECORDING: return "STOP";
                        case STOPPING: return "SAVE\u2026";
                        default: return canStartGameRecording() ? "START" : "WAIT";
                    }
                }

                @Override
                public String getRecorderSummaryText() {
                    if (mGameRecorder == null) return getString(R.string.quick_setting_recorder_summary);
                    try {
                        RecorderConfig config = RecorderConfig.fromPreferences(
                                LauncherPreferences.DEFAULT_PREF);
                        if (mRecorderStartPending) {
                            return "Waiting for audio permission\u2026";
                        }
                        switch (mGameRecorder.getState()) {
                            case STARTING:
                                return config.audio
                                        ? "Starting clean recording with audio\u2026"
                                        : "Starting clean recording\u2026";
                            case RECORDING:
                                return "Clean game only \u00b7 " + config.label() + " \u00b7 "
                                        + (mGameRecorder.isActiveAudio() ? "with audio" : "video only");
                            case STOPPING:
                                return "Finishing clip\u2026";
                            default: {
                                String err = mGameRecorder.getLastError();
                                if (err != null && !err.trim().isEmpty()) return err;
                                String saved = mGameRecorder.getLastSavedLocation();
                                if (saved != null && !saved.trim().isEmpty()) {
                                    return "Saved \u00b7 " + saved;
                                }
                                return "Clean game only \u00b7 " + config.label() + " \u00b7 "
                                        + config.audioLabel() + " \u00b7 no overlays";
                            }
                        }
                    } catch (Throwable ignored) {
                        return getString(R.string.quick_setting_recorder_summary);
                    }
                }

                @Override
                public boolean isRecorderToggleEnabled() {
                    if (mGameRecorder == null) return false;
                    if (mRecorderStartPending) return false;
                    GameViewRecorder.State state = mGameRecorder.getState();
                    if (state == GameViewRecorder.State.RECORDING) return true;
                    if (state != GameViewRecorder.State.IDLE) return false;
                    return canStartGameRecording();
                }
            };
        }
        mQuickSettingSideDialog.appear(true);
        mQuickSettingSideDialog.refreshRecorderUi();
    }

    /** True when the game owns a capture-capable rendering surface right now. */
    private boolean canStartGameRecording() {
        if (minecraftGLView == null) return false;
        View target = minecraftGLView.getSurfaceView();
        if (target == null) return false;
        if (target instanceof android.view.SurfaceView) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false;
            android.view.SurfaceHolder holder = ((android.view.SurfaceView) target).getHolder();
            android.view.Surface surface = holder != null ? holder.getSurface() : null;
            return surface != null && surface.isValid();
        }
        if (target instanceof android.view.TextureView) {
            return ((android.view.TextureView) target).isAvailable();
        }
        return false;
    }

    /**
     * Starts the built-in clean recorder on the game's own rendering surface.
     * Only that surface is captured, so on-screen controls, touch indicators,
     * HUD chips, the drawer and settings never appear in the video.
     *
     * <p>When game audio is enabled, this first asks for microphone permission
     * (if needed) and then for Android's screen-capture consent, starts the
     * mediaProjection foreground service, creates the projection and finally
     * starts the recorder with both tracks. Video-only recordings skip all of
     * that and need no permissions.
     */
    private void startGameRecording() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnUiThread(this::startGameRecording);
            return;
        }
        if (isFinishing() || isDestroyed()) return;
        if (mGameRecorder == null || minecraftGLView == null) return;
        if (mGameRecorder.isActive() || mRecorderStartPending) return;

        View target = minecraftGLView.getSurfaceView();
        if (target == null) {
            Toast.makeText(this, "The game view is not ready yet", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            SharedSettings.syncIntoPreferences(getApplicationContext());
        } catch (Throwable ignored) {}
        RecorderConfig config = RecorderConfig.fromPreferences(LauncherPreferences.DEFAULT_PREF);
        if (config.audio) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                Toast.makeText(this, "Game audio needs Android 10+ — recording video only",
                        Toast.LENGTH_LONG).show();
                beginGameRecording(target, config.withAudio(false), null);
                return;
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                mRecorderStartPending = true;
                mPendingRecorderConfig = config;
                refreshRecorderUi();
                try {
                    mRecorderAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO);
                } catch (Throwable t) {
                    resetRecorderStartFlow(false);
                    showRecorderAudioDialog("Microphone permission needed",
                            "Game audio recording needs microphone permission. "
                                    + "Turn off Record game audio in Recorder settings to record video only.",
                            true);
                }
                return;
            }
            requestRecorderProjectionConsent(config);
            return;
        }
        beginGameRecording(target, config, null);
    }

    private void requestRecorderProjectionConsent(@NonNull RecorderConfig config) {
        if (isFinishing() || isDestroyed()) {
            resetRecorderStartFlow(false);
            return;
        }
        mPendingRecorderConfig = config;
        mRecorderStartPending = true;
        refreshRecorderUi();
        try {
            MediaProjectionManager manager =
                    (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            if (manager == null) throw new IllegalStateException("MediaProjection service unavailable");
            mRecorderProjectionLauncher.launch(manager.createScreenCaptureIntent());
        } catch (Throwable t) {
            resetRecorderStartFlow(false);
            showRecorderAudioDialog("Audio recording unavailable",
                    "Could not open the screen-capture permission dialog: " + safeErrorMessage(t)
                            + ". Turn off Record game audio in Recorder settings to record video only.",
                    false);
        }
    }

    private void onRecorderAudioPermissionResult(boolean granted) {
        if (!mRecorderStartPending) return;
        if (!granted) {
            resetRecorderStartFlow(false);
            showRecorderAudioDialog("Microphone permission needed",
                    "Game audio recording needs microphone permission, so nothing was recorded. "
                            + "Turn off Record game audio in Recorder settings to record video only.",
                    true);
            return;
        }
        RecorderConfig config = mPendingRecorderConfig;
        if (config == null || !config.audio) {
            try {
                SharedSettings.syncIntoPreferences(getApplicationContext());
            } catch (Throwable ignored) {}
            config = RecorderConfig.fromPreferences(LauncherPreferences.DEFAULT_PREF).withAudio(true);
        }
        requestRecorderProjectionConsent(config);
    }

    private void onRecorderProjectionResult(int resultCode, @Nullable Intent data) {
        if (!mRecorderStartPending) return;
        if (resultCode != Activity.RESULT_OK || data == null) {
            resetRecorderStartFlow(false);
            showRecorderAudioDialog("Screen-capture permission needed",
                    "Android uses screen-capture consent to let Evara record this game's sound. "
                            + "Recording was cancelled. Turn off Record game audio in Recorder settings "
                            + "to record video without sound.",
                    false);
            return;
        }
        mPendingProjectionResultCode = resultCode;
        mPendingProjectionData = data;
        mRecorderAwaitingProjectionService = true;
        refreshRecorderUi();
        boolean started = RecorderProjectionService.start(getApplicationContext(),
                new RecorderProjectionService.StartCallback() {
                    @Override
                    public void onStarted(boolean success) {
                        mRecorderAwaitingProjectionService = false;
                        Tools.MAIN_HANDLER.removeCallbacks(mRecorderServiceStartTimeout);
                        handleRecorderProjectionServiceStarted(success);
                    }
                });
        if (!started) {
            mRecorderAwaitingProjectionService = false;
            handleRecorderProjectionServiceStarted(false);
        } else {
            Tools.MAIN_HANDLER.postDelayed(mRecorderServiceStartTimeout, 4000L);
        }
    }

    private void handleRecorderProjectionServiceStarted(boolean success) {
        if (!mRecorderStartPending) {
            // A stale callback after cancellation/destruction: make sure nothing lingers.
            if (mGameRecorder == null || !mGameRecorder.isActive()) {
                RecorderProjectionService.stop(getApplicationContext());
            }
            return;
        }
        if (!success) {
            resetRecorderStartFlow(true);
            showRecorderAudioDialog("Audio recording unavailable",
                    "Android could not start the audio capture service, so recording was cancelled. "
                            + "Turn off Record game audio in Recorder settings to record video only.",
                    false);
            return;
        }
        if (isFinishing() || isDestroyed()) {
            resetRecorderStartFlow(true);
            return;
        }
        MediaProjection projection;
        try {
            MediaProjectionManager manager =
                    (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            if (manager == null) throw new IllegalStateException("MediaProjection service unavailable");
            projection = manager.getMediaProjection(mPendingProjectionResultCode,
                    mPendingProjectionData);
            if (projection == null) {
                throw new IllegalStateException("Screen capture permission was not granted");
            }
        } catch (Throwable t) {
            RecorderProjectionService.stop(getApplicationContext());
            resetRecorderStartFlow(false);
            showRecorderAudioDialog("Audio recording unavailable",
                    "Could not start audio capture: " + safeErrorMessage(t)
                            + ". Turn off Record game audio in Recorder settings to record video only.",
                    false);
            return;
        }
        mPendingProjectionData = null;
        attachRecorderProjection(projection);

        RecorderConfig config = mPendingRecorderConfig;
        if (config == null || !config.audio) {
            try {
                SharedSettings.syncIntoPreferences(getApplicationContext());
            } catch (Throwable ignored) {}
            config = RecorderConfig.fromPreferences(LauncherPreferences.DEFAULT_PREF).withAudio(true);
        }
        View target = minecraftGLView != null ? minecraftGLView.getSurfaceView() : null;
        if (target == null || !canStartGameRecording()) {
            releaseRecorderProjection(projection);
            resetRecorderStartFlow(false);
            Toast.makeText(this, "The game view is not ready yet", Toast.LENGTH_SHORT).show();
            return;
        }
        mRecorderStartPending = false;
        mPendingRecorderConfig = null;
        refreshRecorderUi();
        beginGameRecording(target, config, projection);
    }

    private void attachRecorderProjection(@NonNull final MediaProjection projection) {
        MediaProjection.Callback callback = new MediaProjection.Callback() {
            @Override
            public void onStop() {
                handleRecorderProjectionStopped(projection);
            }
        };
        try {
            projection.registerCallback(callback, Tools.MAIN_HANDLER);
        } catch (Throwable t) {
            Log.w(TAG, "could not register projection callback", t);
        }
        mRecorderProjection = projection;
        mRecorderProjectionCallback = callback;
    }

    private void handleRecorderProjectionStopped(@NonNull MediaProjection projection) {
        if (mRecorderProjection != projection) return;
        mRecorderProjection = null;
        MediaProjection.Callback callback = mRecorderProjectionCallback;
        mRecorderProjectionCallback = null;
        if (callback != null) {
            try {
                projection.unregisterCallback(callback);
            } catch (Throwable ignored) {
            }
        }
        RecorderProjectionService.stop(getApplicationContext());
        if (mGameRecorder != null && mGameRecorder.isActive() && !mGameRecorder.isStopping()) {
            Toast.makeText(this, "Screen capture stopped — finishing clip", Toast.LENGTH_LONG).show();
            stopGameRecording();
        }
        refreshRecorderUi();
    }

    private void detachRecorderProjectionCallback() {
        MediaProjection projection = mRecorderProjection;
        MediaProjection.Callback callback = mRecorderProjectionCallback;
        mRecorderProjection = null;
        mRecorderProjectionCallback = null;
        if (projection != null && callback != null) {
            try {
                projection.unregisterCallback(callback);
            } catch (Throwable ignored) {
            }
        }
    }

    /** Stops and clears a projection that was not handed to the recorder. */
    private void releaseRecorderProjection(@Nullable MediaProjection projection) {
        MediaProjection current = mRecorderProjection;
        MediaProjection.Callback callback = mRecorderProjectionCallback;
        if (projection == null || current == projection) {
            mRecorderProjection = null;
            mRecorderProjectionCallback = null;
            if (current != null && callback != null) {
                try {
                    current.unregisterCallback(callback);
                } catch (Throwable ignored) {
                }
            }
        }
        if (projection != null) {
            try {
                projection.stop();
            } catch (Throwable ignored) {
            }
        }
        try {
            RecorderProjectionService.stop(getApplicationContext());
        } catch (Throwable ignored) {
        }
    }

    private void cleanupRecorderProjectionAfterFinish() {
        detachRecorderProjectionCallback();
        try {
            RecorderProjectionService.stop(getApplicationContext());
        } catch (Throwable ignored) {
        }
    }

    private void resetRecorderStartFlow(boolean stopService) {
        Tools.MAIN_HANDLER.removeCallbacks(mRecorderServiceStartTimeout);
        mRecorderStartPending = false;
        mRecorderAwaitingProjectionService = false;
        mPendingRecorderConfig = null;
        mPendingProjectionData = null;
        mPendingProjectionResultCode = Activity.RESULT_CANCELED;
        if (stopService) {
            try {
                RecorderProjectionService.stop(getApplicationContext());
            } catch (Throwable ignored) {
            }
        }
        refreshRecorderUi();
    }

    private void refreshRecorderUi() {
        if (mQuickSettingSideDialog != null) mQuickSettingSideDialog.refreshRecorderUi();
    }

    private void showRecorderAudioDialog(String title, String message, boolean offerAppSettings) {
        if (isFinishing() || isDestroyed()) return;
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setNegativeButton(android.R.string.ok, null);
        if (offerAppSettings) {
            builder.setPositiveButton("App settings", (dialog, which) -> {
                try {
                    Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", getPackageName(), null));
                    startActivity(intent);
                } catch (Throwable ignored) {
                }
            });
        }
        try {
            builder.show();
        } catch (Throwable ignored) {
            Toast.makeText(this, title + ": " + message, Toast.LENGTH_LONG).show();
        }
    }

    private static String safeErrorMessage(Throwable t) {
        String msg = t.getMessage();
        if (msg == null || msg.trim().isEmpty()) msg = t.getClass().getSimpleName();
        return msg;
    }

    private boolean beginGameRecording(@NonNull View target, @NonNull RecorderConfig config,
                                       @Nullable MediaProjection projection) {
        if (isFinishing() || isDestroyed()) {
            if (projection != null) releaseRecorderProjection(projection);
            return false;
        }
        int width = CallbackBridge.windowWidth;
        int height = CallbackBridge.windowHeight;
        if (width <= 0 || height <= 0) {
            width = target.getWidth();
            height = target.getHeight();
        }
        boolean started;
        try {
            started = mGameRecorder.start(target, width, height, config, projection);
        } catch (Throwable t) {
            Log.w(TAG, "recorder start failed", t);
            started = false;
        }
        if (!started) {
            String error = mGameRecorder.getLastError();
            if (projection != null) releaseRecorderProjection(projection);
            Toast.makeText(this, error != null ? error : "Could not start the recorder",
                    Toast.LENGTH_LONG).show();
            refreshRecorderUi();
            return false;
        }
        refreshRecorderUi();
        return true;
    }

    /** Stops an active clean recording; the MP4 is finalized asynchronously. */
    private void stopGameRecording() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnUiThread(this::stopGameRecording);
            return;
        }
        if (mGameRecorder != null && mGameRecorder.isActive() && !mGameRecorder.isStopping()) {
            mGameRecorder.stop();
        }
        refreshRecorderUi();
    }

    private void toggleGameRecording() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnUiThread(this::toggleGameRecording);
            return;
        }
        if (mGameRecorder == null) return;
        GameViewRecorder.State state = mGameRecorder.getState();
        if (state == GameViewRecorder.State.IDLE) {
            startGameRecording();
        } else if (state == GameViewRecorder.State.RECORDING
                || state == GameViewRecorder.State.STARTING) {
            stopGameRecording();
        }
    }

    /** One-shot auto-start: armed in Settings for this launch, cleared as soon as it runs. */
    private void maybeStartArmedRecording() {
        if (isFinishing() || isDestroyed() || mGameRecorder == null) return;
        try {
            SharedSettings.syncIntoPreferences(getApplicationContext());
        } catch (Throwable ignored) {}
        boolean armed = LauncherPreferences.DEFAULT_PREF != null
                && LauncherPreferences.DEFAULT_PREF.getBoolean(RecorderConfig.PREF_ARM, false);
        if (!armed) return;
        SharedSettings.putBoolean(getApplicationContext(), RecorderConfig.PREF_ARM, false);
        startGameRecording();
    }

    private void onGameRecorderStateChanged() {
        GameViewRecorder.State state = mGameRecorder != null
                ? mGameRecorder.getState() : GameViewRecorder.State.IDLE;
        if (state == GameViewRecorder.State.RECORDING
                && mLastRecorderState != GameViewRecorder.State.RECORDING) {
            if (mGameRecorder.isActiveAudio()) {
                Toast.makeText(this, "Recording clean game view with audio", Toast.LENGTH_SHORT).show();
            } else if (mGameRecorder.getActiveAudioWarning() == null) {
                Toast.makeText(this, "Recording clean game view", Toast.LENGTH_SHORT).show();
            }
            // When a warning is present, onAudioNotice shows the detailed message instead.
        }
        mLastRecorderState = state;
        refreshRecorderUi();
    }

    private void onGameRecorderFinished(@androidx.annotation.Nullable String savedLocation,
                                        @androidx.annotation.Nullable String error) {
        mLastRecorderState = GameViewRecorder.State.IDLE;
        cleanupRecorderProjectionAfterFinish();
        refreshRecorderUi();
        if (isFinishing() || isDestroyed()) return;
        if (savedLocation != null) {
            Toast.makeText(this, "Saved to " + savedLocation, Toast.LENGTH_LONG).show();
        } else if (error != null) {
            Toast.makeText(this, error, Toast.LENGTH_LONG).show();
        } else {
            Toast.makeText(this, "Recording cancelled", Toast.LENGTH_SHORT).show();
        }
    }

    private void onGameSurfaceLost() {
        if (mGameRecorder != null && mGameRecorder.isActive()) stopGameRecording();
    }

    public static void toggleMouse(Context ctx) {
        if (CallbackBridge.isGrabbing()) return;

        Toast.makeText(ctx, touchpad.switchState()
                        ? R.string.control_mouseon : R.string.control_mouseoff,
                Toast.LENGTH_SHORT).show();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if(isInEditor) {
            if(event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                if(event.getAction() == KeyEvent.ACTION_DOWN) mControlLayout.askToExit(this);
                return true;
            }
            return super.dispatchKeyEvent(event);
        }
        boolean handleEvent;
        if(!(handleEvent = minecraftGLView.processKeyEvent(event))) {
            if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && !touchCharInput.isEnabled()) {
                if(event.getAction() != KeyEvent.ACTION_UP) return true; // We eat it anyway
                sendKeyPress(LwjglGlfwKeycode.GLFW_KEY_ESCAPE);
                return true;
            }
        }
        return handleEvent;
    }

    public static void switchKeyboardState() {
        if(touchCharInput != null) touchCharInput.switchKeyboardState();
    }

    @Keep
    public static void openLink(String link) {
        Context ctx = touchpad.getContext(); // no more better way to obtain a context statically
        ((Activity)ctx).runOnUiThread(() -> {
            try {
                if(link.startsWith("file:")) {
                    int truncLength = 5;
                    if(link.startsWith("file://")) truncLength = 7;
                    String path = link.substring(truncLength);
                    Tools.openPath(ctx, new File(path), false);
                }else {
                    Intent intent = new Intent(Intent.ACTION_VIEW);
                    intent.setDataAndType(Uri.parse(link), "*/*");
                    ctx.startActivity(intent);
                }
            } catch (Throwable th) {
                Tools.showError(ctx, th);
            }
        });
    }

    @SuppressWarnings("unused") //TODO: actually use it
    public static void openPath(String path) {
        Context ctx = touchpad.getContext(); // no more better way to obtain a context statically
        ((Activity)ctx).runOnUiThread(() -> {
            try {
                Tools.openPath(ctx, new File(path), false);
            } catch (Throwable th) {
                Tools.showError(ctx, th);
            }
        });
    }

    @Keep
    public static void querySystemClipboard() {
        Tools.runOnUiThread(()->{
            ClipData clipData = GLOBAL_CLIPBOARD.getPrimaryClip();
            if(clipData == null) {
                AWTInputBridge.nativeClipboardReceived(null, null);
                return;
            }
            ClipData.Item firstClipItem = clipData.getItemAt(0);
            //TODO: coerce to HTML if the clip item is styled
            CharSequence clipItemText = firstClipItem.getText();
            if(clipItemText == null) {
                AWTInputBridge.nativeClipboardReceived(null, null);
                return;
            }
            AWTInputBridge.nativeClipboardReceived(clipItemText.toString(), "plain");
        });
    }

    @Keep
    public static void putClipboardData(String data, String mimeType) {
        Tools.runOnUiThread(()-> {
            ClipData clipData = null;
            switch(mimeType) {
                case "text/plain":
                    clipData = ClipData.newPlainText("AWT Paste", data);
                    break;
                case "text/html":
                    clipData = ClipData.newHtmlText("AWT Paste", data, data);
            }
            if(clipData != null) GLOBAL_CLIPBOARD.setPrimaryClip(clipData);
        });
    }

    @Override
    public void onClickedMenu() {
        drawerLayout.openDrawer(navDrawer);
        navDrawer.requestLayout();
    }

    @Override
    public void exitEditor() {
        MacroExecutor.cancelAll();
        try {
            mControlLayout.loadLayout((CustomControls)null);
            mControlLayout.setModifiable(false);
            // Let the runtime collect naturally; forced full GC can stall gameplay.
            mControlLayout.loadLayout(
                    minecraftProfile.controlFile == null
                            ? LauncherPreferences.PREF_DEFAULTCTRL_PATH
                            : Tools.CTRLMAP_PATH + "/" + minecraftProfile.controlFile);
            mDrawerPullButton.setVisibility(mControlLayout.hasMenuButton() ? View.GONE : View.VISIBLE);
        } catch (IOException e) {
            Tools.showError(this,e);
        }

        navDrawer.setAdapter(gameActionArrayAdapter);
        navDrawer.setOnItemClickListener(gameActionClickListener);
        isInEditor = false;
        setDrawerKicker("GAME MENU");
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder service) {
        GameService.LocalBinder localBinder = (GameService.LocalBinder) service;
        mServiceBinder = localBinder;
        minecraftGLView.start(localBinder.isActive, touchpad);
        localBinder.isActive = true;
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {

    }

    /*
     * Android 14 (or some devices, at least) seems to dispatch the the captured mouse events as trackball events
     * due to a bug(?) somewhere(????)
     */
    @RequiresApi(api = Build.VERSION_CODES.O)
    private boolean checkCaptureDispatchConditions(MotionEvent event) {
        int eventSource = event.getSource();
        // On my device, the mouse sends events as a relative mouse device.
        // Not comparing with == here because apparently `eventSource` is a mask that can
        // sometimes indicate multiple sources, like in the case of InputDevice.SOURCE_TOUCHPAD
        // (which is *also* an InputDevice.SOURCE_MOUSE when controlling a cursor)
        return (eventSource & InputDevice.SOURCE_MOUSE_RELATIVE) != 0 ||
                (eventSource & InputDevice.SOURCE_MOUSE) != 0;
    }

    @Override
    public boolean dispatchTrackballEvent(MotionEvent ev) {
        if(Tools.isAndroid8OrHigher() && checkCaptureDispatchConditions(ev))
            return minecraftGLView.dispatchCapturedPointerEvent(ev);
        else return super.dispatchTrackballEvent(ev);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        if (hasFocus) {
            Tools.setFullscreen(this, setFullscreen());
            getWindow().getDecorView().postDelayed(() -> {
                if (hasWindowFocus() && !isFinishing() && !isDestroyed()) {
                    Tools.setFullscreen(this, setFullscreen());
                }
            }, 400L);
        }
        super.onWindowFocusChanged(hasFocus);
        CallbackBridge.nativeSetWindowAttrib(LwjglGlfwKeycode.GLFW_FOCUSED, hasFocus ? 1 : 0);
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
    }

    @Override
    public void onBackPressed() {
        super.onBackPressed();
    }
}
