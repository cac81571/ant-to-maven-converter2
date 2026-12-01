package com.example.jarsha1;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public final class JarScanner {
    private JarScanner() {
    }

    public static List<Path> findJars(Path root) throws IOException {
        return findJars(root, List.of(), null);
    }

    public static List<Path> findJars(Path root, Collection<String> excludes) throws IOException {
        return findJars(root, excludes, null);
    }

    /**
     * Recursively find {@code .jar} files under {@code root}, skipping excluded directories.
     *
     * @param excludes   relative path prefixes (e.g. {@code lib/legacy}) or single directory names
     *                   matched against any path segment (e.g. {@code target}, {@code .git})
     * @param verboseOut when non-null, log each skipped JAR as {@code [EXCLUDED] path}
     */
    public static List<Path> findJars(Path root, Collection<String> excludes, PrintStream verboseOut)
            throws IOException {
        Path base = root.toAbsolutePath().normalize();
        List<String> normalizedExcludes = normalizeExcludes(excludes);
        List<Path> jars = new ArrayList<>();
        Files.walkFileTree(base, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (dir.equals(base)) {
                    return FileVisitResult.CONTINUE;
                }
                if (matchExclude(base, dir, normalizedExcludes) != null) {
                    if (verboseOut != null) {
                        logExcludedJars(dir, verboseOut);
                    }
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
                    jars.add(file);
                }
                return FileVisitResult.CONTINUE;
            }
        });
        jars.sort(Comparator.comparing(p -> p.toAbsolutePath().toString().toLowerCase(Locale.ROOT)));
        return jars;
    }

    private static void logExcludedJars(Path excludedDir, PrintStream verboseOut) {
        try {
            Files.walkFileTree(excludedDir, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
                        verboseOut.println("[EXCLUDED] " + file.toAbsolutePath().normalize());
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ignored) {
            // best-effort verbose only
        }
    }

    static boolean isExcluded(Path root, Path dir, List<String> excludes) {
        return matchExclude(root, dir, excludes) != null;
    }

    /** @return matching exclude rule, or {@code null} if not excluded */
    static String matchExclude(Path root, Path dir, List<String> excludes) {
        if (excludes == null || excludes.isEmpty()) {
            return null;
        }
        Path relative = relativize(root, dir);
        if (relative == null) {
            return null;
        }
        String rel = toUnix(relative);
        if (rel.isEmpty() || rel.equals(".")) {
            return null;
        }
        String relLower = rel.toLowerCase(Locale.ROOT);
        for (String exclude : excludes) {
            if (exclude.indexOf('/') >= 0) {
                if (relLower.equals(exclude) || relLower.startsWith(exclude + "/")) {
                    return exclude;
                }
            } else {
                for (Path part : relative) {
                    if (part.toString().toLowerCase(Locale.ROOT).equals(exclude)) {
                        return exclude;
                    }
                }
            }
        }
        return null;
    }

    private static Path relativize(Path root, Path dir) {
        try {
            return root.relativize(dir.toAbsolutePath().normalize());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static List<String> normalizeExcludes(Collection<String> excludes) {
        if (excludes == null || excludes.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String raw : excludes) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String n = toUnix(Path.of(raw.trim()));
            while (n.startsWith("./")) {
                n = n.substring(2);
            }
            while (n.endsWith("/")) {
                n = n.substring(0, n.length() - 1);
            }
            if (!n.isEmpty() && !n.equals(".")) {
                out.add(n.toLowerCase(Locale.ROOT));
            }
        }
        return List.copyOf(out);
    }

    private static String toUnix(Path path) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (Path part : path) {
            if (!first) {
                sb.append('/');
            }
            first = false;
            sb.append(part);
        }
        return sb.toString().replace('\\', '/');
    }
}
