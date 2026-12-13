package org.notwinterdust.portalweb.db;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class ApprovalStore {
    private final Database db;

    public ApprovalStore(Database db) {
        this.db = db;
    }

    public void create(String id, String action, String target, String requestedBy, String requestedByName,
                       long now, long expires) {
        db.update("""
                INSERT INTO approvals(id, action, target, requested_by, requested_by_name, requested_at, expires_at, status)
                VALUES(?, ?, ?, ?, ?, ?, ?, 'PENDING')
                """, id, action, target, requestedBy, requestedByName, now, expires);
    }

    public Optional<Map<String, Object>> get(String id) {
        return db.queryOne("SELECT * FROM approvals WHERE id = ?", id);
    }

    public boolean approve(String id, String approverId, String approverName) {
        return db.update("""
                UPDATE approvals SET status = 'APPROVED', approved_by = ?, approved_by_name = ?, approved_at = ?
                WHERE id = ? AND status = 'PENDING' AND requested_by <> ? AND expires_at > ?
                """, approverId, approverName, System.currentTimeMillis(), id, approverId,
                System.currentTimeMillis()) > 0;
    }

    public boolean consume(String id, String requesterId, String action) {
        return db.update("""
                UPDATE approvals SET status = 'USED', used_at = ?
                WHERE id = ? AND status = 'APPROVED' AND requested_by = ? AND action = ? AND expires_at > ?
                """, System.currentTimeMillis(), id, requesterId, action, System.currentTimeMillis()) > 0;
    }

    public List<Map<String, Object>> pending(long now) {
        return db.query("SELECT * FROM approvals WHERE status = 'PENDING' AND expires_at > ? ORDER BY requested_at", now);
    }

    public long countPending(long now) {
        return db.count("SELECT COUNT(*) FROM approvals WHERE status = 'PENDING' AND expires_at > ?", now);
    }

    public long cleanup(long now) {
        return db.update("UPDATE approvals SET status = 'EXPIRED' WHERE status = 'PENDING' AND expires_at <= ?", now);
    }
}
