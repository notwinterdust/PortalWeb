package org.notwinterdust.portalweb.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.notwinterdust.portalweb.PortalConfig;
import org.notwinterdust.portalweb.auth.AuthContext;
import org.notwinterdust.portalweb.service.ModService;
import org.notwinterdust.portalweb.service.ModpackService;
import org.notwinterdust.portalweb.service.RiskGuard;
import org.notwinterdust.portalweb.web.ApiException;
import org.notwinterdust.portalweb.web.HttpContext;
import org.notwinterdust.portalweb.web.Json;
import org.notwinterdust.portalweb.web.RateLimiter;
import org.notwinterdust.portalweb.web.Router;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class ModApi {
    private final Path dataDir;
    private final ModService mods;
    private final ModpackService modpack;
    private final RiskGuard risk;
    private final RateLimiter rateLimiter;

    public ModApi(Path dataDir, ModService mods, ModpackService modpack, RiskGuard risk, RateLimiter rateLimiter) {
        this.dataDir = dataDir;
        this.mods = mods;
        this.modpack = modpack;
        this.risk = risk;
        this.rateLimiter = rateLimiter;
    }

    public void register(Router router) {
        router.get("/api/mods", this::list);
        router.post("/api/mods/toggle", this::toggle);
        router.post("/api/mods/remove", this::remove);
        router.post("/api/mods/upload", this::upload);
        router.post("/api/mods/rollback", this::rollback);
        router.get("/api/mods/modpack", this::modpackInfo);
        router.post("/api/mods/modpack", this::buildModpack);
        router.get("/modpack", this::publicModpack);
        router.get("/api/mods/configs", this::listConfigs);
        router.get("/api/mods/config", this::readConfig);
        router.post("/api/mods/config", this::writeConfig);
    }

    private void list(HttpContext ctx) {
        ctx.requireAuth();
        ctx.ok(Map.of(
                "mcVersion", ModService.currentMcVersion(),
                "neoVersion", ModService.currentNeoVersion(),
                "mods", mods.list()
        ));
    }

    private void toggle(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        rateLimiter.require("mod-change:" + auth.discordId(), 20, 60_000L);
        JsonObject body = ctx.jsonBody();
        String fileName = Json.required(body, "fileName");
        boolean enabled = Json.bool(body, "enabled", true);
        risk.authorize(auth, "mod.toggle", fileName, body, true, true);
        ctx.ok(mods.toggle(auth, fileName, enabled));
    }

    private void remove(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        rateLimiter.require("mod-change:" + auth.discordId(), 20, 60_000L);
        JsonObject body = ctx.jsonBody();
        String fileName = Json.required(body, "fileName");
        risk.authorize(auth, "mod.remove", fileName, body, true, true);
        mods.remove(auth, fileName);
        ctx.ok(Map.of("ok", true));
    }

    private void upload(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        rateLimiter.require("mod-upload:" + auth.discordId(), 10, 60_000L);
        String fileName = ctx.header("X-File-Name");
        if (fileName == null || fileName.isBlank()) {
            fileName = ctx.query("fileName");
        }
        if (fileName == null || fileName.isBlank()) {
            throw new ApiException(400, "X-File-Name header is required");
        }
        JsonObject meta = new JsonObject();
        String confirmToken = ctx.header("X-Confirm-Token");
        if (confirmToken != null) {
            meta.addProperty("confirmToken", confirmToken);
        }
        String approvalId = ctx.header("X-Approval-Id");
        if (approvalId != null) {
            meta.addProperty("approvalId", approvalId);
        }
        risk.authorize(auth, "mod.upload", fileName, meta, true, true);

        String expectedSha256 = ctx.header("X-Expected-Sha256");
        long maxBytes = PortalConfig.maxUploadMb * 1024L * 1024L;
        Path tempDir = dataDir.resolve("tmp");
        Path tempFile;
        try {
            Files.createDirectories(tempDir);
            tempFile = Files.createTempFile(tempDir, "upload-", ".jar");
        } catch (IOException e) {
            throw new ApiException(500, "Could not create temporary upload file");
        }

        try (InputStream in = ctx.bodyStream(); OutputStream out = Files.newOutputStream(tempFile)) {
            byte[] buffer = new byte[65536];
            long total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) {
                    throw new ApiException(413, "Upload exceeds maxUploadMb (" + PortalConfig.maxUploadMb + " MiB)");
                }
                out.write(buffer, 0, read);
            }
            if (total == 0) {
                throw new ApiException(400, "Uploaded file is empty");
            }
        } catch (ApiException e) {
            deleteQuietly(tempFile);
            throw e;
        } catch (IOException e) {
            deleteQuietly(tempFile);
            throw new ApiException(400, "Failed to read uploaded file");
        }

        ctx.ok(mods.upload(auth, fileName, tempFile, expectedSha256));
    }

    private void rollback(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        rateLimiter.require("mod-change:" + auth.discordId(), 6, 60_000L);
        JsonObject body = ctx.jsonBody();
        long backupId = Json.longValue(body, "backupId", -1);
        if (backupId <= 0) {
            throw new ApiException(400, "backupId is required");
        }
        risk.authorize(auth, "mod.rollback", String.valueOf(backupId), body, true, true);
        mods.rollback(auth, backupId);
        ctx.ok(Map.of("ok", true));
    }

    private void modpackInfo(HttpContext ctx) {
        ctx.requireAuth();
        ctx.ok(Json.map("modpack", modpack.info().orElse(null)));
    }

    private void buildModpack(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        rateLimiter.require("modpack-build:" + auth.discordId(), 6, 60_000L);
        JsonObject body = ctx.jsonBody();
        List<String> files = new ArrayList<>();
        if (body.has("files") && body.get("files").isJsonArray()) {
            JsonArray array = body.getAsJsonArray("files");
            for (com.google.gson.JsonElement element : array) {
                if (!element.isJsonNull()) {
                    files.add(element.getAsString());
                }
            }
        }
        ctx.ok(Json.map("modpack", modpack.build(auth, files)));
    }

    /** Public download for launchers; intentionally not behind the admin login. */
    private void publicModpack(HttpContext ctx) {
        Path file = modpack.packFile();
        if (!Files.isRegularFile(file)) {
            throw new ApiException(404, "No client modpack has been built yet");
        }
        try {
            ctx.exchange().getResponseHeaders().set("Content-Disposition",
                    "attachment; filename=\"" + ModpackService.FILE_NAME + "\"");
            ctx.stream(200, Files.newInputStream(file), Files.size(file),
                    "application/x-modrinth-modpack+zip", "no-cache");
        } catch (IOException e) {
            throw new ApiException(500, "Could not read the modpack file");
        }
    }

    private void listConfigs(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        risk.requireOwner(auth);
        ctx.ok(Map.of("files", mods.listConfigs()));
    }

    private void readConfig(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        risk.requireOwner(auth);
        String path = ctx.query("path");
        if (path == null || path.isBlank()) {
            throw new ApiException(400, "path query parameter is required");
        }
        ctx.ok(Map.of("path", path, "content", mods.readConfig(path)));
    }

    private void writeConfig(HttpContext ctx) {
        AuthContext auth = ctx.requireAuth();
        rateLimiter.require("config-write:" + auth.discordId(), 20, 60_000L);
        JsonObject body = ctx.jsonBody();
        String path = Json.required(body, "path");
        if (!body.has("content") || body.get("content").isJsonNull()) {
            throw new ApiException(400, "content is required");
        }
        String content = body.get("content").getAsString();
        risk.authorize(auth, "config.write", path, body, true, true);
        mods.writeConfig(auth, path, content);
        ctx.ok(Map.of("ok", true));
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
        }
    }
}

