package net.kdt.pojavlaunch.fragments;

import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;
import net.kdt.pojavlaunch.v3.IntegrityScanner;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * EVARA 3 home version strip.
 *
 * Interactions:
 *   tap card      → promote to primary (first in saved order)
 *   long-press    → drag to reorder (order persists; position 0 = primary)
 *   More tile     → real creation chooser (Normal / Client / Modpack)
 *
 * Full management (edit / delete / shortcut / folder / download resources /
 * favourite) lives on the Versions page, reached from "View All" or the dock.
 */
public class InstanceLibraryAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    private static final int TYPE_INSTANCE = 0;
    private static final int TYPE_CREATE = 1;
    private static final Pattern TRAILING_VERSION =
            Pattern.compile("(\\d+\\.\\d+(?:\\.\\d+)?)$");
    private static final Pattern LEADING_VERSION =
            Pattern.compile("^(\\d+\\.\\d+(?:\\.\\d+)?)");

    private final List<String> mProfileKeys;
    private final List<MinecraftProfile> mProfiles;
    private final Listener mListener;
    private OnStartDragListener mDragStartListener;
    /** Transient tutorial demo keys: rendered like real cards, never persisted. */
    private final Set<String> mDemoKeys = new HashSet<>();

    public interface Listener {
        void onPromote(String profileKey, MinecraftProfile profile);
        void onPlay(String profileKey, MinecraftProfile profile);
        void onMore(@NonNull View anchor, String profileKey, MinecraftProfile profile);
        void onCreateInstance();
        void onOrderChanged(List<String> orderedProfileKeys);
    }

    public interface OnStartDragListener {
        void onStartDrag(@NonNull RecyclerView.ViewHolder holder);
    }

    public InstanceLibraryAdapter(List<String> profileKeys, List<MinecraftProfile> profiles,
                                  @NonNull Listener listener) {
        mProfileKeys = new ArrayList<>(profileKeys);
        mProfiles = new ArrayList<>(profiles);
        mListener = listener;
        setHasStableIds(true);
    }

    public void setDragStartListener(OnStartDragListener l) {
        mDragStartListener = l;
    }

    /** Swaps the dataset in place (keeps the attached scroll/snap state). */
    public void updateData(List<String> profileKeys, List<MinecraftProfile> profiles) {
        mProfileKeys.clear();
        mProfileKeys.addAll(profileKeys);
        mProfiles.clear();
        mProfiles.addAll(profiles);
        notifyDataSetChanged();
    }

    @Override
    public int getItemViewType(int position) {
        return position == mProfileKeys.size() ? TYPE_CREATE : TYPE_INSTANCE;
    }

    @Override
    public long getItemId(int position) {
        if (position == mProfileKeys.size()) return Long.MIN_VALUE;
        return mProfileKeys.get(position).hashCode();
    }

    @Override
    public int getItemCount() {
        return mProfileKeys.size() + 1;   // + "More" tile
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == TYPE_CREATE) {
            return new CreateHolder((FrameLayout) inflater.inflate(
                    R.layout.item_library_create, parent, false));
        }
        return new InstanceHolder(inflater.inflate(R.layout.item_library_card, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder h, int position) {
        if (h instanceof CreateHolder) {
            FrameLayout root = ((CreateHolder) h).root;
            root.setContentDescription("More creation options");
            root.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                mListener.onCreateInstance();
            });
            return;
        }
        InstanceHolder holder = (InstanceHolder) h;
        if (position >= mProfileKeys.size()) return;
        final String key = mProfileKeys.get(position);
        final MinecraftProfile profile = mProfiles.get(position);

        String version = profile.lastVersionId == null ? "" : profile.lastVersionId;
        holder.name.setText(compactVersion(version));
        String loader = loaderName(version);
        holder.meta.setText(loader != null ? loader : "Vanilla");
        holder.root.setSelected(position == 0);
        holder.icon.setImageResource(R.drawable.ic_v3_grass_block);
        holder.icon.setImageTintList(null);
        String displayName = profile.name != null && !profile.name.trim().isEmpty()
                ? profile.name : compactVersion(version);
        holder.name.setContentDescription(displayName + (position == 0 ? ", primary instance" : ""));
        holder.root.setContentDescription("Select " + displayName + " as primary");

        final boolean isDemo = mDemoKeys.contains(key);
        if (holder.risk != null) {
            if (isDemo) {
                holder.risk.setVisibility(View.GONE);
            } else {
                JSONObject scan = IntegrityScanner.cached(holder.root.getContext(), key);
                int level = IntegrityScanner.riskLevel(scan);
                if (level <= 0) {
                    holder.risk.setVisibility(View.GONE);
                } else {
                    holder.risk.setVisibility(View.VISIBLE);
                    holder.risk.setBackgroundResource(level >= 2
                            ? R.drawable.bg_v3_risk_dot_high : R.drawable.bg_v3_risk_dot_warn);
                    holder.risk.setContentDescription(level >= 2
                            ? "Integrity Radar: high risk conflicts found"
                            : "Integrity Radar: conflicts need a check");
                }
            }
        }
        if (isDemo) {
            holder.root.setOnClickListener(v -> { /* inert demo card */ });
            holder.root.setOnLongClickListener(v -> {
                if (mDragStartListener == null) return false;
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                mDragStartListener.onStartDrag(holder);
                return true;
            });
            return;
        }
        holder.root.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            mListener.onPromote(key, profile);
        });
        holder.root.setOnLongClickListener(v -> {
            if (mDragStartListener == null) return false;
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            mDragStartListener.onStartDrag(holder);
            return true;
        });
    }

    // ── Reorder (same favorite-group rule as the profile order manager) ─────

    public boolean isSameFavoriteGroup(int from, int to) {
        return from >= 0 && to >= 0 && from < mProfileKeys.size() && to < mProfileKeys.size()
                && mProfiles.get(from).favorite == mProfiles.get(to).favorite;
    }

    public boolean moveItem(int from, int to) {
        if (!isSameFavoriteGroup(from, to) || from == to) return false;
        if (from < to) {
            for (int i = from; i < to; i++) {
                Collections.swap(mProfiles, i, i + 1);
                Collections.swap(mProfileKeys, i, i + 1);
            }
        } else {
            for (int i = from; i > to; i--) {
                Collections.swap(mProfiles, i, i - 1);
                Collections.swap(mProfileKeys, i, i - 1);
            }
        }
        notifyItemMoved(from, to);
        return true;
    }

    public List<String> getOrderedProfileKeys() {
        if (mDemoKeys.isEmpty()) return new ArrayList<>(mProfileKeys);
        List<String> out = new ArrayList<>(mProfileKeys.size());
        for (String key : mProfileKeys) {
            if (!mDemoKeys.contains(key)) out.add(key);
        }
        return out;
    }

    public void dispatchOrderChanged() {
        List<String> ordered = getOrderedProfileKeys();
        if (ordered.isEmpty() && !mDemoKeys.isEmpty()) return;
        mListener.onOrderChanged(ordered);
    }

    // ── Transient tutorial demo items (in-memory only) ─────────────────────

    public void insertDemoItem(@NonNull String key, @NonNull MinecraftProfile profile, int position) {
        if (mDemoKeys.contains(key)) return;
        position = Math.max(0, Math.min(position, mProfileKeys.size()));
        mProfileKeys.add(position, key);
        mProfiles.add(position, profile);
        mDemoKeys.add(key);
        notifyItemInserted(position);
    }

    public void removeDemoItems() {
        if (mDemoKeys.isEmpty()) return;
        for (int i = mProfileKeys.size() - 1; i >= 0; i--) {
            if (mDemoKeys.contains(mProfileKeys.get(i))) {
                mProfileKeys.remove(i);
                mProfiles.remove(i);
                notifyItemRemoved(i);
            }
        }
        mDemoKeys.clear();
    }

    public void removeDemoItem(@NonNull String key) {
        int idx = mProfileKeys.indexOf(key);
        if (idx < 0 || !mDemoKeys.contains(key)) return;
        mProfileKeys.remove(idx);
        mProfiles.remove(idx);
        mDemoKeys.remove(key);
        notifyItemRemoved(idx);
    }

    public boolean isDemoKey(@NonNull String key) { return mDemoKeys.contains(key); }
    public boolean hasDemoItems() { return !mDemoKeys.isEmpty(); }
    public int indexOfKey(@NonNull String key) { return mProfileKeys.indexOf(key); }
    /** Count of REAL profiles (demo items excluded). */
    public int getRealCount() { return mProfileKeys.size() - mDemoKeys.size(); }

    // ── View holders ────────────────────────────────────────────────────────

    static class InstanceHolder extends RecyclerView.ViewHolder {
        final View root;
        final ImageView icon;
        final TextView name, meta;
        final View risk;

        InstanceHolder(@NonNull View v) {
            super(v);
            root = v;
            icon = v.findViewById(R.id.lib_card_icon);
            name = v.findViewById(R.id.lib_card_name);
            meta = v.findViewById(R.id.lib_card_meta);
            risk = v.findViewById(R.id.lib_risk_badge);
        }
    }

    static class CreateHolder extends RecyclerView.ViewHolder {
        final FrameLayout root;
        CreateHolder(@NonNull FrameLayout v) {
            super(v);
            root = v;
        }
    }

    // ── Helpers (same detection as everywhere in the launcher) ──────────────

    /** Compact release version for the small home card. */
    static String compactVersion(String raw) {
        if (raw == null || raw.isEmpty()) return "—";
        String trimmed = raw.trim();
        try {
            Matcher lead = LEADING_VERSION.matcher(trimmed);
            if (lead.find()) return lead.group(1);
            Matcher trail = TRAILING_VERSION.matcher(trimmed);
            if (trail.find()) return trail.group(1);
        } catch (Throwable ignored) {}
        return trimmed;
    }

    private static String loaderName(String versionId) {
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
