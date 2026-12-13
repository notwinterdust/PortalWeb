package org.notwinterdust.portalweb.util;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

public final class Hash {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();

    private Hash() {
    }

    public static String sha256(String value) {
        return digest("SHA-256", value.getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256(byte[] value) {
        return digest("SHA-256", value);
    }

    public static String sha512(byte[] value) {
        return digest("SHA-512", value);
    }

    public static String sha1(byte[] value) {
        return digest("SHA-1", value);
    }

    public static String sha256File(Path file) throws IOException {
        return fileDigest("SHA-256", file);
    }

    public static String sha1File(Path file) throws IOException {
        return fileDigest("SHA-1", file);
    }

    public static String sha512File(Path file) throws IOException {
        return fileDigest("SHA-512", file);
    }

    private static String fileDigest(String algorithm, Path file) throws IOException {
        MessageDigest digest = newDigest(algorithm);
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        return HEX.formatHex(digest.digest());
    }

    public static String randomToken(int bytes) {
        byte[] data = new byte[bytes];
        RANDOM.nextBytes(data);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }

    public static String randomHex(int bytes) {
        byte[] data = new byte[bytes];
        RANDOM.nextBytes(data);
        return HEX.formatHex(data);
    }

    public static boolean constantEquals(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static String digest(String algorithm, byte[] value) {
        return HEX.formatHex(newDigest(algorithm).digest(value));
    }

    private static MessageDigest newDigest(String algorithm) {
        try {
            return MessageDigest.getInstance(algorithm);
        } catch (Exception e) {
            throw new IllegalStateException("Missing digest " + algorithm, e);
        }
    }
}
