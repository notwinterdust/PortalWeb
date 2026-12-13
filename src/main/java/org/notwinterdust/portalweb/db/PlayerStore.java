package org.notwinterdust.portalweb.db;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class PlayerStore {
    private final Database db;

    public PlayerStore(Database db) {
        this.db = db;
    }

    public void recordLogin(String uuid, String name, String ip, boolean bedrock, long now) {
        db.transaction(conn -> {
            Optional<Map<String, Object>> existing = db.queryOne("SELECT uuid FROM players WHERE uuid = ?", uuid);
            if (existing.isPresent()) {
                db.update("""
                        UPDATE players SET name = ?, last_seen = ?, last_ip = ?, bedrock = MAX(bedrock, ?)
                        WHERE uuid = ?
                        """, name, now, ip, bedrock ? 1 : 0, uuid);
            } else {
                db.update("""
                        INSERT INTO players(uuid, name, first_join, last_seen, playtime_seconds, last_ip, bedrock)
                        VALUES(?, ?, ?, ?, 0, ?, ?)
                        """, uuid, name, now, now, ip, bedrock ? 1 : 0);
            }
            db.update("""
                    INSERT INTO name_history(uuid, name, first_seen, last_seen) VALUES(?, ?, ?, ?)
                    ON CONFLICT(uuid, name) DO UPDATE SET last_seen = excluded.last_seen
                    """, uuid, name, now, now);
            if (ip != null && !ip.isBlank()) {
                db.update("""
                        INSERT INTO ip_history(uuid, ip, first_seen, last_seen) VALUES(?, ?, ?, ?)
                        ON CONFLICT(uuid, ip) DO UPDATE SET last_seen = excluded.last_seen
                        """, uuid, ip, now, now);
            }
        });
    }

    public void recordLogout(String uuid, long playtimeSeconds, long now) {
        db.update("""
                UPDATE players SET playtime_seconds = playtime_seconds + ?, last_seen = ? WHERE uuid = ?
                """, Math.max(0, playtimeSeconds), now, uuid);
    }

    public void addPlaytime(String uuid, long seconds) {
        if (seconds <= 0) {
            return;
        }
        db.update("UPDATE players SET playtime_seconds = playtime_seconds + ? WHERE uuid = ?", seconds, uuid);
    }

    public void markSeen(String uuid, long now) {
        db.update("UPDATE players SET last_seen = ? WHERE uuid = ?", now, uuid);
    }

    public void setBedrock(String uuid, boolean bedrock) {
        db.update("UPDATE players SET bedrock = ? WHERE uuid = ?", bedrock ? 1 : 0, uuid);
    }

    public Optional<Map<String, Object>> get(String uuid) {
        return db.queryOne("SELECT * FROM players WHERE uuid = ?", uuid);
    }

    public Optional<Map<String, Object>> byName(String name) {
        return db.queryOne("SELECT * FROM players WHERE name = ? COLLATE NOCASE ORDER BY last_seen DESC LIMIT 1", name);
    }

    public List<Map<String, Object>> search(String query, int limit, int offset) {
        String q = query == null ? "" : query.trim();
        String like = "%" + q + "%";
        return db.query("""
                SELECT p.* FROM players p
                WHERE p.name LIKE ? COLLATE NOCASE
                   OR p.uuid LIKE ?
                ORDER BY p.last_seen DESC
                LIMIT ? OFFSET ?
                """, like, like, limit, offset);
    }

    public long countSearch(String query) {
        String q = query == null ? "" : query.trim();
        String like = "%" + q + "%";
        return db.count("""
                SELECT COUNT(*) FROM players p
                WHERE p.name LIKE ? COLLATE NOCASE
                   OR p.uuid LIKE ?
                """, like, like);
    }

    public List<Map<String, Object>> recent(int limit) {
        return db.query("SELECT * FROM players ORDER BY last_seen DESC LIMIT ?", limit);
    }

    public List<Map<String, Object>> nameHistory(String uuid) {
        return db.query("SELECT name, first_seen, last_seen FROM name_history WHERE uuid = ? ORDER BY last_seen DESC", uuid);
    }

    public List<Map<String, Object>> ipHistory(String uuid) {
        return db.query("SELECT ip, first_seen, last_seen FROM ip_history WHERE uuid = ? ORDER BY last_seen DESC", uuid);
    }

    public List<Map<String, Object>> alts(String uuid) {
        return db.query("""
                SELECT p.uuid, p.name, p.last_seen, GROUP_CONCAT(DISTINCT mine.ip) AS shared_ips
                FROM ip_history mine
                JOIN ip_history other ON other.ip = mine.ip AND other.uuid <> mine.uuid
                JOIN players p ON p.uuid = other.uuid
                WHERE mine.uuid = ?
                GROUP BY p.uuid, p.name, p.last_seen
                ORDER BY p.last_seen DESC
                """, uuid);
    }

    public List<Map<String, Object>> notes(String uuid) {
        return db.query("SELECT * FROM player_notes WHERE uuid = ? ORDER BY created_at DESC", uuid);
    }

    public long addNote(String uuid, String authorId, String authorName, String body) {
        return db.insert("""
                INSERT INTO player_notes(uuid, author_id, author_name, body, created_at)
                VALUES(?, ?, ?, ?, ?)
                """, uuid, authorId, authorName, body, System.currentTimeMillis());
    }

    public void deleteNote(long id) {
        db.update("DELETE FROM player_notes WHERE id = ?", id);
    }

    public List<Map<String, Object>> ips(String uuid) {
        return db.query("SELECT ip FROM ip_history WHERE uuid = ?", uuid);
    }
}
