package org.notwinterdust.portalweb;

import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import org.slf4j.Logger;

/**
 * PortalWeb is a server-side NeoForge mod that embeds an authenticated web portal for
 * administration of a Minecraft server. It deliberately does nothing on the client.
 */
@Mod(Portalweb.MODID)
public class Portalweb {
    public static final String MODID = "portalweb";
    public static final Logger LOGGER = LogUtils.getLogger();

    private PortalService portal;

    public Portalweb(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.COMMON, PortalConfig.SPEC);

        if (FMLEnvironment.dist.isDedicatedServer()) {
            NeoForge.EVENT_BUS.addListener(this::onServerStarted);
            NeoForge.EVENT_BUS.addListener(this::onServerStopped);
        }
    }

    private void onServerStarted(ServerStartedEvent event) {
        try {
            portal = PortalService.start(event.getServer());
        } catch (Throwable t) {
            LOGGER.error("PortalWeb failed to start. The Minecraft server will continue without the portal.", t);
        }
    }

    private void onServerStopped(ServerStoppedEvent event) {
        if (portal != null) {
            try {
                portal.stop();
            } catch (Throwable t) {
                LOGGER.error("PortalWeb failed to shut down cleanly", t);
            } finally {
                portal = null;
            }
        }
    }

    @SubscribeEvent
    public static void noop() {
        // Kept so the mod class has a stable event bus registration point.
    }
}
