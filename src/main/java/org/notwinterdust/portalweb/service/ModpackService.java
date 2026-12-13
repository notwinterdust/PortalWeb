package org.notwinterdust.portalweb.service;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.notwinterdust.portalweb.PortalConfig;
import org.notwinterdust.portalweb.Portalweb;
import org.notwinterdust.portalweb.auth.AuthContext;
import org.notwinterdust.portalweb.db.SettingsStore;
import org.notwinterdust.portalweb.web.ApiException;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Builds a public Modrinth-format client modpack (.mrpack) from selected mod jars and
 * publishes it at {@code /modpack} so launchers can import it straight from the URL.
 */
public final class ModpackService {
    public static final String FILE_NAME = "portalweb-client.mrpack";
    private static final String INFO_NAME = "portalweb-client.json";

    private final Path dataDir;
    private final ModService mods;
    private final SettingsStore settings;
    private final AuditService audit;

    public ModpackService(Path dataDir, ModService mods, SettingsStore settings, AuditService audit) {
        this.dataDir = dataDir;
        this.mods = mods;
        this.settings = settings;
        this.audit = audit;
    }

    public Path directory() {
        return dataDir.resolve("modpack");
    }

    public Path packFile() {
        return directory().resolve(FILE_NAME);
    }

    public Map<String, Object> build(AuthContext actor, List<String> requested) {
        Set<String> names = new LinkedHashSet<>();
        if (requested != null) {
            for (String name : requested) {
                if (name != null && !name.isBlank()) {
                    names.add(name);
                }
            }
        }
        if (names.isEmpty()) {
            for (Map<String, Object> mod : mods.list()) {
                if (Boolean.TRUE.equals(mod.get("enabled"))) {
                    names.add(String.valueOf(mod.get("file")));
                }
            }
        }
        if (names.isEmpty()) {
            throw new ApiException(400, "Select at least one mod for the pack");
        }

        List<Path> selected = new ArrayList<>();
        for (String name : names) {
            Path file = mods.findModFile(name)
                    .orElseThrow(() -> new ApiException(404, "Mod jar not found: " + name));
            selected.add(file);
        }

        String siteName = settings.get("site_name", PortalConfig.siteName);
        String versionId = "portalweb-" + ZonedDateTime.now(ZoneOffset.UTC)
                .format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        String packName = siteName + " Client Pack";

        Path dir = directory();
        Path infoFile = dir.resolve(INFO_NAME);
        Path temp = dir.resolve(FILE_NAME + ".tmp");
        try {
            Files.createDirectories(dir);

            JsonObject index = new JsonObject();
            index.addProperty("formatVersion", 1);
            index.addProperty("game", "minecraft");
            index.addProperty("versionId", versionId);
            index.addProperty("name", packName);
            index.addProperty("summary", "Client-side mods curated from " + siteName + ".");
            index.add("files", new com.google.gson.JsonArray());
            JsonObject dependencies = new JsonObject();
            dependencies.addProperty("minecraft", ModService.currentMcVersion());
            dependencies.addProperty("neoforge", ModService.currentNeoVersion());
            index.add("dependencies", dependencies);

            try (OutputStream out = Files.newOutputStream(temp);
                 ZipOutputStream zip = new ZipOutputStream(out)) {
                putEntry(zip, "modrinth.index.json", index.toString().getBytes(StandardCharsets.UTF_8));
                for (Path jar : selected) {
                    zip.putNextEntry(new ZipEntry("overrides/mods/" + jar.getFileName()));
                    Files.copy(jar, zip);
                    zip.closeEntry();
                }
            }
            Files.move(temp, packFile(), StandardCopyOption.REPLACE_EXISTING);

            Map<String, Object> info = new LinkedHashMap<>();
            info.put("fileName", FILE_NAME);
            info.put("versionId", versionId);
            info.put("name", packName);
            info.put("builtAt", System.currentTimeMillis());
            info.put("builtBy", actor.displayName());
            info.put("count", selected.size());
            info.put("size", Files.size(packFile()));
            info.put("url", publicUrl());
            info.put("minecraft", ModService.currentMcVersion());
            info.put("neoforge", ModService.currentNeoVersion());
            Files.writeString(infoFile, org.notwinterdust.portalweb.web.Json.stringify(info), StandardCharsets.UTF_8);

            audit.log(actor, "modpack.build", selected.size() + " mods -> " + versionId, actor.ip());
            return info;
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            Portalweb.LOGGER.warn("Could not build client modpack", e);
            throw new ApiException(500, "Modpack build failed: " + e.getMessage());
        } finally {
            try {
                Files.deleteIfExists(temp);
            } catch (IOException ignored) {
            }
        }
    }

    public Optional<Map<String, Object>> info() {
        Path infoFile = directory().resolve(INFO_NAME);
        if (!Files.isRegularFile(packFile()) || !Files.isRegularFile(infoFile)) {
            return Optional.empty();
        }
        try {
            JsonObject stored = JsonParser.parseString(Files.readString(infoFile, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            Map<String, Object> info = new LinkedHashMap<>();
            info.put("fileName", FILE_NAME);
            info.put("versionId", text(stored, "versionId"));
            info.put("name", text(stored, "name"));
            info.put("builtAt", stored.has("builtAt") ? stored.get("builtAt").getAsLong() : 0L);
            info.put("builtBy", text(stored, "builtBy"));
            info.put("count", stored.has("count") ? stored.get("count").getAsInt() : 0);
            info.put("size", Files.size(packFile()));
            info.put("url", publicUrl());
            info.put("minecraft", text(stored, "minecraft"));
            info.put("neoforge", text(stored, "neoforge"));
            return Optional.of(info);
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    public String publicUrl() {
        String base = PortalConfig.publicUrl == null || PortalConfig.publicUrl.isBlank()
                ? "http://127.0.0.1:8080" : PortalConfig.publicUrl;
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + "/modpack";
    }

    private static void putEntry(ZipOutputStream zip, String name, byte[] data) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data);
        zip.closeEntry();
    }

    private static String text(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString() : null;
    }
}
