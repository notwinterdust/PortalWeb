package org.notwinterdust.portalweb.api;

import com.google.gson.JsonObject;
import org.notwinterdust.portalweb.auth.AuthContext;
import org.notwinterdust.portalweb.db.BackupStore;
import org.notwinterdust.portalweb.service.BackupService;
import org.notwinterdust.portalweb.service.RiskGuard;
import org.notwinterdust.portalweb.web.ApiException;
import org.notwinterdust.portalweb.web.HttpContext;
import org.notwinterdust.portalweb.web.Json;
import org.notwinterdust.portalweb.web.RateLimiter;
import org.notwinterdust.portalweb.web.Router;

import java.util.Map;

public final class BackupApi {
    private final BackupService backups;
    private final BackupStore store;
    private final RiskGuard risk;
    private final RateLimiter rateLimiter;

    public BackupApi(BackupService backups, BackupStore store, RiskGuard risk, RateLimiter rateLimiter) {
        this.backups = backups;
        this.store = store;
        this.risk = risk;
        this.rateLimiter = rateLimiter;
    }

    public void register(Router router) {
        router.get("/api/backups", this::list);
        router.post("/api/backups", this::create);
        router.post("/api/backups/{id}/restore", this::restore);
        router.post("/api/backups/pending/cancel", this::cancelPending);
        router.delete("/api/backups/{id}", this::delete);
    }

    private void list(HttpContext ctx) {
        ctx.requireAuth();
        String type = ctx.query("type");
        ctx.ok(Map.of(
                "items", backups.list(type),
                "totalBytes", store.totalSize(),
                "pending", backups.pending().orElse(Map.of())
        ));
    }

    private void create(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        rateLimiter.require("backup-create:" + auth.discordId(), 6, 60_000L);
        JsonObject body = ctx.jsonBody();
        String type = Json.str(body, "type", "FULL");
        String note = Json.str(body, "note", "Manual backup");
        risk.authorize(auth, "backup.create", type, body, true, true);
        ctx.json(201, backups.create(auth, type, note));
    }

    private void restore(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        rateLimiter.require("backup-restore:" + auth.discordId(), 4, 60_000L);
        long id = parseId(ctx);
        JsonObject body = ctx.jsonBody();
        risk.authorize(auth, "backup.restore", String.valueOf(id), body, true, true);
        ctx.ok(backups.stageRestore(auth, id));
    }

    private void cancelPending(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        risk.requireOwner(auth);
        backups.cancelPending(auth);
        ctx.ok(Map.of("ok", true));
    }

    private void delete(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        long id = parseId(ctx);
        JsonObject body = ctx.bodyText().isBlank() ? new JsonObject() : ctx.jsonBody();
        risk.authorize(auth, "backup.delete", String.valueOf(id), body, true, true);
        backups.delete(auth, id);
        ctx.ok(Map.of("ok", true));
    }

    private static long parseId(HttpContext ctx) {
        try {
            return Long.parseLong(ctx.param("id"));
        } catch (NumberFormatException e) {
            throw new ApiException(400, "Invalid backup id");
        }
    }
}

