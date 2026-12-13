package org.notwinterdust.portalweb.api;

import org.notwinterdust.portalweb.db.AuditStore;
import org.notwinterdust.portalweb.db.LogStore;
import org.notwinterdust.portalweb.web.HttpContext;
import org.notwinterdust.portalweb.web.Json;
import org.notwinterdust.portalweb.web.Router;

public final class LogApi {
    private final LogStore logs;
    private final AuditStore audit;

    public LogApi(LogStore logs, AuditStore audit) {
        this.logs = logs;
        this.audit = audit;
    }

    public void register(Router router) {
        router.get("/api/logs/chat", this::chat);
        router.get("/api/logs/chat/{id}/context", this::chatContext);
        router.get("/api/logs/commands", this::commands);
        router.get("/api/logs/blocks", this::blocks);
        router.get("/api/logs/logins", this::logins);
        router.get("/api/audit", this::auditLog);
    }

    private void chat(HttpContext ctx) {
        ctx.requireAuth();
        String q = ctx.query("q");
        String player = ctx.query("player");
        Long from = time(ctx.queryLong("from", 0));
        Long to = time(ctx.queryLong("to", 0));
        int limit = limit(ctx);
        int offset = Math.max(0, ctx.queryInt("offset", 0));
        ctx.ok(Json.list(logs.chatSearch(q, player, from, to, limit, offset),
                logs.chatCount(q, player, from, to)));
    }

    private void chatContext(HttpContext ctx) {
        ctx.requireAuth();
        long id;
        try {
            id = Long.parseLong(ctx.param("id"));
        } catch (NumberFormatException e) {
            throw new org.notwinterdust.portalweb.web.ApiException(400, "Invalid log id");
        }
        int radius = Math.max(1, Math.min(50, ctx.queryInt("radius", 10)));
        ctx.ok(Json.list(logs.chatContext(id, radius), radius * 2 + 1L));
    }

    private void commands(HttpContext ctx) {
        ctx.requireAuth();
        String q = ctx.query("q");
        String player = ctx.query("player");
        int limit = limit(ctx);
        int offset = Math.max(0, ctx.queryInt("offset", 0));
        ctx.ok(Json.list(logs.commandSearch(q, player, limit, offset), logs.commandCount(q, player)));
    }

    private void blocks(HttpContext ctx) {
        ctx.requireAuth();
        String player = ctx.query("player");
        String action = ctx.query("action");
        String block = ctx.query("block");
        int limit = limit(ctx);
        int offset = Math.max(0, ctx.queryInt("offset", 0));
        ctx.ok(Json.list(logs.blockSearch(player, action, block, limit, offset), logs.blockCount(player, action, block)));
    }

    private void logins(HttpContext ctx) {
        ctx.requireAuth();
        String player = ctx.query("player");
        int limit = limit(ctx);
        int offset = Math.max(0, ctx.queryInt("offset", 0));
        ctx.ok(Json.list(Json.withoutAll(logs.loginSearch(player, limit, offset), "ip"),
                logs.loginCount(player)));
    }

    private void auditLog(HttpContext ctx) {
        ctx.requireAuth();
        String q = ctx.query("q");
        String risk = ctx.query("risk");
        int limit = limit(ctx);
        int offset = Math.max(0, ctx.queryInt("offset", 0));
        ctx.ok(Json.list(Json.withoutAll(audit.list(q, risk, limit, offset), "ip"), audit.count(q, risk)));
    }

    private static int limit(HttpContext ctx) {
        return Math.max(1, Math.min(500, ctx.queryInt("limit", 100)));
    }

    private static Long time(long value) {
        return value <= 0 ? null : value;
    }
}
