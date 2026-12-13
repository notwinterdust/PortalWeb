package org.notwinterdust.portalweb.db;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class LogStore {
    private final Database db;

    public LogStore(Database db) {
        this.db = db;
    }

    public void addChat(long time, String uuid, String name, String message, String world, double x, double y, double z) {
        db.update("""
                INSERT INTO chat_logs(created_at, uuid, name, message, world, x, y, z)
                VALUES(?, ?, ?, ?, ?, ?, ?, ?)
                """, time, uuid, name, message, world, x, y, z);
    }

    public List<Map<String, Object>> chatSearch(String query, String player, Long from, Long to, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT * FROM chat_logs WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (query != null && !query.isBlank()) {
            sql.append(" AND message LIKE ? COLLATE NOCASE");
            args.add("%" + query.trim() + "%");
        }
        if (player != null && !player.isBlank()) {
            sql.append(" AND (uuid = ? OR name = ? COLLATE NOCASE)");
            args.add(player);
            args.add(player);
        }
        if (from != null) {
            sql.append(" AND created_at >= ?");
            args.add(from);
        }
        if (to != null) {
            sql.append(" AND created_at <= ?");
            args.add(to);
        }
        sql.append(" ORDER BY id DESC LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);
        return db.query(sql.toString(), args.toArray());
    }

    public long chatCount(String query, String player, Long from, Long to) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM chat_logs WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (query != null && !query.isBlank()) {
            sql.append(" AND message LIKE ? COLLATE NOCASE");
            args.add("%" + query.trim() + "%");
        }
        if (player != null && !player.isBlank()) {
            sql.append(" AND (uuid = ? OR name = ? COLLATE NOCASE)");
            args.add(player);
            args.add(player);
        }
        if (from != null) {
            sql.append(" AND created_at >= ?");
            args.add(from);
        }
        if (to != null) {
            sql.append(" AND created_at <= ?");
            args.add(to);
        }
        return db.count(sql.toString(), args.toArray());
    }

    public List<Map<String, Object>> chatContext(long id, int radius) {
        return db.query("""
                SELECT * FROM chat_logs
                WHERE id BETWEEN ? AND ?
                ORDER BY id ASC
                """, Math.max(1, id - radius), id + radius);
    }

    public List<Map<String, Object>> chatAround(long time, int limit) {
        long from = time - 5 * 60_000L;
        long to = time + 5 * 60_000L;
        return db.query("""
                SELECT * FROM chat_logs WHERE created_at BETWEEN ? AND ?
                ORDER BY id ASC LIMIT ?
                """, from, to, limit);
    }

    public List<Map<String, Object>> chatForPlayerAround(String uuid, String name, long time, long windowMillis, int limit) {
        long from = time - windowMillis;
        long to = time + windowMillis;
        return db.query("""
                SELECT * FROM chat_logs
                WHERE created_at BETWEEN ? AND ? AND (uuid = ? OR name = ? COLLATE NOCASE)
                ORDER BY id ASC LIMIT ?
                """, from, to, uuid, name, limit);
    }

    public List<Map<String, Object>> recentChat(int limit) {
        return db.query("SELECT * FROM chat_logs ORDER BY id DESC LIMIT ?", limit);
    }

    public void addCommand(long time, String uuid, String name, String command) {
        db.update("INSERT INTO command_logs(created_at, uuid, name, command) VALUES(?, ?, ?, ?)",
                time, uuid, name, command);
    }

    public List<Map<String, Object>> commandSearch(String query, String player, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT * FROM command_logs WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (query != null && !query.isBlank()) {
            sql.append(" AND command LIKE ? COLLATE NOCASE");
            args.add("%" + query.trim() + "%");
        }
        if (player != null && !player.isBlank()) {
            sql.append(" AND (uuid = ? OR name = ? COLLATE NOCASE)");
            args.add(player);
            args.add(player);
        }
        sql.append(" ORDER BY id DESC LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);
        return db.query(sql.toString(), args.toArray());
    }

    public long commandCount(String query, String player) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM command_logs WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (query != null && !query.isBlank()) {
            sql.append(" AND command LIKE ? COLLATE NOCASE");
            args.add("%" + query.trim() + "%");
        }
        if (player != null && !player.isBlank()) {
            sql.append(" AND (uuid = ? OR name = ? COLLATE NOCASE)");
            args.add(player);
            args.add(player);
        }
        return db.count(sql.toString(), args.toArray());
    }

    public void addBlock(long time, String uuid, String name, String action, String block, String world, int x, int y, int z) {
        db.update("""
                INSERT INTO block_logs(created_at, uuid, name, action, block, world, x, y, z)
                VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, time, uuid, name, action, block, world, x, y, z);
    }

    public List<Map<String, Object>> blockSearch(String player, String action, String block, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT * FROM block_logs WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (player != null && !player.isBlank()) {
            sql.append(" AND (uuid = ? OR name = ? COLLATE NOCASE)");
            args.add(player);
            args.add(player);
        }
        if (action != null && !action.isBlank()) {
            sql.append(" AND action = ?");
            args.add(action);
        }
        if (block != null && !block.isBlank()) {
            sql.append(" AND block LIKE ? COLLATE NOCASE");
            args.add("%" + block.trim() + "%");
        }
        sql.append(" ORDER BY id DESC LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);
        return db.query(sql.toString(), args.toArray());
    }

    public long blockCount(String player, String action, String block) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM block_logs WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (player != null && !player.isBlank()) {
            sql.append(" AND (uuid = ? OR name = ? COLLATE NOCASE)");
            args.add(player);
            args.add(player);
        }
        if (action != null && !action.isBlank()) {
            sql.append(" AND action = ?");
            args.add(action);
        }
        if (block != null && !block.isBlank()) {
            sql.append(" AND block LIKE ? COLLATE NOCASE");
            args.add("%" + block.trim() + "%");
        }
        return db.count(sql.toString(), args.toArray());
    }

    public void addLogin(long time, String uuid, String name, String ip, String action, String detail) {
        db.update("INSERT INTO login_history(created_at, uuid, name, ip, action, detail) VALUES(?, ?, ?, ?, ?, ?)",
                time, uuid, name, ip, action, detail);
    }

    public List<Map<String, Object>> loginSearch(String player, int limit, int offset) {
        StringBuilder sql = new StringBuilder(
                "SELECT id, created_at, uuid, name, action, detail FROM login_history WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (player != null && !player.isBlank()) {
            sql.append(" AND (uuid = ? OR name = ? COLLATE NOCASE)");
            args.add(player);
            args.add(player);
        }
        sql.append(" ORDER BY id DESC LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);
        return db.query(sql.toString(), args.toArray());
    }

    public long loginCount(String player) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM login_history WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (player != null && !player.isBlank()) {
            sql.append(" AND (uuid = ? OR name = ? COLLATE NOCASE)");
            args.add(player);
            args.add(player);
        }
        return db.count(sql.toString(), args.toArray());
    }

    public List<Map<String, Object>> loginsFor(String uuid, int limit) {
        return db.query("SELECT id, created_at, uuid, name, action, detail FROM login_history WHERE uuid = ? ORDER BY id DESC LIMIT ?",
                uuid, limit);
    }

    public long chatCountSince(long since) {
        return db.count("SELECT COUNT(*) FROM chat_logs WHERE created_at >= ?", since);
    }
}
