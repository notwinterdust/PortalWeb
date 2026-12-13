package org.notwinterdust.portalweb.db;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * A deliberately small SQLite wrapper. The portal is low traffic, so a single WAL-mode
 * connection guarded by a lock keeps the code simple and avoids a pool dependency.
 */
public final class Database implements AutoCloseable {
    private final Connection connection;
    private final ReentrantLock lock = new ReentrantLock();

    public Database(Path file) throws SQLException {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
        } catch (Exception ignored) {
        }
        connection = new org.sqlite.JDBC().connect("jdbc:sqlite:" + file.toAbsolutePath(), new java.util.Properties());
        try (Statement st = connection.createStatement()) {
            st.execute("PRAGMA journal_mode=WAL");
            st.execute("PRAGMA synchronous=NORMAL");
            st.execute("PRAGMA foreign_keys=ON");
            st.execute("PRAGMA busy_timeout=5000");
        }
        migrate();
    }

    private void migrate() throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS schema_version (version INTEGER NOT NULL)");
        }
        int version = queryOne("SELECT version FROM schema_version").map(row -> ((Number) row.get("version")).intValue()).orElse(0);
        if (version < 1) {
            applyMigration(1, Schema.V1);
            version = 1;
        }
        if (version < 2) {
            applyMigration(2, Schema.V2);
        }
    }

    private void applyMigration(int version, List<String> statements) {
        transaction(conn -> {
            try (Statement st = conn.createStatement()) {
                for (String sql : statements) {
                    st.execute(sql);
                }
            }
            try (Statement st = conn.createStatement()) {
                st.execute("DELETE FROM schema_version");
                st.execute("INSERT INTO schema_version(version) VALUES (" + version + ")");
            }
        });
    }

    public <T> T transaction(SqlFunction<T> fn) {
        lock.lock();
        try {
            boolean previous = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                T result = fn.apply(connection);
                connection.commit();
                return result;
            } catch (Throwable t) {
                try {
                    connection.rollback();
                } catch (SQLException ignored) {
                }
                throw t;
            } finally {
                connection.setAutoCommit(previous);
            }
        } catch (SQLException e) {
            throw new DbException(e);
        } finally {
            lock.unlock();
        }
    }

    public void transaction(SqlConsumer fn) {
        transaction(conn -> {
            fn.accept(conn);
            return null;
        });
    }

    public <T> T with(SqlFunction<T> fn) {
        lock.lock();
        try {
            return fn.apply(connection);
        } catch (SQLException e) {
            throw new DbException(e);
        } finally {
            lock.unlock();
        }
    }

    public List<Map<String, Object>> query(String sql, Object... args) {
        return with(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                bind(ps, args);
                try (ResultSet rs = ps.executeQuery()) {
                    List<Map<String, Object>> rows = new ArrayList<>();
                    ResultSetMetaData meta = rs.getMetaData();
                    int columns = meta.getColumnCount();
                    while (rs.next()) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        for (int i = 1; i <= columns; i++) {
                            Object value = rs.getObject(i);
                            if (value instanceof Integer v) {
                                value = v.longValue();
                            } else if (value instanceof Short v) {
                                value = v.longValue();
                            } else if (value instanceof Byte v) {
                                value = v.longValue();
                            }
                            row.put(camel(meta.getColumnLabel(i)), value);
                        }
                        rows.add(row);
                    }
                    return rows;
                }
            }
        });
    }

    public java.util.Optional<Map<String, Object>> queryOne(String sql, Object... args) {
        List<Map<String, Object>> rows = query(sql, args);
        return rows.isEmpty() ? java.util.Optional.empty() : java.util.Optional.of(rows.get(0));
    }

    public long update(String sql, Object... args) {
        return with(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                bind(ps, args);
                return (long) ps.executeUpdate();
            }
        });
    }

    public long insert(String sql, Object... args) {
        return with(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                bind(ps, args);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (keys.next()) {
                        return keys.getLong(1);
                    }
                    return 0L;
                }
            }
        });
    }

    public long count(String sql, Object... args) {
        return queryOne(sql, args).map(row -> {
            Object value = row.values().iterator().next();
            return value instanceof Number n ? n.longValue() : 0L;
        }).orElse(0L);
    }

    private static void bind(PreparedStatement ps, Object... args) throws SQLException {
        for (int i = 0; i < args.length; i++) {
            Object value = args[i];
            int index = i + 1;
            if (value == null) {
                ps.setObject(index, null);
            } else if (value instanceof Boolean b) {
                ps.setInt(index, b ? 1 : 0);
            } else if (value instanceof byte[] bytes) {
                ps.setBytes(index, bytes);
            } else {
                ps.setObject(index, value);
            }
        }
    }

    private static String camel(String value) {
        StringBuilder out = new StringBuilder(value.length());
        boolean upper = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '_') {
                upper = true;
            } else if (upper) {
                out.append(Character.toUpperCase(c));
                upper = false;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    @Override
    public void close() {
        lock.lock();
        try {
            connection.close();
        } catch (SQLException ignored) {
        } finally {
            lock.unlock();
        }
    }

    @FunctionalInterface
    public interface SqlFunction<T> {
        T apply(Connection connection) throws SQLException;
    }

    @FunctionalInterface
    public interface SqlConsumer {
        void accept(Connection connection) throws SQLException;
    }

    public static final class DbException extends RuntimeException {
        public DbException(Throwable cause) {
            super(cause);
        }
    }
}
