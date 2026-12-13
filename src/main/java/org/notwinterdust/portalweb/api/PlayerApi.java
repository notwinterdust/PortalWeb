package org.notwinterdust.portalweb.api;

import org.notwinterdust.portalweb.auth.AuthContext;
import org.notwinterdust.portalweb.db.LogStore;
import org.notwinterdust.portalweb.db.PlayerStore;
import org.notwinterdust.portalweb.db.PunishmentStore;
import org.notwinterdust.portalweb.db.ReportStore;
import org.notwinterdust.portalweb.game.GameBridge;
import org.notwinterdust.portalweb.service.AuditService;
import org.notwinterdust.portalweb.web.ApiException;
import org.notwinterdust.portalweb.web.HttpContext;
import org.notwinterdust.portalweb.web.Json;
import org.notwinterdust.portalweb.web.Router;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class PlayerApi {
    private final PlayerStore players;
    private final PunishmentStore punishments;
    private final ReportStore reports;
    private final LogStore logs;
    private final GameBridge game;
    private final AuditService audit;

    public PlayerApi(PlayerStore players, PunishmentStore punishments, ReportStore reports, LogStore logs,
                     GameBridge game, AuditService audit) {
        this.players = players;
        this.punishments = punishments;
        this.reports = reports;
        this.logs = logs;
        this.game = game;
        this.audit = audit;
    }

    public void register(Router router) {
        router.get("/api/players", this::search);
        router.get("/api/players/{uuid}", this::profile);
        router.get("/api/players/{uuid}/chat", this::chat);
        router.post("/api/players/{uuid}/notes", this::addNote);
        router.delete("/api/players/{uuid}/notes/{id}", this::deleteNote);
    }

    private void search(HttpContext ctx) {
        ctx.requireAuth();
        String query = ctx.query("q", "");
        int limit = clamp(ctx.queryInt("limit", 25), 1, 100);
        int offset = Math.max(0, ctx.queryInt("offset", 0));
        List<Map<String, Object>> rows = players.search(query, limit, offset);
        for (Map<String, Object> row : rows) {
            enrich(row);
            Json.without(row, "lastIp");
        }
        ctx.ok(Json.list(rows, players.countSearch(query)));
    }

    private void profile(HttpContext ctx) {
        ctx.requireAuth();
        String uuid = ctx.param("uuid");
        Map<String, Object> player = players.get(uuid)
                .orElseThrow(() -> new ApiException(404, "Player not found"));
        Map<String, Object> result = new LinkedHashMap<>(player);
        enrich(result);
        Json.without(result, "lastIp");
        result.put("nameHistory", players.nameHistory(uuid));
        result.put("alts", Json.withoutAll(players.alts(uuid), "sharedIps"));
        result.put("notes", players.notes(uuid));
        result.put("punishments", Json.withoutAll(punishments.historyFor(uuid, String.valueOf(player.get("name")), 100), "targetIp"));
        result.put("activePunishments", Json.withoutAll(punishments.activeFor(uuid), "targetIp"));
        result.put("reports", reports.forPlayer(uuid, String.valueOf(player.get("name")), 100));
        result.put("logins", Json.withoutAll(logs.loginsFor(uuid, 25), "ip"));
        ctx.ok(result);
    }

    private void chat(HttpContext ctx) {
        ctx.requireAuth();
        String uuid = ctx.param("uuid");
        Map<String, Object> player = players.get(uuid)
                .orElseThrow(() -> new ApiException(404, "Player not found"));
        int limit = clamp(ctx.queryInt("limit", 50), 1, 200);
        ctx.ok(Json.list(logs.chatSearch(null, String.valueOf(player.get("name")), null, null, limit, 0), limit));
    }

    private void addNote(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        String uuid = ctx.param("uuid");
        players.get(uuid).orElseThrow(() -> new ApiException(404, "Player not found"));
        String body = Json.required(ctx.jsonBody(), "body");
        if (body.length() > 2000) {
            throw new ApiException(400, "Note is too long");
        }
        long id = players.addNote(uuid, auth.discordId(), auth.displayName(), body.trim());
        audit.log(auth, "player.note", "uuid=" + uuid + " note=" + id, ctx.remoteIp());
        ctx.ok(Map.of("id", id));
    }

    private void deleteNote(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        long id;
        try {
            id = Long.parseLong(ctx.param("id"));
        } catch (NumberFormatException e) {
            throw new ApiException(400, "Invalid note id");
        }
        players.deleteNote(id);
        audit.log(auth, "player.note.delete", "note=" + id, ctx.remoteIp());
        ctx.json(200, Map.of("ok", true));
    }

    private void enrich(Map<String, Object> row) {
        String uuid = String.valueOf(row.get("uuid"));
        boolean online = game.isOnline(uuid);
        row.put("online", online);
        long playtime = row.get("playtimeSeconds") instanceof Number n ? n.longValue() : 0;
        if (online) {
            playtime += game.onlineSeconds(uuid);
            var player = game.player(uuid);
            if (player != null) {
                row.put("world", player.level().dimension().location().toString());
                row.put("x", Math.round(player.getX()));
                row.put("y", Math.round(player.getY()));
                row.put("z", Math.round(player.getZ()));
            }
        }
        row.put("playtimeSeconds", playtime);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
