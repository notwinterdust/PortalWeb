package org.notwinterdust.portalweb.db;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class SettingsStore {
    private final Database db;
    private final Map<String, String> cache = new ConcurrentHashMap<>();

    public SettingsStore(Database db) {
        this.db = db;
        reload();
    }

    public void defaults(Map<String, String> values) {
        values.forEach((key, value) -> {
            if (get(key) == null) {
                put(key, value);
            }
        });
    }

    public String get(String key) {
        String cached = cache.get(key);
        if (cached != null) {
            return cached;
        }
        return db.queryOne("SELECT value FROM settings WHERE key = ?", key)
                .map(row -> String.valueOf(row.get("value")))
                .orElse(null);
    }

    public String get(String key, String fallback) {
        String value = get(key);
        return value == null || value.isEmpty() ? fallback : value;
    }

    public boolean getBoolean(String key, boolean fallback) {
        String value = get(key);
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return value.equalsIgnoreCase("true") || value.equals("1") || value.equalsIgnoreCase("yes");
    }

    public int getInt(String key, int fallback) {
        try {
            return Integer.parseInt(get(key, String.valueOf(fallback)));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public long getLong(String key, long fallback) {
        try {
            return Long.parseLong(get(key, String.valueOf(fallback)));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public void put(String key, String value) {
        db.update("INSERT INTO settings(key, value) VALUES(?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value", key, value);
        cache.put(key, value);
    }

    public void putBoolean(String key, boolean value) {
        put(key, Boolean.toString(value));
    }

    public void putAll(Map<String, String> values) {
        values.forEach(this::put);
    }

    public Map<String, String> all() {
        reload();
        return new LinkedHashMap<>(cache);
    }

    private void reload() {
        cache.clear();
        db.query("SELECT key, value FROM settings").forEach(row ->
                cache.put(String.valueOf(row.get("key")), String.valueOf(row.get("value"))));
    }
}
