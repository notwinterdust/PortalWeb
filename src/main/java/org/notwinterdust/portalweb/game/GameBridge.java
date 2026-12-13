package org.notwinterdust.portalweb.game;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.notwinterdust.portalweb.Portalweb;
import org.notwinterdust.portalweb.db.PlayerStore;

import java.lang.management.ManagementFactory;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

public final class GameBridge {
    private final PlayerStore players;
    private final Map<UUID, Long> onlineSince = new ConcurrentHashMap<>();
    private final Map<UUID, double[]> frozen = new ConcurrentHashMap<>();
    private final AtomicReference<MinecraftServer> server = new AtomicReference<>();
    private final long processStartedAt = System.currentTimeMillis();
    private volatile long serverStartedAt;
    private final Method processCpu;

    public GameBridge(PlayerStore players) {
        this.players = players;
        this.processCpu = findCpuMethod();
    }

    public void attach(MinecraftServer minecraftServer) {
        server.set(minecraftServer);
        serverStartedAt = System.currentTimeMillis();
        onlineSince.clear();
        for (ServerPlayer player : minecraftServer.getPlayerList().getPlayers()) {
            onlineSince.put(player.getUUID(), System.currentTimeMillis());
        }
    }

    public MinecraftServer server() {
        return server.get();
    }

    public boolean online() {
        MinecraftServer s = server.get();
        return s != null && s.isRunning();
    }

    public ServerPlayer player(String uuid) {
        MinecraftServer s = server.get();
        if (s == null) {
            return null;
        }
        try {
            return s.getPlayerList().getPlayer(UUID.fromString(uuid));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public ServerPlayer playerByName(String name) {
        MinecraftServer s = server.get();
        return s == null ? null : s.getPlayerList().getPlayerByName(name);
    }

    public boolean isOnline(String uuid) {
        return player(uuid) != null;
    }

    public void join(ServerPlayer player) {
        onlineSince.put(player.getUUID(), System.currentTimeMillis());
    }

    public long quit(ServerPlayer player) {
        Long since = onlineSince.remove(player.getUUID());
        frozen.remove(player.getUUID());
        if (since == null) {
            return 0;
        }
        return Math.max(0, (System.currentTimeMillis() - since) / 1000);
    }

    public long onlineSeconds(ServerPlayer player) {
        Long since = onlineSince.get(player.getUUID());
        return since == null ? 0 : Math.max(0, (System.currentTimeMillis() - since) / 1000);
    }

    public long onlineSeconds(String uuid) {
        ServerPlayer player = player(uuid);
        return player == null ? 0 : onlineSeconds(player);
    }

    public List<Map<String, Object>> onlinePlayers() {
        MinecraftServer s = server.get();
        if (s == null) {
            return List.of();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (ServerPlayer player : s.getPlayerList().getPlayers()) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("uuid", player.getStringUUID());
            map.put("name", player.getGameProfile().getName());
            map.put("world", player.level().dimension().location().toString());
            map.put("x", round(player.getX()));
            map.put("y", round(player.getY()));
            map.put("z", round(player.getZ()));
            map.put("health", round(player.getHealth()));
            map.put("maxHealth", round(player.getMaxHealth()));
            map.put("food", player.getFoodData().getFoodLevel());
            map.put("gameMode", player.gameMode.getGameModeForPlayer().getName());
            map.put("ping", player.connection == null ? -1 : player.connection.latency());
            map.put("onlineSeconds", onlineSeconds(player));
            map.put("frozen", frozen.containsKey(player.getUUID()));
            result.add(map);
        }
        result.sort(Comparator.comparing(m -> String.valueOf(m.get("name")).toLowerCase()));
        return result;
    }

    public void kick(String uuid, String reason) {
        ServerPlayer player = player(uuid);
        if (player != null && player.connection != null) {
            run(() -> player.connection.disconnect(Component.literal(reason)));
        }
    }

    public boolean teleport(String uuid, double x, double y, double z) {
        ServerPlayer player = player(uuid);
        if (player == null) {
            return false;
        }
        ServerLevel level = (ServerLevel) player.level();
        run(() -> player.teleportTo(level, x, y, z, player.getYRot(), player.getXRot()));
        return true;
    }

    public boolean freeze(String uuid) {
        ServerPlayer player = player(uuid);
        if (player == null) {
            return false;
        }
        frozen.put(player.getUUID(), new double[]{player.getX(), player.getY(), player.getZ()});
        return true;
    }

    public boolean unfreeze(String uuid) {
        try {
            return frozen.remove(UUID.fromString(uuid)) != null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public boolean isFrozen(String uuid) {
        try {
            return frozen.containsKey(UUID.fromString(uuid));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public void enforceFreeze(ServerPlayer player) {
        double[] position = frozen.get(player.getUUID());
        if (position == null) {
            return;
        }
        double dx = player.getX() - position[0];
        double dy = player.getY() - position[1];
        double dz = player.getZ() - position[2];
        if (dx * dx + dy * dy + dz * dz > 0.0016) {
            player.teleportTo(position[0], position[1], position[2]);
        }
        player.setDeltaMovement(Vec3.ZERO);
        player.setPos(position[0], position[1], position[2]);
    }

    public void broadcast(String message) {
        MinecraftServer s = server.get();
        if (s != null) {
            s.getPlayerList().broadcastSystemMessage(Component.literal(message), false);
        }
    }

    public void runCommand(String command) {
        MinecraftServer s = server.get();
        if (s == null) {
            return;
        }
        s.execute(() -> s.getCommands().performPrefixedCommand(s.createCommandSourceStack(), command));
    }

    public void run(Runnable runnable) {
        MinecraftServer s = server.get();
        if (s == null) {
            runnable.run();
        } else {
            s.execute(runnable);
        }
    }

    public Map<String, Object> status() {
        MinecraftServer s = server.get();
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("online", online());
        status.put("startedAt", serverStartedAt);
        status.put("processStartedAt", processStartedAt);
        status.put("uptimeSeconds", online() ? (System.currentTimeMillis() - serverStartedAt) / 1000 : 0);
        if (s != null) {
            status.put("players", s.getPlayerList().getPlayerCount());
            status.put("maxPlayers", s.getMaxPlayers());
            status.put("motd", s.getMotd());
            status.put("version", s.getServerVersion());
            status.put("tickCount", s.getTickCount());
            long avg = s.getAverageTickTimeNanos();
            double tps = avg <= 0 ? 20.0 : Math.min(20.0, 1_000_000_000.0 / avg);
            status.put("tps", Math.round(tps * 100.0) / 100.0);
            status.put("tickMs", Math.round((avg / 1_000_000.0) * 100.0) / 100.0);
            status.put("worlds", s.getAllLevels() == null ? List.of() :
                    java.util.stream.StreamSupport.stream(s.getAllLevels().spliterator(), false)
                            .map(level -> level.dimension().location().toString()).toList());
        } else {
            status.put("players", 0);
            status.put("maxPlayers", 0);
            status.put("tps", 0);
            status.put("tickMs", 0);
        }
        Runtime runtime = Runtime.getRuntime();
        long total = runtime.totalMemory();
        long free = runtime.freeMemory();
        long used = total - free;
        long max = runtime.maxMemory();
        status.put("memoryUsed", used);
        status.put("memoryTotal", total);
        status.put("memoryMax", max);
        status.put("memoryUsedMb", used / 1024 / 1024);
        status.put("memoryMaxMb", max / 1024 / 1024);
        status.put("cpuLoad", cpuLoad());
        status.put("availableProcessors", runtime.availableProcessors());
        return status;
    }

    private double cpuLoad() {
        if (processCpu == null) {
            return -1;
        }
        try {
            Object value = processCpu.invoke(ManagementFactory.getOperatingSystemMXBean());
            if (value instanceof Number number) {
                return Math.round(number.doubleValue() * 1000.0) / 10.0;
            }
        } catch (Exception ignored) {
        }
        return -1;
    }

    private static Method findCpuMethod() {
        try {
            return ManagementFactory.getOperatingSystemMXBean().getClass().getMethod("getProcessCpuLoad");
        } catch (Exception e) {
            try {
                return Class.forName("com.sun.management.OperatingSystemMXBean")
                        .getMethod("getProcessCpuLoad");
            } catch (Exception ignored) {
                return null;
            }
        }
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    public long serverStartedAt() {
        return serverStartedAt;
    }

    public void detach() {
        MinecraftServer s = server.get();
        if (s != null) {
            for (ServerPlayer player : s.getPlayerList().getPlayers()) {
                long seconds = quit(player);
                players.recordLogout(player.getStringUUID(), seconds, System.currentTimeMillis());
            }
        }
        onlineSince.clear();
        frozen.clear();
        server.set(null);
    }

    public void logCrash(Throwable throwable) {
        Portalweb.LOGGER.error("Uncaught server exception captured by PortalWeb", throwable);
    }
}
