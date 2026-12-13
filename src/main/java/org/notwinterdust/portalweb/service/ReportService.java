package org.notwinterdust.portalweb.service;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import net.minecraft.server.level.ServerPlayer;
import org.notwinterdust.portalweb.auth.AuthContext;
import org.notwinterdust.portalweb.db.LogStore;
import org.notwinterdust.portalweb.db.PlayerStore;
import org.notwinterdust.portalweb.db.ReportStore;
import org.notwinterdust.portalweb.db.SettingsStore;
import org.notwinterdust.portalweb.game.GameBridge;
import org.notwinterdust.portalweb.web.ApiException;
import org.notwinterdust.portalweb.web.Json;
import org.notwinterdust.portalweb.web.SseHub;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class ReportService {
    private final ReportStore reports;
    private final PlayerStore players;
    private final LogStore logs;
    private final SettingsStore settings;
    private final GameBridge game;
    private final AuditService audit;
    private final DiscordWebhook webhook;
    private final SseHub sse;

    public ReportService(ReportStore reports, PlayerStore players, LogStore logs, SettingsStore settings,
                         GameBridge game, AuditService audit, DiscordWebhook webhook, SseHub sse) {
        this.reports = reports;
        this.players = players;
        this.logs = logs;
        this.settings = settings;
        this.game = game;
        this.audit = audit;
        this.webhook = webhook;
        this.sse = sse;
    }

    public long createFromGame(ServerPlayer reporter, String targetName, String reason) {
        String targetUuid = null;
        String resolvedName = targetName;
        ServerPlayer onlineTarget = game.playerByName(targetName);
        if (onlineTarget != null) {
            targetUuid = onlineTarget.getStringUUID();
            resolvedName = onlineTarget.getGameProfile().getName();
        } else {
            Optional<Map<String, Object>> stored = players.byName(targetName);
            if (stored.isPresent()) {
                targetUuid = String.valueOf(stored.get().get("uuid"));
                resolvedName = String.valueOf(stored.get().get("name"));
            }
        }
        String world = reporter.level().dimension().location().toString();
        String context = Json.stringify(contextFor(targetUuid, resolvedName, System.currentTimeMillis()));
        long id = reports.create(reporter.getStringUUID(), reporter.getGameProfile().getName(),
                targetUuid, resolvedName, reason, world, reporter.getX(), reporter.getY(), reporter.getZ(), context);
        audit.log(null, reporter.getGameProfile().getName(), "report.create",
                "id=" + id + " target=" + resolvedName + " reason=" + reason, "in-game", "NORMAL");
        sse.send("report", Map.of("id", id, "target", resolvedName, "status", "OPEN"));
        if (settings.getBoolean("report_notifications", true)) {
            webhook.report(reporter.getGameProfile().getName(), resolvedName, reason, id);
        }
        return id;
    }

    public Map<String, Object> details(long id) {
        Map<String, Object> report = reports.get(id).orElseThrow(() -> new ApiException(404, "Report not found"));
        Map<String, Object> result = new LinkedHashMap<>(report);
        result.put("comments", reports.comments(id));
        result.put("attachments", reports.attachments(id));
        String context = report.get("context") == null ? null : String.valueOf(report.get("context"));
        if (context != null && !context.isBlank()) {
            try {
                JsonElement parsed = JsonParser.parseString(context);
                result.put("chatContext", parsed);
            } catch (Exception e) {
                result.put("chatContext", List.of());
            }
        } else {
            result.put("chatContext", List.of());
        }
        Object createdAt = report.get("createdAt");
        if (createdAt instanceof Number n) {
            result.put("evidence", contextFor(
                    report.get("targetUuid") == null ? null : String.valueOf(report.get("targetUuid")),
                    report.get("targetName") == null ? null : String.valueOf(report.get("targetName")),
                    n.longValue()));
        }
        return result;
    }

    public void claim(AuthContext actor, long id) {
        Map<String, Object> report = require(id);
        if ("CLOSED".equals(report.get("status"))) {
            throw new ApiException(400, "Report is already closed");
        }
        if ("CLAIMED".equals(report.get("status"))) {
            if (String.valueOf(report.get("claimedBy")).equals(actor.discordId())) {
                return;
            }
            throw new ApiException(409, "Already claimed by " + report.get("claimedByName"));
        }
        if (!reports.claim(id, actor.discordId(), actor.displayName())) {
            throw new ApiException(409, "Report was claimed by someone else");
        }
        audit.log(actor, "report.claim", "id=" + id, actor.ip());
        sse.send("report", Map.of("id", id, "status", "CLAIMED", "claimedBy", actor.displayName()));
    }

    public void unclaim(AuthContext actor, long id) {
        Map<String, Object> report = require(id);
        if (!"CLAIMED".equals(report.get("status"))) {
            throw new ApiException(400, "Report is not claimed");
        }
        boolean privileged = actor.owner() || String.valueOf(report.get("claimedBy")).equals(actor.discordId());
        if (!privileged) {
            throw new ApiException(403, "Only the claimant or an owner can release this report");
        }
        reports.unclaim(id, actor.discordId(), actor.owner());
        audit.log(actor, "report.unclaim", "id=" + id, actor.ip());
        sse.send("report", Map.of("id", id, "status", "OPEN"));
    }

    public void close(AuthContext actor, long id, String reason) {
        Map<String, Object> report = require(id);
        if ("CLOSED".equals(report.get("status"))) {
            throw new ApiException(400, "Report is already closed");
        }
        if (reason == null || reason.isBlank()) {
            throw new ApiException(400, "A closing reason is required");
        }
        reports.close(id, actor.discordId(), actor.displayName(), reason.trim());
        audit.log(actor, "report.close", "id=" + id + " reason=" + reason.trim(), actor.ip());
        sse.send("report", Map.of("id", id, "status", "CLOSED"));
    }

    public void reopen(AuthContext actor, long id) {
        require(id);
        reports.reopen(id);
        audit.risky(actor, "report.reopen", "id=" + id, actor.ip());
        sse.send("report", Map.of("id", id, "status", "OPEN"));
    }

    public long comment(AuthContext actor, long id, String body) {
        require(id);
        if (body == null || body.isBlank()) {
            throw new ApiException(400, "Comment cannot be empty");
        }
        long commentId = reports.addComment(id, actor.discordId(), actor.displayName(), body.trim());
        sse.send("report", Map.of("id", id, "comment", true));
        return commentId;
    }

    public long attach(AuthContext actor, long id, String url, String label) {
        require(id);
        if (url == null || url.isBlank() || url.length() > 1500) {
            throw new ApiException(400, "A valid attachment URL is required");
        }
        if (!(url.startsWith("https://") || url.startsWith("http://") || url.startsWith("/uploads/"))) {
            throw new ApiException(400, "Attachment must be an http(s) URL or an uploaded file");
        }
        long attachmentId = reports.addAttachment(id, url, label == null || label.isBlank() ? null : label.trim());
        audit.log(actor, "report.attach", "id=" + id + " url=" + url, actor.ip());
        return attachmentId;
    }

    public void deleteAttachment(AuthContext actor, long id, long attachmentId) {
        require(id);
        reports.deleteAttachment(id, attachmentId);
        audit.log(actor, "report.attachment.delete", "id=" + id + " attachment=" + attachmentId, actor.ip());
    }

    public Map<String, Object> context(long id) {
        Map<String, Object> report = require(id);
        long time = report.get("createdAt") instanceof Number n ? n.longValue() : System.currentTimeMillis();
        return Map.of("chat", contextFor(
                report.get("targetUuid") == null ? null : String.valueOf(report.get("targetUuid")),
                report.get("targetName") == null ? null : String.valueOf(report.get("targetName")), time));
    }

    private List<Map<String, Object>> contextFor(String uuid, String name, long time) {
        if (uuid != null && name != null) {
            List<Map<String, Object>> messages = logs.chatForPlayerAround(uuid, name, time, 5 * 60_000L, 100);
            if (!messages.isEmpty()) {
                return messages;
            }
        }
        return logs.chatAround(time, 60);
    }

    private Map<String, Object> require(long id) {
        return reports.get(id).orElseThrow(() -> new ApiException(404, "Report not found"));
    }
}
