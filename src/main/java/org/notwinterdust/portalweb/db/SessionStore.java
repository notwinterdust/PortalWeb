package org.notwinterdust.portalweb.db;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class SessionStore {
    private final Database db;

    public SessionStore(Database db) {
        this.db = db;
    }

    public void create(String id, String discordId, String csrf, String ip, String userAgent, long created, long expires) {
        db.update("""
                INSERT INTO sessions(id, discord_id, csrf, created_at, last_seen, expires_at, ip, user_agent)
                VALUES(?, ?, ?, ?, ?, ?, ?, ?)
                """, id, discordId, csrf, created, created, expires, ip, userAgent);
    }

    public Optional<Map<String, Object>> find(String id) {
        return db.queryOne("SELECT * FROM sessions WHERE id = ?", id);
    }

    public void touch(String id, long lastSeen) {
        db.update("UPDATE sessions SET last_seen = ? WHERE id = ?", lastSeen, id);
    }

    public void delete(String id) {
        db.update("DELETE FROM sessions WHERE id = ?", id);
    }

    public void deleteForDiscord(String discordId) {
        db.update("DELETE FROM sessions WHERE discord_id = ?", discordId);
    }

    public long cleanup(long now) {
        return db.update("DELETE FROM sessions WHERE expires_at <= ?", now);
    }

    public void createOAuthState(String state, String verifier, long now, long expires) {
        db.update("DELETE FROM oauth_states WHERE expires_at <= ?", now);
        db.update("INSERT INTO oauth_states(state, verifier, created_at, expires_at) VALUES(?, ?, ?, ?)",
                state, verifier, now, expires);
    }

    public Optional<String> consumeOAuthState(String state, long now) {
        Optional<Map<String, Object>> row = db.queryOne(
                "SELECT verifier FROM oauth_states WHERE state = ? AND expires_at > ?", state, now);
        if (row.isEmpty()) {
            return Optional.empty();
        }
        db.update("DELETE FROM oauth_states WHERE state = ?", state);
        return Optional.of(String.valueOf(row.get().get("verifier")));
    }

    public List<Map<String, Object>> activeForDiscord(String discordId, long now) {
        return db.query("SELECT * FROM sessions WHERE discord_id = ? AND expires_at > ?", discordId, now);
    }
}
