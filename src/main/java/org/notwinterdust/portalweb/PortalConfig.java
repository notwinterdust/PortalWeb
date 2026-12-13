package org.notwinterdust.portalweb;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.List;

/**
 * Server-side configuration. All values are read once when the common config is loaded.
 * Secrets such as the Discord client secret live here, so the file must be protected with
 * normal filesystem permissions (the mod runs as the unprivileged Minecraft user).
 */
@EventBusSubscriber(modid = Portalweb.MODID, bus = EventBusSubscriber.Bus.MOD)
public final class PortalConfig {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    public static final ModConfigSpec.IntValue PORT = BUILDER
            .comment("TCP port the portal listens on.")
            .defineInRange("port", 8080, 1, 65535);

    public static final ModConfigSpec.ConfigValue<String> BIND_ADDRESS = BUILDER
            .comment("Interface to bind. Keep 127.0.0.1 when using an HTTPS reverse proxy such as Caddy or nginx.")
            .define("bindAddress", "127.0.0.1");

    public static final ModConfigSpec.ConfigValue<String> PUBLIC_URL = BUILDER
            .comment("Public base URL of the portal. Used for Discord OAuth redirects and origin checks.",
                    "Example: https://portal.example.com")
            .define("publicUrl", "http://127.0.0.1:8080");

    public static final ModConfigSpec.ConfigValue<String> SITE_NAME = BUILDER
            .comment("Name shown in the portal header.")
            .define("siteName", "PortalWeb");

    public static final ModConfigSpec.ConfigValue<String> DISCORD_CLIENT_ID = BUILDER
            .comment("Discord application client id. Create an application at https://discord.com/developers/applications")
            .define("discordClientId", "");

    public static final ModConfigSpec.ConfigValue<String> DISCORD_CLIENT_SECRET = BUILDER
            .comment("Discord application client secret. Keep this file private.")
            .define("discordClientSecret", "");

    public static final ModConfigSpec.ConfigValue<List<? extends String>> OWNER_DISCORD_IDS = BUILDER
            .comment("Discord user ids that are owners. Owners can use console and risky actions.",
                    "Ids (not usernames) are matched exactly. At least one owner is required.")
            .defineListAllowEmpty("ownerDiscordIds", List.of(), PortalConfig::isDiscordId);

    public static final ModConfigSpec.ConfigValue<List<? extends String>> ADMIN_DISCORD_IDS = BUILDER
            .comment("Additional Discord user ids seeded as regular admins. Managed admins are stored in the database.",
                    "Ids, never usernames.")
            .defineListAllowEmpty("adminDiscordIds", List.of(), PortalConfig::isDiscordId);

    public static final ModConfigSpec.ConfigValue<List<? extends String>> ALLOWED_IPS = BUILDER
            .comment("Optional IP allowlist for the portal. Supports exact addresses and IPv4 CIDR (e.g. 10.0.0.0/8).",
                    "Leave empty to allow all source addresses. Loopback is always allowed when 127.0.0.1 binding is used.")
            .defineListAllowEmpty("allowedIps", List.of(), o -> o instanceof String);

    public static final ModConfigSpec.BooleanValue TRUST_PROXY = BUILDER
            .comment("Trust X-Forwarded-For / X-Forwarded-Proto from a reverse proxy. Only enable when the portal is not directly exposed.")
            .define("trustProxy", false);

    public static final ModConfigSpec.BooleanValue TLS_ENABLED = BUILDER
            .comment("Terminate TLS inside the portal using a PKCS#12 keystore. Usually unnecessary behind a reverse proxy.")
            .define("tlsEnabled", false);

    public static final ModConfigSpec.ConfigValue<String> TLS_KEYSTORE = BUILDER
            .comment("Path to a PKCS#12 keystore when tlsEnabled is true.")
            .define("tlsKeystore", "");

    public static final ModConfigSpec.ConfigValue<String> TLS_KEYSTORE_PASSWORD = BUILDER
            .comment("Password for the TLS keystore.")
            .define("tlsKeystorePassword", "");

    public static final ModConfigSpec.BooleanValue REQUIRE_HTTPS = BUILDER
            .comment("Reject plaintext requests except from loopback. Enable this in production.")
            .define("requireHttps", true);

    public static final ModConfigSpec.IntValue SESSION_HOURS = BUILDER
            .comment("Absolute session lifetime in hours.")
            .defineInRange("sessionHours", 12, 1, 720);

    public static final ModConfigSpec.IntValue SESSION_IDLE_MINUTES = BUILDER
            .comment("Idle timeout in minutes before a session is destroyed.")
            .defineInRange("sessionIdleMinutes", 60, 5, 1440);

    public static final ModConfigSpec.BooleanValue OWNER_ONLY_RISKY = BUILDER
            .comment("Restrict console input, mod changes and restores to owners. Regular admins can do everything else.")
            .define("ownerOnlyRisky", true);

    public static final ModConfigSpec.BooleanValue REQUIRE_SECOND_APPROVAL = BUILDER
            .comment("Require a second admin to approve high-risk actions. When false, a typed confirmation is enough.")
            .define("requireSecondApproval", false);

    public static final ModConfigSpec.ConfigValue<String> WEBHOOK_URL = BUILDER
            .comment("Default Discord webhook URL. Can be changed later from Settings in the portal.")
            .define("discordWebhookUrl", "");

    public static final ModConfigSpec.ConfigValue<String> DATA_DIRECTORY = BUILDER
            .comment("Directory for the database, uploads, staging and backups. Relative paths resolve against the game directory.",
                    "Leave empty for config/portalweb.")
            .define("dataDirectory", "");

    public static final ModConfigSpec.ConfigValue<String> MODS_DIRECTORY = BUILDER
            .comment("Mods directory. Leave empty to use the loader's mods directory.")
            .define("modsDirectory", "");

    public static final ModConfigSpec.IntValue MAX_UPLOAD_MB = BUILDER
            .comment("Maximum size of a mod jar or attachment upload in megabytes.")
            .defineInRange("maxUploadMb", 200, 1, 2048);

    public static final ModConfigSpec.ConfigValue<String> RESTART_COMMAND = BUILDER
            .comment("Command used by the Restart button and scheduled restarts, e.g. 'systemctl restart minecraft'.",
                    "Run through the OS shell. Leave empty to disable remote restart.")
            .define("restartCommand", "");

    public static final ModConfigSpec.ConfigValue<String> STOP_COMMAND = BUILDER
            .comment("Optional external stop command. Leave empty to use the server's normal shutdown.")
            .define("stopCommand", "");

    public static final ModConfigSpec.ConfigValue<String> START_COMMAND = BUILDER
            .comment("Optional external start command. The portal lives inside the server process, so it can only",
                    "invoke this when the server is already running (normally useless). Prefer a supervisor.")
            .define("startCommand", "");

    public static final ModConfigSpec.BooleanValue AUTO_RESTART_ON_CRASH = BUILDER
            .comment("Invoke restartCommand when an uncaught server exception is detected.")
            .define("autoRestartOnCrash", false);

    public static final ModConfigSpec.ConfigValue<String> RESTART_WARNINGS = BUILDER
            .comment("Comma-separated minute warnings before a scheduled restart.")
            .define("restartWarnings", "10,5,1");

    public static final ModConfigSpec.BooleanValue LOG_CHAT = BUILDER
            .comment("Store chat messages in the searchable portal log.")
            .define("logChat", true);

    public static final ModConfigSpec.BooleanValue LOG_COMMANDS = BUILDER
            .comment("Store commands executed by players and console in the portal log.")
            .define("logCommands", true);

    public static final ModConfigSpec.BooleanValue LOG_BLOCKS = BUILDER
            .comment("Store block break/place history. This can grow quickly on busy servers.")
            .define("logBlocks", true);

    static final ModConfigSpec SPEC = BUILDER.build();

    // Loaded values. Defaults keep the mod safe if something reads them before config load.
    public static int port = 8080;
    public static String bindAddress = "127.0.0.1";
    public static String publicUrl = "http://127.0.0.1:8080";
    public static String siteName = "PortalWeb";
    public static String discordClientId = "";
    public static String discordClientSecret = "";
    public static List<String> ownerDiscordIds = List.of();
    public static List<String> adminDiscordIds = List.of();
    public static List<String> allowedIps = List.of();
    public static boolean trustProxy;
    public static boolean tlsEnabled;
    public static String tlsKeystore = "";
    public static String tlsKeystorePassword = "";
    public static boolean requireHttps = true;
    public static int sessionHours = 12;
    public static int sessionIdleMinutes = 60;
    public static boolean ownerOnlyRisky = true;
    public static boolean requireSecondApproval;
    public static String webhookUrl = "";
    public static String dataDirectory = "";
    public static String modsDirectory = "";
    public static int maxUploadMb = 200;
    public static String restartCommand = "";
    public static String stopCommand = "";
    public static String startCommand = "";
    public static boolean autoRestartOnCrash;
    public static String restartWarnings = "10,5,1";
    public static boolean logChat = true;
    public static boolean logCommands = true;
    public static boolean logBlocks = true;

    private PortalConfig() {
    }

    private static boolean isDiscordId(Object value) {
        return value instanceof String s && s.matches("\\d{5,25}");
    }

    @SubscribeEvent
    static void onLoad(ModConfigEvent event) {
        if (event.getConfig().getSpec() != SPEC) {
            return;
        }
        port = PORT.get();
        bindAddress = BIND_ADDRESS.get();
        publicUrl = trimSlash(PUBLIC_URL.get());
        siteName = SITE_NAME.get();
        discordClientId = DISCORD_CLIENT_ID.get();
        discordClientSecret = DISCORD_CLIENT_SECRET.get();
        ownerDiscordIds = List.copyOf(OWNER_DISCORD_IDS.get());
        adminDiscordIds = List.copyOf(ADMIN_DISCORD_IDS.get());
        allowedIps = List.copyOf(ALLOWED_IPS.get());
        trustProxy = TRUST_PROXY.get();
        tlsEnabled = TLS_ENABLED.get();
        tlsKeystore = TLS_KEYSTORE.get();
        tlsKeystorePassword = TLS_KEYSTORE_PASSWORD.get();
        requireHttps = REQUIRE_HTTPS.get();
        sessionHours = SESSION_HOURS.get();
        sessionIdleMinutes = SESSION_IDLE_MINUTES.get();
        ownerOnlyRisky = OWNER_ONLY_RISKY.get();
        requireSecondApproval = REQUIRE_SECOND_APPROVAL.get();
        webhookUrl = WEBHOOK_URL.get();
        dataDirectory = DATA_DIRECTORY.get();
        modsDirectory = MODS_DIRECTORY.get();
        maxUploadMb = MAX_UPLOAD_MB.get();
        restartCommand = RESTART_COMMAND.get();
        stopCommand = STOP_COMMAND.get();
        startCommand = START_COMMAND.get();
        autoRestartOnCrash = AUTO_RESTART_ON_CRASH.get();
        restartWarnings = RESTART_WARNINGS.get();
        logChat = LOG_CHAT.get();
        logCommands = LOG_COMMANDS.get();
        logBlocks = LOG_BLOCKS.get();
    }

    private static String trimSlash(String value) {
        if (value == null) {
            return "";
        }
        String v = value.trim();
        while (v.endsWith("/")) {
            v = v.substring(0, v.length() - 1);
        }
        return v;
    }

    public static boolean isSecureOrigin() {
        return publicUrl.startsWith("https://") || tlsEnabled;
    }
}
