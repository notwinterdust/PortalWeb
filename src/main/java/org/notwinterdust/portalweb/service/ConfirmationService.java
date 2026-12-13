package org.notwinterdust.portalweb.service;

import org.notwinterdust.portalweb.auth.AuthContext;
import org.notwinterdust.portalweb.util.Hash;
import org.notwinterdust.portalweb.web.ApiException;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class ConfirmationService {
    private static final long TTL_MS = 3 * 60_000L;
    private final Map<String, Entry> tokens = new ConcurrentHashMap<>();

    public Map<String, Object> create(AuthContext actor, String action) {
        cleanup();
        String token = Hash.randomToken(24);
        long expires = System.currentTimeMillis() + TTL_MS;
        tokens.put(token, new Entry(actor.discordId(), action, expires));
        return Map.of("token", token, "expiresAt", expires);
    }

    public void consume(AuthContext actor, String action, String token) {
        if (token == null || token.isBlank()) {
            throw new ApiException(400, "This action requires confirmation. Confirm it in the portal first.");
        }
        Entry entry = tokens.remove(token);
        if (entry == null || entry.expiresAt < System.currentTimeMillis()
                || !entry.action.equals(action) || !entry.discordId.equals(actor.discordId())) {
            throw new ApiException(400, "Confirmation expired or does not match this action. Please confirm again.");
        }
    }

    private void cleanup() {
        long now = System.currentTimeMillis();
        tokens.entrySet().removeIf(entry -> entry.getValue().expiresAt < now);
    }

    private record Entry(String discordId, String action, long expiresAt) {
    }
}
