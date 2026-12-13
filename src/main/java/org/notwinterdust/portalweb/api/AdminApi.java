package org.notwinterdust.portalweb.api;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.notwinterdust.portalweb.auth.AuthContext;
import org.notwinterdust.portalweb.auth.SessionManager;
import org.notwinterdust.portalweb.db.AdminStore;
import org.notwinterdust.portalweb.db.PlayerStore;
import org.notwinterdust.portalweb.db.SettingsStore;
import org.notwinterdust.portalweb.service.ApprovalService;
import org.notwinterdust.portalweb.service.AuditService;
import org.notwinterdust.portalweb.service.RiskGuard;
import org.notwinterdust.portalweb.web.ApiException;
import org.notwinterdust.portalweb.web.HttpContext;
import org.notwinterdust.portalweb.web.Json;
import org.notwinterdust.portalweb.web.Router;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public final class AdminApi {
    private static final Set<String> EDITABLE_SETTINGS = Set.of(
            "site_name",
            "discord_webhook_url",
            "report_notifications",
            "login_alerts",
            "owner_only_risky",
            "require_second_approval",
            "backup_schedule_hours",
            "backup_retention",
            "restart_times",
            "restart_warnings"
    );

    private final AdminStore admins;
    private final PlayerStore players;
    private final SettingsStore settings;
    private final SessionManager sessions;
    private final ApprovalService approvals;
    private final AuditService audit;
    private final RiskGuard risk;

    public AdminApi(AdminStore admins, PlayerStore players, SettingsStore settings, SessionManager sessions,
                    ApprovalService approvals, AuditService audit, RiskGuard risk) {
        this.admins = admins;
        this.players = players;
        this.settings = settings;
        this.sessions = sessions;
        this.approvals = approvals;
        this.audit = audit;
        this.risk = risk;
    }

    public void register(Router router) {
        router.get("/api/admins", this::listAdmins);
        router.post("/api/admins", this::addAdmin);
        router.post("/api/admins/{discordId}/owner", this::setOwner);
        router.post("/api/admins/{discordId}/link", this::linkMinecraft);
        router.delete("/api/admins/{discordId}/link", this::unlinkMinecraft);
        router.delete("/api/admins/{discordId}", this::deleteAdmin);

        router.get("/api/settings", this::getSettings);
        router.post("/api/settings", this::updateSettings);

        router.get("/api/approvals", this::listApprovals);
        router.post("/api/approvals/{id}/approve", this::approve);
    }

    private void listAdmins(HttpContext ctx) {
        ctx.requireAuth();
        ctx.ok(Map.of("items", admins.all()));
    }

    private void addAdmin(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        JsonObject body = ctx.jsonBody();
        String discordId = Json.required(body, "discordId");
        if (!discordId.matches("\\d{5,25}")) {
            throw new ApiException(400, "Invalid Discord user ID");
        }
        String discordName = Json.str(body, "discordName", null);
        boolean owner = Json.bool(body, "owner", false);
        risk.authorize(auth, "admin.change", discordId, body, true, true);
        admins.upsert(discordId, discordName, owner, auth.displayName());
        audit.risky(auth, "admin.upsert", "discordId=" + discordId + " owner=" + owner, ctx.remoteIp());
        ctx.json(201, Map.of("ok", true));
    }

    private void setOwner(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        String discordId = ctx.param("discordId");
        JsonObject body = ctx.jsonBody();
        boolean owner = Json.bool(body, "owner", false);
        risk.authorize(auth, "admin.change", discordId, body, true, true);
        Map<String, Object> existing = admins.find(discordId)
                .orElseThrow(() -> new ApiException(404, "Admin not found"));
        boolean wasOwner = Boolean.TRUE.equals(existing.get("owner"));
        if (wasOwner && !owner && admins.ownerCount() <= 1) {
            throw new ApiException(400, "Cannot remove the last owner");
        }
        admins.setOwner(discordId, owner);
        audit.risky(auth, "admin.owner", "discordId=" + discordId + " owner=" + owner, ctx.remoteIp());
        ctx.ok(Map.of("ok", true));
    }

    private void linkMinecraft(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        String discordId = ctx.param("discordId");
        if (!auth.owner() && !auth.discordId().equals(discordId)) {
            throw new ApiException(403, "Only owners can link other admins");
        }
        admins.find(discordId).orElseThrow(() -> new ApiException(404, "Admin not found"));
        JsonObject body = ctx.jsonBody();
        String query = Json.required(body, "player");
        var player = players.get(query).or(() -> players.byName(query))
                .orElseThrow(() -> new ApiException(404, "Minecraft player not found in database (must have joined at least once)"));
        String uuid = String.valueOf(player.get("uuid"));
        String name = String.valueOf(player.get("name"));
        admins.link(discordId, uuid, name);
        audit.log(auth, "admin.link", discordId + " -> " + name + " (" + uuid + ")", ctx.remoteIp());
        ctx.ok(Map.of("ok", true, "mcUuid", uuid, "mcName", name));
    }

    private void unlinkMinecraft(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        String discordId = ctx.param("discordId");
        if (!auth.owner() && !auth.discordId().equals(discordId)) {
            throw new ApiException(403, "Only owners can unlink other admins");
        }
        admins.unlink(discordId);
        audit.log(auth, "admin.unlink", discordId, ctx.remoteIp());
        ctx.ok(Map.of("ok", true));
    }

    private void deleteAdmin(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        String discordId = ctx.param("discordId");
        if (auth.discordId().equals(discordId)) {
            throw new ApiException(400, "You cannot remove yourself");
        }
        JsonObject body = ctx.bodyText().isBlank() ? new JsonObject() : ctx.jsonBody();
        risk.authorize(auth, "admin.change", discordId, body, true, true);
        Map<String, Object> existing = admins.find(discordId)
                .orElseThrow(() -> new ApiException(404, "Admin not found"));
        if (Boolean.TRUE.equals(existing.get("owner")) && admins.ownerCount() <= 1) {
            throw new ApiException(400, "Cannot remove the last owner");
        }
        admins.delete(discordId);
        sessions.logoutDiscord(discordId);
        audit.risky(auth, "admin.delete", discordId, ctx.remoteIp());
        ctx.ok(Map.of("ok", true));
    }

    private void getSettings(HttpContext ctx) {
        ctx.requireAuth();
        Map<String, String> all = settings.all();
        Map<String, String> filtered = new LinkedHashMap<>();
        for (String key : EDITABLE_SETTINGS) {
            if (all.containsKey(key)) {
                filtered.put(key, all.get(key));
            }
        }
        ctx.ok(Map.of("settings", filtered));
    }

    private void updateSettings(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        risk.requireOwner(auth);
        JsonObject body = ctx.jsonBody();
        Map<String, String> updates = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : body.entrySet()) {
            String key = entry.getKey();
            if (!EDITABLE_SETTINGS.contains(key)) {
                continue;
            }
            String value = entry.getValue().isJsonNull() ? "" : entry.getValue().getAsString();
            updates.put(key, value);
        }
        if (updates.isEmpty()) {
            throw new ApiException(400, "No valid settings provided");
        }
        settings.putAll(updates);
        audit.risky(auth, "settings.update", updates.keySet().toString(), ctx.remoteIp());
        ctx.ok(Map.of("ok", true));
    }

    private void listApprovals(HttpContext ctx) {
        ctx.requireAuth();
        ctx.ok(Map.of("items", approvals.pending()));
    }

    private void approve(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        approvals.approve(auth, ctx.param("id"));
        ctx.ok(Map.of("ok", true));
    }
}
