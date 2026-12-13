package org.notwinterdust.portalweb.db;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class ModStore {
    private final Database db;

    public ModStore(Database db) {
        this.db = db;
    }

    public void putSource(String modId, String projectId, String versionId, String source) {
        db.update("""
                INSERT INTO mod_sources(mod_id, project_id, version_id, source, updated_at)
                VALUES(?, ?, ?, ?, ?)
                ON CONFLICT(mod_id) DO UPDATE SET
                    project_id = excluded.project_id,
                    version_id = excluded.version_id,
                    source = excluded.source,
                    updated_at = excluded.updated_at
                """, modId, projectId, versionId, source, System.currentTimeMillis());
    }

    public Optional<Map<String, Object>> getSource(String modId) {
        return db.queryOne("SELECT * FROM mod_sources WHERE mod_id = ?", modId);
    }

    public List<Map<String, Object>> allSources() {
        return db.query("SELECT * FROM mod_sources ORDER BY mod_id");
    }

    public void remove(String modId) {
        db.update("DELETE FROM mod_sources WHERE mod_id = ?", modId);
    }
}
