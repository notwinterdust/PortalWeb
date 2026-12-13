package org.notwinterdust.portalweb.service;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.fml.loading.FMLPaths;
import org.notwinterdust.portalweb.PortalConfig;
import org.notwinterdust.portalweb.Portalweb;
import org.notwinterdust.portalweb.auth.AuthContext;
import org.notwinterdust.portalweb.db.BackupStore;
import org.notwinterdust.portalweb.db.SettingsStore;
import org.notwinterdust.portalweb.game.GameBridge;
import org.notwinterdust.portalweb.util.Hash;
import org.notwinterdust.portalweb.util.ZipUtil;
import org.notwinterdust.portalweb.web.ApiException;
import org.notwinterdust.portalweb.web.Json;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

public final class BackupService {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final Path dataDir;
    private final Path backupDir;
    private final Path stagingDir;
    private final SettingsStore settings;
    private final BackupStore store;
    private final GameBridge game;
    private final AuditService audit;
    private final DiscordWebhook webhook;
    private final AtomicBoolean busy = new AtomicBoolean();

    public BackupService(Path dataDir, SettingsStore settings, BackupStore store, GameBridge game,
                         AuditService audit, DiscordWebhook webhook) {
        this.dataDir = dataDir;
        this.backupDir = dataDir.resolve("backups");
        this.stagingDir = dataDir.resolve("staging");
        this.settings = settings;
        this.store = store;
        this.game = game;
        this.audit = audit;
        this.webhook = webhook;
    }

    public Map<String, Object> create(AuthContext actor, String typeRaw, String note) {
        String type = normalizeType(typeRaw);
        if (!busy.compareAndSet(false, true)) {
            throw new ApiException(409, "Another backup is already in progress");
        }
        try {
            Files.createDirectories(backupDir);
            if (type.equals("WORLD") || type.equals("FULL")) {
                saveWorlds();
            }
            Map<String, Path> roots = rootsFor(type);
            if (roots.isEmpty()) {
                throw new ApiException(400, "Nothing to back up for type " + type);
            }
            String base = type.toLowerCase() + "-" + STAMP.format(LocalDateTime.now());
            Path zip = backupDir.resolve(base + ".zip");
            int suffix = 1;
            while (Files.exists(zip)) {
                zip = backupDir.resolve(base + "-" + suffix++ + ".zip");
            }
            long bytes = ZipUtil.zipDirectories(zip, roots, this::exclude);
            String actorId = actor == null ? null : actor.discordId();
            String actorName = actor == null ? "system" : actor.displayName();
            long id = store.add(type, zip.toAbsolutePath().toString(), bytes, actorName, note);
            settings.put("last_backup_at", String.valueOf(System.currentTimeMillis()));
            prune(type);
            if (actor != null) {
                audit.log(actor, "backup.create", "id=" + id + " type=" + type + " size=" + bytes, actor.ip());
            }
            Map<String, Object> result = store.get(id).orElseGet(() -> Map.of("id", id));
            result.put("note", note);
            return result;
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(500, "Backup failed: " + e.getMessage());
        } finally {
            busy.set(false);
        }
    }

    public long createModsBackup(AuthContext actor, String note) {
        Map<String, Object> backup = create(actor, "MODS", note);
        return ((Number) backup.get("id")).longValue();
    }

    public List<Map<String, Object>> list(String type) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> row : store.list(type)) {
            Map<String, Object> copy = new LinkedHashMap<>(row);
            Path path = Path.of(String.valueOf(row.get("path")));
            copy.put("exists", Files.isRegularFile(path));
            copy.put("fileName", path.getFileName().toString());
            copy.put("deleteAllowed", true);
            result.add(copy);
        }
        return result;
    }

    public void delete(AuthContext actor, long id) {
        Map<String, Object> row = store.get(id).orElseThrow(() -> new ApiException(404, "Backup not found"));
        try {
            Files.deleteIfExists(Path.of(String.valueOf(row.get("path"))));
            store.delete(id);
            audit.risky(actor, "backup.delete", "id=" + id + " type=" + row.get("type"), actor.ip());
        } catch (IOException e) {
            throw new ApiException(500, "Could not delete backup: " + e.getMessage());
        }
    }

    public Map<String, Object> stageRestore(AuthContext actor, long id) {
        Map<String, Object> row = store.get(id).orElseThrow(() -> new ApiException(404, "Backup not found"));
        String type = String.valueOf(row.get("type"));
        if (type.equals("MODS")) {
            throw new ApiException(400, "Use the mod rollback action for mod backups");
        }
        Path zip = Path.of(String.valueOf(row.get("path")));
        if (!Files.isRegularFile(zip)) {
            throw new ApiException(404, "Backup file is missing on disk");
        }
        try {
            create(actor, type, "Safety backup before restoring #" + id);
            Path staging = stagingDir.resolve("restore-" + id + "-" + System.currentTimeMillis());
            ZipUtil.unzip(zip, staging);
            if (!containsAnyDirectory(staging)) {
                throw new ApiException(400, "Backup does not contain any directories");
            }
            Map<String, Object> pending = new LinkedHashMap<>();
            pending.put("id", id);
            pending.put("type", type);
            pending.put("staging", staging.toAbsolutePath().toString());
            pending.put("requestedAt", System.currentTimeMillis());
            pending.put("requestedBy", actor.displayName());
            pending.put("worldTarget", worldDir() == null ? null : worldDir().toAbsolutePath().toString());
            pending.put("configTarget", configDir().toAbsolutePath().toString());
            pending.put("modsTarget", modsDir().toAbsolutePath().toString());
            pending.put("disabledTarget", disabledDir().toAbsolutePath().toString());
            settings.put("pending_restore", Json.stringify(pending));
            settings.put("restart_required", "Restore of backup #" + id + " is staged; restart the server to apply it.");
            settings.put("restart_required_at", String.valueOf(System.currentTimeMillis()));
            audit.risky(actor, "backup.restore.stage", "id=" + id + " type=" + type, actor.ip());
            webhook.send("Restore staged", "Backup #" + id + " (" + type + ") will be applied on the next server stop.\nBy "
                    + actor.displayName(), DiscordWebhook.ORANGE);
            return pending;
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(500, "Could not stage restore: " + e.getMessage());
        }
    }

    public void restoreMods(AuthContext actor, long id) {
        Map<String, Object> row = store.get(id).orElseThrow(() -> new ApiException(404, "Backup not found"));
        if (!"MODS".equals(String.valueOf(row.get("type")))) {
            throw new ApiException(400, "That is not a mods backup");
        }
        Path zip = Path.of(String.valueOf(row.get("path")));
        if (!Files.isRegularFile(zip)) {
            throw new ApiException(404, "Backup file is missing on disk");
        }
        try {
            create(actor, "MODS", "Safety backup before rolling back mods to #" + id);
            Path modsParent = modsDir().getParent();
            if (modsParent == null) {
                throw new ApiException(500, "Mods directory has no parent");
            }
            clearJarFiles(modsDir());
            clearJarFiles(disabledDir());
            ZipUtil.unzip(zip, modsParent);
            audit.risky(actor, "mod.rollback.restore", "backup=" + id, actor.ip());
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(500, "Could not restore mods: " + e.getMessage());
        }
    }

    public Optional<Map<String, Object>> pending() {
        String raw = settings.get("pending_restore");
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            JsonObject object = JsonParser.parseString(raw).getAsJsonObject();
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", object.get("id").getAsLong());
            map.put("type", object.get("type").getAsString());
            map.put("staging", object.get("staging").getAsString());
            map.put("requestedAt", object.get("requestedAt").getAsLong());
            map.put("requestedBy", object.has("requestedBy") ? object.get("requestedBy").getAsString() : null);
            map.put("worldTarget", object.has("worldTarget") && !object.get("worldTarget").isJsonNull()
                    ? object.get("worldTarget").getAsString() : null);
            map.put("configTarget", object.has("configTarget") && !object.get("configTarget").isJsonNull()
                    ? object.get("configTarget").getAsString() : null);
            map.put("modsTarget", object.has("modsTarget") && !object.get("modsTarget").isJsonNull()
                    ? object.get("modsTarget").getAsString() : null);
            map.put("disabledTarget", object.has("disabledTarget") && !object.get("disabledTarget").isJsonNull()
                    ? object.get("disabledTarget").getAsString() : null);
            return Optional.of(map);
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    public void cancelPending(AuthContext actor) {
        Optional<Map<String, Object>> pending = pending();
        if (pending.isEmpty()) {
            throw new ApiException(404, "No restore is staged");
        }
        try {
            ZipUtil.deleteRecursively(Path.of(String.valueOf(pending.get().get("staging"))));
        } catch (IOException ignored) {
        }
        settings.put("pending_restore", "");
        settings.put("restart_required", "");
        audit.risky(actor, "backup.restore.cancel", "id=" + pending.get().get("id"), actor.ip());
    }

    /**
     * Called from the ServerStopped handler before the portal shuts down. Extracting here means
     * world files are no longer open, but the JVM is still alive so the portal can report the result.
     */
    public boolean applyPendingRestore() {
        Optional<Map<String, Object>> pendingOpt = pending();
        if (pendingOpt.isEmpty()) {
            return false;
        }
        Map<String, Object> pending = pendingOpt.get();
        Path staging = Path.of(String.valueOf(pending.get("staging")));
        if (!Files.isDirectory(staging)) {
            Portalweb.LOGGER.warn("Staged restore directory is missing: {}", staging);
            settings.put("pending_restore", "");
            return false;
        }
        String stamp = ".pre-restore-" + System.currentTimeMillis();
        try (Stream<Path> children = Files.list(staging)) {
            for (Path child : children.toList()) {
                String name = child.getFileName().toString();
                Path target;
                if (name.equalsIgnoreCase("config")) {
                    target = Path.of(String.valueOf(pending.get("configTarget")));
                } else if (name.startsWith("mods-disabled") || name.equals("mods-disabled")) {
                    target = Path.of(String.valueOf(pending.get("disabledTarget")));
                } else if (name.equals("mods")) {
                    target = Path.of(String.valueOf(pending.get("modsTarget")));
                } else {
                    target = Path.of(String.valueOf(pending.get("worldTarget")));
                }
                if (Files.exists(target)) {
                    Path old = target.resolveSibling(target.getFileName() + stamp);
                    move(target, old);
                }
                Files.createDirectories(target.getParent());
                move(child, target);
                Portalweb.LOGGER.info("Restored {} from backup #{}", target, pending.get("id"));
            }
            ZipUtil.deleteRecursively(staging);
            settings.put("pending_restore", "");
            settings.put("restart_required", "");
            settings.put("last_restore_at", String.valueOf(System.currentTimeMillis()));
            audit.log(null, "system", "backup.restore.apply", "id=" + pending.get("id")
                    + " type=" + pending.get("type"), "shutdown", "HIGH");
            webhook.send("Restore applied", "Backup #" + pending.get("id") + " was applied at shutdown.",
                    DiscordWebhook.GREEN);
            return true;
        } catch (Exception e) {
            Portalweb.LOGGER.error("Could not apply staged restore", e);
            webhook.send("Restore failed", "Backup #" + pending.get("id") + ": " + e.getMessage(),
                    DiscordWebhook.RED);
            return false;
        }
    }

    public void scheduledTick() {
        int interval = settings.getInt("backup_interval_minutes", 0);
        if (interval <= 0) {
            return;
        }
        long last = settings.getLong("last_backup_at", 0);
        long now = System.currentTimeMillis();
        if (last > 0 && now - last < interval * 60_000L) {
            return;
        }
        try {
            create(null, "WORLD", "Scheduled world backup");
        } catch (Exception e) {
            Portalweb.LOGGER.warn("Scheduled backup failed", e);
        }
    }

    private void saveWorlds() {
        MinecraftServer server = game.server();
        if (server == null) {
            throw new ApiException(400, "Server is not available");
        }
        CountDownLatch latch = new CountDownLatch(1);
        server.execute(() -> {
            try {
                server.saveEverything(true, true, true);
            } catch (Throwable t) {
                Portalweb.LOGGER.warn("Could not save worlds before backup", t);
            } finally {
                latch.countDown();
            }
        });
        try {
            if (!latch.await(60, TimeUnit.SECONDS)) {
                throw new ApiException(500, "Timed out waiting for the server to save worlds");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(500, "Interrupted while saving worlds");
        }
    }

    private Map<String, Path> rootsFor(String type) {
        Map<String, Path> roots = new LinkedHashMap<>();
        Path world = worldDir();
        if (world != null && (type.equals("WORLD") || type.equals("FULL"))) {
            roots.put(world.getFileName().toString(), world);
        }
        if (type.equals("CONFIG") || type.equals("FULL")) {
            roots.put("config", configDir());
        }
        if (type.equals("MODS")) {
            if (Files.isDirectory(modsDir())) {
                roots.put(modsDir().getFileName().toString(), modsDir());
            }
            if (Files.isDirectory(disabledDir())) {
                roots.put(disabledDir().getFileName().toString(), disabledDir());
            }
        }
        return roots;
    }

    private boolean exclude(Path path) {
        String name = path.getFileName().toString();
        if (name.equals("session.lock")) {
            return true;
        }
        try {
            return path.toAbsolutePath().normalize().startsWith(dataDir.toAbsolutePath().normalize());
        } catch (Exception e) {
            return false;
        }
    }

    private void prune(String type) {
        int keep = settings.getInt("backup_retention", 10);
        if (keep <= 0) {
            keep = 10;
        }
        for (Map<String, Object> old : store.oldest(type, keep)) {
            try {
                Files.deleteIfExists(Path.of(String.valueOf(old.get("path"))));
                store.delete(((Number) old.get("id")).longValue());
            } catch (IOException e) {
                Portalweb.LOGGER.warn("Could not delete old backup {}", old.get("path"), e);
            }
        }
    }

    private void clearJarFiles(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> stream = Files.list(dir)) {
            for (Path path : stream.toList()) {
                if (Files.isRegularFile(path) && path.getFileName().toString().toLowerCase().endsWith(".jar")) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }

    private static boolean containsAnyDirectory(Path dir) throws IOException {
        try (Stream<Path> stream = Files.list(dir)) {
            return stream.anyMatch(Files::isDirectory);
        }
    }

    private static void move(Path from, Path to) throws IOException {
        Files.createDirectories(to.getParent());
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            copyRecursively(from, to);
            ZipUtil.deleteRecursively(from);
        }
    }

    private static void copyRecursively(Path from, Path to) throws IOException {
        if (Files.isDirectory(from)) {
            Files.createDirectories(to);
            try (Stream<Path> stream = Files.list(from)) {
                for (Path child : stream.toList()) {
                    copyRecursively(child, to.resolve(child.getFileName().toString()));
                }
            }
        } else {
            Files.createDirectories(to.getParent());
            Files.copy(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String normalizeType(String type) {
        String value = type == null ? "WORLD" : type.trim().toUpperCase();
        return switch (value) {
            case "WORLD", "CONFIG", "MODS", "FULL" -> value;
            default -> throw new ApiException(400, "Unknown backup type");
        };
    }

    private Path worldDir() {
        MinecraftServer server = game.server();
        if (server == null) {
            return null;
        }
        return server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
    }

    private Path configDir() {
        return FMLPaths.CONFIGDIR.get().toAbsolutePath().normalize();
    }

    private Path modsDir() {
        if (!PortalConfig.modsDirectory.isBlank()) {
            return Path.of(PortalConfig.modsDirectory).toAbsolutePath().normalize();
        }
        return FMLPaths.MODSDIR.get().toAbsolutePath().normalize();
    }

    private Path disabledDir() {
        Path mods = modsDir();
        return mods.getParent() == null ? mods.resolve("disabled") : mods.getParent().resolve(mods.getFileName() + "-disabled");
    }
}
