package org.notwinterdust.portalweb.util;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

public final class TimeUtil {
    private static final DateTimeFormatter DISPLAY =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private TimeUtil() {
    }

    public static String display(long epochMillis) {
        if (epochMillis <= 0) {
            return "-";
        }
        return DISPLAY.format(Instant.ofEpochMilli(epochMillis));
    }

    public static String humanDuration(long millis) {
        if (millis <= 0) {
            return "permanent";
        }
        long seconds = millis / 1000;
        long days = seconds / 86400;
        seconds %= 86400;
        long hours = seconds / 3600;
        seconds %= 3600;
        long minutes = seconds / 60;
        StringBuilder out = new StringBuilder();
        if (days > 0) {
            out.append(days).append("d ");
        }
        if (hours > 0) {
            out.append(hours).append("h ");
        }
        if (minutes > 0 && days == 0) {
            out.append(minutes).append("m");
        }
        if (out.isEmpty()) {
            out.append(Math.max(1, seconds)).append("s");
        }
        return out.toString().trim();
    }

    public static String expiry(long expiresAt) {
        if (expiresAt <= 0) {
            return "never";
        }
        return display(expiresAt);
    }
}
