package org.notwinterdust.portalweb.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.notwinterdust.portalweb.PortalConfig;
import org.notwinterdust.portalweb.Portalweb;
import org.notwinterdust.portalweb.auth.AuthContext;
import org.notwinterdust.portalweb.auth.SessionManager;
import org.notwinterdust.portalweb.service.ApprovalRequiredException;
import org.notwinterdust.portalweb.util.IpUtil;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class WebServer {
    private final Router router;
    private final SessionManager sessions;
    private final RateLimiter rateLimiter = new RateLimiter();
    private HttpServer server;
    private ExecutorService executor;

    public WebServer(Router router, SessionManager sessions) {
        this.router = router;
        this.sessions = sessions;
    }

    public Router router() {
        return router;
    }

    public RateLimiter rateLimiter() {
        return rateLimiter;
    }

    public void start() throws Exception {
        InetSocketAddress address = new InetSocketAddress(PortalConfig.bindAddress, PortalConfig.port);
        if (PortalConfig.tlsEnabled) {
            HttpsServer https = HttpsServer.create(address, 128);
            https.setHttpsConfigurator(new HttpsConfigurator(sslContext()));
            server = https;
        } else {
            server = HttpServer.create(address, 128);
        }
        executor = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(executor);
        server.createContext("/", this::handle);
        server.start();
        Portalweb.LOGGER.info("PortalWeb listening on {}://{}:{}", PortalConfig.tlsEnabled ? "https" : "http",
                PortalConfig.bindAddress, PortalConfig.port);
    }

    public void stop() {
        if (server != null) {
            server.stop(2);
        }
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    private void handle(HttpExchange exchange) {
        HttpContext context = new HttpContext(exchange, Map.of());
        boolean api = false;
        try {
            addSecurityHeaders(context);
            String path = context.path();
            String method = context.method();
            String ip = context.remoteIp();

            if (!IpUtil.isAllowed(ip, PortalConfig.allowedIps)) {
                context.text(403, "This address is not allowed to access the portal.");
                return;
            }
            if (PortalConfig.requireHttps && !context.secure() && !IpUtil.isLoopback(ip)) {
                if (path.startsWith("/api/") || path.startsWith("/uploads/") || !method.equals("GET")) {
                    context.json(403, Map.of("error", "HTTPS is required"));
                } else {
                    context.redirect(PortalConfig.publicUrl + path);
                }
                return;
            }

            String token = context.cookie(SessionManager.COOKIE);
            sessions.validate(token, ip).ifPresent(context::auth);

            if (method.equals("GET") && StaticFiles.isStatic(path)) {
                if (!StaticFiles.serve(context, path)) {
                    context.text(404, "Not found");
                }
                return;
            }
            if (path.equals("/health")) {
                context.json(200, Map.of("ok", true, "service", "portalweb"));
                return;
            }

            boolean protectedArea = path.startsWith("/api/") || path.startsWith("/uploads/");
            boolean oauthArea = path.startsWith("/auth/");
            boolean publicModpack = path.equals("/modpack") || path.equals("/modpack/");
            if (!protectedArea && !oauthArea && !publicModpack) {
                if (method.equals("GET") && !path.contains(".")) {
                    if (!StaticFiles.serve(context, "/")) {
                        context.text(404, "Not found");
                    }
                } else {
                    context.text(404, "Not found");
                }
                return;
            }

            rateLimiter.require("ip:" + ip, 900, 60_000L);
            Router.Match match = router.find(method, path);
            if (match.handler() == null) {
                context.json(match.pathMatched() ? 405 : 404,
                        Map.of("error", match.pathMatched() ? "Method not allowed" : "Not found"));
                return;
            }
            api = true;
            context.routeParams(match.params());

            if (protectedArea) {
                AuthContext auth = context.auth();
                if (auth == null) {
                    context.json(401, Map.of("error", "Login required", "login", "/auth/discord/login"));
                    return;
                }
                if (!method.equals("GET") && !method.equals("HEAD")) {
                    if (!context.sameOrigin()) {
                        throw new ApiException(403, "Origin check failed");
                    }
                    String csrf = context.header("X-CSRF-Token");
                    if (csrf == null || !org.notwinterdust.portalweb.util.Hash.constantEquals(csrf, auth.csrf())) {
                        throw new ApiException(403, "CSRF token missing or invalid");
                    }
                    rateLimiter.require("session:" + auth.discordId(), 300, 60_000L);
                }
            }

            match.handler().handle(context);
            if (!context.responded()) {
                context.noContent();
            }
        } catch (ApprovalRequiredException e) {
            context.json(202, Map.of("approvalRequired", true, "approvalId", e.approvalId(),
                    "error", e.getMessage()));
        } catch (ApiException e) {
            context.json(e.status(), Map.of("error", e.getMessage()));
        } catch (Exception e) {
            Portalweb.LOGGER.error("Portal request failed: {} {}", exchange.getRequestMethod(),
                    exchange.getRequestURI(), e);
            context.json(500, Map.of("error", "Internal server error"));
        } finally {
            if (!api) {
                exchange.close();
            }
        }
    }

    private void addSecurityHeaders(HttpContext context) {
        var headers = context.exchange().getResponseHeaders();
        headers.set("Server", "PortalWeb");
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("X-Frame-Options", "DENY");
        headers.set("Referrer-Policy", "no-referrer");
        headers.set("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
        headers.set("Cross-Origin-Opener-Policy", "same-origin");
        headers.set("Cross-Origin-Resource-Policy", "same-origin");
        headers.set("Content-Security-Policy",
                "default-src 'self'; img-src 'self' data: https:; style-src 'self' 'unsafe-inline'; "
                        + "script-src 'self'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; "
                        + "form-action 'self' https://discord.com");
        if (context.secure()) {
            headers.set("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
        }
    }

    private SSLContext sslContext() throws Exception {
        Path keystore = Path.of(PortalConfig.tlsKeystore);
        if (!Files.isRegularFile(keystore)) {
            throw new IllegalStateException("TLS keystore not found: " + keystore);
        }
        char[] password = PortalConfig.tlsKeystorePassword.toCharArray();
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keystore)) {
            store.load(in, password);
        }
        KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        factory.init(store, password);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(factory.getKeyManagers(), null, null);
        return context;
    }
}
