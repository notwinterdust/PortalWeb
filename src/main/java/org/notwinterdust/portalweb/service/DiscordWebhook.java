package org.notwinterdust.portalweb.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.notwinterdust.portalweb.PortalConfig;
import org.notwinterdust.portalweb.Portalweb;
import org.notwinterdust.portalweb.db.SettingsStore;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class DiscordWebhook {
    public static final int BLUE = 0x4F8EF7;
    public static final int GREEN = 0x3FB950;
    public static final int YELLOW = 0xD29922;
    public static final int ORANGE = 0xDB6D28;
    public static final int RED = 0xF85149;
    public static final int PURPLE = 0x8957E5;

    private final SettingsStore settings;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ExecutorService executor = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "PortalWeb-Webhook");
        thread.setDaemon(true);
        return thread;
    });

    public DiscordWebhook(SettingsStore settings) {
        this.settings = settings;
    }

    public void send(String title, String description, int color) {
        send(title, description, color, Map.of());
    }

    public void send(String title, String description, int color, Map<String, String> fields) {
        if (!settings.getBoolean("webhook_enabled", true)) {
            return;
        }
        String url = settings.get("webhook_url", PortalConfig.webhookUrl);
        if (url == null || url.isBlank()) {
            return;
        }
        String safeTitle = limit(title, 256);
        String safeDescription = limit(description, 4000);
        JsonObject embed = new JsonObject();
        embed.addProperty("title", safeTitle);
        embed.addProperty("description", safeDescription);
        embed.addProperty("color", color);
        embed.addProperty("timestamp", OffsetDateTime.now().toString());
        if (!fields.isEmpty()) {
            JsonArray array = new JsonArray();
            fields.forEach((name, value) -> {
                JsonObject field = new JsonObject();
                field.addProperty("name", limit(name, 256));
                field.addProperty("value", limit(value, 1000));
                field.addProperty("inline", true);
                array.add(field);
            });
            embed.add("fields", array);
        }
        JsonObject payload = new JsonObject();
        payload.add("embeds", new JsonArray());
        payload.getAsJsonArray("embeds").add(embed);
        String body = payload.toString();
        executor.submit(() -> {
            try {
                HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(15))
                        .header("Content-Type", "application/json")
                        .header("User-Agent", "PortalWeb/1.0")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build();
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    Portalweb.LOGGER.warn("Discord webhook returned {}: {}", response.statusCode(), response.body());
                }
            } catch (Exception e) {
                Portalweb.LOGGER.warn("Could not send Discord webhook", e);
            }
        });
    }

    public void report(String reporter, String target, String reason, long id) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("Reporter", reporter == null ? "unknown" : reporter);
        fields.put("Target", target == null ? "not specified" : target);
        fields.put("Report", "#" + id);
        send("New report #" + id, reason, YELLOW, fields);
    }

    public void crash(String detail) {
        send("Server crash detected", detail, RED);
    }

    public void restart(String actor) {
        send("Server restart", "Restart requested by " + actor, ORANGE);
    }

    public void modChange(String actor, String detail) {
        send("Mod change", detail + "\n\nBy " + actor, PURPLE);
    }

    public void suspiciousLogin(String discordId, String ip, boolean allowed) {
        send(allowed ? "Admin login" : "Rejected portal login",
                "Discord id: " + discordId + "\nSource IP: " + ip + "\nAllowed: " + allowed,
                allowed ? BLUE : RED);
    }

    public void shutdown() {
        executor.shutdownNow();
    }

    private static String limit(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max - 3) + "...";
    }
}
