package org.notwinterdust.portalweb.service;

import net.minecraft.server.MinecraftServer;
import org.notwinterdust.portalweb.PortalConfig;
import org.notwinterdust.portalweb.Portalweb;
import org.notwinterdust.portalweb.auth.AuthContext;
import org.notwinterdust.portalweb.db.SettingsStore;
import org.notwinterdust.portalweb.game.GameBridge;
import org.notwinterdust.portalweb.web.ApiException;
import org.notwinterdust.portalweb.web.SseHub;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ServerControl {
    private final Path dataDir;
    private final SettingsStore settings;
    private final GameBridge game;
    private final BackupService backups;
    private final AuditService audit;
    private final DiscordWebhook webhook;
    private final SseHub sse;
    private final AtomicBoolean crashDetected = new AtomicBoolean();
    private final AtomicBoolean expectedStop = new AtomicBoolean();
    private final Set<String> sentWarnings = new HashSet<>();

    private volatile boolean restartInProgress;
    private volatile long restartLockUntil;
    private volatile boolean restartAfterStop;
    private volatile long lastRestartAt;
    private volatile long lastStopAt;

    public ServerControl(Path dataDir, SettingsStore settings, GameBridge game, BackupService backups,
                         AuditService audit, DiscordWebhook webhook, SseHub sse) {
        this.dataDir = dataDir;
        this.settings = settings;
        this.game = game;
        this.backups = backups;
        this.audit = audit;
        this.webhook = webhook;
        this.sse = sse;
    }

    public Map<String, Object> status() {
        Map<String, Object> map = new LinkedHashMap<>(game.status());
        map.put("restartInProgress", restartInProgress);
        map.put("restartLockUntil", restartLockUntil);
        map.put("lastRestartAt", lastRestartAt);
        map.put("lastStopAt", lastStopAt);
        map.put("crashDetected", crashDetected.get());
        map.put("expectedStop", expectedStop.get());
        map.put("restartAfterStop", restartAfterStop);
        map.put("restartRequired", settings.get("restart_required", ""));
        map.put("restartRequiredAt", settings.getLong("restart_required_at", 0));
        map.put("restartCommandConfigured", !restartCommand().isBlank());
        map.put("stopCommandConfigured", !stopCommand().isBlank());
        map.put("autoRestartOnCrash", settings.getBoolean("auto_restart_on_crash", PortalConfig.autoRestartOnCrash));
        map.put("restartTimes", settings.get("restart_times", ""));
        map.put("restartWarnings", warnings());
        map.put("nextRestarts", nextRestarts());
        map.put("pendingRestore", backups.pending().orElse(null));
        map.put("backupBeforeRestart", settings.getBoolean("backup_before_restart", true));
        map.put("backupIntervalMinutes", settings.getInt("backup_interval_minutes", 0));
        map.put("backupRetention", settings.getInt("backup_retention", 10));
        return map;
    }

    public Map<String, Object> restart(AuthContext actor, String reason, boolean backup) {
        ensureLockAvailable();
        if (backups.pending().isPresent()) {
            setRestartLock();
            restartAfterStop = true;
            expectedStop.set(true);
            audit.risky(actor, "server.restart", "restart to apply staged restore", actor == null ? "system" : actor.ip());
            webhook.restart(actorName(actor));
            game.broadcast("[Portal] Restarting to apply a staged restore. Reason: " + safeReason(reason));
            game.run(() -> {
                MinecraftServer server = game.server();
                if (server != null) {
                    server.halt(false);
                }
            });
            return Map.of("mode", "restore", "message", "Server is stopping; restore will be applied, then it will restart.");
        }
        if (restartCommand().isBlank()) {
            throw new ApiException(400, "No restart command is configured. Set restartCommand in the config or a supervisor restart command in Settings.");
        }
        setRestartLock();
        if (backup && settings.getBoolean("backup_before_restart", true)) {
            try {
                backups.create(actor, "WORLD", "Automatic backup before restart");
            } catch (Exception e) {
                Portalweb.LOGGER.warn("Pre-restart backup failed; aborting restart", e);
                clearLock();
                throw new ApiException(500, "Backup before restart failed: " + e.getMessage());
            }
        }
        expectedStop.set(true);
        lastRestartAt = System.currentTimeMillis();
        audit.risky(actor, "server.restart", safeReason(reason), actor == null ? "system" : actor.ip());
        webhook.restart(actorName(actor));
        game.broadcast("[Portal] Server restart requested by " + actorName(actor) + ". " + safeReason(reason));
        sse.send("server", status());
        if (!runCommand(restartCommand())) {
            clearLock();
            throw new ApiException(500, "Could not start the restart command");
        }
        return Map.of("mode", "command", "message", "Restart command started");
    }

    public Map<String, Object> stop(AuthContext actor, String reason, boolean backup) {
        ensureLockAvailable();
        setRestartLock();
        if (backup && settings.getBoolean("backup_before_restart", true) && backups.pending().isEmpty()) {
            try {
                backups.create(actor, "WORLD", "Automatic backup before stop");
            } catch (Exception e) {
                clearLock();
                throw new ApiException(500, "Backup before stop failed: " + e.getMessage());
            }
        }
        expectedStop.set(true);
        lastStopAt = System.currentTimeMillis();
        audit.risky(actor, "server.stop", safeReason(reason), actor == null ? "system" : actor.ip());
        webhook.send("Server stop", "Stop requested by " + actorName(actor) + ". " + safeReason(reason),
                DiscordWebhook.ORANGE);
        game.broadcast("[Portal] Server is stopping. " + safeReason(reason));
        String command = stopCommand();
        if (!command.isBlank()) {
            if (!runCommand(command)) {
                clearLock();
                throw new ApiException(500, "Could not start the stop command");
            }
        } else {
            game.run(() -> {
                MinecraftServer server = game.server();
                if (server != null) {
                    server.halt(false);
                }
            });
        }
        sse.send("server", status());
        return Map.of("message", "Server stop requested");
    }

    public void schedule(AuthContext actor, String times, String warnings) {
        List<String> parsed = new ArrayList<>();
        if (times != null) {
            for (String part : times.split(",")) {
                String value = part.trim();
                if (value.isEmpty()) {
                    continue;
                }
                try {
                    LocalTime.parse(value);
                } catch (Exception e) {
                    throw new ApiException(400, "Invalid restart time: " + value + " (use HH:mm)");
                }
                parsed.add(value);
            }
        }
        for (String warning : warnings.split(",")) {
            try {
                int minutes = Integer.parseInt(warning.trim());
                if (minutes <= 0 || minutes > 240) {
                    throw new NumberFormatException();
                }
            } catch (NumberFormatException e) {
                throw new ApiException(400, "Warnings must be comma-separated minutes between 1 and 240");
            }
        }
        settings.put("restart_times", String.join(",", parsed));
        settings.put("restart_warnings", warnings.replace(" ", ""));
        audit.log(actor, "server.schedule", "times=" + String.join(",", parsed) + " warnings=" + warnings, actor.ip());
    }

    public void runConsole(AuthContext actor, String command) {
        if (command == null || command.isBlank()) {
            throw new ApiException(400, "Command is required");
        }
        String clean = command.replace("\r", "").replace("\n", " ").trim();
        if (clean.startsWith("/")) {
            clean = clean.substring(1);
        }
        if (clean.length() > 1000) {
            throw new ApiException(400, "Command is too long");
        }
        String finalCommand = clean;
        audit.risky(actor, "console.command", finalCommand, actor.ip());
        webhook.send("Console command", actor.displayName() + " ran: `" + finalCommand + "`", DiscordWebhook.PURPLE);
        game.runCommand(finalCommand);
    }

    public synchronized void tick() {
        if (restartInProgress && System.currentTimeMillis() > restartLockUntil) {
            restartInProgress = false;
        }
        if (!game.online()) {
            return;
        }
        List<LocalTime> times = restartTimes();
        if (times.isEmpty()) {
            return;
        }
        ZonedDateTime now = ZonedDateTime.now();
        int[] warn = warningMinutes();
        for (LocalTime time : times) {
            ZonedDateTime next = nextOccurrence(now, time);
            String keyBase = next.toLocalDate() + "/" + time;
            long delta = next.toInstant().toEpochMilli() - System.currentTimeMillis();
            for (int minutes : warn) {
                long window = minutes * 60_000L;
                if (delta > 0 && delta <= window) {
                    String key = keyBase + "/" + minutes;
                    if (sentWarnings.add(key)) {
                        String message = "[Portal] Server restart in " + minutes + (minutes == 1 ? " minute" : " minutes") + "!";
                        game.broadcast(message);
                        sse.notification("warning", message);
                        if (minutes <= 5) {
                            webhook.send("Scheduled restart", message, DiscordWebhook.ORANGE);
                        }
                    }
                }
            }
            if (delta <= 0 && delta > -120_000L) {
                String key = keyBase + "/fire";
                if (sentWarnings.add(key)) {
                    scheduledRestart(time);
                }
            }
        }
        if (sentWarnings.size() > 200) {
            sentWarnings.clear();
        }
    }

    private void scheduledRestart(LocalTime time) {
        if (restartInProgress) {
            Portalweb.LOGGER.warn("Scheduled restart at {} skipped because a restart is already in progress", time);
            return;
        }
        if (restartCommand().isBlank() && backups.pending().isEmpty()) {
            Portalweb.LOGGER.warn("Scheduled restart at {} skipped: no restart command configured", time);
            game.broadcast("[Portal] Scheduled restart skipped: no restart command is configured.");
            return;
        }
        try {
            Map<String, Object> result = restart(null, "Scheduled restart at " + time, true);
            Portalweb.LOGGER.info("Scheduled restart at {}: {}", time, result);
        } catch (Exception e) {
            Portalweb.LOGGER.error("Scheduled restart at {} failed", time, e);
            game.broadcast("[Portal] Scheduled restart failed: " + e.getMessage());
        }
    }

    public List<Map<String, Object>> nextRestarts() {
        ZonedDateTime now = ZonedDateTime.now();
        List<Map<String, Object>> result = new ArrayList<>();
        for (LocalTime time : restartTimes()) {
            ZonedDateTime next = nextOccurrence(now, time);
            result.add(Map.of("time", time.toString(), "next", next.toInstant().toEpochMilli()));
        }
        return result;
    }

    public boolean consumeRestartAfterStop() {
        boolean value = restartAfterStop;
        restartAfterStop = false;
        return value;
    }

    public boolean restartAfterStop() {
        return restartAfterStop;
    }

    public void onServerStopped() {
        restartInProgress = false;
        restartLockUntil = 0;
        if (expectedStop.get()) {
            sse.send("server", status());
        }
    }

    public void markCrash(Throwable throwable) {
        if (crashDetected.compareAndSet(false, true)) {
            String detail = throwable == null ? "Unknown crash" : throwable.getClass().getSimpleName() + ": " + throwable.getMessage();
            webhook.crash(detail);
            sse.notification("error", "Crash detected: " + detail);
        }
    }

    public boolean crashDetected() {
        return crashDetected.get();
    }

    public boolean expectedStop() {
        return expectedStop.get();
    }

    public boolean autoRestartConfigured() {
        return settings.getBoolean("auto_restart_on_crash", PortalConfig.autoRestartOnCrash)
                && !restartCommand().isBlank();
    }

    public void onJvmShutdown() {
        if (crashDetected.get() && autoRestartConfigured() && !expectedStop.get()) {
            Portalweb.LOGGER.warn("Auto-restarting after crash using configured restart command");
            runCommand(restartCommand());
        }
    }

    public String restartCommand() {
        return settings.get("server_restart_command", PortalConfig.restartCommand);
    }

    public String stopCommand() {
        return settings.get("server_stop_command", PortalConfig.stopCommand);
    }

    private boolean runCommand(String command) {
        if (command == null || command.isBlank()) {
            return false;
        }
        try {
            Path logDir = dataDir.resolve("logs");
            Files.createDirectories(logDir);
            Path logFile = logDir.resolve("server-commands.log");
            ProcessBuilder builder;
            String os = System.getProperty("os.name", "").toLowerCase();
            if (os.contains("win")) {
                builder = new ProcessBuilder("cmd.exe", "/c", command);
            } else {
                builder = new ProcessBuilder("/bin/sh", "-c", command);
            }
            builder.redirectErrorStream(true);
            builder.redirectOutput(ProcessBuilder.Redirect.appendTo(logFile.toFile()));
            builder.start();
            return true;
        } catch (IOException e) {
            Portalweb.LOGGER.error("Could not run server control command", e);
            return false;
        }
    }

    private void ensureLockAvailable() {
        if (restartInProgress && System.currentTimeMillis() < restartLockUntil) {
            long seconds = Math.max(1, (restartLockUntil - System.currentTimeMillis()) / 1000);
            throw new ApiException(409, "Another restart is already in progress. Try again in " + seconds + "s.");
        }
    }

    private void setRestartLock() {
        restartInProgress = true;
        restartLockUntil = System.currentTimeMillis() + 5 * 60_000L;
    }

    private void clearLock() {
        restartInProgress = false;
        restartLockUntil = 0;
    }

    private List<LocalTime> restartTimes() {
        List<LocalTime> times = new ArrayList<>();
        String raw = settings.get("restart_times", "");
        if (raw.isBlank()) {
            return times;
        }
        for (String part : raw.split(",")) {
            try {
                times.add(LocalTime.parse(part.trim()));
            } catch (Exception ignored) {
            }
        }
        return times;
    }

    private int[] warningMinutes() {
        String raw = settings.get("restart_warnings", PortalConfig.restartWarnings);
        String[] parts = raw.split(",");
        List<Integer> values = new ArrayList<>();
        for (String part : parts) {
            try {
                values.add(Integer.parseInt(part.trim()));
            } catch (NumberFormatException ignored) {
            }
        }
        return values.stream().mapToInt(Integer::intValue).toArray();
    }

    private List<Integer> warnings() {
        List<Integer> result = new ArrayList<>();
        for (int value : warningMinutes()) {
            result.add(value);
        }
        return result;
    }

    private static ZonedDateTime nextOccurrence(ZonedDateTime now, LocalTime time) {
        ZonedDateTime today = ZonedDateTime.of(now.toLocalDate(), time, ZoneId.systemDefault());
        return today.isAfter(now) ? today : today.plusDays(1);
    }

    private static String safeReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return "(no reason given)";
        }
        return reason.length() > 300 ? reason.substring(0, 300) : reason;
    }

    private static String actorName(AuthContext actor) {
        return actor == null ? "scheduler" : actor.displayName();
    }
}
