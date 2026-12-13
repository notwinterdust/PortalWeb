package org.notwinterdust.portalweb.db;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class ReportStore {
    private final Database db;

    public ReportStore(Database db) {
        this.db = db;
    }

    public long create(String reporterUuid, String reporterName, String targetUuid, String targetName,
                       String reason, String world, Double x, Double y, Double z, String context) {
        long now = System.currentTimeMillis();
        return db.insert("""
                INSERT INTO reports(reporter_uuid, reporter_name, target_uuid, target_name, reason, world, x, y, z,
                    status, context, created_at, updated_at)
                VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, 'OPEN', ?, ?, ?)
                """, reporterUuid, reporterName, targetUuid, targetName, reason, world, x, y, z, context, now, now);
    }

    public List<Map<String, Object>> list(String status, int limit, int offset) {
        if (status == null || status.isBlank()) {
            return db.query("SELECT * FROM reports ORDER BY created_at DESC LIMIT ? OFFSET ?", limit, offset);
        }
        return db.query("SELECT * FROM reports WHERE status = ? ORDER BY created_at DESC LIMIT ? OFFSET ?",
                status, limit, offset);
    }

    public long count(String status) {
        if (status == null || status.isBlank()) {
            return db.count("SELECT COUNT(*) FROM reports");
        }
        return db.count("SELECT COUNT(*) FROM reports WHERE status = ?", status);
    }

    public Optional<Map<String, Object>> get(long id) {
        return db.queryOne("SELECT * FROM reports WHERE id = ?", id);
    }

    public boolean claim(long id, String discordId, String name) {
        long now = System.currentTimeMillis();
        return db.update("""
                UPDATE reports SET status = 'CLAIMED', claimed_by = ?, claimed_by_name = ?, claimed_at = ?, updated_at = ?
                WHERE id = ? AND status = 'OPEN'
                """, discordId, name, now, now, id) > 0;
    }

    public boolean unclaim(long id, String discordId, boolean privileged) {
        long now = System.currentTimeMillis();
        String sql = privileged
                ? "UPDATE reports SET status = 'OPEN', claimed_by = NULL, claimed_by_name = NULL, claimed_at = NULL, updated_at = ? WHERE id = ? AND status = 'CLAIMED'"
                : "UPDATE reports SET status = 'OPEN', claimed_by = NULL, claimed_by_name = NULL, claimed_at = NULL, updated_at = ? WHERE id = ? AND status = 'CLAIMED' AND claimed_by = ?";
        return (privileged
                ? db.update(sql, now, id)
                : db.update(sql, now, id, discordId)) > 0;
    }

    public boolean close(long id, String discordId, String name, String reason) {
        long now = System.currentTimeMillis();
        return db.update("""
                UPDATE reports SET status = 'CLOSED', closed_by = ?, closed_by_name = ?, closed_at = ?, close_reason = ?, updated_at = ?
                WHERE id = ? AND status <> 'CLOSED'
                """, discordId, name, now, reason, now, id) > 0;
    }

    public void reopen(long id) {
        db.update("UPDATE reports SET status = 'OPEN', closed_by = NULL, closed_by_name = NULL, closed_at = NULL, close_reason = NULL, updated_at = ? WHERE id = ?",
                System.currentTimeMillis(), id);
    }

    public List<Map<String, Object>> comments(long reportId) {
        return db.query("SELECT * FROM report_comments WHERE report_id = ? ORDER BY created_at", reportId);
    }

    public long addComment(long reportId, String authorId, String authorName, String body) {
        long now = System.currentTimeMillis();
        long id = db.insert("""
                INSERT INTO report_comments(report_id, author_id, author_name, body, created_at)
                VALUES(?, ?, ?, ?, ?)
                """, reportId, authorId, authorName, body, now);
        db.update("UPDATE reports SET updated_at = ? WHERE id = ?", now, reportId);
        return id;
    }

    public List<Map<String, Object>> attachments(long reportId) {
        return db.query("SELECT * FROM report_attachments WHERE report_id = ? ORDER BY created_at", reportId);
    }

    public long addAttachment(long reportId, String url, String label) {
        return db.insert("""
                INSERT INTO report_attachments(report_id, url, label, created_at) VALUES(?, ?, ?, ?)
                """, reportId, url, label, System.currentTimeMillis());
    }

    public void deleteAttachment(long reportId, long attachmentId) {
        db.update("DELETE FROM report_attachments WHERE id = ? AND report_id = ?", attachmentId, reportId);
    }

    public long countOpen() {
        return db.count("SELECT COUNT(*) FROM reports WHERE status = 'OPEN'");
    }

    public long countClaimed() {
        return db.count("SELECT COUNT(*) FROM reports WHERE status = 'CLAIMED'");
    }

    public List<Map<String, Object>> recent(int limit) {
        return db.query("SELECT * FROM reports ORDER BY created_at DESC LIMIT ?", limit);
    }

    public List<Map<String, Object>> forPlayer(String uuid, String name, int limit) {
        return db.query("""
                SELECT * FROM reports
                WHERE target_uuid = ? OR target_name = ? COLLATE NOCASE OR reporter_uuid = ?
                ORDER BY created_at DESC LIMIT ?
                """, uuid, name, uuid, limit);
    }
}
