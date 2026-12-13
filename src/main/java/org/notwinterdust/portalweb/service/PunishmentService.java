package org.notwinterdust.portalweb.service;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.notwinterdust.portalweb.Portalweb;
import org.notwinterdust.portalweb.auth.AuthContext;
import org.notwinterdust.portalweb.db.PlayerStore;
import org.notwinterdust.portalweb.db.PunishmentStore;
import org.notwinterdust.portalweb.game.GameBridge;
import org.notwinterdust.portalweb.util.IpUtil;
import org.notwinterdust.portalweb.util.TimeUtil;
import org.notwinterdust.portalweb.web.ApiException;
import org.notwinterdust.portalweb.web.SseHub;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class PunishmentService {
    private static final Set<String> TYPES = Set.of("WARN", "MUTE", "KICK", "BAN");

    private final PunishmentStore punishments;
    private final PlayerStore players;
    private final GameBridge game;
    private final AuditService audit;
    private final DiscordWebhook webhook;
    private final SseHub sse;

    public PunishmentService(PunishmentStore punishments, PlayerStore players, GameBridge game,
                             AuditService audit, DiscordWebhook webhook, SseHub sse) {
        this.punishments = punishments;
        this.players = players;
        this.game = game;
        this.audit = audit;
        this.webhook = webhook;
        this.sse = sse;
    }

    public Map<String, Object> apply(AuthContext actor, String typeRaw, String targetRaw, String reason,
                                     int durationMinutes, boolean shadow, String evidence) {
        String type = typeRaw == null ? "" : typeRaw.trim().toUpperCase();
        if (!TYPES.contains(type)) {
            throw new ApiException(400, "Unknown punishment type");
        }
        if (reason == null || reason.isBlank()) {
            throw new ApiException(400, "A reason is required");
        }
        if (reason.length() > 1000) {
            throw new ApiException(400, "Reason is too long");
        }
        Target target = resolve(targetRaw);
        if (target.uuid == null) {
            throw new ApiException(404, "Player not found. Use a UUID or username.");
        }
        if (type.equals("KICK") && target.online == null) {
            throw new ApiException(400, "Kick requires an online player");
        }
        if (type.equals("BAN") && target.uuid == null) {
            throw new ApiException(400, "A ban requires a player UUID or username");
        }

        Long expiresAt = durationMinutes > 0
                ? System.currentTimeMillis() + durationMinutes * 60_000L
                : null;
        long id = punishments.create(type, target.uuid, target.name, target.ip, reason.trim(), evidence,
                actor.discordId(), actor.displayName(), expiresAt, shadow);
        audit.log(actor, "punishment." + type.toLowerCase(), "target=" + describe(target)
                + " reason=" + reason.trim() + (shadow ? " shadow=true" : ""), actor.ip());

        String duration = expiresAt == null ? "permanent" : TimeUtil.humanDuration(expiresAt - System.currentTimeMillis());
        String message = switch (type) {
            case "WARN" -> "You have been warned by staff: " + reason.trim();
            case "MUTE" -> "You have been muted for " + duration + ": " + reason.trim();
            case "KICK" -> "Kicked: " + reason.trim();
            case "BAN" -> "You are banned: " + reason.trim() + "\nExpires: " + TimeUtil.expiry(expiresAt == null ? 0 : expiresAt);
            default -> "You have been punished: " + reason.trim();
        };

        if (type.equals("BAN") || type.equals("KICK")) {
            if (target.online != null) {
                game.kick(target.online.getStringUUID(), message);
            }
        } else if (target.online != null) {
            game.run(() -> target.online.sendSystemMessage(Component.literal(message)));
        }

        sse.send("punishment", Map.of("type", type, "target", describe(target), "reason", reason.trim()));
        if (type.equals("BAN")) {
            webhook.send("Ban issued", describe(target) + "\nReason: " + reason.trim() + "\nBy: " + actor.displayName(),
                    DiscordWebhook.RED);
        }
        return punishments.get(id).orElseGet(() -> Map.of("id", id));
    }

    public void revoke(AuthContext actor, long id, String reason) {
        Optional<Map<String, Object>> found = punishments.get(id);
        if (found.isEmpty()) {
            throw new ApiException(404, "Punishment not found");
        }
        Map<String, Object> punishment = found.get();
        punishments.revoke(id, actor.discordId(), actor.displayName(),
                reason == null || reason.isBlank() ? "Revoked" : reason.trim());
        audit.risky(actor, "punishment.revoke", "id=" + id + " type=" + punishment.get("type")
                + " target=" + punishment.get("targetName"), actor.ip());
        sse.send("punishment", Map.of("revoked", id));
    }

    public Optional<Map<String, Object>> activeBan(String uuid, String ip) {
        return punishments.activeBan(uuid, ip);
    }

    public Optional<Map<String, Object>> activeMute(String uuid) {
        return punishments.activeMute(uuid);
    }

    public long expire() {
        return punishments.expire(System.currentTimeMillis());
    }

    private Target resolve(String targetRaw) {
        String target = targetRaw == null ? "" : targetRaw.trim();
        ServerPlayer online = game.playerByName(target);
        if (online != null) {
            return new Target(online.getStringUUID(), online.getGameProfile().getName(),
                    IpUtil.normalize(online.getIpAddress()), online);
        }
        try {
            UUID uuid = UUID.fromString(target);
            String uuidString = uuid.toString();
            Optional<Map<String, Object>> row = players.get(uuidString);
            ServerPlayer byUuid = game.player(uuidString);
            if (row.isPresent() || byUuid != null) {
                String name = row.map(r -> String.valueOf(r.get("name"))).orElse(
                        byUuid == null ? null : byUuid.getGameProfile().getName());
                String knownIp = row.map(r -> (String) r.get("lastIp")).orElse(
                        byUuid == null ? null : IpUtil.normalize(byUuid.getIpAddress()));
                return new Target(uuidString, name, knownIp, byUuid);
            }
        } catch (IllegalArgumentException ignored) {
        }
        Optional<Map<String, Object>> byName = players.byName(target);
        if (byName.isPresent()) {
            Map<String, Object> row = byName.get();
            String uuid = String.valueOf(row.get("uuid"));
            return new Target(uuid, String.valueOf(row.get("name")),
                    (String) row.get("lastIp"), game.player(uuid));
        }
        return new Target(null, null, null, null);
    }

    private static String describe(Target target) {
        if (target.uuid != null) {
            return target.name == null ? target.uuid : target.name + " (" + target.uuid + ")";
        }
        return "unknown";
    }

    public List<Map<String, Object>> history(String uuid, String name, int limit) {
        return punishments.historyFor(uuid, name, limit);
    }

    private record Target(String uuid, String name, String ip, ServerPlayer online) {
    }
}
