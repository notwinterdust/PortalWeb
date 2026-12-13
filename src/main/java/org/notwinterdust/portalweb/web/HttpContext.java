package org.notwinterdust.portalweb.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsExchange;
import org.notwinterdust.portalweb.PortalConfig;
import org.notwinterdust.portalweb.auth.AuthContext;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class HttpContext {
    private final HttpExchange exchange;
    private final Map<String, String> routeParams;
    private final Map<String, String> query = new LinkedHashMap<>();
    private final Map<String, String> cookies = new LinkedHashMap<>();
    private byte[] cachedBody;
    private AuthContext auth;
    private boolean responded;

    public HttpContext(HttpExchange exchange, Map<String, String> routeParams) {
        this.exchange = exchange;
        this.routeParams = new LinkedHashMap<>(routeParams);
        parseQuery(exchange.getRequestURI().getRawQuery());
        parseCookies(exchange.getRequestHeaders().getFirst("Cookie"));
    }

    public HttpExchange exchange() {
        return exchange;
    }

    public String method() {
        return exchange.getRequestMethod().toUpperCase();
    }

    public String path() {
        return exchange.getRequestURI().getPath();
    }

    public String param(String name) {
        return routeParams.get(name);
    }

    public void routeParams(Map<String, String> params) {
        routeParams.clear();
        routeParams.putAll(params);
    }

    public String query(String name) {
        return query.get(name);
    }

    public String query(String name, String fallback) {
        String value = query.get(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    public int queryInt(String name, int fallback) {
        try {
            return Integer.parseInt(query(name, String.valueOf(fallback)));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public long queryLong(String name, long fallback) {
        try {
            return Long.parseLong(query(name, String.valueOf(fallback)));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public boolean queryBool(String name, boolean fallback) {
        String value = query(name);
        if (value == null) {
            return fallback;
        }
        return value.equals("1") || value.equalsIgnoreCase("true") || value.equalsIgnoreCase("yes");
    }

    public String header(String name) {
        return exchange.getRequestHeaders().getFirst(name);
    }

    public String userAgent() {
        String value = header("User-Agent");
        return value == null ? "" : value.length() > 400 ? value.substring(0, 400) : value;
    }

    public String remoteIp() {
        if (PortalConfig.trustProxy) {
            String forwarded = header("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                return org.notwinterdust.portalweb.util.IpUtil.normalize(forwarded);
            }
            String real = header("X-Real-IP");
            if (real != null && !real.isBlank()) {
                return org.notwinterdust.portalweb.util.IpUtil.normalize(real);
            }
        }
        return org.notwinterdust.portalweb.util.IpUtil.normalize(
                exchange.getRemoteAddress().getAddress().getHostAddress());
    }

    public boolean secure() {
        if (exchange instanceof HttpsExchange) {
            return true;
        }
        if (PortalConfig.trustProxy) {
            String proto = header("X-Forwarded-Proto");
            if (proto != null && proto.equalsIgnoreCase("https")) {
                return true;
            }
            String ssl = header("X-Forwarded-Ssl");
            if (ssl != null && ssl.equalsIgnoreCase("on")) {
                return true;
            }
        }
        return false;
    }

    public String host() {
        String host = header("Host");
        return host == null ? "" : host;
    }

    public boolean sameOrigin() {
        String origin = header("Origin");
        if (origin == null || origin.isBlank() || origin.equals("null")) {
            return origin == null || origin.isBlank();
        }
        if (origin.equals(PortalConfig.publicUrl)) {
            return true;
        }
        try {
            java.net.URI uri = java.net.URI.create(origin);
            String originHost = uri.getHost();
            if (originHost == null) {
                return false;
            }
            String host = host();
            int colon = host.lastIndexOf(':');
            if (colon > 0 && host.indexOf(']') < colon) {
                host = host.substring(0, colon);
            }
            if (originHost.equalsIgnoreCase(host)) {
                return true;
            }
            java.net.URI publicUri = java.net.URI.create(PortalConfig.publicUrl);
            return originHost.equalsIgnoreCase(publicUri.getHost());
        } catch (Exception e) {
            return false;
        }
    }

    public AuthContext auth() {
        return auth;
    }

    public void auth(AuthContext auth) {
        this.auth = auth;
    }

    public AuthContext requireAuth() {
        if (auth == null) {
            throw new ApiException(401, "Login required");
        }
        return auth;
    }

    public byte[] bodyBytes(int maxBytes) {
        if (cachedBody != null) {
            return cachedBody;
        }
        try {
            byte[] data = exchange.getRequestBody().readNBytes(maxBytes + 1);
            if (data.length > maxBytes) {
                throw new ApiException(413, "Request body is too large");
            }
            cachedBody = data;
            return data;
        } catch (IOException e) {
            throw new ApiException(400, "Could not read request body");
        }
    }

    public String bodyText() {
        return new String(bodyBytes(2 * 1024 * 1024), StandardCharsets.UTF_8);
    }

    public com.google.gson.JsonObject jsonBody() {
        return Json.parseObject(bodyText());
    }

    public InputStream bodyStream() {
        return exchange.getRequestBody();
    }

    public String cookie(String name) {
        return cookies.get(name);
    }

    public void setCookie(String value) {
        exchange.getResponseHeaders().add("Set-Cookie", value);
    }

    public void json(int status, Object value) {
        send(status, "application/json; charset=utf-8", Json.stringify(value).getBytes(StandardCharsets.UTF_8), null);
    }

    public void ok(Object value) {
        json(200, value);
    }

    public void text(int status, String value) {
        send(status, "text/plain; charset=utf-8", value.getBytes(StandardCharsets.UTF_8), null);
    }

    public void html(int status, String value) {
        send(status, "text/html; charset=utf-8", value.getBytes(StandardCharsets.UTF_8), "no-store");
    }

    public void redirect(String location) {
        exchange.getResponseHeaders().set("Location", location);
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        try {
            exchange.sendResponseHeaders(302, -1);
        } catch (IOException ignored) {
        }
        responded = true;
        exchange.close();
    }

    public void noContent() {
        try {
            exchange.sendResponseHeaders(204, -1);
        } catch (IOException ignored) {
        }
        responded = true;
        exchange.close();
    }

    public void bytes(int status, byte[] data, String contentType, String cacheControl) {
        send(status, contentType, data, cacheControl);
    }

    public void stream(int status, InputStream input, long length, String contentType, String cacheControl) {
        exchange.getResponseHeaders().set("Content-Type", contentType);
        if (cacheControl != null) {
            exchange.getResponseHeaders().set("Cache-Control", cacheControl);
        }
        try {
            if (length >= 0) {
                exchange.sendResponseHeaders(status, length);
            } else {
                exchange.sendResponseHeaders(status, 0);
            }
            try (input; OutputStream out = exchange.getResponseBody()) {
                input.transferTo(out);
            }
        } catch (IOException ignored) {
        } finally {
            responded = true;
            exchange.close();
        }
    }

    private void send(int status, String contentType, byte[] data, String cacheControl) {
        if (responded) {
            return;
        }
        responded = true;
        try {
            exchange.getResponseHeaders().set("Content-Type", contentType);
            if (cacheControl != null) {
                exchange.getResponseHeaders().set("Cache-Control", cacheControl);
            }
            exchange.sendResponseHeaders(status, data.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(data);
            }
        } catch (IOException ignored) {
        } finally {
            exchange.close();
        }
    }

    public boolean responded() {
        return responded;
    }

    private void parseQuery(String raw) {
        if (raw == null || raw.isBlank()) {
            return;
        }
        for (String part : raw.split("&")) {
            int eq = part.indexOf('=');
            try {
                if (eq < 0) {
                    query.put(URLDecoder.decode(part, StandardCharsets.UTF_8), "");
                } else {
                    query.put(URLDecoder.decode(part.substring(0, eq), StandardCharsets.UTF_8),
                            URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8));
                }
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void parseCookies(String header) {
        if (header == null || header.isBlank()) {
            return;
        }
        for (String part : header.split(";")) {
            int eq = part.indexOf('=');
            if (eq > 0) {
                cookies.put(part.substring(0, eq).trim(), part.substring(eq + 1).trim());
            }
        }
    }

    public List<String> queryList(String name) {
        String value = query.get(name);
        if (value == null || value.isBlank()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (String part : value.split(",")) {
            result.add(part.trim());
        }
        return result;
    }
}
