package org.notwinterdust.portalweb.api;

import org.notwinterdust.portalweb.db.ApprovalStore;
import org.notwinterdust.portalweb.db.AuditStore;
import org.notwinterdust.portalweb.db.BackupStore;
import org.notwinterdust.portalweb.db.LogStore;
import org.notwinterdust.portalweb.db.PlayerStore;
import org.notwinterdust.portalweb.db.PunishmentStore;
import org.notwinterdust.portalweb.db.ReportStore;
import org.notwinterdust.portalweb.game.GameBridge;
import org.notwinterdust.portalweb.service.ServerControl;
import org.notwinterdust.portalweb.web.HttpContext;
import org.notwinterdust.portalweb.web.Json;
import org.notwinterdust.portalweb.web.Router;

import java.util.LinkedHashMap;
import java.util.Map;

public final class DashboardApi {
    private final ServerControl serverControl;
    private final GameBridge game;
    private final ReportStore reports;
    private final PunishmentStore punishments;
    private final AuditStore audit;
    private final PlayerStore players;
    private final LogStore logs;
    private final BackupStore backups;
    private final ApprovalStore approvals;

    public DashboardApi(ServerControl serverControl, GameBridge game, ReportStore reports,
                        PunishmentStore punishments, AuditStore audit, PlayerStore players,
                        LogStore logs, BackupStore backups, ApprovalStore approvals) {
        this.serverControl = serverControl;
        this.game = game;
        this.reports = reports;
        this.punishments = punishments;
        this.audit = audit;
        this.players = players;
        this.logs = logs;
        this.backups = backups;
        this.approvals = approvals;
    }

    public void register(Router router) {
        router.get("/api/dashboard", this::dashboard);
    }

    private void dashboard(HttpContext ctx) {
        ctx.requireAuth();
        long dayAgo = System.currentTimeMillis() - 24 * 3_600_000L;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("server", serverControl.status());
        result.put("onlinePlayers", game.onlinePlayers());
        result.put("openReports", reports.countOpen());
        result.put("claimedReports", reports.countClaimed());
        result.put("recentReports", reports.recent(5));
        result.put("recentPunishments", Json.withoutAll(punishments.recent(6), "targetIp"));
        result.put("recentAudit", Json.withoutAll(audit.recent(8), "ip"));
        result.put("punishments24h", punishments.countSince(dayAgo));
        result.put("chat24h", logs.chatCountSince(dayAgo));
        result.put("audit24h", audit.countSince(dayAgo));
        result.put("pendingApprovals", approvals.countPending(System.currentTimeMillis()));
        result.put("activePunishments", punishments.countActive());
        result.put("playerCount", players.countSearch(""));
        result.put("backups", backups.list(null).size());
        result.put("backupBytes", backups.totalSize());
        ctx.ok(result);
    }
}
