package org.notwinterdust.portalweb.db;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class BackupStore {
    private final Database db;

    public BackupStore(Database db) {
        this.db = db;
    }

    public long add(String type, String path, long size, String createdBy, String note) {
        return db.insert("""
                INSERT INTO backups(type, path, size, created_at, created_by, note)
                VALUES(?, ?, ?, ?, ?, ?)
                """, type, path, size, System.currentTimeMillis(), createdBy, note);
    }

    public List<Map<String, Object>> list(String type) {
        if (type == null || type.isBlank()) {
            return db.query("SELECT * FROM backups ORDER BY created_at DESC");
        }
        return db.query("SELECT * FROM backups WHERE type = ? ORDER BY created_at DESC", type);
    }

    public Optional<Map<String, Object>> get(long id) {
        return db.queryOne("SELECT * FROM backups WHERE id = ?", id);
    }

    public void delete(long id) {
        db.update("DELETE FROM backups WHERE id = ?", id);
    }

    public List<Map<String, Object>> oldest(String type, int keep) {
        return db.query("""
                SELECT * FROM backups WHERE type = ?
                ORDER BY created_at DESC LIMIT -1 OFFSET ?
                """, type, keep);
    }

    public long totalSize() {
        return db.count("SELECT COALESCE(SUM(size), 0) FROM backups");
    }
}
