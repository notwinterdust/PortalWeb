package org.notwinterdust.portalweb.game;

import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.CommandEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.notwinterdust.portalweb.PortalConfig;
import org.notwinterdust.portalweb.Portalweb;
import org.notwinterdust.portalweb.db.LogStore;
import org.notwinterdust.portalweb.db.PlayerStore;
import org.notwinterdust.portalweb.db.SettingsStore;
import org.notwinterdust.portalweb.service.DiscordWebhook;
import org.notwinterdust.portalweb.service.PunishmentService;
import org.notwinterdust.portalweb.service.ReportService;
import org.notwinterdust.portalweb.util.IpUtil;
import org.notwinterdust.portalweb.web.SseHub;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class GameEvents {
    private final PlayerStore players;
    private final LogStore logs;
    private final SettingsStore settings;
    private final PunishmentService punishments;
    private final ReportService reports;
    private final GameBridge game;
    private final SseHub sse;
    private final DiscordWebhook webhook;
    private final ExecutorService io = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "PortalWeb-GameIO");
        thread.setDaemon(true);
        return thread;
    });
    private int statusTicker;

    public GameEvents(PlayerStore players, LogStore logs, SettingsStore settings, PunishmentService punishments,
                      ReportService reports, GameBridge game, SseHub sse, DiscordWebhook webhook) {
        this.players = players;
        this.logs = logs;
        this.settings = settings;
        this.punishments = punishments;
        this.reports = reports;
        this.game = game;
        this.sse = sse;
        this.webhook = webhook;
    }

    @SubscribeEvent
    public void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        String uuid = player.getStringUUID();
        String name = player.getGameProfile().getName();
        String ip = IpUtil.normalize(player.getIpAddress());
        boolean bedrock = isBedrock(player.getUUID());
        long now = System.currentTimeMillis();
        players.recordLogin(uuid, name, ip, bedrock, now);
        game.join(player);
        io.execute(() -> logs.addLogin(now, uuid, name, ip, "JOIN", "bedrock=" + bedrock));

        punishments.activeBan(uuid, ip).ifPresentOrElse(ban -> {
            String reason = String.valueOf(ban.get("reason"));
            String message = "You are banned from this server.\nReason: " + reason;
            Object expires = ban.get("expiresAt");
            if (expires instanceof Number n && n.longValue() > 0) {
                message += "\nExpires: " + org.notwinterdust.portalweb.util.TimeUtil.display(n.longValue());
            }
            String finalMessage = message;
            game.run(() -> {
                if (player.connection != null) {
                    player.connection.disconnect(Component.literal(finalMessage));
                }
            });
            io.execute(() -> logs.addLogin(System.currentTimeMillis(), uuid, name, ip, "DENIED", reason));
            sse.notification("warning", name + " tried to join while banned");
        }, () -> {
            sse.send("players", game.onlinePlayers());
            sse.notification("info", name + " joined the server");
        });
    }

    @SubscribeEvent
    public void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        String uuid = player.getStringUUID();
        String name = player.getGameProfile().getName();
        String ip = IpUtil.normalize(player.getIpAddress());
        long seconds = game.quit(player);
        long now = System.currentTimeMillis();
        players.recordLogout(uuid, seconds, now);
        io.execute(() -> logs.addLogin(now, uuid, name, ip, "LEAVE", "playtimeSeconds=" + seconds));
        sse.send("players", game.onlinePlayers());
    }

    @SubscribeEvent
    public void onChat(ServerChatEvent event) {
        ServerPlayer player = event.getPlayer();
        String uuid = player.getStringUUID();
        String name = player.getGameProfile().getName();
        String text = event.getRawText();
        long now = System.currentTimeMillis();
        String world = player.level().dimension().location().toString();
        if (PortalConfig.logChat) {
            io.execute(() -> logs.addChat(now, uuid, name, text, world, player.getX(), player.getY(), player.getZ()));
        }
        punishments.activeMute(uuid).ifPresent(mute -> {
            event.setCanceled(true);
            boolean shadow = mute.get("shadow") instanceof Number n && n.longValue() == 1;
            if (!shadow) {
                player.sendSystemMessage(Component.literal("You are muted. " + mute.get("reason"))
                        .withStyle(ChatFormatting.RED));
            }
        });
        if (!event.isCanceled()) {
            sse.send("chat", Map.of(
                    "time", now, "uuid", uuid, "name", name,
                    "message", text, "world", world,
                    "x", Math.round(player.getX()), "y", Math.round(player.getY()), "z", Math.round(player.getZ())
            ));
        }
    }

    @SubscribeEvent
    public void onCommand(CommandEvent event) {
        if (!PortalConfig.logCommands) {
            return;
        }
        var source = event.getParseResults().getContext().getSource();
        String command = "/" + event.getParseResults().getReader().getString();
        String name = source.getTextName();
        String uuid = null;
        if (source.getEntity() instanceof ServerPlayer player) {
            uuid = player.getStringUUID();
        }
        String finalUuid = uuid;
        io.execute(() -> logs.addCommand(System.currentTimeMillis(), finalUuid, name, command));
    }

    @SubscribeEvent
    public void onBlockBreak(BlockEvent.BreakEvent event) {
        if (!PortalConfig.logBlocks || !(event.getPlayer() instanceof ServerPlayer player)) {
            return;
        }
        String block = BuiltInRegistries.BLOCK.getKey(event.getState().getBlock()).toString();
        String world = event.getLevel() instanceof Level level ? level.dimension().location().toString() : null;
        var pos = event.getPos();
        io.execute(() -> logs.addBlock(System.currentTimeMillis(), player.getStringUUID(),
                player.getGameProfile().getName(), "BREAK", block, world, pos.getX(), pos.getY(), pos.getZ()));
    }

    @SubscribeEvent
    public void onBlockPlace(BlockEvent.EntityPlaceEvent event) {
        if (!PortalConfig.logBlocks || !(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        String block = BuiltInRegistries.BLOCK.getKey(event.getPlacedBlock().getBlock()).toString();
        String world = event.getLevel() instanceof Level level ? level.dimension().location().toString() : null;
        var pos = event.getPos();
        io.execute(() -> logs.addBlock(System.currentTimeMillis(), player.getStringUUID(),
                player.getGameProfile().getName(), "PLACE", block, world, pos.getX(), pos.getY(), pos.getZ()));
    }

    @SubscribeEvent
    public void onPlayerTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            game.enforceFreeze(player);
        }
    }

    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post event) {
        statusTicker++;
        if (statusTicker >= 100) {
            statusTicker = 0;
            long expired = punishments.expire();
            if (expired > 0) {
                sse.send("punishmentsExpired", Map.of("count", expired));
            }
            sse.send("status", game.status());
            sse.send("players", game.onlinePlayers());
        }
    }

    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent event) {
        ReportCommand.register(event.getDispatcher(), reports, game);
    }

    public void close() {
        io.shutdownNow();
    }

    private static boolean isBedrock(UUID uuid) {
        if (uuid.version() != 3) {
            return false;
        }
        try {
            Class<?> modListClass = Class.forName("net.neoforged.fml.ModList");
            Object modList = modListClass.getMethod("get").invoke(null);
            return (boolean) modListClass.getMethod("isLoaded", String.class).invoke(modList, "geyser");
        } catch (Throwable ignored) {
            return false;
        }
    }
}
