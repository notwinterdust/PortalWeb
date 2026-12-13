package org.notwinterdust.portalweb.db;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class AuditStore {
    private final Database db;

    public AuditStore(Database db) {
        this.db = db;
    }

    public void add(String actorId, String actorName, String action, String detail, String ip, String risk) {
        db.update("""
                INSERT INTO audit_log(created_at, actor_id, actor_name, action, detail, ip, risk)
                VALUES(?, ?, ?, ?, ?, ?, ?)
                """, System.currentTimeMillis(), actorId, actorName, action, detail, ip, risk);
    }

    public List<Map<String, Object>> list(String query, String risk, int limit, int offset) {
        StringBuilder sql = new StringBuilder(
                "SELECT id, created_at, actor_id, actor_name, action, detail, risk FROM audit_log WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (query != null && !query.isBlank()) {
            String like = "%" + query.trim() + "%";
            sql.append(" AND (actor_name LIKE ? COLLATE NOCASE OR action LIKE ? COLLATE NOCASE OR detail LIKE ? COLLATE NOCASE OR actor_id = ?)");
            args.add(like);
            args.add(like);
            args.add(like);
            args.add(query.trim());
        }
        if (risk != null && !risk.isBlank()) {
            sql.append(" AND risk = ?");
            args.add(risk);
        }
        sql.append(" ORDER BY id DESC LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);
        return db.query(sql.toString(), args.toArray());
    }

    public long count(String query, String risk) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM audit_log WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (query != null && !query.isBlank()) {
            String like = "%" + query.trim() + "%";
            sql.append(" AND (actor_name LIKE ? COLLATE NOCASE OR action LIKE ? COLLATE NOCASE OR detail LIKE ? COLLATE NOCASE OR actor_id = ?)");
            args.add(like);
            args.add(like);
            args.add(like);
            args.add(query.trim());
        }
        if (risk != null && !risk.isBlank()) {
            sql.append(" AND risk = ?");
            args.add(risk);
        }
        return db.count(sql.toString(), args.toArray());
    }

    public List<Map<String, Object>> recent(int limit) {
        return db.query("SELECT id, created_at, actor_id, actor_name, action, detail, risk FROM audit_log ORDER BY id DESC LIMIT ?",
                limit);
    }

    public long countSince(long since) {
        return db.count("SELECT COUNT(*) FROM audit_log WHERE created_at >= ?", since);
    }
}
