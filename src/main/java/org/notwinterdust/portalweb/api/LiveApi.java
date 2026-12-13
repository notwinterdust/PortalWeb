package org.notwinterdust.portalweb.api;

import com.google.gson.JsonObject;
import org.notwinterdust.portalweb.auth.AuthContext;
import org.notwinterdust.portalweb.db.LogStore;
import org.notwinterdust.portalweb.game.ConsoleLog;
import org.notwinterdust.portalweb.game.GameBridge;
import org.notwinterdust.portalweb.service.AuditService;
import org.notwinterdust.portalweb.service.PunishmentService;
import org.notwinterdust.portalweb.service.RiskGuard;
import org.notwinterdust.portalweb.service.ServerControl;
import org.notwinterdust.portalweb.web.ApiException;
import org.notwinterdust.portalweb.web.HttpContext;
import org.notwinterdust.portalweb.web.Json;
import org.notwinterdust.portalweb.web.Router;
import org.notwinterdust.portalweb.web.SseHub;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public final class LiveApi {
    private final GameBridge game;
    private final ServerControl serverControl;
    private final LogStore logs;
    private final ConsoleLog console;
    private final PunishmentService punishments;
    private final AuditService audit;
    private final RiskGuard risk;
    private final SseHub sse;

    public LiveApi(GameBridge game, ServerControl serverControl, LogStore logs, ConsoleLog console,
                   PunishmentService punishments, AuditService audit, RiskGuard risk, SseHub sse) {
        this.game = game;
        this.serverControl = serverControl;
        this.logs = logs;
        this.console = console;
        this.punishments = punishments;
        this.audit = audit;
        this.risk = risk;
        this.sse = sse;
    }

    public void register(Router router) {
        router.get("/api/live/players", ctx -> {
            ctx.requireAuth();
            ctx.ok(game.onlinePlayers());
        });
        router.get("/api/live/status", ctx -> {
            ctx.requireAuth();
            ctx.ok(serverControl.status());
        });
        router.get("/api/live/chat", ctx -> {
            ctx.requireAuth();
            int limit = Math.max(1, Math.min(300, ctx.queryInt("limit", 100)));
            ctx.ok(Json.list(logs.recentChat(limit), limit));
        });
        router.get("/api/live/console", this::consoleSnapshot);
        router.post("/api/live/console", this::consoleCommand);
        router.post("/api/live/{uuid}/kick", this::kick);
        router.post("/api/live/{uuid}/mute", this::mute);
        router.post("/api/live/{uuid}/freeze", this::freeze);
        router.post("/api/live/{uuid}/teleport", this::teleport);
        router.post("/api/live/broadcast", this::broadcast);
        router.get("/api/events", this::events);
    }

    private void consoleSnapshot(HttpContext ctx) {
        ctx.requireAuth();
        long after = ctx.queryLong("after", 0);
        int limit = Math.max(1, Math.min(1000, ctx.queryInt("limit", 400)));
        ctx.ok(Map.of("latest", console.latestSequence(), "lines", console.after(after, limit)));
    }

    private void consoleCommand(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        JsonObject body = ctx.jsonBody();
        String command = Json.required(body, "command");
        risk.authorize(auth, "console.command", command, body, true, true);
        serverControl.runConsole(auth, command);
        ctx.ok(Map.of("ok", true));
    }

    private void kick(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        JsonObject body = ctx.jsonBody();
        String reason = Json.str(body, "reason", "Kicked by staff");
        punishments.apply(auth, "KICK", ctx.param("uuid"), reason, 0, false, null);
        ctx.ok(Map.of("ok", true));
    }

    private void mute(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        JsonObject body = ctx.jsonBody();
        String reason = Json.str(body, "reason", "Muted by staff");
        int minutes = Json.intValue(body, "durationMinutes", 60);
        boolean shadow = Json.bool(body, "shadow", false);
        ctx.ok(punishments.apply(auth, "MUTE", ctx.param("uuid"), reason, minutes, shadow, null));
    }

    private void freeze(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        JsonObject body = ctx.jsonBody();
        boolean frozen = Json.bool(body, "frozen", true);
        String uuid = ctx.param("uuid");
        var player = game.player(uuid);
        if (player == null) {
            throw new ApiException(404, "Player is not online");
        }
        boolean changed = frozen ? game.freeze(uuid) : game.unfreeze(uuid);
        if (!changed) {
            throw new ApiException(400, frozen ? "Could not freeze player" : "Player was not frozen");
        }
        String name = player.getGameProfile().getName();
        audit.log(auth, frozen ? "live.freeze" : "live.unfreeze", name + " (" + uuid + ")", ctx.remoteIp());
        game.broadcast("[Staff] " + name + (frozen ? " was frozen" : " was unfrozen") + " by " + auth.displayName());
        sse.send("players", game.onlinePlayers());
        ctx.ok(Map.of("ok", true));
    }

    private void teleport(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        JsonObject body = ctx.jsonBody();
        double x = Json.doubleValue(body, "x", Double.NaN);
        double y = Json.doubleValue(body, "y", Double.NaN);
        double z = Json.doubleValue(body, "z", Double.NaN);
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || Math.abs(x) > 30_000_000 || Math.abs(y) > 30_000_000 || Math.abs(z) > 30_000_000) {
            throw new ApiException(400, "Invalid coordinates");
        }
        String uuid = ctx.param("uuid");
        var player = game.player(uuid);
        if (player == null) {
            throw new ApiException(404, "Player is not online");
        }
        if (!game.teleport(uuid, x, y, z)) {
            throw new ApiException(500, "Teleport failed");
        }
        audit.log(auth, "live.teleport", player.getGameProfile().getName() + " -> " + x + "," + y + "," + z, ctx.remoteIp());
        ctx.ok(Map.of("ok", true));
    }

    private void broadcast(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        JsonObject body = ctx.jsonBody();
        String message = Json.required(body, "message");
        if (message.length() > 500) {
            throw new ApiException(400, "Message is too long");
        }
        boolean staffOnly = Json.bool(body, "staffOnly", false);
        String prefix = staffOnly ? "[Staff] " : "[Broadcast] ";
        if (staffOnly) {
            var server = game.server();
            if (server != null) {
                for (var player : server.getPlayerList().getPlayers()) {
                    if (player.hasPermissions(2)) {
                        player.sendSystemMessage(net.minecraft.network.chat.Component.literal(prefix + message));
                    }
                }
            }
        } else {
            game.broadcast(prefix + message);
        }
        audit.log(auth, staffOnly ? "live.staffchat" : "live.broadcast", message, ctx.remoteIp());
        sse.send("chat", Map.of("time", System.currentTimeMillis(), "name", auth.displayName(),
                "message", prefix + message, "staff", true));
        ctx.ok(Map.of("ok", true));
    }

    private void events(HttpContext ctx) throws IOException {
        ctx.requireAuth();
        var exchange = ctx.exchange();
        exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("Connection", "keep-alive");
        exchange.getResponseHeaders().set("X-Accel-Buffering", "no");
        exchange.sendResponseHeaders(200, 0);
        SseHub.Client client = sse.register();
        try (OutputStream out = exchange.getResponseBody()) {
            writeEvent(out, Json.stringify(Map.of("type", "hello", "data", Map.of(
                    "server", serverControl.status(),
                    "latestConsole", console.latestSequence()
            ))));
            while (!Thread.currentThread().isInterrupted()) {
                String message = client.queue().poll(20, TimeUnit.SECONDS);
                if (message == null) {
                    out.write(": ping\n\n".getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    continue;
                }
                out.write(("data: " + message + "\n\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
        } finally {
            sse.remove(client);
            exchange.close();
        }
    }

    private static void writeEvent(OutputStream out, String json) throws IOException {
        out.write(("data: " + json + "\n\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static List<Map<String, Object>> empty() {
        return List.of();
    }
}
