package net.kdt.pojavlaunch.discord;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.Toast;

import net.kdt.pojavlaunch.BuildConfig;
import net.kdt.pojavlaunch.lifecycle.ContextExecutor;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;

import java.lang.ref.WeakReference;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Keeps the user's Discord Rich Presence in sync with the launcher.
 *
 * <p>Presence is delivered through the Discord Android app's bound RPC service
 * using the bundled Discord Partner SDK. It is automatic: the built-in Evara
 * application ID is used, Discord just has to be installed and signed in. The
 * old desktop-style localhost WebSocket client is kept only as an unused
 * fallback implementation and is not connected here.</p>
 *
 * <p>Every entry point is best effort. A device without Discord, without the
 * native libraries, or with a disabled preference must still launch Minecraft
 * normally.</p>
 */
public final class DiscordPresenceManager {

    /**
     * Registered Discord application used for Evara presence. This is the same
     * application the working hello-presence/Zero test clients use. The app
     * name and icon shown by Discord are server-side properties of this
     * application; the activity name and text still say Evara.
     */
    public static final String DEFAULT_CLIENT_ID = "1578668840529956935";

    public static final String PREF_ENABLED = "discord_rpc_enabled";
    /** Retained for preference compatibility. The embedded app ID is used. */
    public static final String PREF_CLIENT_ID = "discord_rpc_client_id";

    private static final String PRESENCE_NAME = "Evara Launcher V4";
    private static final String PRESENCE_IMAGE_URL = "https://imagepaste.org/i/5shqgjpn.gif";
    private static final String PRESENCE_IMAGE_TEXT = "Evara Launcher V4";
    private static final long PRESENCE_REFRESH_SECONDS = 60L;

    private static volatile DiscordPresenceManager sInstance;

    private final SharedPreferences prefs;
    private final Object lock = new Object();
    private final SharedPreferences.OnSharedPreferenceChangeListener prefListener;

    private volatile WeakReference<Activity> activityRef = new WeakReference<>(null);
    private volatile ScheduledExecutorService ticker;
    private volatile String details = "In the Evara launcher";
    private volatile String state = "Browsing instances  ·  " + BuildConfig.VERSION_NAME;
    private volatile long startTimestampMs = System.currentTimeMillis();
    private volatile boolean playing;

    public static DiscordPresenceManager get(Context context) {
        DiscordPresenceManager local = sInstance;
        if (local == null) {
            synchronized (DiscordPresenceManager.class) {
                local = sInstance;
                if (local == null) {
                    local = new DiscordPresenceManager(context.getApplicationContext());
                    sInstance = local;
                }
            }
        }
        if (context instanceof Activity) {
            local.attach((Activity) context);
        }
        return local;
    }

    private DiscordPresenceManager(Context appContext) {
        if (LauncherPreferences.DEFAULT_PREF == null) {
            LauncherPreferences.loadPreferences(appContext);
        }
        this.prefs = LauncherPreferences.DEFAULT_PREF != null
                ? LauncherPreferences.DEFAULT_PREF
                : appContext.getSharedPreferences("cslauncher_settings", Context.MODE_PRIVATE);

        this.prefListener = (sharedPreferences, key) -> {
            if (!PREF_ENABLED.equals(key)) return;
            if (isEnabledNow()) {
                Activity activity = activityRef.get();
                if (activity == null) activity = ContextExecutor.peekActivity();
                if (activity != null) {
                    attach(activity);
                } else {
                    startTicker();
                }
            } else {
                shutdownPresence();
            }
        };
        this.prefs.registerOnSharedPreferenceChangeListener(prefListener);
        setBrowsing();
    }

    /**
     * Points the SDK at the Activity currently in front. Safe to call on every
     * resume; the native client is reused and only the engine Activity changes.
     */
    public void attach(Activity activity) {
        if (activity == null) return;
        activityRef = new WeakReference<>(activity);
        if (!isEnabledNow()) return;
        if (!DiscordSdkBridge.isLibraryLoaded()) return;
        if (!DiscordSdkBridge.isDiscordAppInstalled(activity)) return;
        if (DiscordSdkBridge.initialize(activity, sdkAppId())) {
            startTicker();
        }
    }

    /** Presence shown while the launcher UI is open. */
    public void setBrowsing() {
        if (playing) {
            playing = false;
            startTimestampMs = System.currentTimeMillis();
        }
        details = "In Evara Launcher V4";
        state = "Browsing instances  ·  " + BuildConfig.VERSION_NAME;
        startTicker();
    }

    /** Presence shown while Minecraft is running. */
    public void setPlaying(String profileName, String versionName) {
        if (!playing) {
            playing = true;
            startTimestampMs = System.currentTimeMillis();
        }
        details = clip(profileName == null || profileName.isEmpty()
                ? "Playing Minecraft"
                : "Playing " + profileName);
        String version = versionName == null ? "" : versionName.trim();
        state = clip(version.isEmpty() ? "Minecraft on Evara" : "Minecraft " + version);
        startTicker();
    }

    public boolean isConnected() {
        return DiscordSdkBridge.isInitialized();
    }

    /** Settings action: confirm that the Discord app can host the presence. */
    public void testConnection(Activity activity, String ignoredClientId) {
        attach(activity);
        boolean connected = DiscordSdkBridge.isInitialized();
        String message = connected
                ? "Discord presence is connected — check your Discord profile."
                : "Discord presence is starting. Make sure the Discord app is installed and signed in.";
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }

    // ── presence ticker ──────────────────────────────────────────────────

    private synchronized void startTicker() {
        if (!isEnabledNow()) return;
        ScheduledExecutorService current = ticker;
        if (current != null && !current.isShutdown()) {
            // Coalesce rapid state changes (browsing → playing) into one push.
            current.execute(this::pushPresence);
            return;
        }

        ScheduledExecutorService service = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "evara-discord-presence");
            thread.setDaemon(true);
            return thread;
        });
        ticker = service;
        // The Discord app connection is asynchronous: retry early, then keep
        // the activity alive once per minute for the whole session.
        service.scheduleWithFixedDelay(this::pushPresence, 0, PRESENCE_REFRESH_SECONDS, TimeUnit.SECONDS);
        service.schedule(this::pushPresence, 1500, TimeUnit.MILLISECONDS);
        service.schedule(this::pushPresence, 4000, TimeUnit.MILLISECONDS);
    }

    private void pushPresence() {
        if (!isEnabledNow()) return;

        if (!DiscordSdkBridge.isInitialized()) {
            Activity activity = activityRef.get();
            if (activity == null) activity = ContextExecutor.peekActivity();
            if (activity == null) return;
            if (!DiscordSdkBridge.isDiscordAppInstalled(activity)) return;
            if (!DiscordSdkBridge.initialize(activity, sdkAppId())) return;
        }

        String nextDetails;
        String nextState;
        long nextStart;
        synchronized (lock) {
            nextDetails = details;
            nextState = state;
            nextStart = startTimestampMs;
        }

        try {
            DiscordSdkBridge.updateRichPresence(
                    PRESENCE_NAME,
                    nextDetails,
                    nextState,
                    PRESENCE_IMAGE_URL, PRESENCE_IMAGE_TEXT, // largeImage (external URL), largeText
                    null, null,                  // smallImage, smallText must stay null
                    nextStart,
                    DiscordSdkBridge.DISPLAY_NAME,
                    null, null,                  // largeUrl, detailsUrl
                    "Join our discord", net.kdt.pojavlaunch.CsLinks.DISCORD, // button 1: official Evara community invite
                    "Explore our website", net.kdt.pojavlaunch.CsLinks.WEBSITE); // button 2: official Evara website
        } catch (Throwable ignored) {
            // Presence is cosmetic; never let it affect the launcher.
        }
    }

    private synchronized void shutdownPresence() {
        ScheduledExecutorService service = ticker;
        ticker = null;
        if (service != null) service.shutdownNow();
        try {
            DiscordSdkBridge.clearRichPresence();
        } catch (Throwable ignored) {}
        try {
            DiscordSdkBridge.shutdown();
        } catch (Throwable ignored) {}
    }

    private boolean isEnabledNow() {
        return prefs.getBoolean(PREF_ENABLED, true);
    }

    private static long sdkAppId() {
        try {
            return Long.parseLong(DEFAULT_CLIENT_ID);
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private static String clip(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= 128 ? text : text.substring(0, 128);
    }
}
