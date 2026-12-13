package org.notwinterdust.portalweb.util;

/**
 * Small Maven-style version range helper for mod metadata. It intentionally supports the
 * range shapes used by NeoForge mods.toml files: [1.21.1,1.22), [21,), exact versions and *.
 */
public final class VersionRange {
    private VersionRange() {
    }

    public static boolean contains(String version, String range) {
        if (range == null || range.isBlank() || range.equals("*")) {
            return true;
        }
        String r = range.trim();
        char first = r.charAt(0);
        if (first != '[' && first != '(') {
            return compare(version, r) == 0;
        }
        char last = r.charAt(r.length() - 1);
        if (last != ']' && last != ')') {
            return false;
        }
        boolean includeLow = first == '[';
        boolean includeHigh = last == ']';
        String inner = r.substring(1, r.length() - 1).trim();
        int comma = inner.indexOf(',');
        if (comma < 0) {
            return compare(version, inner) == 0;
        }
        String low = inner.substring(0, comma).trim();
        String high = inner.substring(comma + 1).trim();
        if (!low.isEmpty()) {
            int c = compare(version, low);
            if (c < 0 || (c == 0 && !includeLow)) {
                return false;
            }
        }
        if (!high.isEmpty()) {
            int c = compare(version, high);
            if (c > 0 || (c == 0 && !includeHigh)) {
                return false;
            }
        }
        return true;
    }

    public static int compare(String a, String b) {
        String[] left = normalize(a).split("\\.");
        String[] right = normalize(b).split("\\.");
        int len = Math.max(left.length, right.length);
        for (int i = 0; i < len; i++) {
            String l = i < left.length ? left[i] : "0";
            String rr = i < right.length ? right[i] : "0";
            boolean ln = l.matches("\\d+");
            boolean rn = rr.matches("\\d+");
            int cmp;
            if (ln && rn) {
                cmp = Integer.compare(Integer.parseInt(l), Integer.parseInt(rr));
            } else {
                cmp = l.compareToIgnoreCase(rr);
            }
            if (cmp != 0) {
                return cmp;
            }
        }
        return 0;
    }

    private static String normalize(String value) {
        if (value == null) {
            return "0";
        }
        String v = value.trim();
        int dash = v.indexOf('-');
        if (dash > 0) {
            v = v.substring(0, dash);
        }
        return v.isEmpty() ? "0" : v;
    }
}
