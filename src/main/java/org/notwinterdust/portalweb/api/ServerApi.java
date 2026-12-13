package org.notwinterdust.portalweb.api;

import com.google.gson.JsonObject;
import org.notwinterdust.portalweb.auth.AuthContext;
import org.notwinterdust.portalweb.service.RiskGuard;
import org.notwinterdust.portalweb.service.ServerControl;
import org.notwinterdust.portalweb.web.HttpContext;
import org.notwinterdust.portalweb.web.Json;
import org.notwinterdust.portalweb.web.RateLimiter;
import org.notwinterdust.portalweb.web.Router;

import java.util.Map;

public final class ServerApi {
    private final ServerControl serverControl;
    private final RiskGuard risk;
    private final RateLimiter rateLimiter;

    public ServerApi(ServerControl serverControl, RiskGuard risk, RateLimiter rateLimiter) {
        this.serverControl = serverControl;
        this.risk = risk;
        this.rateLimiter = rateLimiter;
    }

    public void register(Router router) {
        router.get("/api/server/status", this::status);
        router.get("/api/server/schedule", this::scheduleList);
        router.post("/api/server/restart", this::restart);
        router.post("/api/server/stop", this::stop);
        router.post("/api/server/schedule", this::scheduleUpdate);
    }

    private void status(HttpContext ctx) {
        ctx.requireAuth();
        ctx.ok(serverControl.status());
    }

    private void scheduleList(HttpContext ctx) {
        ctx.requireAuth();
        ctx.ok(Map.of("restarts", serverControl.nextRestarts()));
    }

    private void restart(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        rateLimiter.require("server-power:" + auth.discordId(), 6, 60_000L);
        JsonObject body = ctx.jsonBody();
        String reason = Json.str(body, "reason", "Restarted from PortalWeb");
        boolean backup = Json.bool(body, "backup", true);
        risk.authorize(auth, "server.restart", reason, body, true, true);
        ctx.ok(serverControl.restart(auth, reason, backup));
    }

    private void stop(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        rateLimiter.require("server-power:" + auth.discordId(), 6, 60_000L);
        JsonObject body = ctx.jsonBody();
        String reason = Json.str(body, "reason", "Stopped from PortalWeb");
        boolean backup = Json.bool(body, "backup", false);
        risk.authorize(auth, "server.stop", reason, body, true, true);
        ctx.ok(serverControl.stop(auth, reason, backup));
    }

    private void scheduleUpdate(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        JsonObject body = ctx.jsonBody();
        risk.authorize(auth, "server.restart", "schedule", body, false, true);
        String times = Json.str(body, "times", "");
        String warnings = Json.str(body, "warnings", "10,5,1");
        serverControl.schedule(auth, times, warnings);
        ctx.ok(Map.of("ok", true, "restarts", serverControl.nextRestarts()));
    }
}

