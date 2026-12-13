package org.notwinterdust.portalweb.api;

import org.notwinterdust.portalweb.PortalConfig;
import org.notwinterdust.portalweb.auth.AuthContext;
import org.notwinterdust.portalweb.auth.DiscordOAuth;
import org.notwinterdust.portalweb.auth.SessionManager;
import org.notwinterdust.portalweb.db.AdminStore;
import org.notwinterdust.portalweb.db.SessionStore;
import org.notwinterdust.portalweb.db.SettingsStore;
import org.notwinterdust.portalweb.game.GameBridge;
import org.notwinterdust.portalweb.service.AuditService;
import org.notwinterdust.portalweb.service.ConfirmationService;
import org.notwinterdust.portalweb.service.DiscordWebhook;
import org.notwinterdust.portalweb.web.ApiException;
import org.notwinterdust.portalweb.web.HttpContext;
import org.notwinterdust.portalweb.web.Json;
import org.notwinterdust.portalweb.web.RateLimiter;
import org.notwinterdust.portalweb.web.Router;
import org.notwinterdust.portalweb.web.SseHub;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

public final class AuthApi {
    private final SessionManager sessions;
    private final DiscordOAuth oauth;
    private final AdminStore admins;
    private final SessionStore sessionStore;
    private final SettingsStore settings;
    private final AuditService audit;
    private final DiscordWebhook webhook;
    private final SseHub sse;
    private final GameBridge game;
    private final ConfirmationService confirmations;
    private final RateLimiter rateLimiter;

    public AuthApi(SessionManager sessions, DiscordOAuth oauth, AdminStore admins, SessionStore sessionStore,
                   SettingsStore settings, AuditService audit, DiscordWebhook webhook, SseHub sse,
                   GameBridge game, ConfirmationService confirmations, RateLimiter rateLimiter) {
        this.sessions = sessions;
        this.oauth = oauth;
        this.admins = admins;
        this.sessionStore = sessionStore;
        this.settings = settings;
        this.audit = audit;
        this.webhook = webhook;
        this.sse = sse;
        this.game = game;
        this.confirmations = confirmations;
        this.rateLimiter = rateLimiter;
    }

    public void register(Router router) {
        router.get("/auth/discord/login", this::login);
        router.get("/auth/discord/callback", this::callback);
        router.get("/api/me", this::me);
        router.post("/api/logout", this::logout);
        router.post("/api/confirm", this::confirm);
    }

    private void login(HttpContext ctx) {
        rateLimiter.require("oauth-start:" + ctx.remoteIp(), 20, 10 * 60_000L);
        if (!oauth.configured()) {
            ctx.html(503, page("Portal is not configured",
                    "Discord OAuth is not configured yet. Add discordClientId and discordClientSecret to the server config, then restart."));
            return;
        }
        if (PortalConfig.ownerDiscordIds.isEmpty()) {
            ctx.html(503, page("Portal is not configured",
                    "No ownerDiscordIds are configured. Add at least one owner Discord id before logging in."));
            return;
        }
        String state = org.notwinterdust.portalweb.util.Hash.randomHex(24);
        String verifier = org.notwinterdust.portalweb.util.Hash.randomToken(48);
        long now = System.currentTimeMillis();
        sessionStore.createOAuthState(state, verifier, now, now + 10 * 60_000L);
        ctx.setCookie(sessions.oauthCookie(state));
        ctx.redirect(oauth.authorizeUrl(state, verifier));
    }

    private void callback(HttpContext ctx) {
        rateLimiter.require("oauth-callback:" + ctx.remoteIp(), 40, 10 * 60_000L);
        ctx.setCookie(sessions.clearOauthCookie());
        String state = ctx.query("state");
        String code = ctx.query("code");
        String cookieState = ctx.cookie(SessionManager.OAUTH_COOKIE);
        if (state == null || cookieState == null
                || !org.notwinterdust.portalweb.util.Hash.constantEquals(state, cookieState)) {
            ctx.html(400, page("Login failed", "OAuth state did not match. Start the login again."));
            return;
        }
        Optional<String> verifier = sessionStore.consumeOAuthState(state, System.currentTimeMillis());
        if (verifier.isEmpty()) {
            ctx.html(400, page("Login failed", "OAuth state expired. Start the login again."));
            return;
        }
        if (code == null || code.isBlank()) {
            ctx.html(400, page("Login failed", "Discord did not return an authorization code."));
            return;
        }
        try {
            DiscordOAuth.DiscordUser user = oauth.exchange(code, verifier.get());
            Optional<Map<String, Object>> admin = admins.find(user.id());
            if (admin.isEmpty()) {
                audit.log(user.id(), user.displayName(), "auth.denied", "Discord id not allowlisted", ctx.remoteIp(), "HIGH");
                webhook.suspiciousLogin(user.id(), ctx.remoteIp(), false);
                ctx.html(403, page("Not allowed",
                        "Your Discord account is not on the portal allowlist. Ask an owner to add your Discord user id."));
                return;
            }
            admins.updateLogin(user.id(), user.displayName(), user.avatar());
            SessionManager.CreatedSession created = sessions.create(user.id(), ctx.remoteIp(), ctx.userAgent());
            ctx.setCookie(sessions.sessionCookie(created.token(), PortalConfig.sessionHours * 3600L));
            Map<String, Object> adminRow = admins.find(user.id()).orElse(admin.get());
            String actorName = adminRow.get("mcName") != null ? String.valueOf(adminRow.get("mcName")) : user.displayName();
            audit.log(user.id(), actorName, "auth.login", "Portal login", ctx.remoteIp(), "NORMAL");
            if (settings.getBoolean("login_alerts", true)) {
                webhook.suspiciousLogin(user.id(), ctx.remoteIp(), true);
            }
            sse.notification("info", actorName + " logged into the portal");
            ctx.redirect("/");
        } catch (DiscordOAuth.OAuthException e) {
            ctx.html(502, page("Discord login failed", e.getMessage()));
        } catch (Exception e) {
            ctx.html(500, page("Login failed", "Unexpected error: " + e.getMessage()));
        }
    }

    private void me(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        Map<String, Object> admin = admins.find(auth.discordId()).orElse(Map.of());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("discordId", auth.discordId());
        result.put("discordName", auth.discordName());
        result.put("avatarUrl", discordAvatar(auth.discordId(),
                admin.get("avatar") == null ? null : String.valueOf(admin.get("avatar"))));
        result.put("mcUuid", auth.mcUuid());
        result.put("mcName", auth.mcName());
        result.put("displayName", auth.displayName());
        result.put("owner", auth.owner());
        result.put("csrf", auth.csrf());
        result.put("idleMinutes", PortalConfig.sessionIdleMinutes);
        result.put("sessionExpiresAt", auth.expiresAt());
        result.put("siteName", settings.get("site_name", PortalConfig.siteName));
        result.put("ownerOnlyRisky", settings.getBoolean("owner_only_risky", PortalConfig.ownerOnlyRisky));
        result.put("requireSecondApproval", settings.getBoolean("require_second_approval", PortalConfig.requireSecondApproval));
        result.put("loginAlerts", settings.getBoolean("login_alerts", true));
        result.put("adminSince", admin.get("addedAt"));
        result.put("lastLoginAt", admin.get("lastLoginAt"));
        if (auth.mcUuid() != null) {
            result.put("online", game.isOnline(auth.mcUuid()));
        } else {
            result.put("online", false);
        }
        result.put("serverOnline", game.online());
        ctx.ok(result);
    }

    private void logout(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        sessions.logout(ctx.cookie(SessionManager.COOKIE));
        ctx.setCookie(sessions.clearSessionCookie());
        audit.log(auth, "auth.logout", "Portal logout", ctx.remoteIp());
        ctx.json(200, Map.of("ok", true));
    }

    private void confirm(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        com.google.gson.JsonObject body = ctx.jsonBody();
        String action = Json.str(body, "action", null);
        if (action == null || action.isBlank() || action.length() > 100) {
            throw new ApiException(400, "Action is required");
        }
        rateLimiter.require("confirm:" + auth.discordId(), 40, 60_000L);
        ctx.ok(confirmations.create(auth, action));
    }

    /**
     * Resolves a Discord avatar to its CDN URL. Custom avatars are an animated GIF when the
     * hash starts with {@code a_}; otherwise Discord serves PNG. Accounts without an avatar
     * get one of Discord's six default colors, chosen the same way the Discord client does.
     */
    public static String discordAvatar(String discordId, String avatarHash) {
        if (discordId == null || discordId.isBlank()) {
            return null;
        }
        if (avatarHash != null && !avatarHash.isBlank()) {
            String extension = avatarHash.startsWith("a_") ? "gif" : "png";
            return "https://cdn.discordapp.com/avatars/" + discordId + "/" + avatarHash
                    + "." + extension + "?size=128";
        }
        try {
            long index = (Long.parseLong(discordId) >> 22) % 6;
            return "https://cdn.discordapp.com/embed/avatars/" + index + ".png";
        } catch (NumberFormatException e) {
            return "https://cdn.discordapp.com/embed/avatars/0.png";
        }
    }

    private static String page(String title, String message) {
        return "<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<title>" + esc(title) + " - PortalWeb</title>"
                + "<style>body{font-family:system-ui,sans-serif;background:#0a0612;color:#f2ebff;display:grid;place-items:center;min-height:100vh;margin:0}"
                + "main{max-width:560px;padding:2rem;border:1px solid #4d3671;border-radius:12px;background:#171024}"
                + "h1{margin-top:0;font-size:1.4rem}p{line-height:1.6;color:#a08ec2}a{color:#a78bfa}"
                + "</style></head><body><main><h1>" + esc(title) + "</h1><p>" + esc(message)
                + "</p><p><a href=\"/auth/discord/login\">Try Discord login again</a></p></main></body></html>";
    }

    private static String esc(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
