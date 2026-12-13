package org.notwinterdust.portalweb;

import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.common.NeoForge;
import org.notwinterdust.portalweb.api.AdminApi;
import org.notwinterdust.portalweb.api.AuthApi;
import org.notwinterdust.portalweb.api.BackupApi;
import org.notwinterdust.portalweb.api.DashboardApi;
import org.notwinterdust.portalweb.api.LiveApi;
import org.notwinterdust.portalweb.api.LogApi;
import org.notwinterdust.portalweb.api.ModApi;
import org.notwinterdust.portalweb.api.PlayerApi;
import org.notwinterdust.portalweb.api.PunishmentApi;
import org.notwinterdust.portalweb.api.ReportApi;
import org.notwinterdust.portalweb.api.ServerApi;
import org.notwinterdust.portalweb.auth.DiscordOAuth;
import org.notwinterdust.portalweb.auth.SessionManager;
import org.notwinterdust.portalweb.db.AdminStore;
import org.notwinterdust.portalweb.db.ApprovalStore;
import org.notwinterdust.portalweb.db.AuditStore;
import org.notwinterdust.portalweb.db.BackupStore;
import org.notwinterdust.portalweb.db.Database;
import org.notwinterdust.portalweb.db.LogStore;
import org.notwinterdust.portalweb.db.ModStore;
import org.notwinterdust.portalweb.db.PlayerStore;
import org.notwinterdust.portalweb.db.PunishmentStore;
import org.notwinterdust.portalweb.db.ReportStore;
import org.notwinterdust.portalweb.db.SessionStore;
import org.notwinterdust.portalweb.db.SettingsStore;
import org.notwinterdust.portalweb.game.ConsoleLog;
import org.notwinterdust.portalweb.game.GameBridge;
import org.notwinterdust.portalweb.game.GameEvents;
import org.notwinterdust.portalweb.service.ApprovalService;
import org.notwinterdust.portalweb.service.AuditService;
import org.notwinterdust.portalweb.service.BackupService;
import org.notwinterdust.portalweb.service.ConfirmationService;
import org.notwinterdust.portalweb.service.DiscordWebhook;
import org.notwinterdust.portalweb.service.ModService;
import org.notwinterdust.portalweb.service.ModpackService;
import org.notwinterdust.portalweb.service.PunishmentService;
import org.notwinterdust.portalweb.service.ReportService;
import org.notwinterdust.portalweb.service.RiskGuard;
import org.notwinterdust.portalweb.service.ServerControl;
import org.notwinterdust.portalweb.web.Router;
import org.notwinterdust.portalweb.web.SseHub;
import org.notwinterdust.portalweb.web.WebServer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class PortalService {
    private final Database db;
    private final WebServer web;
    private final SseHub sse;
    private final ConsoleLog consoleLog;
    private final GameBridge game;
    private final GameEvents gameEvents;
    private final ServerControl serverControl;
    private final BackupService backups;
    private final ScheduledExecutorService scheduler;
    private final Thread shutdownHook;

    private PortalService(Database db, WebServer web, SseHub sse, ConsoleLog consoleLog, GameBridge game,
                          GameEvents gameEvents, ServerControl serverControl, BackupService backups,
                          ScheduledExecutorService scheduler, Thread shutdownHook) {
        this.db = db;
        this.web = web;
        this.sse = sse;
        this.consoleLog = consoleLog;
        this.game = game;
        this.gameEvents = gameEvents;
        this.serverControl = serverControl;
        this.backups = backups;
        this.scheduler = scheduler;
        this.shutdownHook = shutdownHook;
    }

    public static PortalService start(MinecraftServer server) throws Exception {
        Path serverDir = server.getServerDirectory();
        Path dataDir;
        if (PortalConfig.dataDirectory == null || PortalConfig.dataDirectory.isBlank()) {
            dataDir = serverDir.resolve("config").resolve("portalweb");
        } else {
            Path configured = Path.of(PortalConfig.dataDirectory);
            dataDir = configured.isAbsolute() ? configured : serverDir.resolve(configured);
        }
        Files.createDirectories(dataDir);

        Database db = new Database(dataDir.resolve("portalweb.db"));
        SettingsStore settings = new SettingsStore(db);
        AdminStore admins = new AdminStore(db);
        SessionStore sessionStore = new SessionStore(db);
        PlayerStore players = new PlayerStore(db);
        PunishmentStore punishmentStore = new PunishmentStore(db);
        ReportStore reportStore = new ReportStore(db);
        LogStore logs = new LogStore(db);
        BackupStore backupStore = new BackupStore(db);
        ModStore modStore = new ModStore(db);
        AuditStore auditStore = new AuditStore(db);
        ApprovalStore approvalStore = new ApprovalStore(db);

        settings.defaults(Map.of(
                "site_name", PortalConfig.siteName,
                "discord_webhook_url", PortalConfig.webhookUrl == null ? "" : PortalConfig.webhookUrl,
                "owner_only_risky", String.valueOf(PortalConfig.ownerOnlyRisky),
                "require_second_approval", String.valueOf(PortalConfig.requireSecondApproval),
                "report_notifications", "true",
                "login_alerts", "true",
                "backup_schedule_hours", "0",
                "backup_retention", "10",
                "restart_times", "",
                "restart_warnings", PortalConfig.restartWarnings
        ));
        admins.syncConfig(PortalConfig.ownerDiscordIds, PortalConfig.adminDiscordIds);

        SseHub sse = new SseHub();
        DiscordWebhook webhook = new DiscordWebhook(settings);
        AuditService audit = new AuditService(auditStore);
        ConsoleLog consoleLog = new ConsoleLog(sse);
        GameBridge game = new GameBridge(players);
        game.attach(server);
        consoleLog.install();

        BackupService backups = new BackupService(dataDir, settings, backupStore, game, audit, webhook);
        ModService mods = new ModService(dataDir, settings, modStore, backups, audit, webhook);
        ModpackService modpack = new ModpackService(dataDir, mods, settings, audit);
        PunishmentService punishments = new PunishmentService(punishmentStore, players, game, audit, webhook, sse);
        ReportService reports = new ReportService(reportStore, players, logs, settings, game, audit, webhook, sse);
        ConfirmationService confirmations = new ConfirmationService();
        ApprovalService approvals = new ApprovalService(approvalStore, audit, sse);
        RiskGuard risk = new RiskGuard(settings, confirmations, approvals);
        ServerControl serverControl = new ServerControl(dataDir, settings, game, backups, audit, webhook, sse);
        DiscordOAuth oauth = new DiscordOAuth();
        SessionManager sessions = new SessionManager(sessionStore, admins);

        Router router = new Router();
        WebServer web = new WebServer(router, sessions);

        new AuthApi(sessions, oauth, admins, sessionStore, settings, audit, webhook, sse, game, confirmations, web.rateLimiter()).register(router);
        new DashboardApi(serverControl, game, reportStore, punishmentStore, auditStore, players, logs, backupStore, approvalStore).register(router);
        new PlayerApi(players, punishmentStore, reportStore, logs, game, audit).register(router);
        new PunishmentApi(punishmentStore, punishments).register(router);
        new ReportApi(reportStore, reports).register(router);
        new LogApi(logs, auditStore).register(router);
        new LiveApi(game, serverControl, logs, consoleLog, punishments, audit, risk, sse).register(router);
        new ServerApi(serverControl, risk, web.rateLimiter()).register(router);
        new ModApi(dataDir, mods, modpack, risk, web.rateLimiter()).register(router);
        new BackupApi(backups, backupStore, risk, web.rateLimiter()).register(router);
        new AdminApi(admins, players, settings, sessions, approvals, audit, risk).register(router);

        GameEvents gameEvents = new GameEvents(players, logs, settings, punishments, reports, game, sse, webhook);
        NeoForge.EVENT_BUS.register(gameEvents);

        web.start();

        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "PortalWeb-Scheduler");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleAtFixedRate(() -> {
            try {
                serverControl.tick();
                backups.scheduledTick();
                sessions.cleanup();
                punishments.expire();
            } catch (Throwable t) {
                Portalweb.LOGGER.warn("PortalWeb scheduler tick failed", t);
            }
        }, 15, 30, TimeUnit.SECONDS);

        Thread shutdownHook = new Thread(() -> {
            try {
                backups.applyPendingRestore();
            } catch (Throwable ignored) {
            }
            serverControl.onJvmShutdown();
        }, "PortalWeb-Shutdown");
        Runtime.getRuntime().addShutdownHook(shutdownHook);

        return new PortalService(db, web, sse, consoleLog, game, gameEvents, serverControl, backups, scheduler, shutdownHook);
    }

    public void stop() {
        try {
            Runtime.getRuntime().removeShutdownHook(shutdownHook);
        } catch (IllegalStateException ignored) {
        }
        scheduler.shutdownNow();
        NeoForge.EVENT_BUS.unregister(gameEvents);
        gameEvents.close();
        serverControl.onServerStopped();
        try {
            backups.applyPendingRestore();
        } catch (Throwable t) {
            Portalweb.LOGGER.error("Failed to apply pending restore on stop", t);
        }
        game.detach();
        consoleLog.uninstall();
        web.stop();
        db.close();
        serverControl.onJvmShutdown();
    }
}
