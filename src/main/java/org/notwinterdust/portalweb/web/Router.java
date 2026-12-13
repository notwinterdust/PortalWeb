package org.notwinterdust.portalweb.web;

import java.util.ArrayList;
import java.util.List;

public final class Router {
    private final List<Route> routes = new ArrayList<>();

    public Router get(String pattern, Handler handler) {
        return route("GET", pattern, handler);
    }

    public Router post(String pattern, Handler handler) {
        return route("POST", pattern, handler);
    }

    public Router put(String pattern, Handler handler) {
        return route("PUT", pattern, handler);
    }

    public Router delete(String pattern, Handler handler) {
        return route("DELETE", pattern, handler);
    }

    public Router route(String method, String pattern, Handler handler) {
        routes.add(new Route(method, split(pattern), handler, pattern.split("/").length - 1));
        return this;
    }

    public Match find(String method, String path) {
        List<String> parts = split(path);
        boolean pathMatched = false;
        for (Route route : routes) {
            if (route.segments.size() != parts.size()) {
                continue;
            }
            boolean matches = true;
            for (int i = 0; i < route.segments.size(); i++) {
                String segment = route.segments.get(i);
                if (segment.startsWith("{") && segment.endsWith("}")) {
                    continue;
                }
                if (!segment.equals(parts.get(i))) {
                    matches = false;
                    break;
                }
            }
            if (!matches) {
                continue;
            }
            pathMatched = true;
            if (!route.method.equals(method)) {
                continue;
            }
            java.util.Map<String, String> params = new java.util.LinkedHashMap<>();
            for (int i = 0; i < route.segments.size(); i++) {
                String segment = route.segments.get(i);
                if (segment.startsWith("{") && segment.endsWith("}")) {
                    try {
                        params.put(segment.substring(1, segment.length() - 1),
                                java.net.URLDecoder.decode(parts.get(i), java.nio.charset.StandardCharsets.UTF_8));
                    } catch (IllegalArgumentException e) {
                        params.put(segment.substring(1, segment.length() - 1), parts.get(i));
                    }
                }
            }
            return new Match(route.handler, params, false);
        }
        return new Match(null, java.util.Map.of(), pathMatched);
    }

    private static List<String> split(String path) {
        List<String> result = new ArrayList<>();
        for (String part : path.split("/")) {
            if (!part.isEmpty()) {
                result.add(part);
            }
        }
        return result;
    }

    private record Route(String method, List<String> segments, Handler handler, int length) {
    }

    public record Match(Handler handler, java.util.Map<String, String> params, boolean pathMatched) {
    }

    @FunctionalInterface
    public interface Handler {
        void handle(HttpContext context) throws Exception;
    }
}
