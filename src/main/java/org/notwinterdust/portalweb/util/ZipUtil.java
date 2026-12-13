package org.notwinterdust.portalweb.util;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

public final class ZipUtil {
    private ZipUtil() {
    }

    /**
     * Creates a zip where each entry is prefixed with the map key. For example
     * Map.of("world", worlds/world) produces world/level.dat.
     */
    public static long zipDirectories(Path zipFile, Map<String, Path> roots, Predicate<Path> exclude) throws IOException {
        Files.createDirectories(zipFile.getParent());
        long[] total = {0};
        try (OutputStream out = Files.newOutputStream(zipFile);
             ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(out))) {
            zip.setLevel(6);
            for (Map.Entry<String, Path> root : roots.entrySet()) {
                Path base = root.getValue();
                if (!Files.isDirectory(base)) {
                    continue;
                }
                Files.walkFileTree(base, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                        if (exclude.test(dir)) {
                            return FileVisitResult.SKIP_SUBTREE;
                        }
                        String rel = base.relativize(dir).toString().replace('\\', '/');
                        String name = root.getKey() + (rel.isEmpty() ? "/" : "/" + rel + "/");
                        if (!name.equals(root.getKey() + "/")) {
                            zip.putNextEntry(new ZipEntry(name));
                            zip.closeEntry();
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                        if (!Files.isRegularFile(file) || exclude.test(file)) {
                            return FileVisitResult.CONTINUE;
                        }
                        String rel = base.relativize(file).toString().replace('\\', '/');
                        ZipEntry entry = new ZipEntry(root.getKey() + "/" + rel);
                        entry.setTime(attrs.lastModifiedTime().toMillis());
                        zip.putNextEntry(entry);
                        Files.copy(file, zip);
                        zip.closeEntry();
                        total[0] += attrs.size();
                        return FileVisitResult.CONTINUE;
                    }
                });
            }
        }
        return total[0];
    }

    public static List<Path> unzip(Path zipFile, Path targetDir) throws IOException {
        Files.createDirectories(targetDir);
        Path canonicalTarget = targetDir.toAbsolutePath().normalize();
        List<Path> extracted = new ArrayList<>();
        try (InputStream in = Files.newInputStream(zipFile);
             ZipInputStream zip = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                Path out = canonicalTarget.resolve(entry.getName()).normalize();
                if (!out.startsWith(canonicalTarget)) {
                    throw new IOException("Zip entry escapes target directory: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(out);
                } else {
                    Files.createDirectories(out.getParent());
                    Files.copy(zip, out, StandardCopyOption.REPLACE_EXISTING);
                    extracted.add(out);
                }
                zip.closeEntry();
            }
        }
        return extracted;
    }

    public static void deleteRecursively(Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        Files.walkFileTree(path, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.deleteIfExists(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                Files.deleteIfExists(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    public static void moveDirectory(Path from, Path to) throws IOException {
        if (!Files.exists(from)) {
            return;
        }
        Files.createDirectories(to.getParent());
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(from, to);
        }
    }

    public static long directorySize(Path path) throws IOException {
        if (!Files.exists(path)) {
            return 0;
        }
        long[] size = {0};
        Files.walkFileTree(path, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                size[0] += attrs.size();
                return FileVisitResult.CONTINUE;
            }
        });
        return size[0];
    }
}
