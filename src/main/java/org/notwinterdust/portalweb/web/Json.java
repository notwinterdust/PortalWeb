package org.notwinterdust.portalweb.web;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class Json {
    public static final Gson GSON = new GsonBuilder()
            .serializeNulls()
            .disableHtmlEscaping()
            .create();

    private Json() {
    }

    public static String stringify(Object value) {
        return GSON.toJson(value);
    }

    public static JsonObject parseObject(String body) {
        if (body == null || body.isBlank()) {
            return new JsonObject();
        }
        JsonElement element = JsonParser.parseString(body);
        if (!element.isJsonObject()) {
            throw new ApiException(400, "Request body must be a JSON object");
        }
        return element.getAsJsonObject();
    }

    public static Map<String, Object> map(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }

    public static Map<String, Object> ok(Object data) {
        return map("data", data);
    }

    public static Map<String, Object> list(Object items, long total) {
        return map("items", items, "total", total);
    }

    /** Removes fields such as player IPs from an API row. */
    public static Map<String, Object> without(Map<String, Object> row, String... keys) {
        if (row != null) {
            for (String key : keys) {
                row.remove(key);
            }
        }
        return row;
    }

    /** Removes fields such as player IPs from every row in an API list. */
    public static List<Map<String, Object>> withoutAll(List<Map<String, Object>> rows, String... keys) {
        if (rows != null) {
            for (Map<String, Object> row : rows) {
                without(row, keys);
            }
        }
        return rows;
    }

    public static String str(JsonObject body, String key, String fallback) {
        if (body == null || !body.has(key) || body.get(key).isJsonNull()) {
            return fallback;
        }
        return body.get(key).getAsString();
    }

    public static String required(JsonObject body, String key) {
        String value = str(body, key, null);
        if (value == null || value.isBlank()) {
            throw new ApiException(400, "Missing field: " + key);
        }
        return value;
    }

    public static long longValue(JsonObject body, String key, long fallback) {
        if (body == null || !body.has(key) || body.get(key).isJsonNull()) {
            return fallback;
        }
        try {
            return body.get(key).getAsLong();
        } catch (Exception e) {
            return fallback;
        }
    }

    public static int intValue(JsonObject body, String key, int fallback) {
        return (int) longValue(body, key, fallback);
    }

    public static double doubleValue(JsonObject body, String key, double fallback) {
        if (body == null || !body.has(key) || body.get(key).isJsonNull()) {
            return fallback;
        }
        try {
            return body.get(key).getAsDouble();
        } catch (Exception e) {
            return fallback;
        }
    }

    public static boolean bool(JsonObject body, String key, boolean fallback) {
        if (body == null || !body.has(key) || body.get(key).isJsonNull()) {
            return fallback;
        }
        try {
            return body.get(key).getAsBoolean();
        } catch (Exception e) {
            return fallback;
        }
    }

    public static List<String> stringList(JsonObject body, String key) {
        if (body == null || !body.has(key) || !body.get(key).isJsonArray()) {
            return List.of();
        }
        return body.getAsJsonArray(key).asList().stream()
                .filter(e -> !e.isJsonNull())
                .map(JsonElement::getAsString)
                .toList();
    }
}
