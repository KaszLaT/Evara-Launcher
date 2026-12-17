package net.kdt.pojavlaunch.v3;

import android.content.Context;

import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Evara Integrity Radar: static, offline inspection of a profile's mods folder.
 * The result is cached per profile and only rescanned when the mods fingerprint changes.
 */
public final class IntegrityScanner {
    private static final String DIR = "integrity";
    private static final int MAX_META_BYTES = 512 * 1024;
    private static final Map<String, JSONObject> MEM_CACHE = new HashMap<>();

    private static final Pattern MC_VERSION = Pattern.compile("(?<![\\d.])(1\\.\\d{1,2}(?:\\.\\d{1,2})?)(?![\\d.])");
    private static final Pattern TOML_STRING = Pattern.compile("^([A-Za-z0-9_.-]+)\\s*=\\s*[\"']([^\"']*)[\"']");
    private static final Pattern TOML_BOOL = Pattern.compile("^([A-Za-z0-9_.-]+)\\s*=\\s*(true|false)");
    private static final Pattern TOML_SECTION = Pattern.compile("^\\[\\[?\\s*([^\\]]+?)\\s*\\]\\]?$");

    private IntegrityScanner() {}

    private static File cacheFile(Context ctx, String profileKey) {
        return V3Store.file(ctx, DIR, V3Store.sanitize(profileKey) + ".json");
    }

    private static final class ModMeta {
        String file;
        String id = "";
        String name = "";
        String version = "";
        String environment = "*";
        String kind = "unknown"; // fabric/quilt/forge/neoforge/legacy
        boolean serverOnly = false;
        boolean clientOnly = false;
        final Map<String, String> depends = new LinkedHashMap<>();
        final Set<String> provides = new HashSet<>();

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("file", file == null ? "" : file);
                o.put("id", id == null ? "" : id);
                o.put("name", name == null ? "" : name);
                o.put("version", version == null ? "" : version);
                o.put("environment", environment == null ? "*" : environment);
                o.put("kind", kind == null ? "" : kind);
            } catch (Exception ignored) {}
            return o;
        }
    }

    public static JSONObject scanIfNeeded(Context ctx, String profileKey, @Nullable MinecraftProfile profile,
                                          @Nullable String versionId) {
        if (ctx == null) return new JSONObject();
        String safeKey = V3Store.sanitize(profileKey);
        File gameDir = null;
        try {
            if (profile != null) gameDir = profile.resolveGameDir();
        } catch (Throwable ignored) {}
        String effectiveVersion = versionId != null && !versionId.isEmpty()
                ? versionId : (profile != null && profile.lastVersionId != null ? profile.lastVersionId : "");
        if (gameDir == null || !gameDir.isDirectory()) {
            JSONObject empty = new JSONObject();
            try {
                empty.put("profileKey", safeKey);
                empty.put("versionId", effectiveVersion);
                empty.put("scannedAt", System.currentTimeMillis());
                empty.put("modCount", 0);
                empty.put("issues", new JSONArray());
                empty.put("mods", new JSONArray());
                empty.put("disabled", new JSONArray());
                empty.put("fingerprint", "");
            } catch (Exception ignored) {}
            return empty;
        }
        String fp = fingerprint(gameDir, effectiveVersion);
        synchronized (MEM_CACHE) {
            JSONObject mem = MEM_CACHE.get(safeKey);
            if (mem != null && fp.equals(mem.optString("fingerprint", ""))) return mem;
        }
        JSONObject cached = V3Store.readJson(cacheFile(ctx, safeKey));
        if (cached.length() > 0 && fp.equals(cached.optString("fingerprint", ""))) {
            synchronized (MEM_CACHE) { MEM_CACHE.put(safeKey, cached); }
            return cached;
        }
        JSONObject fresh = scan(ctx, safeKey, gameDir, effectiveVersion);
        V3Store.writeJson(cacheFile(ctx, safeKey), fresh);
        synchronized (MEM_CACHE) { MEM_CACHE.put(safeKey, fresh); }
        return fresh;
    }

    /** Cached result only (memory or disk). Never performs a scan on the caller thread. */
    @Nullable
    public static JSONObject cached(Context ctx, String profileKey) {
        if (ctx == null || profileKey == null) return null;
        String safeKey = V3Store.sanitize(profileKey);
        synchronized (MEM_CACHE) {
            JSONObject mem = MEM_CACHE.get(safeKey);
            if (mem != null) return mem;
        }
        JSONObject disk = V3Store.readJson(cacheFile(ctx, safeKey));
        if (disk.length() == 0) return null;
        synchronized (MEM_CACHE) { MEM_CACHE.put(safeKey, disk); }
        return disk;
    }

    public static void invalidate(Context ctx, String profileKey) {
        if (ctx == null || profileKey == null) return;
        String safeKey = V3Store.sanitize(profileKey);
        synchronized (MEM_CACHE) { MEM_CACHE.remove(safeKey); }
        //noinspection ResultOfMethodCallIgnored
        cacheFile(ctx, safeKey).delete();
    }

    public static String fingerprint(File gameDir, String versionId) {
        StringBuilder sb = new StringBuilder(versionId == null ? "" : versionId).append('\n');
        File modsDir = new File(gameDir, "mods");
        File[] files = modsDir.listFiles(f -> f.isFile() && isModFile(f.getName()));
        if (files != null) {
            List<File> sorted = new ArrayList<>();
            Collections.addAll(sorted, files);
            Collections.sort(sorted, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
            for (File f : sorted) {
                sb.append(f.getName()).append(':').append(f.length()).append(':')
                        .append(f.lastModified()).append('\n');
            }
        }
        return sha256(sb.toString());
    }

    private static boolean isModFile(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".jar") || n.endsWith(".jar.disabled");
    }

    private static String sha256(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(String.format(Locale.US, "%02x", x & 0xff));
            return b.toString();
        } catch (Throwable t) {
            return Integer.toHexString(text.hashCode());
        }
    }

    private static JSONObject scan(Context ctx, String safeKey, File gameDir, String versionId) {
        JSONObject result = new JSONObject();
        JSONArray issues = new JSONArray();
        JSONArray modsJson = new JSONArray();
        JSONArray disabledJson = new JSONArray();
        List<ModMeta> mods = new ArrayList<>();
        try {
            // Keep previous cache so issues can reference the scanned mods.
            File modsDir = new File(gameDir, "mods");
            File[] files = modsDir.listFiles();
            if (files != null) {
                List<File> sorted = new ArrayList<>();
                for (File f : files) if (f.isFile() && isModFile(f.getName())) sorted.add(f);
                Collections.sort(sorted, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
                for (File f : sorted) {
                    String lower = f.getName().toLowerCase(Locale.ROOT);
                    if (lower.endsWith(".jar.disabled")) {
                        disabledJson.put(f.getName());
                        continue;
                    }
                    ModMeta m = readMeta(f);
                    mods.add(m);
                }
            }

            String targetMc = extractMcVersion(versionId);
            String targetLoader = extractLoader(versionId);

            // 1. Duplicate IDs
            Map<String, List<ModMeta>> byId = new LinkedHashMap<>();
            for (ModMeta m : mods) {
                if (m.id != null && !m.id.isEmpty()) {
                    String key = m.id.toLowerCase(Locale.ROOT);
                    List<ModMeta> list = byId.get(key);
                    if (list == null) byId.put(key, list = new ArrayList<>());
                    list.add(m);
                }
            }
            for (Map.Entry<String, List<ModMeta>> e : byId.entrySet()) {
                if (e.getValue().size() > 1) {
                    StringBuilder filesJoined = new StringBuilder();
                    StringBuilder names = new StringBuilder();
                    for (int i = 0; i < e.getValue().size(); i++) {
                        ModMeta m = e.getValue().get(i);
                        if (i > 0) { filesJoined.append(", "); names.append(", "); }
                        filesJoined.append(m.file);
                        names.append(m.name == null || m.name.isEmpty() ? m.file : m.name);
                    }
                    issues.put(issue("duplicate", "high", e.getKey(), names.toString(), filesJoined.toString(),
                            "Duplicate mod ID '" + e.getKey() + "' is provided by " + e.getValue().size()
                                    + " jars. Disable all but one copy."));
                }
            }

            // Provider ids used for dependency checks.
            Set<String> provided = new HashSet<>();
            for (ModMeta m : mods) {
                if (m.id != null && !m.id.isEmpty()) {
                    provided.add(m.id.toLowerCase(Locale.ROOT));
                    if ("fabric-api".equalsIgnoreCase(m.id)) {
                        provided.add("fabric");
                        provided.add("fabric-api");
                    }
                }
                for (String p : m.provides) if (p != null && !p.isEmpty()) provided.add(p.toLowerCase(Locale.ROOT));
            }

            // 2. Per-mod checks
            for (ModMeta m : mods) {
                // Loader mismatch
                if (isLoaderMismatch(m.kind, targetLoader)) {
                    issues.put(issue("loader", "high", m.id, displayName(m), m.file,
                            "This is a " + loaderLabel(m.kind) + " mod, but the instance is "
                                    + loaderLabel(targetLoader) + ". Use a " + loaderLabel(targetLoader)
                                    + " build or switch the instance loader."));
                }

                // Minecraft version range
                String mcRange = null;
                for (Map.Entry<String, String> d : m.depends.entrySet()) {
                    if ("minecraft".equalsIgnoreCase(d.getKey())) { mcRange = d.getValue(); break; }
                }
                if (mcRange != null && !mcRange.trim().isEmpty() && targetMc != null) {
                    if (!versionSatisfies(mcRange, targetMc)) {
                        issues.put(issue("version", "high", m.id, displayName(m), m.file,
                                "Requires Minecraft " + mcRange + " but this instance is Minecraft " + targetMc + "."));
                    }
                }

                // Server-only / client-only metadata on the client
                if (m.serverOnly || "server".equalsIgnoreCase(m.environment)
                        || "dedicated_server".equalsIgnoreCase(m.environment)) {
                    issues.put(issue("side", "medium", m.id, displayName(m), m.file,
                            "This mod is marked server-only but is installed in the client's mods folder."));
                } else if ("client".equalsIgnoreCase(m.environment) && m.kind.equals("fabric")) {
                    // Client-only Fabric mods are valid on a client. No issue.
                }

                // Missing required dependencies
                for (Map.Entry<String, String> d : m.depends.entrySet()) {
                    String depId = d.getKey() == null ? "" : d.getKey().toLowerCase(Locale.ROOT);
                    if (depId.isEmpty() || isBuiltInDependency(depId)) continue;
                    if (depId.equalsIgnoreCase(m.id)) continue;
                    if (!provided.contains(depId)) {
                        // Be forgiving about common alias families.
                        if (depId.equals("fabric") && provided.contains("fabric-api")) continue;
                        if (depId.equals("fabric-api") && provided.contains("fabric")) continue;
                        String range = d.getValue();
                        String suffix = range == null || range.isEmpty() ? "" : " (" + range + ")";
                        issues.put(issue("dependency", "medium", m.id, displayName(m), m.file,
                                "Missing required dependency: " + d.getKey() + suffix
                                        + ". Install it for " + (targetMc == null ? "this Minecraft version" : "Minecraft " + targetMc) + "."));
                    }
                }
            }

            // 3. Unverified jars (no recognized metadata)
            for (ModMeta m : mods) {
                if ("unknown".equals(m.kind) || m.id == null || m.id.isEmpty()) {
                    issues.put(issue("unverified", "low", "", m.file, m.file,
                            "No supported mod metadata was found in this jar. It may be a legacy mod, a resource pack, or a broken download."));
                }
            }

            result.put("profileKey", safeKey);
            result.put("versionId", versionId == null ? "" : versionId);
            result.put("targetMc", targetMc == null ? "" : targetMc);
            result.put("targetLoader", targetLoader == null ? "" : targetLoader);
            result.put("scannedAt", System.currentTimeMillis());
        } catch (Throwable t) {
            try { result.put("error", String.valueOf(t.getMessage())); } catch (Exception ignored) {}
        }
        try {
            JSONArray arr = new JSONArray();
            for (ModMeta m : mods) arr.put(m.toJson());
            result.put("modCount", mods.size());
            result.put("disabledCount", disabledJson.length());
            result.put("mods", arr);
            result.put("disabled", disabledJson);
            result.put("issues", issues);
            result.put("fingerprint", fingerprint(gameDir, versionId));
        } catch (Exception ignored) {}
        return result;
    }

    private static JSONObject issue(String type, String severity, String modId, String modName,
                                    String file, String detail) {
        JSONObject o = new JSONObject();
        try {
            o.put("type", type);
            o.put("severity", severity);
            o.put("modId", modId == null ? "" : modId);
            o.put("modName", modName == null ? "" : modName);
            o.put("file", file == null ? "" : file);
            o.put("detail", detail == null ? "" : detail);
        } catch (Exception ignored) {}
        return o;
    }

    private static String displayName(ModMeta m) {
        return m.name == null || m.name.isEmpty() ? (m.id == null || m.id.isEmpty() ? m.file : m.id) : m.name;
    }

    // ── metadata readers ────────────────────────────────────────────────

    private static ModMeta readMeta(File jarFile) {
        ModMeta m = new ModMeta();
        m.file = jarFile.getName();
        m.name = jarFile.getName().replaceFirst("(?i)\\.jar$", "");
        try (ZipFile zip = new ZipFile(jarFile)) {
            ZipEntry fabric = zip.getEntry("fabric.mod.json");
            if (fabric != null) {
                if (readFabric(zip, fabric, m)) return m;
            }
            ZipEntry quilt = zip.getEntry("quilt.mod.json");
            if (quilt != null) {
                if (readQuilt(zip, quilt, m)) return m;
            }
            ZipEntry neo = zip.getEntry("META-INF/neoforge.mods.toml");
            ZipEntry forge = zip.getEntry("META-INF/mods.toml");
            ZipEntry toml = neo != null ? neo : forge;
            if (toml != null) {
                if (readToml(zip, toml, m, toml == neo ? "neoforge" : "forge")) return m;
            }
            ZipEntry legacy = zip.getEntry("mcmod.info");
            if (legacy != null) {
                if (readMcmodInfo(zip, legacy, m)) return m;
            }
        } catch (Throwable ignored) {}
        return m;
    }

    private static String readEntry(ZipFile zip, ZipEntry e) throws Exception {
        try (InputStream in = zip.getInputStream(e)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > MAX_META_BYTES) break;
            }
            String s = new String(bos.toByteArray(), StandardCharsets.UTF_8);
            if (s.startsWith("\uFEFF")) s = s.substring(1);
            return s;
        }
    }

    private static boolean readFabric(ZipFile zip, ZipEntry entry, ModMeta m) {
        try {
            JSONObject root = new JSONObject(readEntry(zip, entry));
            m.kind = "fabric";
            m.id = root.optString("id", "");
            m.name = root.optString("name", m.name);
            m.version = root.optString("version", "");
            m.environment = root.optString("environment", "*");
            m.serverOnly = "server".equalsIgnoreCase(m.environment);
            m.clientOnly = "client".equalsIgnoreCase(m.environment);
            JSONArray provides = root.optJSONArray("provides");
            if (provides != null) for (int i = 0; i < provides.length(); i++) m.provides.add(provides.optString(i, ""));
            JSONObject depends = root.optJSONObject("depends");
            if (depends != null) {
                Iterator<String> it = depends.keys();
                while (it.hasNext()) {
                    String key = it.next();
                    String range = rangeText(depends.opt(key));
                    m.depends.put(key, range);
                }
            }
            return !m.id.isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean readQuilt(ZipFile zip, ZipEntry entry, ModMeta m) {
        try {
            JSONObject root = new JSONObject(readEntry(zip, entry));
            JSONObject loader = root.optJSONObject("quilt_loader");
            if (loader == null) return false;
            m.kind = "quilt";
            m.id = loader.optString("id", "");
            m.version = loader.optString("version", "");
            JSONObject meta = loader.optJSONObject("metadata");
            if (meta != null) m.name = meta.optString("name", m.name);
            JSONArray provides = loader.optJSONArray("provides");
            if (provides != null) for (int i = 0; i < provides.length(); i++) m.provides.add(provides.optString(i, ""));
            JSONArray deps = loader.optJSONArray("depends");
            if (deps != null) {
                for (int i = 0; i < deps.length(); i++) {
                    JSONObject d = deps.optJSONObject(i);
                    if (d == null) {
                        String raw = deps.optString(i, "");
                        if (!raw.isEmpty()) m.depends.put(raw, "");
                        continue;
                    }
                    if (d.optBoolean("optional", false)) continue;
                    String id = d.optString("id", "");
                    if (id.isEmpty()) continue;
                    m.depends.put(id, rangeText(d.opt("versions")));
                }
            }
            JSONObject minecraft = loader.optJSONObject("minecraft");
            if (minecraft != null && minecraft.has("environment")) {
                m.environment = minecraft.optString("environment", "*");
            }
            return !m.id.isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean readToml(ZipFile zip, ZipEntry entry, ModMeta m, String kind) {
        try {
            String text = readEntry(zip, entry);
            m.kind = kind;
            String section = "";
            String depId = null, depRange = "";
            boolean depMandatory = true;
            for (String rawLine : text.split("\\r?\\n")) {
                String line = rawLine.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                Matcher sec = TOML_SECTION.matcher(line);
                if (sec.matches()) {
                    if (section.startsWith("dependencies.") && depId != null && depMandatory) {
                        m.depends.put(depId, depRange);
                    }
                    depId = null; depRange = ""; depMandatory = true;
                    section = sec.group(1).trim().toLowerCase(Locale.ROOT);
                    continue;
                }
                if (section.startsWith("dependencies.")) {
                    Matcher ms = TOML_STRING.matcher(line);
                    if (ms.find()) {
                        String key = ms.group(1).toLowerCase(Locale.ROOT);
                        String val = ms.group(2);
                        if (key.equals("modid")) depId = val;
                        else if (key.equals("versionrange")) depRange = val;
                    } else {
                        Matcher mb = TOML_BOOL.matcher(line);
                        if (mb.find() && mb.group(1).equalsIgnoreCase("mandatory")) {
                            depMandatory = !"false".equalsIgnoreCase(mb.group(2));
                        }
                    }
                    continue;
                }
                Matcher s = TOML_STRING.matcher(line);
                if (s.find()) {
                    String key = s.group(1).toLowerCase(Locale.ROOT);
                    String val = s.group(2);
                    if (key.equals("modid") && m.id.isEmpty()) m.id = val;
                    else if (key.equals("displayname") && (m.name == null || m.name.equals(m.file))) m.name = val;
                    else if (key.equals("version") && m.version.isEmpty()) m.version = val;
                } else {
                    Matcher b = TOML_BOOL.matcher(line);
                    if (b.find()) {
                        String key = b.group(1).toLowerCase(Locale.ROOT);
                        boolean val = "true".equalsIgnoreCase(b.group(2));
                        if (key.equals("serversideonly")) m.serverOnly = val;
                        else if (key.equals("clientsideonly")) m.clientOnly = val;
                    }
                }
            }
            if (section.startsWith("dependencies.") && depId != null && depMandatory) {
                m.depends.put(depId, depRange);
            }
            // A dependencies block may reference the same mod; remove self-dependency.
            if (m.id != null && !m.id.isEmpty()) m.depends.remove(m.id);
            return m.id != null && !m.id.isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean readMcmodInfo(ZipFile zip, ZipEntry entry, ModMeta m) {
        try {
            String raw = readEntry(zip, entry).trim();
            if (raw.isEmpty()) return false;
            JSONArray arr;
            if (raw.startsWith("[")) {
                arr = new JSONArray(raw);
            } else {
                JSONObject root = new JSONObject(raw);
                arr = root.optJSONArray("modList");
                if (arr == null) arr = root.optJSONArray("modlist");
            }
            if (arr == null || arr.length() == 0) return false;
            JSONObject first = arr.optJSONObject(0);
            if (first == null) return false;
            m.kind = "legacy";
            m.id = first.optString("modid", first.optString("modId", ""));
            m.name = first.optString("name", m.name);
            m.version = first.optString("version", "");
            m.serverOnly = first.optBoolean("serverSideOnly", false);
            m.clientOnly = first.optBoolean("clientSideOnly", false);
            String mc = first.optString("mcversion", first.optString("mcVersion", ""));
            if (!mc.isEmpty()) m.depends.put("minecraft", mc);
            JSONArray req = first.optJSONArray("requiredMods");
            if (req != null) {
                for (int i = 0; i < req.length(); i++) {
                    String dep = req.optString(i, "");
                    int at = dep.indexOf('@');
                    if (at >= 0) dep = dep.substring(0, at);
                    if (!dep.isEmpty()) m.depends.put(dep, "");
                }
            }
            return !m.id.isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    private static String rangeText(Object value) {
        if (value == null) return "";
        if (value instanceof JSONArray) {
            JSONArray arr = (JSONArray) value;
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < arr.length(); i++) {
                if (i > 0) b.append(" || ");
                b.append(arr.optString(i, ""));
            }
            return b.toString();
        }
        return String.valueOf(value);
    }

    // ── version / loader helpers ────────────────────────────────────────

    @Nullable
    public static String extractMcVersion(@Nullable String versionId) {
        if (versionId == null || versionId.isEmpty()) return null;
        Matcher m = MC_VERSION.matcher(versionId);
        if (m.find()) return m.group(1);
        Matcher any = Pattern.compile("(\\d+\\.\\d+(?:\\.\\d+)?)").matcher(versionId);
        return any.find() ? any.group(1) : null;
    }

    @Nullable
    public static String extractLoader(@Nullable String versionId) {
        if (versionId == null) return null;
        String v = versionId.toLowerCase(Locale.ROOT);
        if (v.contains("neoforge")) return "neoforge";
        if (v.contains("quilt")) return "quilt";
        if (v.contains("fabric")) return "fabric";
        if (v.contains("optifine")) return "optifine";
        if (v.contains("forge")) return "forge";
        return null;
    }

    private static boolean isLoaderMismatch(String modKind, @Nullable String targetLoader) {
        if (modKind == null || "unknown".equals(modKind) || "legacy".equals(modKind)) return false;
        if (targetLoader == null) return false;
        if ("fabric".equals(modKind) || "quilt".equals(modKind)) {
            if ("fabric".equals(targetLoader)) return "quilt".equals(modKind);
            if ("quilt".equals(targetLoader)) return false; // Quilt runs Fabric mods
            return !"optifine".equals(targetLoader);
        }
        if ("forge".equals(modKind)) {
            return "fabric".equals(targetLoader) || "quilt".equals(targetLoader);
        }
        if ("neoforge".equals(modKind)) {
            return "fabric".equals(targetLoader) || "quilt".equals(targetLoader)
                    || "forge".equals(targetLoader) || "optifine".equals(targetLoader);
        }
        return false;
    }

    private static String loaderLabel(String loader) {
        if (loader == null) return "this";
        switch (loader) {
            case "fabric": return "Fabric";
            case "quilt": return "Quilt";
            case "forge": return "Forge";
            case "neoforge": return "NeoForge";
            case "optifine": return "OptiFine";
            default: return loader;
        }
    }

    private static boolean isBuiltInDependency(String id) {
        String k = id.toLowerCase(Locale.ROOT);
        return k.equals("minecraft") || k.equals("java") || k.equals("fabricloader")
                || k.equals("fabric-loader") || k.equals("forge") || k.equals("neoforge")
                || k.equals("fml") || k.equals("quilt_loader") || k.equals("quilt-loader");
    }

    /** Small semver / Maven range matcher covering Fabric, Quilt and Forge syntax. */
    public static boolean versionSatisfies(@Nullable String rangeRaw, @Nullable String versionRaw) {
        if (rangeRaw == null || versionRaw == null) return true;
        String range = rangeRaw.trim();
        if (range.isEmpty() || range.equals("*")) return true;
        String[] orGroups = range.split("\\|\\|");
        for (String group : orGroups) {
            if (matchesAndGroup(group.trim(), versionRaw.trim())) return true;
        }
        return false;
    }

    private static boolean matchesAndGroup(String group, String version) {
        if (group.isEmpty() || group.equals("*")) return true;
        // Maven/Toml bracketed ranges: [1.20.1,1.21) or [1.20,1.21] or [1.20.1]
        Matcher bracket = Pattern.compile("([\\[(])\\s*([^\\])]*?)\\s*([\\])])").matcher(group);
        int lastEnd = 0;
        boolean hadBracket = false;
        while (bracket.find()) {
            hadBracket = true;
            String before = group.substring(lastEnd, bracket.start()).trim();
            if (!before.isEmpty() && !matchesTokens(before, version)) return false;
            String body = bracket.group(2);
            String open = bracket.group(1);
            String close = bracket.group(3);
            String[] parts = body.split(",", -1);
            if (parts.length == 1) {
                String exact = cleanupVersion(parts[0]);
                if (!exact.isEmpty() && compareVersions(version, exact) != 0) return false;
            } else {
                String low = cleanupVersion(parts[0]);
                String high = cleanupVersion(parts[1]);
                if (!low.isEmpty()) {
                    int c = compareVersions(version, low);
                    if ("[".equals(open) ? c < 0 : c <= 0) return false;
                }
                if (!high.isEmpty()) {
                    int c = compareVersions(version, high);
                    if ("]".equals(close) ? c > 0 : c >= 0) return false;
                }
            }
            lastEnd = bracket.end();
        }
        if (hadBracket) {
            String rest = group.substring(lastEnd).trim();
            return rest.isEmpty() || matchesTokens(rest, version);
        }
        return matchesTokens(group, version);
    }

    private static boolean matchesTokens(String tokens, String version) {
        // Insert spaces after comparators so ">=1.20 <1.21" and ">= 1.20" both split cleanly.
        String normalized = tokens.replaceAll("(>=|<=|>|<|=|~|\\^)\\s+", "$1")
                .replace(',', ' ').replaceAll("\\s+", " ").trim();
        if (normalized.isEmpty() || normalized.equals("*")) return true;
        String[] parts = normalized.split(" ");
        for (String raw : parts) {
            if (raw.isEmpty() || raw.equals("*")) continue;
            String token = raw.trim();
            String op = "";
            for (String candidate : new String[]{"<=", ">=", ">", "<", "=", "~", "^"}) {
                if (token.startsWith(candidate)) { op = candidate; token = token.substring(candidate.length()).trim(); break; }
            }
            if (token.isEmpty() || token.equals("*")) continue;
            if (token.toLowerCase(Locale.ROOT).endsWith(".x") || token.endsWith(".*")) {
                String prefix = token.substring(0, token.length() - 2);
                String[] pre = prefix.split("\\.");
                String[] ver = numericVersion(version);
                for (int i = 0; i < pre.length; i++) {
                    if (i >= ver.length || !pre[i].equals(ver[i])) return false;
                }
                continue;
            }
            String clean = cleanupVersion(token);
            if (clean.isEmpty()) continue;
            int cmp = compareVersions(version, clean);
            switch (op) {
                case ">=": if (cmp < 0) return false; break;
                case "<=": if (cmp > 0) return false; break;
                case ">": if (cmp <= 0) return false; break;
                case "<": if (cmp >= 0) return false; break;
                case "=": if (cmp != 0) return false; break;
                case "~": {
                    if (cmp < 0) return false;
                    String[] c = numericVersion(clean);
                    String upper;
                    if (c.length >= 2) upper = c[0] + "." + (Integer.parseInt(c[1]) + 1) + ".0";
                    else upper = (Integer.parseInt(c[0]) + 1) + ".0.0";
                    if (compareVersions(version, upper) >= 0) return false;
                    break;
                }
                case "^": {
                    if (cmp < 0) return false;
                    String[] c = numericVersion(clean);
                    String upper = (Integer.parseInt(c[0]) + 1) + ".0.0";
                    if (compareVersions(version, upper) >= 0) return false;
                    break;
                }
                default:
                    if (cmp != 0) return false;
            }
        }
        return true;
    }

    private static String cleanupVersion(String raw) {
        if (raw == null) return "";
        String v = raw.trim();
        while (v.startsWith("[") || v.startsWith("(")) v = v.substring(1).trim();
        while (v.endsWith("]") || v.endsWith(")") || v.endsWith(",")) v = v.substring(0, v.length() - 1).trim();
        Matcher m = Pattern.compile("^(\\d+(?:\\.\\d+)*)").matcher(v);
        return m.find() ? m.group(1) : "";
    }

    private static String[] numericVersion(String v) {
        String clean = cleanupVersion(v);
        if (clean.isEmpty()) return new String[]{"0"};
        return clean.split("\\.");
    }

    private static int compareVersions(String a, String b) {
        String[] av = numericVersion(a);
        String[] bv = numericVersion(b);
        int n = Math.max(av.length, bv.length);
        for (int i = 0; i < n; i++) {
            int x = i < av.length ? parseIntSafe(av[i]) : 0;
            int y = i < bv.length ? parseIntSafe(bv[i]) : 0;
            if (x != y) return x < y ? -1 : 1;
        }
        return 0;
    }

    private static int parseIntSafe(String s) {
        try { return Integer.parseInt(s.replaceAll("[^0-9].*$", "")); }
        catch (Throwable t) { return 0; }
    }

    // ── UI query helpers ────────────────────────────────────────────────

    /** 0 = clean/unknown, 1 = medium (attention), 2 = high risk. */
    public static int riskLevel(@Nullable JSONObject result) {
        if (result == null) return 0;
        JSONArray issues = result.optJSONArray("issues");
        if (issues == null) return 0;
        int level = 0;
        for (int i = 0; i < issues.length(); i++) {
            JSONObject o = issues.optJSONObject(i);
            if (o == null) continue;
            String sev = o.optString("severity", "low");
            if ("high".equals(sev)) return 2;
            if ("medium".equals(sev)) level = Math.max(level, 1);
        }
        return level;
    }

    public static int countIssues(@Nullable JSONObject result, boolean includeLow) {
        if (result == null) return 0;
        JSONArray issues = result.optJSONArray("issues");
        if (issues == null) return 0;
        int count = 0;
        for (int i = 0; i < issues.length(); i++) {
            JSONObject o = issues.optJSONObject(i);
            if (o == null) continue;
            if (!includeLow && "low".equals(o.optString("severity", ""))) continue;
            count++;
        }
        return count;
    }

    public static String riskLabel(@Nullable JSONObject result) {
        int lvl = riskLevel(result);
        if (lvl >= 2) return "HIGH RISK";
        if (lvl == 1) return "CHECK";
        return "CLEAN";
    }

    /** Rename mods/&lt;file&gt; to &lt;file&gt;.disabled or back. */
    public static boolean toggleModDisabled(Context ctx, String profileKey, MinecraftProfile profile, String fileName) {
        if (profile == null || fileName == null || fileName.isEmpty()) return false;
        try {
            File gameDir = profile.resolveGameDir();
            if (gameDir == null) return false;
            File modsDir = new File(gameDir, "mods");
            File source = new File(modsDir, fileName);
            if (!source.isFile()) return false;
            File target;
            if (fileName.toLowerCase(Locale.ROOT).endsWith(".disabled")) {
                String enabledName = fileName.substring(0, fileName.length() - ".disabled".length());
                target = new File(modsDir, enabledName);
            } else {
                target = new File(modsDir, fileName + ".disabled");
            }
            if (target.exists()) return false;
            boolean ok = source.renameTo(target);
            if (ok && ctx != null) invalidate(ctx, profileKey);
            return ok;
        } catch (Throwable t) {
            return false;
        }
    }
}
