package org.notwinterdust.portalweb.db;

import java.util.List;

final class Schema {
    private Schema() {
    }

    /** Applied to databases created before the portal cached Discord avatars. */
    static final List<String> V2 = List.of(
            "ALTER TABLE admins ADD COLUMN avatar TEXT"
    );

    static final List<String> V1 = List.of(
            """
            CREATE TABLE settings (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            )
            """,
            """
            CREATE TABLE admins (
                discord_id TEXT PRIMARY KEY,
                discord_name TEXT,
                mc_uuid TEXT,
                mc_name TEXT,
                is_owner INTEGER NOT NULL DEFAULT 0,
                added_at INTEGER NOT NULL,
                added_by TEXT,
                last_login_at INTEGER
            )
            """,
            """
            CREATE TABLE players (
                uuid TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                first_join INTEGER,
                last_seen INTEGER,
                playtime_seconds INTEGER NOT NULL DEFAULT 0,
                last_ip TEXT,
                bedrock INTEGER NOT NULL DEFAULT 0
            )
            """,
            """
            CREATE TABLE name_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                uuid TEXT NOT NULL,
                name TEXT NOT NULL,
                first_seen INTEGER NOT NULL,
                last_seen INTEGER NOT NULL,
                UNIQUE(uuid, name)
            )
            """,
            """
            CREATE TABLE ip_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                uuid TEXT NOT NULL,
                ip TEXT NOT NULL,
                first_seen INTEGER NOT NULL,
                last_seen INTEGER NOT NULL,
                UNIQUE(uuid, ip)
            )
            """,
            """
            CREATE TABLE player_notes (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                uuid TEXT NOT NULL,
                author_id TEXT NOT NULL,
                author_name TEXT NOT NULL,
                body TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """,
            """
            CREATE TABLE punishments (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                type TEXT NOT NULL,
                target_uuid TEXT,
                target_name TEXT,
                target_ip TEXT,
                reason TEXT NOT NULL,
                evidence TEXT,
                issued_by TEXT NOT NULL,
                issued_by_name TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                expires_at INTEGER,
                revoked_at INTEGER,
                revoked_by TEXT,
                revoked_by_name TEXT,
                revoke_reason TEXT,
                shadow INTEGER NOT NULL DEFAULT 0,
                active INTEGER NOT NULL DEFAULT 1
            )
            """,
            """
            CREATE TABLE reports (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                reporter_uuid TEXT,
                reporter_name TEXT,
                target_uuid TEXT,
                target_name TEXT,
                reason TEXT NOT NULL,
                world TEXT,
                x REAL,
                y REAL,
                z REAL,
                status TEXT NOT NULL DEFAULT 'OPEN',
                claimed_by TEXT,
                claimed_by_name TEXT,
                claimed_at INTEGER,
                closed_by TEXT,
                closed_by_name TEXT,
                closed_at INTEGER,
                close_reason TEXT,
                context TEXT,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """,
            """
            CREATE TABLE report_comments (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                report_id INTEGER NOT NULL,
                author_id TEXT NOT NULL,
                author_name TEXT NOT NULL,
                body TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """,
            """
            CREATE TABLE report_attachments (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                report_id INTEGER NOT NULL,
                url TEXT NOT NULL,
                label TEXT,
                created_at INTEGER NOT NULL
            )
            """,
            """
            CREATE TABLE chat_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                created_at INTEGER NOT NULL,
                uuid TEXT,
                name TEXT NOT NULL,
                message TEXT NOT NULL,
                world TEXT,
                x REAL,
                y REAL,
                z REAL
            )
            """,
            """
            CREATE TABLE command_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                created_at INTEGER NOT NULL,
                uuid TEXT,
                name TEXT NOT NULL,
                command TEXT NOT NULL
            )
            """,
            """
            CREATE TABLE block_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                created_at INTEGER NOT NULL,
                uuid TEXT,
                name TEXT NOT NULL,
                action TEXT NOT NULL,
                block TEXT NOT NULL,
                world TEXT,
                x INTEGER,
                y INTEGER,
                z INTEGER
            )
            """,
            """
            CREATE TABLE login_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                created_at INTEGER NOT NULL,
                uuid TEXT,
                name TEXT,
                ip TEXT,
                action TEXT NOT NULL,
                detail TEXT
            )
            """,
            """
            CREATE TABLE audit_log (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                created_at INTEGER NOT NULL,
                actor_id TEXT,
                actor_name TEXT,
                action TEXT NOT NULL,
                detail TEXT,
                ip TEXT,
                risk TEXT NOT NULL DEFAULT 'NORMAL'
            )
            """,
            """
            CREATE TABLE sessions (
                id TEXT PRIMARY KEY,
                discord_id TEXT NOT NULL,
                csrf TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                last_seen INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                ip TEXT,
                user_agent TEXT
            )
            """,
            """
            CREATE TABLE oauth_states (
                state TEXT PRIMARY KEY,
                verifier TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL
            )
            """,
            """
            CREATE TABLE approvals (
                id TEXT PRIMARY KEY,
                action TEXT NOT NULL,
                target TEXT,
                requested_by TEXT NOT NULL,
                requested_by_name TEXT NOT NULL,
                requested_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                status TEXT NOT NULL DEFAULT 'PENDING',
                approved_by TEXT,
                approved_by_name TEXT,
                approved_at INTEGER,
                used_at INTEGER
            )
            """,
            """
            CREATE TABLE mod_sources (
                mod_id TEXT PRIMARY KEY,
                project_id TEXT,
                version_id TEXT,
                source TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """,
            """
            CREATE TABLE backups (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                type TEXT NOT NULL,
                path TEXT NOT NULL,
                size INTEGER NOT NULL,
                created_at INTEGER NOT NULL,
                created_by TEXT,
                note TEXT
            )
            """,
            "CREATE INDEX idx_name_history_uuid ON name_history(uuid)",
            "CREATE INDEX idx_ip_history_ip ON ip_history(ip)",
            "CREATE INDEX idx_ip_history_uuid ON ip_history(uuid)",
            "CREATE INDEX idx_notes_uuid ON player_notes(uuid)",
            "CREATE INDEX idx_punishments_target ON punishments(target_uuid, active)",
            "CREATE INDEX idx_punishments_ip ON punishments(target_ip, active)",
            "CREATE INDEX idx_punishments_created ON punishments(created_at)",
            "CREATE INDEX idx_reports_status ON reports(status, created_at)",
            "CREATE INDEX idx_report_comments_report ON report_comments(report_id)",
            "CREATE INDEX idx_report_attachments_report ON report_attachments(report_id)",
            "CREATE INDEX idx_chat_created ON chat_logs(created_at)",
            "CREATE INDEX idx_chat_uuid ON chat_logs(uuid, created_at)",
            "CREATE INDEX idx_commands_created ON command_logs(created_at)",
            "CREATE INDEX idx_blocks_created ON block_logs(created_at)",
            "CREATE INDEX idx_blocks_player ON block_logs(uuid, created_at)",
            "CREATE INDEX idx_logins_uuid ON login_history(uuid, created_at)",
            "CREATE INDEX idx_audit_created ON audit_log(created_at)",
            "CREATE INDEX idx_sessions_discord ON sessions(discord_id)",
            "CREATE INDEX idx_approvals_status ON approvals(status, expires_at)",
            "CREATE INDEX idx_backups_type ON backups(type, created_at)"
    );
}
