package org.notwinterdust.portalweb.web;

import java.io.InputStream;
import java.util.Map;

public final class StaticFiles {
    private static final Map<String, String> TYPES = Map.ofEntries(
            Map.entry("html", "text/html; charset=utf-8"),
            Map.entry("css", "text/css; charset=utf-8"),
            Map.entry("js", "text/javascript; charset=utf-8"),
            Map.entry("mjs", "text/javascript; charset=utf-8"),
            Map.entry("json", "application/json; charset=utf-8"),
            Map.entry("svg", "image/svg+xml"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("gif", "image/gif"),
            Map.entry("webp", "image/webp"),
            Map.entry("ico", "image/x-icon"),
            Map.entry("woff2", "font/woff2"),
            Map.entry("woff", "font/woff"),
            Map.entry("ttf", "font/ttf"),
            Map.entry("otf", "font/otf"),
            Map.entry("txt", "text/plain; charset=utf-8"),
            Map.entry("webmanifest", "application/manifest+json")
    );

    private StaticFiles() {
    }

    public static boolean isStatic(String path) {
        return path.equals("/") || path.equals("/index.html")
                || path.startsWith("/assets/") || path.equals("/favicon.ico")
                || path.equals("/favicon.svg") || path.equals("/manifest.webmanifest");
    }

    public static boolean serve(HttpContext context, String path) {
        String resource = path.equals("/") ? "/web/index.html" : "/web" + path;
        if (resource.contains("..") || resource.contains("\\")) {
            return false;
        }
        InputStream stream = StaticFiles.class.getResourceAsStream(resource);
        if (stream == null) {
            return false;
        }
        String type = contentType(path);
        try (stream) {
            byte[] data = stream.readAllBytes();
            String cache = path.startsWith("/assets/") ? "public, max-age=3600" : "no-cache";
            context.bytes(200, data, type, cache);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static String contentType(String path) {
        int dot = path.lastIndexOf('.');
        String extension = dot >= 0 ? path.substring(dot + 1).toLowerCase() : "html";
        return TYPES.getOrDefault(extension, "application/octet-stream");
    }
}
