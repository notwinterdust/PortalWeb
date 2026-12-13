package org.notwinterdust.portalweb.auth;

import org.notwinterdust.portalweb.PortalConfig;
import org.notwinterdust.portalweb.db.AdminStore;
import org.notwinterdust.portalweb.db.SessionStore;
import org.notwinterdust.portalweb.util.Hash;

import java.util.Map;
import java.util.Optional;

public final class SessionManager {
    public static final String COOKIE = "portal_session";
    public static final String OAUTH_COOKIE = "portal_oauth";

    private final SessionStore sessions;
    private final AdminStore admins;

    public SessionManager(SessionStore sessions, AdminStore admins) {
        this.sessions = sessions;
        this.admins = admins;
    }

    public CreatedSession create(String discordId, String ip, String userAgent) {
        long now = System.currentTimeMillis();
        String token = Hash.randomToken(32);
        String id = Hash.sha256(token);
        String csrf = Hash.randomHex(32);
        long expires = now + PortalConfig.sessionHours * 3_600_000L;
        sessions.create(id, discordId, csrf, ip, userAgent, now, expires);
        return new CreatedSession(token, csrf, expires);
    }

    public Optional<AuthContext> validate(String token, String ip) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        String id = Hash.sha256(token);
        Optional<Map<String, Object>> found = sessions.find(id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Object> session = found.get();
        long now = System.currentTimeMillis();
        long expires = session.get("expiresAt") instanceof Number n ? n.longValue() : 0;
        long lastSeen = session.get("lastSeen") instanceof Number n ? n.longValue() : 0;
        long idleMs = PortalConfig.sessionIdleMinutes * 60_000L;
        if (expires <= now || now - lastSeen > idleMs) {
            sessions.delete(id);
            return Optional.empty();
        }
        Optional<Map<String, Object>> admin = admins.find(String.valueOf(session.get("discordId")));
        if (admin.isEmpty()) {
            sessions.delete(id);
            return Optional.empty();
        }
        // Throttle writes: one touch per 30 seconds is enough for idle tracking.
        if (now - lastSeen > 30_000L) {
            sessions.touch(id, now);
        }
        return Optional.of(AuthContext.fromSession(session, admin.get()));
    }

    public void logout(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        sessions.delete(Hash.sha256(token));
    }

    public void logoutDiscord(String discordId) {
        sessions.deleteForDiscord(discordId);
    }

    public void cleanup() {
        sessions.cleanup(System.currentTimeMillis());
    }

    public String sessionCookie(String token, long maxAgeSeconds) {
        return String.format("%s=%s; Path=/; HttpOnly; SameSite=Lax; Max-Age=%d%s",
                COOKIE, token, maxAgeSeconds, secureSuffix());
    }

    public String clearSessionCookie() {
        return String.format("%s=; Path=/; HttpOnly; SameSite=Lax; Max-Age=0%s", COOKIE, secureSuffix());
    }

    public String oauthCookie(String state) {
        return String.format("%s=%s; Path=/auth; HttpOnly; SameSite=Lax; Max-Age=600%s",
                OAUTH_COOKIE, state, secureSuffix());
    }

    public String clearOauthCookie() {
        return String.format("%s=; Path=/auth; HttpOnly; SameSite=Lax; Max-Age=0%s", OAUTH_COOKIE, secureSuffix());
    }

    private String secureSuffix() {
        return PortalConfig.isSecureOrigin() ? "; Secure" : "";
    }

    public record CreatedSession(String token, String csrf, long expiresAt) {
    }
}
