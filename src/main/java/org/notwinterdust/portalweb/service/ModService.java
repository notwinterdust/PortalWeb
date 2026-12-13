package org.notwinterdust.portalweb.service;

import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.FMLPaths;
import org.notwinterdust.portalweb.PortalConfig;
import org.notwinterdust.portalweb.Portalweb;
import org.notwinterdust.portalweb.auth.AuthContext;
import org.notwinterdust.portalweb.db.ModStore;
import org.notwinterdust.portalweb.db.SettingsStore;
import org.notwinterdust.portalweb.util.Hash;
import org.notwinterdust.portalweb.util.VersionRange;
import org.notwinterdust.portalweb.util.ZipUtil;
import org.notwinterdust.portalweb.web.ApiException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public final class ModService {
    private static final String USER_AGENT = "PortalWeb/1.0 (Minecraft server portal)";
    private static final long MAX_METADATA = 512 * 1024;

    private final Path dataDir;
    private final SettingsStore settings;
    private final ModStore sources;
    private final BackupService backups;
    private final AuditService audit;
    private final DiscordWebhook webhook;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    public ModService(Path dataDir, SettingsStore settings, ModStore sources, BackupService backups,
                      AuditService audit, DiscordWebhook webhook) {
        this.dataDir = dataDir;
        this.settings = settings;
        this.sources = sources;
        this.backups = backups;
        this.audit = audit;
        this.webhook = webhook;
    }

    public Path modsDir() {
        if (!PortalConfig.modsDirectory.isBlank()) {
            return Path.of(PortalConfig.modsDirectory).toAbsolutePath().normalize();
        }
        return FMLPaths.MODSDIR.get().toAbsolutePath().normalize();
    }

    public Path disabledDir() {
        Path mods = modsDir();
        Path parent = mods.getParent();
        if (parent == null) {
            return mods.resolve("disabled");
        }
        return parent.resolve(mods.getFileName() + "-disabled");
    }

    public List<Map<String, Object>> list() {
        ensureDirectories();
        Map<String, Map<String, Object>> byFile = new LinkedHashMap<>();
        collect(modsDir(), true, byFile);
        collect(disabledDir(), false, byFile);
        List<Map<String, Object>> result = new ArrayList<>(byFile.values());
        result.sort((a, b) -> String.valueOf(a.get("displayName")).compareToIgnoreCase(String.valueOf(b.get("displayName"))));
        return result;
    }

    private void collect(Path dir, boolean enabled, Map<String, Map<String, Object>> out) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> stream = Files.list(dir)) {
            stream.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase().endsWith(".jar"))
                    .sorted()
                    .forEach(path -> {
                        Map<String, Object> info = describe(path, enabled);
                        if (info != null) {
                            out.put(String.valueOf(info.get("file")), info);
                        }
                    });
        } catch (IOException e) {
            Portalweb.LOGGER.warn("Could not list mods in {}", dir, e);
        }
    }

    private Map<String, Object> describe(Path path, boolean enabled) {
        try {
            long mtime = Files.getLastModifiedTime(path).toMillis();
            long size = Files.size(path);
            Cached cached = cache.get(path.toString());
            if (cached == null || cached.mtime != mtime || cached.size != size) {
                Meta meta = parseJar(path);
                String sha256 = Hash.sha256File(path);
                String sha1 = Hash.sha1File(path);
                cached = new Cached(mtime, size, sha256, sha1, meta);
                cache.put(path.toString(), cached);
            }
            Meta meta = cached.meta;
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("file", path.getFileName().toString());
            map.put("modId", meta.modId);
            map.put("displayName", meta.displayName);
            map.put("version", meta.version);
            map.put("loader", meta.loader);
            map.put("minecraft", meta.minecraftRange);
            map.put("neoforge", meta.neoRange);
            map.put("enabled", enabled);
            map.put("size", size);
            map.put("sha256", cached.sha256);
            map.put("sha1", cached.sha1);
            map.put("dependencies", meta.dependencies);
            List<String> problems = new ArrayList<>();
            if (meta.minecraftRange != null && !VersionRange.contains(currentMcVersion(), meta.minecraftRange)) {
                problems.add("Requires Minecraft " + meta.minecraftRange + " (server is " + currentMcVersion() + ")");
            }
            if (meta.neoRange != null && !VersionRange.contains(currentNeoVersion(), meta.neoRange)) {
                problems.add("Requires NeoForge " + meta.neoRange + " (server is " + currentNeoVersion() + ")");
            }
            if (meta.loader != null && !meta.loader.equalsIgnoreCase("javafml")
                    && !meta.loader.equalsIgnoreCase("lowcodefml")) {
                problems.add("Declared mod loader '" + meta.loader + "' is not a NeoForge loader");
            }
            map.put("compatible", problems.isEmpty());
            map.put("compatibilityNotes", problems);
            return map;
        } catch (Exception e) {
            Portalweb.LOGGER.warn("Could not inspect mod jar {}", path, e);
            return null;
        }
    }

    public Map<String, Object> toggle(AuthContext actor, String fileName, boolean enabled) {
        Path source = findFile(fileName).orElseThrow(() -> new ApiException(404, "Mod jar not found"));
        boolean currentlyEnabled = source.getParent().equals(modsDir());
        if (currentlyEnabled == enabled) {
            return describe(source, enabled);
        }
        Path target = (enabled ? modsDir() : disabledDir()).resolve(fileName);
        try {
            Files.createDirectories(target.getParent());
            if (Files.exists(target)) {
                throw new ApiException(409, "A file with that name already exists in the target folder");
            }
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
            cache.remove(source.toString());
            restartRequired((enabled ? "Enabled " : "Disabled ") + fileName);
            audit.log(actor, "mod.toggle", fileName + " enabled=" + enabled, actor.ip());
            webhook.modChange(actor.displayName(), (enabled ? "Enabled " : "Disabled ") + fileName);
            return describe(target, enabled);
        } catch (ApiException e) {
            throw e;
        } catch (IOException e) {
            throw new ApiException(500, "Could not move mod jar: " + e.getMessage());
        }
    }

    public void remove(AuthContext actor, String fileName) {
        Path file = findFile(fileName).orElseThrow(() -> new ApiException(404, "Mod jar not found"));
        String display = file.getFileName().toString();
        String modId = null;
        try {
            modId = parseJar(file).modId;
        } catch (Exception ignored) {
            // A damaged jar can still be removed.
        }
        backups.createModsBackup(actor, "Before removing " + display);
        try {
            Files.delete(file);
        } catch (IOException e) {
            throw new ApiException(500, "Could not remove mod jar: " + e.getMessage());
        }
        cache.remove(file.toString());
        if (modId != null && !modId.isBlank()) {
            sources.remove(modId);
        }
        restartRequired("Removed " + display);
        audit.risky(actor, "mod.remove", display + (modId == null ? "" : " modId=" + modId), actor.ip());
        webhook.modChange(actor.displayName(), "Removed " + display);
    }

    public Map<String, Object> upload(AuthContext actor, String originalName, Path tempFile, String expectedSha256) {
        String fileName = safeJarName(originalName);
        try {
            if (!fileName.toLowerCase().endsWith(".jar")) {
                throw new ApiException(400, "Only .jar files can be uploaded");
            }
            if (Files.size(tempFile) > PortalConfig.maxUploadMb * 1024L * 1024L) {
                throw new ApiException(413, "Upload exceeds the configured limit");
            }
            String sha256 = Hash.sha256File(tempFile);
            if (expectedSha256 != null && !expectedSha256.isBlank()
                    && !Hash.constantEquals(sha256.toLowerCase(), expectedSha256.trim().toLowerCase())) {
                throw new ApiException(400, "SHA-256 checksum does not match");
            }
            Meta meta = parseJar(tempFile);
            if (meta.modId == null || meta.modId.isBlank()) {
                throw new ApiException(400, "The jar does not contain a valid mods.toml modId");
            }
            Optional<Path> existing = findByModId(meta.modId);
            boolean enabled = existing.map(path -> path.getParent().equals(modsDir())).orElse(true);
            backups.createModsBackup(actor, "Before uploading " + fileName);
            Path targetDir = enabled ? modsDir() : disabledDir();
            Files.createDirectories(targetDir);
            Path target = targetDir.resolve(fileName);
            Files.copy(tempFile, target, StandardCopyOption.REPLACE_EXISTING);
            if (existing.isPresent() && !existing.get().equals(target)) {
                Files.deleteIfExists(existing.get());
            }
            cache.remove(target.toString());
            sources.remove(meta.modId);
            restartRequired("Uploaded " + fileName);
            audit.risky(actor, "mod.upload", fileName + " modId=" + meta.modId + " sha256=" + sha256, actor.ip());
            webhook.modChange(actor.displayName(), "Uploaded " + fileName + " (" + meta.modId + " " + meta.version + ")");
            return describe(target, enabled);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(500, "Mod upload failed: " + e.getMessage());
        } finally {
            try {
                Files.deleteIfExists(tempFile);
            } catch (IOException ignored) {
            }
        }
    }

    public void rollback(AuthContext actor, long backupId) {
        backups.restoreMods(actor, backupId);
        restartRequired("Mods rolled back to backup #" + backupId);
        audit.risky(actor, "mod.rollback", "backup=" + backupId, actor.ip());
        webhook.modChange(actor.displayName(), "Rolled mods back to backup #" + backupId);
        cache.clear();
    }

    public List<Map<String, Object>> listConfigs() {
        Path root = configDir();
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        Path data = dataDir.toAbsolutePath().normalize();
        try (Stream<Path> stream = Files.walk(root, 8)) {
            stream.filter(Files::isRegularFile)
                    .filter(path -> isConfigFile(path.getFileName().toString()))
                    .filter(path -> !path.toAbsolutePath().normalize().startsWith(data))
                    .sorted()
                    .forEach(path -> {
                        try {
                            Map<String, Object> map = new LinkedHashMap<>();
                            map.put("path", root.relativize(path).toString().replace('\\', '/'));
                            map.put("size", Files.size(path));
                            map.put("modified", Files.getLastModifiedTime(path).toMillis());
                            result.add(map);
                        } catch (IOException ignored) {
                        }
                    });
        } catch (IOException e) {
            throw new ApiException(500, "Could not list config files");
        }
        return result;
    }

    public String readConfig(String relative) {
        Path path = safeConfigPath(relative);
        try {
            if (Files.size(path) > 1024 * 1024) {
                throw new ApiException(413, "Config file is larger than 1 MiB");
            }
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (ApiException e) {
            throw e;
        } catch (IOException e) {
            throw new ApiException(404, "Config file not found");
        }
    }

    public void writeConfig(AuthContext actor, String relative, String content) {
        if (content == null) {
            throw new ApiException(400, "Content is required");
        }
        if (content.getBytes(StandardCharsets.UTF_8).length > 1024 * 1024) {
            throw new ApiException(413, "Config file is larger than 1 MiB");
        }
        Path path = safeConfigPath(relative);
        try {
            Files.createDirectories(path.getParent());
            if (Files.exists(path)) {
                Files.copy(path, path.resolveSibling(path.getFileName() + ".bak-" + System.currentTimeMillis()),
                        StandardCopyOption.REPLACE_EXISTING);
            }
            Path temp = path.resolveSibling(path.getFileName() + ".tmp");
            Files.writeString(temp, content, StandardCharsets.UTF_8);
            Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            restartRequired("Edited config " + relative);
            audit.risky(actor, "config.write", relative, actor.ip());
        } catch (IOException e) {
            throw new ApiException(500, "Could not write config: " + e.getMessage());
        }
    }

    private Meta parseJar(Path jar) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ZipEntry entry = zip.getEntry("META-INF/neoforge.mods.toml");
            if (entry == null) {
                entry = zip.getEntry("META-INF/mods.toml");
            }
            if (entry == null) {
                throw new IOException("Jar has no META-INF/neoforge.mods.toml");
            }
            String text;
            try (InputStream in = zip.getInputStream(entry)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int read;
                long total = 0;
                while ((read = in.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_METADATA) {
                        break;
                    }
                    out.write(buffer, 0, read);
                }
                text = out.toString(StandardCharsets.UTF_8);
            }
            String manifestVersion = null;
            ZipEntry manifestEntry = zip.getEntry("META-INF/MANIFEST.MF");
            if (manifestEntry != null) {
                try (InputStream in = zip.getInputStream(manifestEntry)) {
                    manifestVersion = new Manifest(in).getMainAttributes().getValue("Implementation-Version");
                }
            }
            return parseToml(text, manifestVersion, jar.getFileName().toString());
        }
    }

    static Meta parseToml(String text, String manifestVersion, String fileName) {
        Map<String, String> root = new HashMap<>();
        Map<String, String> mod = new HashMap<>();
        List<Map<String, String>> dependencies = new ArrayList<>();
        Map<String, String> currentDependency = null;
        String section = "";
        for (String raw : text.split("\\R")) {
            String line = stripComment(raw).trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("[[")) {
                if (currentDependency != null) {
                    dependencies.add(currentDependency);
                    currentDependency = null;
                }
                section = line.substring(2, line.length() - 2).trim();
                if (section.startsWith("dependencies")) {
                    currentDependency = new HashMap<>();
                }
                continue;
            }
            if (line.startsWith("[")) {
                if (currentDependency != null) {
                    dependencies.add(currentDependency);
                    currentDependency = null;
                }
                section = line.substring(1, line.length() - 1).trim();
                continue;
            }
            int eq = line.indexOf('=');
            if (eq < 0) {
                continue;
            }
            String key = line.substring(0, eq).trim();
            String value = unquote(line.substring(eq + 1).trim());
            if (section.isEmpty()) {
                root.put(key, value);
            } else if (section.equals("mods")) {
                mod.put(key, value);
            } else if (currentDependency != null) {
                currentDependency.put(key, value);
            }
        }
        if (currentDependency != null) {
            dependencies.add(currentDependency);
        }
        String modId = mod.get("modId");
        String version = mod.get("version");
        if (version == null || version.contains("${")) {
            version = manifestVersion == null ? version : manifestVersion;
        }
        String displayName = mod.containsKey("displayName") ? mod.get("displayName") : modId;
        if (displayName == null || displayName.isBlank()) {
            displayName = fileName;
        }
        String mcRange = null;
        String neoRange = null;
        List<Map<String, String>> compactDeps = new ArrayList<>();
        for (Map<String, String> dependency : dependencies) {
            String depId = dependency.get("modId");
            if (depId == null) {
                continue;
            }
            if (depId.equals("minecraft")) {
                mcRange = dependency.get("versionRange");
            } else if (depId.equals("neoforge")) {
                neoRange = dependency.get("versionRange");
            }
            Map<String, String> compact = new LinkedHashMap<>();
            compact.put("modId", depId);
            compact.put("type", dependency.getOrDefault("type", "required"));
            compact.put("versionRange", dependency.getOrDefault("versionRange", "*"));
            compactDeps.add(compact);
        }
        return new Meta(modId, displayName, version, root.get("modLoader"), mcRange, neoRange, compactDeps);
    }

    private static String stripComment(String line) {
        boolean single = false;
        boolean doubleQuote = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\'' && !doubleQuote) {
                single = !single;
            } else if (c == '"' && !single) {
                doubleQuote = !doubleQuote;
            } else if (c == '#' && !single && !doubleQuote) {
                return line.substring(0, i);
            }
        }
        return line;
    }

    private static String unquote(String value) {
        if (value.length() >= 2 && ((value.startsWith("\"") && value.endsWith("\""))
                || (value.startsWith("'") && value.endsWith("'")))) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }

    public Optional<Path> findModFile(String fileName) {
        return findFile(fileName);
    }

    private Optional<Path> findFile(String fileName) {
        String safe = Path.of(fileName).getFileName().toString();
        Path enabled = modsDir().resolve(safe);
        if (Files.isRegularFile(enabled)) {
            return Optional.of(enabled);
        }
        Path disabled = disabledDir().resolve(safe);
        if (Files.isRegularFile(disabled)) {
            return Optional.of(disabled);
        }
        return Optional.empty();
    }

    private Optional<Path> findByModId(String modId) {
        for (Path dir : List.of(modsDir(), disabledDir())) {
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> stream = Files.list(dir)) {
                Optional<Path> found = stream.filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString().toLowerCase().endsWith(".jar"))
                        .filter(path -> {
                            try {
                                String id = parseJar(path).modId;
                                return modId.equals(id);
                            } catch (Exception e) {
                                return false;
                            }
                        })
                        .findFirst();
                if (found.isPresent()) {
                    return found;
                }
            } catch (IOException ignored) {
            }
        }
        return Optional.empty();
    }

    private static String safeJarName(String name) {
        if (name == null || name.isBlank()) {
            throw new ApiException(400, "A filename is required");
        }
        String safe = Path.of(name).getFileName().toString();
        if (safe.contains("..") || safe.length() > 180) {
            throw new ApiException(400, "Invalid filename");
        }
        return safe;
    }

    private Path configDir() {
        return FMLPaths.CONFIGDIR.get().toAbsolutePath().normalize();
    }

    private Path safeConfigPath(String relative) {
        if (relative == null || relative.isBlank()) {
            throw new ApiException(400, "Config path is required");
        }
        Path root = configDir();
        Path path = root.resolve(relative).normalize();
        if (!path.startsWith(root) || !isConfigFile(path.getFileName().toString())) {
            throw new ApiException(400, "Invalid config path");
        }
        return path;
    }

    private static boolean isConfigFile(String name) {
        String lower = name.toLowerCase();
        return lower.endsWith(".toml") || lower.endsWith(".json") || lower.endsWith(".json5")
                || lower.endsWith(".properties") || lower.endsWith(".yml") || lower.endsWith(".yaml")
                || lower.endsWith(".conf") || lower.endsWith(".cfg") || lower.endsWith(".txt");
    }

    private void ensureDirectories() {
        try {
            Files.createDirectories(modsDir());
            Files.createDirectories(disabledDir());
        } catch (IOException e) {
            throw new ApiException(500, "Could not create mod directories");
        }
    }

    private void restartRequired(String detail) {
        settings.put("restart_required", detail);
        settings.put("restart_required_at", String.valueOf(System.currentTimeMillis()));
    }

    public static String currentMcVersion() {
        try {
            String version = FMLLoader.versionInfo().mcVersion();
            if (version != null && !version.isBlank()) {
                return version;
            }
        } catch (Throwable ignored) {
        }
        return "1.21.1";
    }

    public static String currentNeoVersion() {
        try {
            String version = FMLLoader.versionInfo().neoForgeVersion();
            if (version != null && !version.isBlank()) {
                return version;
            }
        } catch (Throwable ignored) {
        }
        return "21.1.268";
    }

    private record Cached(long mtime, long size, String sha256, String sha1, Meta meta) {
    }

    record Meta(String modId, String displayName, String version, String loader,
                String minecraftRange, String neoRange, List<Map<String, String>> dependencies) {
    }
}
