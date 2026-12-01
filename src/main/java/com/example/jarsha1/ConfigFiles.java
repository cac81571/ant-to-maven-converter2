package com.example.jarsha1;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Hand-edited configs next to the executable JAR (same directory as caches).
 * <ul>
 *   <li>{@code override_jar.tsv} — key {@code jarName}</li>
 *   <li>{@code pin_version.csv} — key {@code groupId}+{@code artifactId}</li>
 *   <li>{@code exclude_dirs.txt} — directories skipped while scanning for JARs</li>
 * </ul>
 */
public final class ConfigFiles {
    private static final String OVERRIDE_JAR_NAME = "override_jar.tsv";
    private static final String PIN_VERSION_NAME = "pin_version.csv";
    private static final String EXCLUDE_DIRS_NAME = "exclude_dirs.txt";

    private final Path overrideJarFile;
    private final Path pinVersionFile;
    private final Path excludeDirsFile;
    private final Map<String, OverrideJar> overrideByJarName;
    private final Map<String, PinVersion> pinByGa;
    private final List<String> excludeDirs;

    public record OverrideJar(String jarName, String groupId, String artifactId, String version, String releaseDate) {
    }

    /** {@code adoptedVersion} / {@code adoptedReleaseDate} reserved for future use. */
    public record PinVersion(String groupId, String artifactId, Integer major,
                             String adoptedVersion, String adoptedReleaseDate) {
    }

    public ConfigFiles() {
        Path dir = ResultCache.resolveCacheDirectory();
        this.overrideJarFile = dir.resolve(OVERRIDE_JAR_NAME);
        this.pinVersionFile = dir.resolve(PIN_VERSION_NAME);
        this.excludeDirsFile = dir.resolve(EXCLUDE_DIRS_NAME);
        this.overrideByJarName = loadOverrideJar(overrideJarFile);
        this.pinByGa = loadPinVersion(pinVersionFile);
        this.excludeDirs = loadExcludeDirs(excludeDirsFile);
    }

    public Path getOverrideJarFile() {
        return overrideJarFile;
    }

    public Path getPinVersionFile() {
        return pinVersionFile;
    }

    public Path getExcludeDirsFile() {
        return excludeDirsFile;
    }

    /** Directory names / relative path prefixes to skip during JAR scan. */
    public List<String> getExcludeDirs() {
        return excludeDirs;
    }

    public OverrideJar lookupOverride(String jarName) {
        if (jarName == null || jarName.isBlank()) {
            return null;
        }
        return overrideByJarName.get(jarName);
    }

    public PinVersion lookupPin(String groupId, String artifactId) {
        if (groupId == null || artifactId == null || groupId.isBlank() || artifactId.isBlank()) {
            return null;
        }
        return pinByGa.get(gaKey(groupId, artifactId));
    }

    private static String gaKey(String groupId, String artifactId) {
        return groupId + "\t" + artifactId;
    }

    private static Map<String, OverrideJar> loadOverrideJar(Path file) {
        Map<String, OverrideJar> out = new HashMap<>();
        if (!Files.isRegularFile(file)) {
            return out;
        }
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                if (line.isBlank() || (i == 0 && line.startsWith("jarName\t"))) {
                    continue;
                }
                String[] cols = line.split("\t", -1);
                if (cols.length != TsvFormat.OVERRIDE_JAR_COLUMNS) {
                    continue;
                }
                String jarName = cols[0].trim();
                String groupId = cols[1].trim();
                String artifactId = cols[2].trim();
                String version = cols[3].trim();
                String releaseDate = cols[4].trim();
                if (jarName.isEmpty() || groupId.isEmpty() || artifactId.isEmpty() || version.isEmpty()) {
                    continue;
                }
                out.putIfAbsent(jarName, new OverrideJar(jarName, groupId, artifactId, version, releaseDate));
            }
        } catch (Exception ignored) {
            out.clear();
        }
        return out;
    }

    private static List<String> loadExcludeDirs(Path file) {
        List<String> out = new ArrayList<>();
        if (!Files.isRegularFile(file)) {
            return List.of();
        }
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }
                out.add(trimmed);
            }
        } catch (Exception ignored) {
            return List.of();
        }
        return List.copyOf(out);
    }

    private static Map<String, PinVersion> loadPinVersion(Path file) {
        Map<String, PinVersion> out = new HashMap<>();
        if (!Files.isRegularFile(file)) {
            return out;
        }
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                if (line.isBlank() || (i == 0 && line.startsWith("groupId,"))) {
                    continue;
                }
                String[] cols = line.split(",", -1);
                if (cols.length != TsvFormat.PIN_VERSION_COLUMNS) {
                    continue;
                }
                String groupId = cols[0].trim();
                String artifactId = cols[1].trim();
                String majorRaw = cols[2].trim();
                String adoptedVersion = cols[3].trim();
                String adoptedReleaseDate = cols[4].trim();
                if (groupId.isEmpty() || artifactId.isEmpty()) {
                    continue;
                }
                Integer major = null;
                if (!majorRaw.isEmpty()) {
                    try {
                        major = Integer.parseInt(majorRaw);
                    } catch (NumberFormatException e) {
                        continue;
                    }
                }
                if (major == null && adoptedVersion.isEmpty()) {
                    continue;
                }
                out.putIfAbsent(gaKey(groupId, artifactId),
                        new PinVersion(groupId, artifactId, major, adoptedVersion, adoptedReleaseDate));
            }
        } catch (Exception ignored) {
            out.clear();
        }
        return out;
    }
}
