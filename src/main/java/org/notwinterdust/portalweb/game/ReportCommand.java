package org.notwinterdust.portalweb.game;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.notwinterdust.portalweb.service.ReportService;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class ReportCommand {
    private static final Map<UUID, Long> COOLDOWNS = new ConcurrentHashMap<>();
    private static final long COOLDOWN_MS = 60_000L;

    private ReportCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher,
                                ReportService reports, GameBridge game) {
        dispatcher.register(Commands.literal("report")
                .then(Commands.argument("target", StringArgumentType.word())
                        .then(Commands.argument("reason", StringArgumentType.greedyString())
                                .executes(context -> {
                                    CommandSourceStack source = context.getSource();
                                    ServerPlayer player = source.getPlayer();
                                    if (player == null) {
                                        source.sendFailure(Component.literal("Only players can create reports."));
                                        return 0;
                                    }
                                    long now = System.currentTimeMillis();
                                    Long last = COOLDOWNS.get(player.getUUID());
                                    if (last != null && now - last < COOLDOWN_MS) {
                                        source.sendFailure(Component.literal("Please wait before sending another report."));
                                        return 0;
                                    }
                                    String target = StringArgumentType.getString(context, "target");
                                    String reason = StringArgumentType.getString(context, "reason");
                                    if (reason.length() > 500) {
                                        source.sendFailure(Component.literal("Report reason is too long."));
                                        return 0;
                                    }
                                    try {
                                        long id = reports.createFromGame(player, target, reason.trim());
                                        COOLDOWNS.put(player.getUUID(), now);
                                        source.sendSuccess(() -> Component.literal("Report #" + id + " sent to staff."), false);
                                        for (ServerPlayer staff : source.getServer().getPlayerList().getPlayers()) {
                                            if (staff != player && staff.hasPermissions(2)) {
                                                staff.sendSystemMessage(Component.literal(
                                                        "[Reports] #" + id + " " + player.getGameProfile().getName()
                                                                + " reported " + target + ": " + reason.trim()));
                                            }
                                        }
                                        return 1;
                                    } catch (Exception e) {
                                        source.sendFailure(Component.literal("Could not create report: " + e.getMessage()));
                                        return 0;
                                    }
                                }))));
    }
}
