package org.notwinterdust.portalweb.web;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class RateLimiter {
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public void require(String key, int limit, long windowMillis) {
        long now = System.currentTimeMillis();
        if (windows.size() > 20_000) {
            windows.entrySet().removeIf(entry -> now - entry.getValue().start > windowMillis * 2);
        }
        Window window = windows.compute(key, (k, existing) -> {
            if (existing == null || now - existing.start > windowMillis) {
                return new Window(now, 1);
            }
            existing.count++;
            return existing;
        });
        if (window.count > limit) {
            long retry = Math.max(1, (window.start + windowMillis - now) / 1000);
            throw new ApiException(429, "Too many requests. Try again in " + retry + "s.");
        }
    }

    private static final class Window {
        private final long start;
        private int count;

        private Window(long start, int count) {
            this.start = start;
            this.count = count;
        }
    }
}
