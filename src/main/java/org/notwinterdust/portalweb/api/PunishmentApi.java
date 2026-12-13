package org.notwinterdust.portalweb.api;

import com.google.gson.JsonObject;
import org.notwinterdust.portalweb.auth.AuthContext;
import org.notwinterdust.portalweb.db.PunishmentStore;
import org.notwinterdust.portalweb.service.PunishmentService;
import org.notwinterdust.portalweb.web.HttpContext;
import org.notwinterdust.portalweb.web.Json;
import org.notwinterdust.portalweb.web.Router;

import java.util.List;
import java.util.Map;

public final class PunishmentApi {
    private final PunishmentStore punishments;
    private final PunishmentService service;

    public PunishmentApi(PunishmentStore punishments, PunishmentService service) {
        this.punishments = punishments;
        this.service = service;
    }

    public void register(Router router) {
        router.get("/api/punishments", this::list);
        router.get("/api/punishments/presets", this::presets);
        router.post("/api/punishments", this::create);
        router.post("/api/punishments/{id}/revoke", this::revoke);
    }

    private void list(HttpContext ctx) {
        ctx.requireAuth();
        boolean active = !"all".equalsIgnoreCase(ctx.query("active", "true"));
        String type = ctx.query("type");
        String query = ctx.query("q", "");
        int limit = Math.max(1, Math.min(200, ctx.queryInt("limit", 50)));
        int offset = Math.max(0, ctx.queryInt("offset", 0));
        List<Map<String, Object>> rows = punishments.list(active, type, query, limit, offset);
        long now = System.currentTimeMillis();
        for (Map<String, Object> row : rows) {
            if (row.get("expiresAt") instanceof Number n) {
                row.put("expired", n.longValue() > 0 && n.longValue() <= now);
            }
        }
        ctx.ok(Json.list(Json.withoutAll(rows, "targetIp"), punishments.count(active, type, query)));
    }

    private void create(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        JsonObject body = ctx.jsonBody();
        String type = Json.required(body, "type");
        String target = Json.required(body, "target");
        String reason = Json.required(body, "reason");
        int duration = Json.intValue(body, "durationMinutes", 0);
        if (duration < 0 || duration > 60 * 24 * 365 * 10) {
            throw new org.notwinterdust.portalweb.web.ApiException(400, "Invalid duration");
        }
        boolean shadow = Json.bool(body, "shadow", false);
        String evidence = Json.str(body, "evidence", null);
        Map<String, Object> created = service.apply(auth, type, target, reason, duration, shadow, evidence);
        ctx.json(201, Json.without(created, "targetIp"));
    }

    private void revoke(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        long id = id(ctx);
        String reason = Json.str(ctx.jsonBody(), "reason", "Revoked from portal");
        service.revoke(auth, id, reason);
        ctx.json(200, Map.of("ok", true));
    }

    private void presets(HttpContext ctx) {
        ctx.requireAuth();
        ctx.ok(Map.of(
                "reasons", List.of(
                        "Griefing", "Harassment", "Hate speech", "Spam", "Advertising",
                        "Cheating or exploits", "Inappropriate build", "Staff disrespect",
                        "Doxxing or threats", "Ban evasion", "Other"
                ),
                "durations", List.of(
                        Map.of("label", "1 hour", "minutes", 60),
                        Map.of("label", "6 hours", "minutes", 360),
                        Map.of("label", "1 day", "minutes", 1440),
                        Map.of("label", "3 days", "minutes", 4320),
                        Map.of("label", "7 days", "minutes", 10080),
                        Map.of("label", "30 days", "minutes", 43200),
                        Map.of("label", "Permanent", "minutes", 0)
                )
        ));
    }

    private static long id(HttpContext ctx) {
        try {
            return Long.parseLong(ctx.param("id"));
        } catch (NumberFormatException e) {
            throw new org.notwinterdust.portalweb.web.ApiException(400, "Invalid punishment id");
        }
    }
}
