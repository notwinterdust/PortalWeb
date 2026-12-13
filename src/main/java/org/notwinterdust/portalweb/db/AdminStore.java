package org.notwinterdust.portalweb.db;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class AdminStore {
    private final Database db;

    public AdminStore(Database db) {
        this.db = db;
    }

    public void syncConfig(List<String> owners, List<String> admins) {
        long now = System.currentTimeMillis();
        for (String id : owners) {
            db.update("""
                    INSERT INTO admins(discord_id, is_owner, added_at, added_by)
                    VALUES(?, 1, ?, 'config')
                    ON CONFLICT(discord_id) DO UPDATE SET is_owner = 1
                    """, id, now);
        }
        for (String id : admins) {
            db.update("""
                    INSERT INTO admins(discord_id, is_owner, added_at, added_by)
                    VALUES(?, 0, ?, 'config')
                    ON CONFLICT(discord_id) DO UPDATE SET discord_name = admins.discord_name
                    """, id, now);
        }
    }

    public Optional<Map<String, Object>> find(String discordId) {
        return db.queryOne("SELECT * FROM admins WHERE discord_id = ?", discordId);
    }

    public boolean isAllowed(String discordId) {
        return db.count("SELECT COUNT(*) FROM admins WHERE discord_id = ?", discordId) > 0;
    }

    public List<Map<String, Object>> all() {
        return db.query("SELECT * FROM admins ORDER BY is_owner DESC, COALESCE(mc_name, discord_name, discord_id)");
    }

    public void upsert(String discordId, String discordName, boolean owner, String addedBy) {
        db.update("""
                INSERT INTO admins(discord_id, discord_name, is_owner, added_at, added_by)
                VALUES(?, ?, ?, ?, ?)
                ON CONFLICT(discord_id) DO UPDATE SET
                    discord_name = excluded.discord_name,
                    is_owner = MAX(admins.is_owner, excluded.is_owner)
                """, discordId, discordName, owner ? 1 : 0, System.currentTimeMillis(), addedBy);
    }

    public void updateLogin(String discordId, String discordName) {
        db.update("UPDATE admins SET discord_name = ?, last_login_at = ? WHERE discord_id = ?",
                discordName, System.currentTimeMillis(), discordId);
    }

    public void updateLogin(String discordId, String discordName, String avatar) {
        db.update("UPDATE admins SET discord_name = ?, avatar = COALESCE(?, avatar), last_login_at = ? WHERE discord_id = ?",
                discordName, avatar, System.currentTimeMillis(), discordId);
    }

    public void setOwner(String discordId, boolean owner) {
        db.update("UPDATE admins SET is_owner = ? WHERE discord_id = ?", owner ? 1 : 0, discordId);
    }

    public void link(String discordId, String uuid, String name) {
        db.update("UPDATE admins SET mc_uuid = ?, mc_name = ? WHERE discord_id = ?", uuid, name, discordId);
    }

    public void unlink(String discordId) {
        db.update("UPDATE admins SET mc_uuid = NULL, mc_name = NULL WHERE discord_id = ?", discordId);
    }

    public void delete(String discordId) {
        db.update("DELETE FROM admins WHERE discord_id = ?", discordId);
    }

    public long ownerCount() {
        return db.count("SELECT COUNT(*) FROM admins WHERE is_owner = 1");
    }

    public String displayName(String discordId) {
        return find(discordId).map(row -> {
            Object mc = row.get("mcName");
            Object discord = row.get("discordName");
            if (mc != null && !String.valueOf(mc).isBlank()) {
                return String.valueOf(mc);
            }
            if (discord != null && !String.valueOf(discord).isBlank()) {
                return String.valueOf(discord);
            }
            return discordId;
        }).orElse(discordId);
    }
}
