package net.kdt.pojavlaunch.discord;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.Toast;

import net.kdt.pojavlaunch.BuildConfig;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Keeps the user's Discord Rich Presence in sync with the launcher.
 *
 * <p>Presence is on by default and uses the Horizon/Evara application ID
 * baked into the build, so there is nothing to configure. Power users can
 * still paste a different Application ID in Settings → Launcher → Discord
 * Rich Presence to override it. The connection is entirely local
 * (127.0.0.1 ports 6463-6472): the Discord app must be installed and signed
 * in, or a local RPC bridge must be running.</p>
 */
public final class DiscordPresenceManager {

    /**
     * Built-in application ID. CS Launcher's Horizon app is publicly
     * registered for Rich Presence, so Evara can use it without asking the
     * user to create a Discord application. The app name/icon shown by
     * Discord are server-side properties of that application; the activity
     * title/state and large_text still carry the Evara branding.
     */
    public static final String DEFAULT_CLIENT_ID = "1563857609738690560";

    public static final String PREF_ENABLED = "discord_rpc_enabled";
    public static final String PREF_CLIENT_ID = "discord_rpc_client_id";

    private static final long RETRY_DELAY_MS = 30_000L;
    private static final long IDLE_SLEEP_MS = 1_500L;
    private static final long PING_INTERVAL_MS = 30_000L;

    private static volatile DiscordPresenceManager sInstance;

    private final SharedPreferences prefs;
    private final Object lock = new Object();
    private final ExecutorService sender = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "evara-discord-presence-send");
        thread.setDaemon(true);
        return thread;
    });
    private final SharedPreferences.OnSharedPreferenceChangeListener prefListener;

    private volatile DiscordRpcClient client;
    private volatile String details = "In the launcher";
    private volatile String state = "Evara " + BuildConfig.VERSION_NAME;
    private volatile long startTimestamp = System.currentTimeMillis() / 1000L;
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
            if (PREF_ENABLED.equals(key) || PREF_CLIENT_ID.equals(key)) {
                if (!isEnabledNow()) {
                    closeClient();
                } else {
                    requestSend();
                }
            }
        };
        this.prefs.registerOnSharedPreferenceChangeListener(prefListener);
        setBrowsing();

        Thread worker = new Thread(this::runLoop, "evara-discord-presence");
        worker.setDaemon(true);
        worker.start();
    }

    /** Presence shown while the launcher UI is open. */
    public void setBrowsing() {
        if (playing) {
            playing = false;
            startTimestamp = System.currentTimeMillis() / 1000L;
        }
        details = "In the Evara launcher";
        state = "Browsing instances  ·  " + BuildConfig.VERSION_NAME;
        requestSend();
    }

    /** Presence shown while Minecraft is running. */
    public void setPlaying(String profileName, String versionName) {
        if (!playing) {
            playing = true;
            startTimestamp = System.currentTimeMillis() / 1000L;
        }
        details = clip(profileName == null || profileName.isEmpty()
                ? "Playing Minecraft"
                : "Playing " + profileName);
        String version = versionName == null ? "" : versionName.trim();
        state = clip(version.isEmpty() ? "Minecraft on Evara" : "Minecraft " + version);
        requestSend();
    }

    public boolean isConnected() {
        return client != null;
    }

    /** Settings action: verify that a local Discord RPC server is reachable. */
    public void testConnection(Activity activity, String clientId) {
        if (isConnected()) {
            Toast.makeText(activity, "Connected to Discord already", Toast.LENGTH_SHORT).show();
            return;
        }
        final String requested = clientId == null ? "" : clientId.trim();
        final String id = isValidClientId(requested) ? requested : DEFAULT_CLIENT_ID;
        Thread probe = new Thread(() -> {
            String result;
            DiscordRpcClient testClient = null;
            try {
                testClient = DiscordRpcClient.connect(id, 400);
                if (!testClient.awaitReady(3000)) {
                    throw new IOException("Discord did not send READY");
                }
                result = "Connected to Discord on port " + testClient.getPort();
            } catch (Exception e) {
                String reason = e.getMessage() == null ? "" : e.getMessage().toLowerCase();
                result = reason.contains("closed") || reason.contains("refused")
                        ? "Discord rejected the connection — check your Application ID."
                        : "No Discord RPC server found. Open Discord and try again.";
            } finally {
                if (testClient != null) testClient.close();
            }
            final String message = result;
            activity.runOnUiThread(() -> {
                if (!activity.isFinishing()) {
                    Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
                }
            });
        }, "evara-discord-presence-test");
        probe.setDaemon(true);
        probe.start();
    }

    // ── connection loop ──────────────────────────────────────────────────

    private void runLoop() {
        while (true) {
            try {
                if (!isEnabledNow()) {
                    closeClient();
                    sleep(IDLE_SLEEP_MS);
                    continue;
                }

                String clientId = currentClientId();
                DiscordRpcClient connection = DiscordRpcClient.connect(clientId, 400);
                if (!isEnabledNow() || !clientId.equals(currentClientId())) {
                    connection.close();
                    continue;
                }
                if (!connection.awaitReady(3000)) {
                    connection.close();
                    sleep(RETRY_DELAY_MS);
                    continue;
                }

                synchronized (lock) {
                    client = connection;
                }
                requestSend();

                long lastPing = System.currentTimeMillis();
                while (isEnabledNow() && clientId.equals(currentClientId())) {
                    try {
                        connection.readText(4000);
                    } catch (SocketTimeoutException timeout) {
                        if (System.currentTimeMillis() - lastPing >= PING_INTERVAL_MS) {
                            connection.ping();
                            lastPing = System.currentTimeMillis();
                        }
                    }
                }
                synchronized (lock) {
                    if (client == connection) {
                        client = null;
                    }
                }
                connection.close();
                if (isEnabledNow()) {
                    sleep(IDLE_SLEEP_MS);
                }
            } catch (Exception e) {
                closeClient();
                if (isEnabledNow()) {
                    sleep(RETRY_DELAY_MS);
                }
            }
        }
    }

    private void requestSend() {
        sender.execute(() -> {
            DiscordRpcClient connection = client;
            if (connection == null) {
                return;
            }
            String nextDetails;
            String nextState;
            long nextStart;
            synchronized (lock) {
                nextDetails = details;
                nextState = state;
                nextStart = startTimestamp;
            }
            try {
                connection.setActivity(nextDetails, nextState, nextStart);
            } catch (IOException e) {
                synchronized (lock) {
                    if (client == connection) {
                        client = null;
                    }
                }
                connection.close();
            }
        });
    }

    private void closeClient() {
        DiscordRpcClient connection;
        synchronized (lock) {
            connection = client;
            client = null;
        }
        if (connection != null) {
            connection.close();
        }
    }

    private boolean isEnabledNow() {
        return prefs.getBoolean(PREF_ENABLED, true) && isValidClientId(currentClientId());
    }

    /** User override when present, otherwise the built-in Evara/Horizon app. */
    private String currentClientId() {
        String value = prefs.getString(PREF_CLIENT_ID, "");
        value = value == null ? "" : value.trim();
        return isValidClientId(value) ? value : DEFAULT_CLIENT_ID;
    }

    private static boolean isValidClientId(String clientId) {
        return clientId != null && clientId.matches("\\d{15,25}");
    }

    private static String clip(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= 128 ? text : text.substring(0, 128);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
