package net.kdt.pojavlaunch.v3;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.content.ContextCompat;

import net.kdt.pojavlaunch.MainActivity;
import net.kdt.pojavlaunch.PojavApplication;
import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.UiMotion;
import net.kdt.pojavlaunch.audio.LauncherMusic;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.prefs.SettingsSaveManager;
import net.kdt.pojavlaunch.prefs.SharedSettings;
import net.kdt.pojavlaunch.servers.ServerEntry;
import net.kdt.pojavlaunch.servers.ServerPinger;
import net.kdt.pojavlaunch.utils.animation.MotionSpeed;
import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * EVARA HUB — the management surface for the seven Evara v3 systems:
 * Continuity, Flight Log, Warp Deck, Save Points, Integrity Radar, Drift and Black Box.
 *
 * <p>Gallery White only: light ground, white cards, hairlines, dark type. Everything shown is
 * real persisted state; actions write to the same stores the launcher and game processes use.</p>
 */
public class V3HubActivity extends AppCompatActivity {

    public static final String EXTRA_TAB = "v3_hub_tab";
    public static final String EXTRA_BLACKBOX_ID = "v3_hub_blackbox_id";

    public static final String TAB_CONTINUITY = "continuity";
    public static final String TAB_FLIGHT = "flight";
    public static final String TAB_WARP = "warp";
    public static final String TAB_SAVES = "saves";
    public static final String TAB_INTEGRITY = "integrity";
    public static final String TAB_DRIFT = "drift";
    public static final String TAB_BLACKBOX = "blackbox";

    private static final String[] TAB_KEYS = {
            TAB_CONTINUITY, TAB_FLIGHT, TAB_WARP, TAB_SAVES,
            TAB_INTEGRITY, TAB_DRIFT, TAB_BLACKBOX
    };
    private static final String[] TAB_TITLES = {
            "Continuity", "Flight Log", "Warp Deck", "Save Points",
            "Integrity Radar", "Evara Drift", "Black Box"
    };
    private static final String[] TAB_SUBTITLES = {
            "Remember where you left off — quick-join worlds and servers",
            "Every session with duration, FPS and exit status",
            "Pinned one-tap shortcuts shown on Home",
            "Snapshots of mods, config and options before risky changes",
            "Offline check for mod conflicts, dependencies and loader mismatches",
            "Motion parallax for the launcher backdrop",
            "Captured crash evidence — copy, share or inspect the full report"
    };
    private static final int[] TAB_ICONS = {
            R.drawable.ic_v3_house,
            R.drawable.ic_v3_monitor,
            R.drawable.ic_layers,
            R.drawable.ic_cs_backup,
            R.drawable.ic_v3_check,
            R.drawable.ic_v3_star4,
            R.drawable.ic_v3_info_round
    };

    private static final int MATCH_PARENT = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP_CONTENT = ViewGroup.LayoutParams.WRAP_CONTENT;

    private TextView mTitle, mSubtitle, mStatus, mActionGhost, mActionPrimary;
    private ScrollView mScroll;
    private LinearLayout mList;
    private final Map<String, TextView> mTabViews = new LinkedHashMap<>();

    private Runnable mGhostRun, mPrimaryRun;
    private String mTab = TAB_CONTINUITY;
    private String mSelectedProfileKey = "default";
    private int mGeneration = 0;
    private boolean mFirstResume = true;
    private boolean mSaving = false;
    private boolean mRestoring = false;
    private String mScanningKey = null;
    private String mScanFailedKey = null;
    private final Set<String> mExpandedReports = new HashSet<>();
    private final Map<String, String> mPingStatus = new HashMap<>();

    // ─────────────────────────────── lifecycle ───────────────────────────────

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_v3_hub);

        mTitle = findViewById(R.id.v3h_title);
        mSubtitle = findViewById(R.id.v3h_subtitle);
        mStatus = findViewById(R.id.v3h_status);
        mActionGhost = findViewById(R.id.v3h_action_ghost);
        mActionPrimary = findViewById(R.id.v3h_action_primary);
        mScroll = findViewById(R.id.v3h_scroll);
        mList = findViewById(R.id.v3h_list);
        View back = findViewById(R.id.v3h_back);

        back.setOnClickListener(v -> finish());
        mActionGhost.setOnClickListener(v -> {
            if (mGhostRun != null) mGhostRun.run();
        });
        mActionPrimary.setOnClickListener(v -> {
            if (mPrimaryRun != null) mPrimaryRun.run();
        });
        UiMotion.pressFeedback(back, mActionGhost, mActionPrimary);

        mSelectedProfileKey = readCurrentProfileKey();
        ensureSelectedProfileValid();
        buildTabs();

        String requested = getIntent() != null ? getIntent().getStringExtra(EXTRA_TAB) : null;
        if (isValidTab(requested)) mTab = requested;
        String bbId = getIntent() != null ? getIntent().getStringExtra(EXTRA_BLACKBOX_ID) : null;
        if (!TextUtils.isEmpty(bbId)) {
            mTab = TAB_BLACKBOX;
            mExpandedReports.add(bbId);
        }
        selectTab(mTab);
    }

    @Override
    protected void onStart() {
        super.onStart();
        LauncherMusic.get(this).onActivityStarted(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mFirstResume) {
            mFirstResume = false;
            return;
        }
        selectTab(mTab);
    }

    @Override
    protected void onStop() {
        LauncherMusic.get(this).onActivityStopped(this);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        LauncherMusic.get(this).onActivityDestroyed(this);
    }

    // ─────────────────────────────── shell ───────────────────────────────

    private void buildTabs() {
        LinearLayout box = findViewById(R.id.v3h_tabs);
        box.removeAllViews();
        mTabViews.clear();
        for (int i = 0; i < TAB_KEYS.length; i++) {
            final String key = TAB_KEYS[i];
            TextView tv = new TextView(this);
            tv.setText(TAB_TITLES[i]);
            tv.setTextSize(11.5f);
            tv.setGravity(Gravity.CENTER_VERTICAL);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setIncludeFontPadding(false);
            tv.setPadding(dp(9), 0, dp(8), 0);
            tv.setCompoundDrawablePadding(dp(8));
            Drawable icon = ContextCompat.getDrawable(this, TAB_ICONS[i]);
            if (icon != null) {
                icon = icon.mutate();
                icon.setBounds(0, 0, dp(15), dp(15));
            }
            tv.setCompoundDrawables(icon, null, null, null);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH_PARENT, dp(35));
            lp.bottomMargin = dp(2);
            tv.setLayoutParams(lp);
            tv.setClickable(true);
            tv.setFocusable(true);
            tv.setOnClickListener(v -> selectTab(key));
            box.addView(tv);
            mTabViews.put(key, tv);
        }
    }

    private void refreshTabStyles() {
        for (Map.Entry<String, TextView> e : mTabViews.entrySet()) {
            boolean sel = e.getKey().equals(mTab);
            TextView tv = e.getValue();
            tv.setBackgroundResource(sel ? R.drawable.bg_v3_hub_tab_on : R.drawable.bg_v3_hub_tab);
            tv.setTextColor(color(sel ? R.color.evara_ivory : R.color.evara_muted));
            tv.setTypeface(Typeface.create(sel ? "sans-serif" : "sans-serif-medium", Typeface.NORMAL));
            if (sel) tv.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            Drawable d = tv.getCompoundDrawables()[0];
            if (d != null) d.setTint(color(sel ? R.color.evara_ivory : R.color.evara_muted));
        }
    }

    private static boolean isValidTab(@Nullable String key) {
        if (key == null) return false;
        for (String k : TAB_KEYS) if (k.equals(key)) return true;
        return false;
    }

    private static int tabIndex(String key) {
        for (int i = 0; i < TAB_KEYS.length; i++) if (TAB_KEYS[i].equals(key)) return i;
        return 0;
    }

    private void selectTab(String key) {
        if (!isValidTab(key)) key = TAB_CONTINUITY;
        mTab = key;
        refreshTabStyles();
        mGhostRun = null;
        mPrimaryRun = null;
        mActionGhost.setVisibility(View.GONE);
        mActionPrimary.setVisibility(View.GONE);
        mList.removeAllViews();
        mScroll.scrollTo(0, 0);
        mStatus.setText("");
        int idx = tabIndex(key);
        mTitle.setText(TAB_TITLES[idx]);
        mSubtitle.setText(TAB_SUBTITLES[idx]);

        final int gen = ++mGeneration;
        switch (key) {
            case TAB_FLIGHT: buildFlightLog(); break;
            case TAB_WARP: buildWarpDeck(); break;
            case TAB_SAVES: buildSavePoints(gen); break;
            case TAB_INTEGRITY: buildIntegrity(); break;
            case TAB_DRIFT: buildDrift(); break;
            case TAB_BLACKBOX: buildBlackBox(); break;
            case TAB_CONTINUITY:
            default: buildContinuity(); break;
        }
    }

    private void setActions(@Nullable String ghostLabel, @Nullable Runnable ghostRun,
                            @Nullable String primaryLabel, @Nullable Runnable primaryRun) {
        mGhostRun = ghostRun;
        if (ghostLabel != null && ghostRun != null) {
            mActionGhost.setText(ghostLabel);
            mActionGhost.setVisibility(View.VISIBLE);
        } else {
            mActionGhost.setVisibility(View.GONE);
        }
        mPrimaryRun = primaryRun;
        if (primaryLabel != null && primaryRun != null) {
            mActionPrimary.setText(primaryLabel);
            mActionPrimary.setVisibility(View.VISIBLE);
        } else {
            mActionPrimary.setVisibility(View.GONE);
        }
    }

    private void setStatus(String text) {
        mStatus.setText(text == null ? "" : text);
    }

    // ─────────────────────────────── continuity ───────────────────────────────

    private void buildContinuity() {
        setActions("Refresh", () -> selectTab(TAB_CONTINUITY), null, null);
        List<Map.Entry<String, MinecraftProfile>> entries = orderedProfiles();
        if (entries.isEmpty()) {
            addEmpty("No instances yet",
                    "Create an instance from Home first. Once you launch a world or join a server, Continuity remembers it here.");
            setStatus("No instances yet");
            return;
        }
        String current = readCurrentProfileKey();
        int remembered = 0;
        for (Map.Entry<String, MinecraftProfile> e : entries) {
            final String key = e.getKey();
            final MinecraftProfile profile = e.getValue();
            final ContinuityStore.Target last = ContinuityStore.getLast(this, key);
            final boolean available = last != null && ContinuityStore.isAvailable(profile, last);
            if (last != null) remembered++;

            LinearLayout card = newCard();
            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);

            TextView name = styledText(displayName(profile, key), 13.5f, color(R.color.evara_ivory), true);
            head.addView(name, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));
            if (key.equals(current)) {
                TextView primary = chip("PRIMARY", R.drawable.bg_au_chip_ok, color(R.color.evara_ivory_dim));
                withStartMargin(primary, 6);
                head.addView(primary);
            }
            if (last != null) {
                String typeLabel = last.isWorld() ? "WORLD" : (last.isServer() ? "SERVER" : "TARGET");
                TextView tc = chip(typeLabel, R.drawable.bg_au_chip_neutral, color(R.color.evara_ivory_dim));
                withStartMargin(tc, 6);
                head.addView(tc);
            }
            card.addView(head);

            addText(card, versionLabel(profile) + "  ·  " + key, 10f, color(R.color.evara_muted), false, 3);

            if (last == null) {
                addText(card, "No journey remembered yet. Launch a world or join a server and it will be one tap away next time.",
                        11f, color(R.color.evara_ivory_dim), false, 8);
                addButtons(card, smallButton("Launch Instance", false, false, () -> launchProfile(key, null)));
            } else {
                addText(card, last.label(), 12f, color(R.color.evara_ivory), true, 8);
                addText(card, (last.isWorld() ? "World" : "Server") + "  ·  last used "
                                + FlightLogStore.formatTime(last.updatedAt),
                        10f, color(R.color.evara_muted), false, 3);
                if (last.isServer()) {
                    String pingKey = key + "|" + last.serverAddress;
                    String ping = mPingStatus.get(pingKey);
                    if (ping != null) {
                        addText(card, "Ping: " + ping, 10f, color(R.color.evara_ivory_dim), true, 3);
                    }
                }
                if (!available) {
                    addText(card, "World folder is no longer available in this instance.",
                            10f, color(R.color.evara_danger), true, 5);
                }

                List<TextView> buttons = new ArrayList<>();
                if (available) {
                    buttons.add(smallButton("Continue", true, false, () -> launchProfile(key, last)));
                }
                if (last.isServer()) {
                    final String pingKey = key + "|" + last.serverAddress;
                    buttons.add(smallButton("Ping", false, false,
                            () -> pingServer(last.serverAddress, pingKey)));
                }
                buttons.add(smallButton("Forget", false, true, () -> {
                    ContinuityStore.clearLast(V3HubActivity.this, key);
                    selectTab(TAB_CONTINUITY);
                }));
                addButtons(card, buttons.toArray(new TextView[0]));
            }
            mList.addView(card);
        }
        setStatus(remembered + " of " + entries.size()
                + (entries.size() == 1 ? " instance remembers" : " instances remember") + " where you left off");
    }

    private void pingServer(String address, String mapKey) {
        mPingStatus.put(mapKey, "checking…");
        selectTab(TAB_CONTINUITY);
        ServerPinger.pingAsync(new ServerEntry(address), new ServerPinger.Callback() {
            @Override
            public void onResult(ServerEntry entry) {
                deliverPing(mapKey, entry);
            }

            @Override
            public void onError(ServerEntry entry, Exception e) {
                deliverPing(mapKey, entry);
            }
        });
    }

    private void deliverPing(String mapKey, @Nullable ServerEntry entry) {
        String text;
        if (entry != null && entry.online) {
            StringBuilder b = new StringBuilder("online");
            if (entry.playersOnline >= 0) {
                b.append("  ·  ").append(entry.playersOnline);
                if (entry.playersMax >= 0) b.append("/").append(entry.playersMax);
                b.append(" players");
            }
            if (entry.pingMs >= 0) b.append("  ·  ").append(entry.pingMs).append(" ms");
            text = b.toString();
        } else {
            text = "offline or unreachable";
        }
        final String finalText = text;
        runOnUiThread(() -> {
            mPingStatus.put(mapKey, finalText);
            if (isFinishing() || isDestroyed()) return;
            if (TAB_CONTINUITY.equals(mTab)) selectTab(TAB_CONTINUITY);
        });
    }

    // ─────────────────────────────── flight log ───────────────────────────────

    private void buildFlightLog() {
        setActions("Clear", () -> confirm("Clear flight log?",
                        "This removes every recorded flight. Black Box crash reports are kept.",
                        "Clear", () -> {
                            FlightLogStore.clear(this);
                            selectTab(TAB_FLIGHT);
                        }),
                null, null);

        List<JSONObject> records = FlightLogStore.list(this);
        if (records.isEmpty()) {
            addEmpty("No flights yet",
                    "Every Minecraft session — clean exit or crash — lands here with duration, FPS, renderer and the world or server it was in.");
            setStatus("No recorded flights");
            return;
        }
        long totalMs = 0;
        int crashes = 0;
        for (JSONObject rec : records) {
            totalMs += rec.optLong("durationMs", 0);
            final boolean crashed = rec.optBoolean("crashed", false) || !rec.optBoolean("clean", true);
            if (crashed) crashes++;

            LinearLayout card = newCard();
            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);

            TextView title = styledText(FlightLogStore.targetLabel(rec), 13.5f, color(R.color.evara_ivory), true);
            head.addView(title, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));

            String exit = rec.optString("exitCode", "");
            TextView statusChip = chip(crashed ? "CRASHED" : "LANDED",
                    R.drawable.bg_au_chip_neutral,
                    color(crashed ? R.color.evara_danger : R.color.evara_success));
            withStartMargin(statusChip, 6);
            head.addView(statusChip);
            card.addView(head);

            String who = rec.optString("profileName", "");
            if (who.isEmpty()) who = rec.optString("profileKey", "Instance");
            long when = rec.optLong("startedAt", rec.optLong("timestamp", 0L));
            addText(card, who + "  ·  " + FlightLogStore.formatTime(when), 10f, color(R.color.evara_muted), false, 3);
            addText(card, FlightLogStore.formatDuration(rec.optLong("durationMs", 0L))
                            + "  ·  " + V3Session.describeFps(rec),
                    11.5f, color(R.color.evara_ivory_dim), true, 7);

            StringBuilder meta = new StringBuilder();
            meta.append(FlightLogStore.rendererLabel(rec.optString("renderer", "")));
            int jv = rec.optInt("javaVersion", 0);
            if (jv > 0) meta.append("  ·  Java ").append(jv);
            int ram = rec.optInt("ramMb", 0);
            if (ram > 0) meta.append("  ·  ").append(ram).append(" MB RAM");
            int mods = rec.optInt("modCount", 0);
            meta.append("  ·  ").append(mods).append(mods == 1 ? " mod" : " mods");
            addText(card, meta.toString(), 10f, color(R.color.evara_muted), false, 3);

            if (crashed) {
                String crashTitle = rec.optString("crashTitle", "");
                String category = rec.optString("crashCategory", "");
                String line = !crashTitle.isEmpty() ? crashTitle : "Abnormal exit";
                if (!category.isEmpty()) line += " (" + category + ")";
                int exitCode = rec.optInt("exitCode", -1);
                if (exitCode != 0 && exitCode != -1) line += "  ·  exit " + exitCode;
                addText(card, line, 10.5f, color(R.color.evara_danger), true, 5);
                String culprit = rec.optString("crashCulprit", "");
                if (!culprit.isEmpty()) {
                    addText(card, "Possible culprit: " + culprit, 10f, color(R.color.evara_muted), false, 2);
                }
            }

            final String bbId = rec.optString("blackboxId", "");
            if (!bbId.isEmpty() && BlackBoxStore.get(this, bbId) != null) {
                addButtons(card, smallButton("Open Black Box", false, false, () -> {
                    mExpandedReports.add(bbId);
                    selectTab(TAB_BLACKBOX);
                }));
            }
            mList.addView(card);
        }
        setStatus(records.size() + (records.size() == 1 ? " flight" : " flights")
                + "  ·  " + FlightLogStore.formatDuration(totalMs) + " in game"
                + (crashes > 0 ? "  ·  " + crashes + (crashes == 1 ? " crash" : " crashes") : ""));
    }

    // ─────────────────────────────── warp deck ───────────────────────────────

    private void buildWarpDeck() {
        setActions("Refresh", () -> selectTab(TAB_WARP), null, null);
        final List<JSONObject> pins = WarpDeckStore.list(this);
        if (pins.isEmpty()) {
            addEmpty("Warp Deck is empty",
                    "Pin instances from the ⋮ menu on Home, worlds from World Studio → Pin to Warp Deck, or servers by long-pressing a server card in Server Hub. Pins show as a strip on Home and here as one-tap shortcuts.");
            setStatus("0 of 24 pins");
            return;
        }
        setStatus(pins.size() + " of 24 pins  ·  tap a card to launch, arrows reorder");

        for (int i = 0; i < pins.size(); i++) {
            final JSONObject pin = pins.get(i);
            final String id = pin.optString("id", "");
            final String type = pin.optString("type", "");
            final int index = i;
            String name = pin.optString("name", "");
            if (name.isEmpty()) name = pin.optString("profileKey", "Shortcut");

            LinearLayout card = newCard();
            card.setClickable(true);
            card.setOnClickListener(v -> launchPin(pin));

            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            TextView tc = chip(WarpDeckStore.typeLabel(pin), R.drawable.bg_au_chip_neutral,
                    color(R.color.evara_ivory_dim));
            head.addView(tc);
            TextView title = styledText(name, 13.5f, color(R.color.evara_ivory), true);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f);
            tlp.setMarginStart(dp(8));
            head.addView(title, tlp);
            card.addView(head);

            if ("world".equals(type)) {
                String profile = resolvePinProfileName(pin);
                String folder = pin.optString("worldFolder", "");
                addText(card, (profile.isEmpty() ? "" : profile + "  ·  ") + folder,
                        10.5f, color(R.color.evara_muted), false, 5);
            } else if ("server".equals(type)) {
                String profile = resolvePinProfileName(pin);
                String address = pin.optString("serverAddress", "");
                addText(card, address + (profile.isEmpty() ? "" : "  ·  " + profile),
                        10.5f, color(R.color.evara_muted), false, 5);
            } else {
                String profile = resolvePinProfileName(pin);
                String version = pin.optString("versionId", pin.optString("subtitle", ""));
                addText(card, profile + "  ·  " + (version.isEmpty() ? "—" : version),
                        10.5f, color(R.color.evara_muted), false, 5);
            }

            List<TextView> buttons = new ArrayList<>();
            buttons.add(smallButton("Launch", true, false, () -> launchPin(pin)));
            if (index > 0) {
                buttons.add(smallButton("Up", false, false, () -> {
                    WarpDeckStore.move(V3HubActivity.this, id, -1);
                    selectTab(TAB_WARP);
                }));
            }
            if (index < pins.size() - 1) {
                buttons.add(smallButton("Down", false, false, () -> {
                    WarpDeckStore.move(V3HubActivity.this, id, 1);
                    selectTab(TAB_WARP);
                }));
            }
            buttons.add(smallButton("Remove", false, true, () -> confirm("Remove pin?",
                    "Remove “" + pin.optString("name", "this pin") + "” from the Warp Deck?",
                    "Remove", () -> {
                        WarpDeckStore.remove(V3HubActivity.this, id);
                        selectTab(TAB_WARP);
                    })));
            addButtons(card, buttons.toArray(new TextView[0]));
            mList.addView(card);
        }
    }

    private void launchPin(@Nullable JSONObject pin) {
        if (pin == null) return;
        String type = pin.optString("type", "");
        String key = pin.optString("profileKey", "");
        if (TextUtils.isEmpty(key)) key = readCurrentProfileKey();
        if ("instance".equals(type)) {
            launchProfile(key, null);
            return;
        }
        ContinuityStore.Target target = WarpDeckStore.toTarget(pin);
        if (target == null) {
            toast("This pin cannot be launched");
            return;
        }
        target.profileKey = key;
        launchProfile(key, target);
    }

    private String resolvePinProfileName(JSONObject pin) {
        String key = pin.optString("profileKey", "");
        String stored = pin.optString("profileName", "");
        if (!stored.isEmpty() && !stored.equals(key)) return stored;
        MinecraftProfile p = peekProfile(key);
        if (p != null && p.name != null && !p.name.trim().isEmpty()) return p.name;
        return stored.isEmpty() ? key : stored;
    }

    // ─────────────────────────────── save points ───────────────────────────────

    private static final class SaveItem {
        final SavePointStore.Snapshot snap;
        final long size;
        final String summary;

        SaveItem(SavePointStore.Snapshot snap, long size, String summary) {
            this.snap = snap;
            this.size = size;
            this.summary = summary;
        }
    }

    private void buildSavePoints(final int gen) {
        ensureSelectedProfileValid();
        setActions("Instance: " + profileShortName(mSelectedProfileKey), this::pickProfileDialog,
                "New Save Point", this::promptNewSavePoint);
        setStatus("Loading save points…");
        final Context app = getApplicationContext();
        PojavApplication.sExecutorService.execute(() -> {
            List<SaveItem> items = new ArrayList<>();
            try {
                List<SavePointStore.Snapshot> snaps = SavePointStore.listAll(app);
                for (SavePointStore.Snapshot s : snaps) {
                    if (s == null) continue;
                    items.add(new SaveItem(s, s.sizeBytes(), SavePointStore.compactSummary(s)));
                }
            } catch (Throwable ignored) {}
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || gen != mGeneration) return;
                renderSavePoints(items);
            });
        });
    }

    private void renderSavePoints(List<SaveItem> items) {
        if (items.isEmpty()) {
            addEmpty("No save points yet",
                    "Save Points snapshot mods/, config/ and options.txt before risky changes, then restore any snapshot in one tap. Automatic save points are also captured before mod imports and when disabling a mod.");
            setStatus("No save points yet");
            return;
        }
        setStatus(items.size() + (items.size() == 1 ? " save point" : " save points") + " across all instances");
        for (final SaveItem item : items) {
            final SavePointStore.Snapshot s = item.snap;
            LinearLayout card = newCard();
            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            TextView title = styledText(s.label(), 13.5f, color(R.color.evara_ivory), true);
            head.addView(title, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));
            TextView tc = chip(s.isAuto() ? "AUTO" : "MANUAL", R.drawable.bg_au_chip_neutral,
                    color(R.color.evara_ivory_dim));
            withStartMargin(tc, 6);
            head.addView(tc);
            card.addView(head);

            addText(card, s.profileName() + "  ·  " + (s.versionId().isEmpty() ? "—" : s.versionId()),
                    10.5f, color(R.color.evara_ivory_dim), true, 5);
            addText(card, SavePointStore.formatTime(s.createdAt()) + "  ·  " + V3Store.humanSize(item.size),
                    10f, color(R.color.evara_muted), false, 3);
            addText(card, item.summary, 10f, color(R.color.evara_muted), false, 2);

            addButtons(card,
                    smallButton("Restore", true, false, () -> confirmRestore(s)),
                    smallButton("Delete", false, true, () -> confirm("Delete save point?",
                            "Delete “" + s.label() + "”? This cannot be undone.",
                            "Delete", () -> {
                                SavePointStore.delete(V3HubActivity.this, s);
                                selectTab(TAB_SAVES);
                            })));
            mList.addView(card);
        }
    }

    private void promptNewSavePoint() {
        if (mSaving) {
            toast("A save point is already being created");
            return;
        }
        ensureSelectedProfileValid();
        final MinecraftProfile profile = peekProfile(mSelectedProfileKey);
        if (profile == null) {
            toast("Select an instance first");
            return;
        }
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("Label (optional)");
        input.setTextColor(color(R.color.evara_ivory));
        input.setHintTextColor(color(R.color.evara_muted_dim));
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(18), dp(6), dp(18), 0);
        wrap.addView(input, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        new AlertDialog.Builder(this)
                .setTitle("New Save Point · " + displayName(profile, mSelectedProfileKey))
                .setMessage("Snapshots mods/, config/ and options.txt for this instance.")
                .setView(wrap)
                .setPositiveButton("Create", (d, w) ->
                        createSavePoint(input.getText().toString().trim(), profile))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void createSavePoint(String label, MinecraftProfile profile) {
        if (mSaving) return;
        mSaving = true;
        final String key = mSelectedProfileKey;
        final String finalLabel = label == null || label.isEmpty() ? "Manual save point" : label;
        setStatus("Creating save point for " + displayName(profile, key) + "…");
        final Context app = getApplicationContext();
        PojavApplication.sExecutorService.execute(() -> {
            SavePointStore.Snapshot created = null;
            try {
                created = SavePointStore.create(app, key, profile, finalLabel, "manual");
            } catch (Throwable ignored) {}
            final SavePointStore.Snapshot result = created;
            runOnUiThread(() -> {
                mSaving = false;
                if (isFinishing() || isDestroyed()) return;
                toast(result != null ? "Save point created" : "Could not create save point");
                if (TAB_SAVES.equals(mTab)) selectTab(TAB_SAVES);
            });
        });
    }

    private void confirmRestore(final SavePointStore.Snapshot s) {
        confirm("Restore save point?",
                "This replaces mods/, config/ and options.txt of “" + s.profileName()
                        + "” with the snapshot from " + SavePointStore.formatTime(s.createdAt())
                        + ". The instance profile settings are restored too.",
                "Restore", () -> {
                    if (mRestoring) {
                        toast("A restore is already running");
                        return;
                    }
                    mRestoring = true;
                    setStatus("Restoring “" + s.label() + "”…");
                    final Context app = getApplicationContext();
                    PojavApplication.sExecutorService.execute(() -> {
                        String err = SavePointStore.restore(app, s);
                        if (err == null) {
                            try {
                                IntegrityScanner.invalidate(app, s.profileKey());
                            } catch (Throwable ignored) {}
                        }
                        final String result = err;
                        runOnUiThread(() -> {
                            mRestoring = false;
                            if (isFinishing() || isDestroyed()) return;
                            toast(result == null ? "Save point restored" : result);
                            if (TAB_SAVES.equals(mTab)) selectTab(TAB_SAVES);
                        });
                    });
                });
    }

    // ─────────────────────────────── integrity radar ───────────────────────────────

    private void buildIntegrity() {
        ensureSelectedProfileValid();
        setActions("Instance: " + profileShortName(mSelectedProfileKey), this::pickProfileDialog,
                "Rescan", () -> {
                    mScanFailedKey = null;
                    try {
                        IntegrityScanner.invalidate(this, mSelectedProfileKey);
                    } catch (Throwable ignored) {}
                    selectTab(TAB_INTEGRITY);
                });
        MinecraftProfile profile = peekProfile(mSelectedProfileKey);
        if (profile == null) {
            addEmpty("Instance not found", "Pick another instance from the selector above.");
            setStatus("Instance not found");
            return;
        }
        JSONObject cached = IntegrityScanner.cached(this, mSelectedProfileKey);
        if (cached == null) {
            if (mSelectedProfileKey.equals(mScanFailedKey)) {
                addEmpty("Scan failed", "The integrity scan could not read this instance. Tap Rescan to try again.");
                setStatus("Scan failed for " + displayName(profile, mSelectedProfileKey));
                return;
            }
            setStatus("Scanning mods for " + displayName(profile, mSelectedProfileKey) + "…");
            addEmpty("Scanning…",
                    "Checking mod metadata, loader match, missing dependencies, duplicates and environment side. Results are cached until the mods folder changes.");
            startIntegrityScan(mSelectedProfileKey, profile);
            return;
        }
        renderIntegrity(cached, profile);
    }

    private void startIntegrityScan(final String key, final MinecraftProfile profile) {
        if (key.equals(mScanningKey)) return;
        mScanningKey = key;
        final Context app = getApplicationContext();
        PojavApplication.sExecutorService.execute(() -> {
            JSONObject res = null;
            try {
                res = IntegrityScanner.scanIfNeeded(app, key, profile, profile.lastVersionId);
            } catch (Throwable ignored) {}
            final JSONObject out = res;
            boolean failed = out == null;
            if (!failed) {
                try {
                    failed = IntegrityScanner.cached(app, key) == null;
                } catch (Throwable t) {
                    failed = true;
                }
            }
            final boolean done = failed;
            runOnUiThread(() -> {
                if (key.equals(mScanningKey)) mScanningKey = null;
                mScanFailedKey = done ? key : null;
                if (isFinishing() || isDestroyed()) return;
                if (TAB_INTEGRITY.equals(mTab) && key.equals(mSelectedProfileKey)) selectTab(TAB_INTEGRITY);
            });
        });
    }

    private void renderIntegrity(JSONObject res, MinecraftProfile profile) {
        int level = IntegrityScanner.riskLevel(res);
        String risk = IntegrityScanner.riskLabel(res);
        int riskColor = color(level >= 2 ? R.color.evara_danger
                : level == 1 ? R.color.evara_warning : R.color.evara_success);

        JSONArray issues = res.optJSONArray("issues");
        if (issues == null) issues = new JSONArray();
        JSONArray mods = res.optJSONArray("mods");
        if (mods == null) mods = new JSONArray();
        JSONArray disabled = res.optJSONArray("disabled");
        if (disabled == null) disabled = new JSONArray();

        int high = 0, medium = 0, low = 0;
        for (int i = 0; i < issues.length(); i++) {
            JSONObject issue = issues.optJSONObject(i);
            if (issue == null) continue;
            String sev = issue.optString("severity", "low");
            if ("high".equals(sev)) high++;
            else if ("medium".equals(sev)) medium++;
            else low++;
        }

        LinearLayout summary = newCard();
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = styledText(displayName(profile, mSelectedProfileKey), 13.5f,
                color(R.color.evara_ivory), true);
        head.addView(title, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));
        TextView rc = chip(risk, R.drawable.bg_au_chip_neutral, riskColor);
        withStartMargin(rc, 6);
        head.addView(rc);
        summary.addView(head);

        String mc = res.optString("targetMc", "");
        String loader = loaderLabel(res.optString("targetLoader", ""));
        int modCount = res.optInt("modCount", mods.length());
        int disabledCount = res.optInt("disabledCount", disabled.length());
        addText(summary, "Minecraft " + (mc.isEmpty() ? "?" : mc) + "  ·  " + loader
                        + "  ·  " + modCount + (modCount == 1 ? " mod" : " mods")
                        + (disabledCount > 0 ? "  ·  " + disabledCount + " disabled" : ""),
                10.5f, color(R.color.evara_ivory_dim), true, 5);
        addText(summary, issues.length() == 0
                        ? "No conflicts detected — installed mods match this instance."
                        : issues.length() + (issues.length() == 1 ? " issue" : " issues")
                                + "  ·  " + high + " high, " + medium + " medium, " + low + " low",
                11f, issues.length() == 0 ? color(R.color.evara_success) : riskColor, true, 5);
        String fp = res.optString("fingerprint", "");
        if (fp.length() > 12) fp = fp.substring(0, 12);
        addText(summary, "Scanned " + FlightLogStore.formatTime(res.optLong("scannedAt", 0L))
                        + (fp.isEmpty() ? "" : "  ·  mods " + fp),
                9.5f, color(R.color.evara_muted), false, 3);
        mList.addView(summary);

        if (issues.length() > 0) {
            addSection("ISSUES (" + issues.length() + ")");
            for (int i = 0; i < issues.length(); i++) {
                JSONObject issue = issues.optJSONObject(i);
                if (issue == null) continue;
                String sev = issue.optString("severity", "low");
                int sc = "high".equals(sev) ? color(R.color.evara_danger)
                        : "medium".equals(sev) ? color(R.color.evara_warning)
                        : color(R.color.evara_muted);
                LinearLayout row = newRowCard();
                LinearLayout rh = new LinearLayout(this);
                rh.setOrientation(LinearLayout.HORIZONTAL);
                rh.setGravity(Gravity.CENTER_VERTICAL);
                TextView chip = chip(sev.toUpperCase(java.util.Locale.ROOT),
                        R.drawable.bg_au_chip_neutral, sc);
                rh.addView(chip);
                String modName = issue.optString("modName", "");
                String type = issue.optString("type", "");
                String heading = !modName.isEmpty() ? modName : (!type.isEmpty() ? type : "Issue");
                TextView ht = styledText(heading, 11.5f, color(R.color.evara_ivory), true);
                LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f);
                hlp.setMarginStart(dp(8));
                rh.addView(ht, hlp);
                row.addView(rh);
                String detail = issue.optString("detail", "");
                if (!detail.isEmpty()) addText(row, detail, 10.5f, color(R.color.evara_ivory_dim), false, 5);
                String file = issue.optString("file", "");
                if (!file.isEmpty()) addText(row, file, 9.5f, color(R.color.evara_muted), false, 3);
                mList.addView(row);
            }
        }

        if (mods.length() > 0 || disabled.length() > 0) {
            addSection("MODS (" + mods.length() + " active"
                    + (disabled.length() > 0 ? " · " + disabled.length() + " disabled" : "") + ")");
            final int limit = Math.min(mods.length(), 60);
            for (int i = 0; i < limit; i++) {
                JSONObject mod = mods.optJSONObject(i);
                if (mod == null) continue;
                final String file = mod.optString("file", "");
                String name = mod.optString("name", "");
                if (name.isEmpty()) name = mod.optString("id", file);
                String version = mod.optString("version", "");
                String kind = mod.optString("kind", "");
                String env = mod.optString("environment", "");
                LinearLayout row = newRowCard();
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout texts = new LinearLayout(this);
                texts.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f);
                addTextTo(texts, name, 11.5f, color(R.color.evara_ivory), true, 0);
                StringBuilder meta = new StringBuilder();
                if (!version.isEmpty()) meta.append(version);
                if (!kind.isEmpty()) meta.append(meta.length() > 0 ? "  ·  " : "").append(kind);
                if (!env.isEmpty() && !"*".equals(env)) meta.append(meta.length() > 0 ? "  ·  " : "").append(env);
                if (!file.isEmpty()) meta.append(meta.length() > 0 ? "  ·  " : "").append(file);
                addTextTo(texts, meta.toString(), 9.5f, color(R.color.evara_muted), false, 3);
                row.addView(texts, tlp);
                final String display = name;
                TextView btn = smallButton("Disable", false, true, () -> toggleMod(file, false, display));
                LinearLayout.LayoutParams blp = (LinearLayout.LayoutParams) btn.getLayoutParams();
                blp.setMarginStart(dp(8));
                row.addView(btn, blp);
                mList.addView(row);
            }
            if (mods.length() > limit) {
                addTextTo(mList, "…and " + (mods.length() - limit) + " more mods", 10f,
                        color(R.color.evara_muted), false, dp(2));
            }
            for (int i = 0; i < disabled.length(); i++) {
                final String file = disabled.optString(i, "");
                if (file.isEmpty()) continue;
                LinearLayout row = newRowCard();
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout texts = new LinearLayout(this);
                texts.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f);
                String shown = file.endsWith(".disabled")
                        ? file.substring(0, file.length() - ".disabled".length()) : file;
                addTextTo(texts, shown, 11.5f, color(R.color.evara_muted), true, 0);
                addTextTo(texts, "Disabled  ·  " + file, 9.5f, color(R.color.evara_muted), false, 3);
                row.addView(texts, tlp);
                TextView btn = smallButton("Enable", false, false, () -> toggleMod(file, true, shown));
                LinearLayout.LayoutParams blp = (LinearLayout.LayoutParams) btn.getLayoutParams();
                blp.setMarginStart(dp(8));
                row.addView(btn, blp);
                mList.addView(row);
            }
        }
        setStatus(risk + "  ·  " + modCount + (modCount == 1 ? " active mod" : " active mods")
                + (disabledCount > 0 ? "  ·  " + disabledCount + " disabled" : "")
                + "  ·  " + (issues.length() == 0 ? "no issues" : issues.length() + " issue"
                + (issues.length() == 1 ? "" : "s")));
    }

    private void toggleMod(final String file, final boolean currentlyDisabled, final String display) {
        ensureSelectedProfileValid();
        final MinecraftProfile profile = peekProfile(mSelectedProfileKey);
        if (profile == null) {
            toast("Select an instance first");
            return;
        }
        final String key = mSelectedProfileKey;
        final Context app = getApplicationContext();
        setStatus((currentlyDisabled ? "Enabling " : "Disabling ") + display + "…");
        PojavApplication.sExecutorService.execute(() -> {
            boolean ok;
            try {
                if (!currentlyDisabled) {
                    SavePointStore.autoSnapshot(app, key, "Before disabling " + display);
                }
                ok = IntegrityScanner.toggleModDisabled(app, key, profile, file);
            } catch (Throwable t) {
                ok = false;
            }
            final boolean done = ok;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                toast(done ? (currentlyDisabled ? "Mod enabled" : "Mod disabled · save point created")
                        : "Could not change mod state");
                if (TAB_INTEGRITY.equals(mTab)) selectTab(TAB_INTEGRITY);
            });
        });
    }

    private static String loaderLabel(String raw) {
        if (raw == null || raw.isEmpty()) return "Vanilla";
        String v = raw.toLowerCase(java.util.Locale.ROOT);
        if (v.contains("neoforge")) return "NeoForge";
        if (v.contains("forge")) return "Forge";
        if (v.contains("fabric")) return "Fabric";
        if (v.contains("quilt")) return "Quilt";
        if (v.contains("optifine")) return "OptiFine";
        return raw;
    }

    // ─────────────────────────────── drift ───────────────────────────────

    private boolean isDriftEnabledPref() {
        try {
            if (LauncherPreferences.DEFAULT_PREF != null) {
                return LauncherPreferences.DEFAULT_PREF.getBoolean(DriftController.PREF_KEY, true);
            }
            return getSharedPreferences("cslauncher_settings", Context.MODE_PRIVATE)
                    .getBoolean(DriftController.PREF_KEY, true);
        } catch (Throwable t) {
            return true;
        }
    }

    private void setDriftEnabled(boolean enabled) {
        try {
            SharedSettings.putBoolean(this, DriftController.PREF_KEY, enabled);
            if (LauncherPreferences.DEFAULT_PREF != null) {
                LauncherPreferences.DEFAULT_PREF.edit().putBoolean(DriftController.PREF_KEY, enabled).apply();
            }
            SettingsSaveManager.getDraftPrefs(this).edit()
                    .putBoolean(DriftController.PREF_KEY, enabled).apply();
        } catch (Throwable ignored) {}
        mList.post(() -> {
            if (!isFinishing() && !isDestroyed() && TAB_DRIFT.equals(mTab)) selectTab(TAB_DRIFT);
        });
    }

    private void buildDrift() {
        setActions(null, null, null, null);
        boolean enabled = isDriftEnabledPref();
        boolean motion = false;
        try {
            motion = MotionSpeed.isEnabled();
        } catch (Throwable ignored) {}
        SensorManager sm = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        boolean hasSensor = sm != null
                && (sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null
                || sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null);
        boolean active = enabled && motion && hasSensor;

        LinearLayout card = newCard();
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = styledText("Evara Drift", 14f, color(R.color.evara_ivory), true);
        head.addView(title, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));
        TextView sc = chip(active ? "ACTIVE" : "OFF", R.drawable.bg_au_chip_neutral,
                color(active ? R.color.evara_success : R.color.evara_muted));
        withStartMargin(sc, 6);
        head.addView(sc);
        card.addView(head);

        addText(card, "A gentle parallax tilt of the launcher backdrop that follows how you hold the device. Sensor input is only read while the launcher is on screen — nothing is recorded or stored.",
                11f, color(R.color.evara_ivory_dim), false, 6);

        LinearLayout switchRow = new LinearLayout(this);
        switchRow.setOrientation(LinearLayout.HORIZONTAL);
        switchRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView switchLabel = styledText("Enable Evara Drift", 12f, color(R.color.evara_ivory), true);
        switchRow.addView(switchLabel, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));
        SwitchCompat sw = new SwitchCompat(this);
        sw.setThumbDrawable(ContextCompat.getDrawable(this, R.drawable.bg_v3_switch_thumb));
        sw.setTrackDrawable(ContextCompat.getDrawable(this, R.drawable.bg_v3_switch_track));
        sw.setChecked(enabled);
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> setDriftEnabled(isChecked));
        switchRow.addView(sw, new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
        LinearLayout.LayoutParams swlp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        swlp.topMargin = dp(12);
        card.addView(switchRow, swlp);
        mList.addView(card);

        LinearLayout facts = newCard();
        addText(facts, "STATUS", 9.5f, color(R.color.evara_muted), true, 0);
        addFact(facts, "Drift switch", enabled ? "On" : "Off");
        addFact(facts, "Motion sensor", hasSensor ? "Rotation / accelerometer available"
                : "Not available on this device");
        addFact(facts, "Launcher animations", motion ? "On"
                : "Off — Drift stays paused while animations are off");
        addFact(facts, "Where it applies", "Home and the launcher backdrop");
        addFact(facts, "Behaviour", "Backdrop drifts up to ±1.8% against tilt and snaps back when the launcher pauses");
        if (!hasSensor) {
            addText(facts, "This device reports no motion sensor, so Drift cannot move the backdrop here.",
                    10.5f, color(R.color.evara_warning), true, 8);
        } else if (!motion) {
            addText(facts, "Turn launcher animations back on in Settings → General to let Drift move the backdrop.",
                    10.5f, color(R.color.evara_warning), true, 8);
        }
        mList.addView(facts);

        setStatus(active ? "On  ·  tilt your device to feel the backdrop drift"
                : enabled ? (motion ? "On  ·  waiting for a motion sensor"
                : "On  ·  paused because launcher animations are off")
                : "Off  ·  no motion sensors are read");
    }

    private void addFact(LinearLayout parent, String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        rlp.topMargin = dp(8);
        TextView l = styledText(label, 10.5f, color(R.color.evara_muted), false);
        row.addView(l, new LinearLayout.LayoutParams(dp(112), WRAP_CONTENT));
        TextView v = styledText(value, 11f, color(R.color.evara_ivory_dim), true);
        v.setGravity(Gravity.END);
        row.addView(v, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));
        parent.addView(row, rlp);
    }

    // ─────────────────────────────── black box ───────────────────────────────

    private void buildBlackBox() {
        setActions("Clear All", () -> confirm("Clear all Black Box reports?",
                        "This permanently deletes every captured crash report. Flight Log entries stay.",
                        "Clear All", () -> {
                            BlackBoxStore.clear(this);
                            selectTab(TAB_BLACKBOX);
                        }),
                null, null);

        List<JSONObject> reports = BlackBoxStore.list(this);
        if (reports.isEmpty()) {
            addEmpty("No black box captures",
                    "When Minecraft crashes or exits abnormally, Evara captures the log tail, device and GPU details and a suggested cause here. Copy or share the full report when asking for help.");
            setStatus("No captured crash reports");
            return;
        }
        setStatus(reports.size() + (reports.size() == 1 ? " captured report" : " captured reports")
                + "  ·  newest first");

        for (final JSONObject report : reports) {
            final String id = report.optString("id", "");
            final boolean expanded = mExpandedReports.contains(id);
            JSONObject analysis = report.optJSONObject("analysis");
            String heading = analysis != null ? analysis.optString("title", "Crash report") : "Crash report";

            LinearLayout card = newCard();
            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            TextView title = styledText(heading, 13f, color(R.color.evara_ivory), true);
            head.addView(title, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f));
            TextView tc = chip("CRASH", R.drawable.bg_au_chip_neutral, color(R.color.evara_danger));
            withStartMargin(tc, 6);
            head.addView(tc);
            card.addView(head);

            String pn = report.optString("profileName", "");
            if (pn.isEmpty()) pn = report.optString("profileKey", "Instance");
            addText(card, pn + "  ·  " + FlightLogStore.formatTime(report.optLong("timestamp", 0L))
                            + "  ·  exit " + report.optInt("exitCode", -1),
                    10f, color(R.color.evara_muted), false, 4);

            final TextView summary = addText(card, BlackBoxStore.summarise(report), 10.5f,
                    color(R.color.evara_ivory_dim), false, 7);
            summary.setLineSpacing(dp(2), 1f);
            summary.setMaxLines(expanded ? 60 : 4);
            summary.setEllipsize(TextUtils.TruncateAt.END);

            final TextView jsonView = styledText("", 8.5f, color(R.color.evara_ivory_dim), false);
            jsonView.setTypeface(Typeface.MONOSPACE);
            jsonView.setLineSpacing(dp(1.5f), 1f);
            jsonView.setBackgroundResource(R.drawable.bg_au_row);
            jsonView.setPadding(dp(10), dp(9), dp(10), dp(9));
            jsonView.setTextIsSelectable(true);
            jsonView.setVisibility(expanded ? View.VISIBLE : View.GONE);
            if (expanded) jsonView.setText(BlackBoxStore.buildFullReport(this, report));
            LinearLayout.LayoutParams jlp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
            jlp.topMargin = dp(8);
            card.addView(jsonView, jlp);

            summary.setOnClickListener(v -> {
                boolean now = !mExpandedReports.contains(id);
                if (now) mExpandedReports.add(id);
                else mExpandedReports.remove(id);
                summary.setMaxLines(now ? 60 : 4);
                if (now) {
                    jsonView.setText(BlackBoxStore.buildFullReport(V3HubActivity.this, report));
                    jsonView.setVisibility(View.VISIBLE);
                } else {
                    jsonView.setVisibility(View.GONE);
                }
            });

            addText(card, "Tap the summary to " + (expanded ? "collapse" : "expand") + " the full report JSON",
                    9.5f, color(R.color.evara_muted), false, 4);

            addButtons(card,
                    smallButton("Copy Report", true, false, () -> copyReport(report)),
                    smallButton("Share", false, false, () -> shareReport(report)),
                    smallButton("Delete", false, true, () -> confirm("Delete Black Box report?",
                            "This removes the captured crash report permanently.",
                            "Delete", () -> {
                                BlackBoxStore.delete(V3HubActivity.this, id);
                                mExpandedReports.remove(id);
                                selectTab(TAB_BLACKBOX);
                            })));
            mList.addView(card);
        }
    }

    private void copyReport(JSONObject report) {
        try {
            String full = BlackBoxStore.buildFullReport(this, report);
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Evara Black Box report", full));
            toast("Full report copied to clipboard");
        } catch (Throwable t) {
            toast("Could not copy report");
        }
    }

    private void shareReport(JSONObject report) {
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_SUBJECT, "Evara Black Box report");
            send.putExtra(Intent.EXTRA_TEXT, BlackBoxStore.shareText(report));
            startActivity(Intent.createChooser(send, "Share Black Box report"));
        } catch (Throwable t) {
            toast("No app can share this report");
        }
    }

    // ─────────────────────────────── launching ───────────────────────────────

    private void launchProfile(String key, @Nullable ContinuityStore.Target target) {
        if (TextUtils.isEmpty(key)) {
            toast("Instance not found");
            return;
        }
        if (peekProfile(key) == null) {
            toast("Instance not found");
            return;
        }
        try {
            LauncherPreferences.DEFAULT_PREF.edit()
                    .putString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, key)
                    .apply();
        } catch (Throwable ignored) {}
        try {
            if (target != null) {
                target.profileKey = key;
                ContinuityStore.setPending(this, target);
            } else {
                ContinuityStore.clearPending(this);
            }
        } catch (Throwable ignored) {}
        Intent intent = new Intent(this, MainActivity.class);
        intent.putExtra(MainActivity.EXTRA_PROFILE_KEY, key);
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            startActivity(intent);
        } catch (Throwable t) {
            toast("Could not start launch");
        }
    }

    // ─────────────────────────────── profile helpers ───────────────────────────────

    private String readCurrentProfileKey() {
        try {
            String key = LauncherPreferences.DEFAULT_PREF.getString(
                    LauncherPreferences.PREF_KEY_CURRENT_PROFILE, "default");
            return TextUtils.isEmpty(key) ? "default" : key;
        } catch (Throwable t) {
            try {
                String key = getSharedPreferences("cslauncher_settings", Context.MODE_PRIVATE)
                        .getString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, "default");
                return TextUtils.isEmpty(key) ? "default" : key;
            } catch (Throwable ignored) {
                return "default";
            }
        }
    }

    private List<Map.Entry<String, MinecraftProfile>> orderedProfiles() {
        List<Map.Entry<String, MinecraftProfile>> out = new ArrayList<>();
        try {
            LauncherProfiles.load();
            List<Map.Entry<String, MinecraftProfile>> entries = LauncherProfiles.getOrderedEntries();
            if (entries != null) {
                for (Map.Entry<String, MinecraftProfile> e : entries) {
                    if (e == null || e.getKey() == null || e.getKey().isEmpty() || e.getValue() == null) continue;
                    out.add(e);
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }

    @Nullable
    private MinecraftProfile peekProfile(String key) {
        if (TextUtils.isEmpty(key)) return null;
        try {
            if (LauncherProfiles.mainProfileJson == null
                    || LauncherProfiles.mainProfileJson.profiles == null) {
                LauncherProfiles.load();
            }
            if (LauncherProfiles.mainProfileJson != null
                    && LauncherProfiles.mainProfileJson.profiles != null) {
                return LauncherProfiles.mainProfileJson.profiles.get(key);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private void ensureSelectedProfileValid() {
        if (peekProfile(mSelectedProfileKey) != null) return;
        List<Map.Entry<String, MinecraftProfile>> entries = orderedProfiles();
        if (!entries.isEmpty()) {
            mSelectedProfileKey = entries.get(0).getKey();
        }
    }

    private static String displayName(@Nullable MinecraftProfile profile, String key) {
        if (profile != null && profile.name != null && !profile.name.trim().isEmpty()) {
            return profile.name.trim();
        }
        return key;
    }

    private String profileShortName(String key) {
        MinecraftProfile p = peekProfile(key);
        return displayName(p, key);
    }

    private static String versionLabel(@Nullable MinecraftProfile profile) {
        if (profile == null || profile.lastVersionId == null || profile.lastVersionId.isEmpty()) {
            return "No version";
        }
        return profile.lastVersionId;
    }

    private void pickProfileDialog() {
        final List<Map.Entry<String, MinecraftProfile>> entries = orderedProfiles();
        if (entries.isEmpty()) {
            toast("No instances found");
            return;
        }
        final String[] keys = new String[entries.size()];
        String[] names = new String[entries.size()];
        int checked = 0;
        for (int i = 0; i < entries.size(); i++) {
            keys[i] = entries.get(i).getKey();
            names[i] = displayName(entries.get(i).getValue(), keys[i]);
            if (keys[i].equals(mSelectedProfileKey)) checked = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("Choose instance")
                .setSingleChoiceItems(names, checked, (d, which) -> {
                    mSelectedProfileKey = keys[which];
                    d.dismiss();
                    if (TAB_SAVES.equals(mTab) || TAB_INTEGRITY.equals(mTab)) selectTab(mTab);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    // ─────────────────────────────── view helpers ───────────────────────────────

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private int color(int res) {
        return ContextCompat.getColor(this, res);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private void confirm(String title, String message, String positive, Runnable onYes) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(positive, (d, w) -> onYes.run())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private LinearLayout newCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_au_card);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        card.setLayoutParams(lp);
        return card;
    }

    private LinearLayout newRowCard() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackgroundResource(R.drawable.bg_au_row);
        row.setPadding(dp(11), dp(9), dp(11), dp(9));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        row.setLayoutParams(lp);
        return row;
    }

    private void addEmpty(String title, String body) {
        LinearLayout card = newCard();
        addTextTo(card, title, 13.5f, color(R.color.evara_ivory), true, 0);
        TextView b = addTextTo(card, body, 11f, color(R.color.evara_muted), false, dp(6));
        b.setLineSpacing(dp(2), 1f);
        mList.addView(card);
    }

    private void addSection(String label) {
        TextView tv = styledText(label, 9.5f, color(R.color.evara_muted), true);
        tv.setLetterSpacing(0.12f);
        tv.setAllCaps(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        lp.topMargin = dp(10);
        lp.bottomMargin = dp(6);
        lp.leftMargin = dp(4);
        mList.addView(tv, lp);
    }

    private TextView styledText(String text, float sp, int textColor, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(sp);
        tv.setTextColor(textColor);
        tv.setIncludeFontPadding(false);
        tv.setLineSpacing(dp(2), 1f);
        tv.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        return tv;
    }

    private TextView addText(LinearLayout parent, String text, float sp, int textColor,
                             boolean bold, float topDp) {
        TextView tv = styledText(text, sp, textColor, bold);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        parent.addView(tv, lp);
        return tv;
    }

    private TextView addTextTo(LinearLayout parent, String text, float sp, int textColor,
                               boolean bold, int topPx) {
        TextView tv = styledText(text, sp, textColor, bold);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        lp.topMargin = topPx;
        parent.addView(tv, lp);
        return tv;
    }

    private TextView chip(String label, int bgRes, int textColor) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(8f);
        tv.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        tv.setLetterSpacing(0.08f);
        tv.setTextColor(textColor);
        tv.setIncludeFontPadding(false);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setBackgroundResource(bgRes != 0 ? bgRes : R.drawable.bg_au_chip_neutral);
        tv.setPadding(dp(8), 0, dp(8), 0);
        tv.setLayoutParams(new LinearLayout.LayoutParams(WRAP_CONTENT, dp(20)));
        return tv;
    }

    private static void withStartMargin(View view, int marginDp) {
        ViewGroup.LayoutParams lp = view.getLayoutParams();
        if (lp instanceof ViewGroup.MarginLayoutParams) {
            ((ViewGroup.MarginLayoutParams) lp).setMarginStart(
                    (int) (marginDp * view.getResources().getDisplayMetrics().density + 0.5f));
        }
    }

    private TextView smallButton(String label, boolean primary, boolean danger, @Nullable Runnable onClick) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setTextSize(10f);
        b.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        b.setLetterSpacing(0.05f);
        b.setIncludeFontPadding(false);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setBackgroundResource(primary ? R.drawable.mvs_btn_primary : R.drawable.bg_au_ghost);
        b.setTextColor(primary ? Color.WHITE
                : color(danger ? R.color.evara_danger : R.color.evara_ivory));
        b.setPadding(dp(13), 0, dp(13), 0);
        b.setMinWidth(dp(62));
        b.setClickable(true);
        b.setFocusable(true);
        b.setLayoutParams(new LinearLayout.LayoutParams(WRAP_CONTENT, dp(32)));
        if (onClick != null) b.setOnClickListener(v -> onClick.run());
        UiMotion.pressFeedback(b);
        return b;
    }

    private void addButtons(LinearLayout card, TextView... buttons) {
        if (buttons == null || buttons.length == 0) return;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < buttons.length; i++) {
            TextView b = buttons[i];
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) b.getLayoutParams();
            if (i > 0) lp.setMarginStart(dp(6));
            row.addView(b, lp);
        }
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        rlp.topMargin = dp(10);
        card.addView(row, rlp);
    }
}
