package org.notwinterdust.portalweb.util;

import java.net.InetAddress;
import java.util.List;

public final class IpUtil {
    private IpUtil() {
    }

    public static String normalize(String ip) {
        if (ip == null) {
            return "";
        }
        String value = ip.trim();
        int comma = value.indexOf(',');
        if (comma >= 0) {
            value = value.substring(0, comma).trim();
        }
        if (value.startsWith("::ffff:")) {
            value = value.substring("::ffff:".length());
        }
        if (value.startsWith("/") && value.length() > 1) {
            value = value.substring(1);
        }
        return value;
    }

    public static boolean isLoopback(String ip) {
        try {
            return InetAddress.getByName(normalize(ip)).isLoopbackAddress();
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean isAllowed(String ip, List<String> allowlist) {
        if (allowlist == null || allowlist.isEmpty()) {
            return true;
        }
        String normalized = normalize(ip);
        if (isLoopback(normalized)) {
            return true;
        }
        for (String rule : allowlist) {
            if (rule == null || rule.isBlank()) {
                continue;
            }
            String r = rule.trim();
            if (r.contains("/")) {
                if (matchesCidr(normalized, r)) {
                    return true;
                }
            } else if (normalize(r).equalsIgnoreCase(normalized)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesCidr(String ip, String cidr) {
        try {
            String[] parts = cidr.split("/", 2);
            InetAddress rule = InetAddress.getByName(parts[0]);
            InetAddress address = InetAddress.getByName(ip);
            byte[] ruleBytes = rule.getAddress();
            byte[] addressBytes = address.getAddress();
            if (ruleBytes.length != addressBytes.length) {
                return false;
            }
            int bits = Integer.parseInt(parts[1]);
            if (bits < 0 || bits > ruleBytes.length * 8) {
                return false;
            }
            int fullBytes = bits / 8;
            int remainder = bits % 8;
            for (int i = 0; i < fullBytes; i++) {
                if (ruleBytes[i] != addressBytes[i]) {
                    return false;
                }
            }
            if (remainder > 0) {
                int mask = 0xFF << (8 - remainder);
                return (ruleBytes[fullBytes] & mask) == (addressBytes[fullBytes] & mask);
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
