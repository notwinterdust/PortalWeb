package org.notwinterdust.portalweb.db;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class PunishmentStore {
    private final Database db;

    public PunishmentStore(Database db) {
        this.db = db;
    }

    public long create(String type, String targetUuid, String targetName, String targetIp, String reason,
                       String evidence, String issuedBy, String issuedByName, Long expiresAt, boolean shadow) {
        return db.insert("""
                INSERT INTO punishments(type, target_uuid, target_name, target_ip, reason, evidence,
                    issued_by, issued_by_name, created_at, expires_at, shadow, active)
                VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1)
                """, type, targetUuid, targetName, targetIp, reason, evidence, issuedBy, issuedByName,
                System.currentTimeMillis(), expiresAt, shadow ? 1 : 0);
    }

    public List<Map<String, Object>> list(boolean activeOnly, String type, String query, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT * FROM punishments WHERE 1=1");
        List<Object> args = new ArrayList<>();
        long now = System.currentTimeMillis();
        if (activeOnly) {
            sql.append(" AND active = 1 AND (expires_at IS NULL OR expires_at > ?)");
            args.add(now);
        }
        if (type != null && !type.isBlank()) {
            sql.append(" AND type = ?");
            args.add(type);
        }
        if (query != null && !query.isBlank()) {
            String like = "%" + query.trim() + "%";
            sql.append(" AND (target_name LIKE ? COLLATE NOCASE OR target_uuid LIKE ? OR reason LIKE ? COLLATE NOCASE OR issued_by_name LIKE ? COLLATE NOCASE)");
            args.add(like);
            args.add(like);
            args.add(like);
            args.add(like);
        }
        sql.append(" ORDER BY created_at DESC LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);
        return db.query(sql.toString(), args.toArray());
    }

    public long count(boolean activeOnly, String type, String query) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM punishments WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (activeOnly) {
            sql.append(" AND active = 1 AND (expires_at IS NULL OR expires_at > ?)");
            args.add(System.currentTimeMillis());
        }
        if (type != null && !type.isBlank()) {
            sql.append(" AND type = ?");
            args.add(type);
        }
        if (query != null && !query.isBlank()) {
            String like = "%" + query.trim() + "%";
            sql.append(" AND (target_name LIKE ? COLLATE NOCASE OR target_uuid LIKE ? OR reason LIKE ? COLLATE NOCASE OR issued_by_name LIKE ? COLLATE NOCASE)");
            args.add(like);
            args.add(like);
            args.add(like);
            args.add(like);
        }
        return db.count(sql.toString(), args.toArray());
    }

    public Optional<Map<String, Object>> get(long id) {
        return db.queryOne("SELECT * FROM punishments WHERE id = ?", id);
    }

    public void revoke(long id, String byId, String byName, String reason) {
        long now = System.currentTimeMillis();
        db.update("""
                UPDATE punishments SET active = 0, revoked_at = ?, revoked_by = ?, revoked_by_name = ?, revoke_reason = ?
                WHERE id = ?
                """, now, byId, byName, reason, id);
    }

    public long expire(long now) {
        return db.update("""
                UPDATE punishments SET active = 0
                WHERE active = 1 AND expires_at IS NOT NULL AND expires_at <= ?
                """, now);
    }

    public Optional<Map<String, Object>> activeBan(String uuid, String ip) {
        long now = System.currentTimeMillis();
        return db.queryOne("""
                SELECT * FROM punishments
                WHERE active = 1 AND type IN ('BAN', 'IPBAN')
                  AND (target_uuid = ? OR (target_ip IS NOT NULL AND target_ip = ?))
                  AND (expires_at IS NULL OR expires_at > ?)
                ORDER BY created_at DESC LIMIT 1
                """, uuid, ip == null ? "" : ip, now);
    }

    public Optional<Map<String, Object>> activeMute(String uuid) {
        long now = System.currentTimeMillis();
        return db.queryOne("""
                SELECT * FROM punishments
                WHERE active = 1 AND type = 'MUTE' AND target_uuid = ?
                  AND (expires_at IS NULL OR expires_at > ?)
                ORDER BY created_at DESC LIMIT 1
                """, uuid, now);
    }

    public List<Map<String, Object>> activeFor(String uuid) {
        long now = System.currentTimeMillis();
        return db.query("""
                SELECT * FROM punishments
                WHERE target_uuid = ? AND active = 1 AND (expires_at IS NULL OR expires_at > ?)
                ORDER BY created_at DESC
                """, uuid, now);
    }

    public List<Map<String, Object>> historyFor(String uuid, String name, int limit) {
        return db.query("""
                SELECT * FROM punishments
                WHERE target_uuid = ? OR target_name = ? COLLATE NOCASE
                ORDER BY created_at DESC LIMIT ?
                """, uuid, name, limit);
    }

    public List<Map<String, Object>> recent(int limit) {
        return db.query("SELECT * FROM punishments ORDER BY created_at DESC LIMIT ?", limit);
    }

    public long countActive() {
        return db.count("SELECT COUNT(*) FROM punishments WHERE active = 1 AND (expires_at IS NULL OR expires_at > ?)",
                System.currentTimeMillis());
    }

    public long countSince(long since) {
        return db.count("SELECT COUNT(*) FROM punishments WHERE created_at >= ?", since);
    }
}
