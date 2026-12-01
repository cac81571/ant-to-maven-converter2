package com.example.jarsha1;

import com.example.jarsha1.model.LookupResult;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Two TSV caches next to the executable JAR (or under {@code ~/.jar-sha1-maven-tsv/cache/}):
 * <ul>
 *   <li>{@code cache_jar.tsv} — key {@code sha1}</li>
 *   <li>{@code cache_version.tsv} — key {@code groupId}+{@code artifactId}</li>
 * </ul>
 */
public final class ResultCache {
    private static final String JAR_CACHE_NAME = "cache_jar.tsv";
    private static final String VERSION_CACHE_NAME = "cache_version.tsv";

    private final boolean enabled;
    private final Path jarCacheFile;
    private final Path versionCacheFile;
    private final Object lock = new Object();

    private Map<String, JarEntry> jarCache;
    private Map<String, VersionEntry> versionCache;
    private boolean jarDirty;
    private boolean versionDirty;

    public ResultCache(boolean enabled) {
        this.enabled = enabled;
        Path dir = resolveCacheDirectory();
        this.jarCacheFile = dir.resolve(JAR_CACHE_NAME);
        this.versionCacheFile = dir.resolve(VERSION_CACHE_NAME);
    }

    public Path getJarCacheFile() {
        return jarCacheFile;
    }

    public Path getVersionCacheFile() {
        return versionCacheFile;
    }

    public record JarHit(String jarName, String sha1, String sha1Hit, String groupId, String artifactId,
                         String version, String releaseDate, LookupResult.Status status) {
        boolean isFound() {
            return status == LookupResult.Status.FOUND
                    && groupId != null && !groupId.isBlank();
        }
    }

    public record VersionHit(Integer major, String majorLatestVersion, String majorLatestReleaseDate,
                             String allLatestVersion, String allLatestReleaseDate) {
        boolean hasLatest() {
            return majorLatestVersion != null && !majorLatestVersion.isBlank()
                    && allLatestVersion != null && !allLatestVersion.isBlank();
        }

        boolean matchesMajor(Integer expectedMajor) {
            if (expectedMajor == null || major == null) {
                return major == null && expectedMajor == null;
            }
            return major.equals(expectedMajor);
        }
    }

    private record JarEntry(String jarName, String sha1Hit, String groupId, String artifactId,
                            String version, String releaseDate, LookupResult.Status status) {
    }

    private record VersionEntry(Integer major, String majorLatestVersion, String majorLatestReleaseDate,
                                String allLatestVersion, String allLatestReleaseDate) {
    }

    public JarHit lookupJar(String sha1) {
        if (!enabled) {
            return null;
        }
        String key = Sha1Calculator.normalize(sha1);
        synchronized (lock) {
            ensureLoaded();
            JarEntry entry = jarCache.get(key);
            return entry == null ? null : toJarHit(key, entry);
        }
    }

    /** First FOUND entry whose {@code jarName} equals {@code jarName} (exact). */
    public JarHit lookupJarByName(String jarName) {
        if (!enabled || jarName == null || jarName.isBlank()) {
            return null;
        }
        synchronized (lock) {
            ensureLoaded();
            for (Map.Entry<String, JarEntry> e : jarCache.entrySet()) {
                JarEntry entry = e.getValue();
                if (entry.status() != LookupResult.Status.FOUND) {
                    continue;
                }
                if (!jarName.equals(entry.jarName())) {
                    continue;
                }
                if (entry.groupId() == null || entry.groupId().isBlank()) {
                    continue;
                }
                return toJarHit(e.getKey(), entry);
            }
            return null;
        }
    }

    public VersionHit lookupVersion(String groupId, String artifactId) {
        if (!enabled || groupId == null || artifactId == null || groupId.isBlank() || artifactId.isBlank()) {
            return null;
        }
        String key = versionKey(groupId, artifactId);
        synchronized (lock) {
            ensureLoaded();
            VersionEntry entry = versionCache.get(key);
            if (entry == null) {
                return null;
            }
            VersionHit hit = toVersionHit(entry);
            return hit.hasLatest() ? hit : null;
        }
    }

    public void storeJar(LookupResult result) {
        if (!enabled || result == null || result.getSha1() == null || result.getSha1().isBlank()) {
            return;
        }
        if (result.getStatus() == LookupResult.Status.ERROR) {
            return;
        }
        String key = Sha1Calculator.normalize(result.getSha1());
        synchronized (lock) {
            ensureLoaded();
            jarCache.put(key, new JarEntry(
                    nullToEmpty(result.getJarName()),
                    nullToEmpty(result.getSha1Hit()),
                    nullToEmpty(result.getGroupId()),
                    nullToEmpty(result.getArtifactId()),
                    nullToEmpty(result.getVersion()),
                    nullToEmpty(result.getReleaseDate()),
                    result.getStatus()));
            jarDirty = true;
            persistJar();
        }
    }

    public void storeVersion(String groupId, String artifactId, Integer major,
                             String majorLatestVersion, String majorLatestReleaseDate,
                             String allLatestVersion, String allLatestReleaseDate) {
        if (!enabled || groupId == null || artifactId == null || groupId.isBlank() || artifactId.isBlank()) {
            return;
        }
        if ((majorLatestVersion == null || majorLatestVersion.isBlank())
                && (allLatestVersion == null || allLatestVersion.isBlank())) {
            return;
        }
        String key = versionKey(groupId, artifactId);
        synchronized (lock) {
            ensureLoaded();
            versionCache.put(key, new VersionEntry(
                    major,
                    nullToEmpty(majorLatestVersion),
                    nullToEmpty(majorLatestReleaseDate),
                    nullToEmpty(allLatestVersion),
                    nullToEmpty(allLatestReleaseDate)));
            versionDirty = true;
            persistVersion();
        }
    }

    /** Join jar + version caches for --dump-cache (output TSV shape). */
    public List<LookupResult> listAll() {
        synchronized (lock) {
            ensureLoaded();
            List<Map.Entry<String, JarEntry>> entries = new ArrayList<>(jarCache.entrySet());
            entries.sort(Comparator.comparing(Map.Entry::getKey));
            List<LookupResult> out = new ArrayList<>(entries.size());
            for (Map.Entry<String, JarEntry> e : entries) {
                JarEntry jar = e.getValue();
                String sha1 = e.getKey();
                if (jar.status() == LookupResult.Status.NOT_FOUND) {
                    out.add(LookupResult.notFound(jar.jarName(), "", sha1));
                    continue;
                }
                VersionHit ver = null;
                if (jar.groupId() != null && !jar.groupId().isBlank()) {
                    VersionEntry ve = versionCache.get(versionKey(jar.groupId(), jar.artifactId()));
                    if (ve != null) {
                        ver = toVersionHit(ve);
                    }
                }
                out.add(LookupResult.found(
                        jar.jarName(), "", sha1, jar.groupId(), jar.artifactId(), jar.version(), jar.releaseDate(),
                        ver == null ? "" : nullToEmpty(ver.majorLatestVersion()),
                        ver == null ? "" : nullToEmpty(ver.majorLatestReleaseDate()),
                        ver == null ? "" : nullToEmpty(ver.allLatestVersion()),
                        ver == null ? "" : nullToEmpty(ver.allLatestReleaseDate())));
            }
            return out;
        }
    }

    private static JarHit toJarHit(String sha1, JarEntry entry) {
        return new JarHit(entry.jarName(), sha1, entry.sha1Hit(), entry.groupId(), entry.artifactId(),
                entry.version(), entry.releaseDate(), entry.status());
    }

    private static VersionHit toVersionHit(VersionEntry entry) {
        return new VersionHit(entry.major(), entry.majorLatestVersion(), entry.majorLatestReleaseDate(),
                entry.allLatestVersion(), entry.allLatestReleaseDate());
    }

    private static String versionKey(String groupId, String artifactId) {
        return groupId + "\t" + artifactId;
    }

    private void ensureLoaded() {
        if (jarCache != null && versionCache != null) {
            return;
        }
        jarCache = new HashMap<>();
        versionCache = new HashMap<>();
        loadJarCache(jarCacheFile, jarCache);
        loadVersionCache(versionCacheFile, versionCache);
        jarDirty = false;
        versionDirty = false;
    }

    private static void loadJarCache(Path file, Map<String, JarEntry> out) {
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                if (line.isBlank() || (i == 0 && line.startsWith("sha1\t"))) {
                    continue;
                }
                String[] cols = splitTsv(line, TsvFormat.JAR_CACHE_COLUMNS);
                if (cols == null) {
                    continue;
                }
                String sha1 = Sha1Calculator.normalize(cols[0]);
                if (sha1.isBlank()) {
                    continue;
                }
                LookupResult.Status status;
                try {
                    status = LookupResult.Status.valueOf(cols[7].trim().toUpperCase(Locale.ROOT));
                } catch (Exception e) {
                    continue;
                }
                if (status == LookupResult.Status.ERROR) {
                    continue;
                }
                out.put(sha1, new JarEntry(cols[2], cols[1], cols[3], cols[4], cols[5], cols[6], status));
            }
        } catch (Exception ignored) {
            out.clear();
        }
    }

    private static void loadVersionCache(Path file, Map<String, VersionEntry> out) {
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                if (line.isBlank() || (i == 0 && line.startsWith("groupId\t"))) {
                    continue;
                }
                String[] cols = splitTsv(line, TsvFormat.VERSION_CACHE_COLUMNS);
                if (cols == null || cols[0].isBlank() || cols[1].isBlank()) {
                    continue;
                }
                Integer major = cols[2].isBlank() ? null : parseInt(cols[2]);
                out.put(versionKey(cols[0], cols[1]),
                        new VersionEntry(major, cols[3], cols[4], cols[5], cols[6]));
            }
        } catch (Exception ignored) {
            out.clear();
        }
    }

    private void persistJar() {
        if (!jarDirty) {
            return;
        }
        try {
            Files.createDirectories(jarCacheFile.getParent());
            Path tmp = jarCacheFile.resolveSibling(jarCacheFile.getFileName() + ".tmp");
            List<Map.Entry<String, JarEntry>> entries = new ArrayList<>(jarCache.entrySet());
            entries.sort(Comparator.comparing(Map.Entry::getKey));
            try (BufferedWriter writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                writer.write(TsvFormat.JAR_CACHE_HEADER);
                writer.write('\n');
                for (Map.Entry<String, JarEntry> entry : entries) {
                    JarEntry e = entry.getValue();
                    writer.write(escape(entry.getKey()));
                    writer.write('\t');
                    writer.write(escape(nullToEmpty(e.sha1Hit())));
                    writer.write('\t');
                    writer.write(escape(nullToEmpty(e.jarName())));
                    writer.write('\t');
                    writer.write(escape(nullToEmpty(e.groupId())));
                    writer.write('\t');
                    writer.write(escape(nullToEmpty(e.artifactId())));
                    writer.write('\t');
                    writer.write(escape(nullToEmpty(e.version())));
                    writer.write('\t');
                    writer.write(escape(nullToEmpty(e.releaseDate())));
                    writer.write('\t');
                    writer.write(e.status().name());
                    writer.write('\n');
                }
            }
            moveReplace(tmp, jarCacheFile);
            jarDirty = false;
        } catch (IOException ignored) {
            // best-effort
        }
    }

    private void persistVersion() {
        if (!versionDirty) {
            return;
        }
        try {
            Files.createDirectories(versionCacheFile.getParent());
            Path tmp = versionCacheFile.resolveSibling(versionCacheFile.getFileName() + ".tmp");
            List<Map.Entry<String, VersionEntry>> entries = new ArrayList<>(versionCache.entrySet());
            entries.sort(Comparator.comparing(Map.Entry::getKey));
            try (BufferedWriter writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                writer.write(TsvFormat.VERSION_CACHE_HEADER);
                writer.write('\n');
                for (Map.Entry<String, VersionEntry> entry : entries) {
                    String[] ga = entry.getKey().split("\t", 2);
                    if (ga.length != 2) {
                        continue;
                    }
                    VersionEntry e = entry.getValue();
                    writer.write(escape(ga[0]));
                    writer.write('\t');
                    writer.write(escape(ga[1]));
                    writer.write('\t');
                    writer.write(e.major() == null ? "" : Integer.toString(e.major()));
                    writer.write('\t');
                    writer.write(escape(nullToEmpty(e.majorLatestVersion())));
                    writer.write('\t');
                    writer.write(escape(nullToEmpty(e.majorLatestReleaseDate())));
                    writer.write('\t');
                    writer.write(escape(nullToEmpty(e.allLatestVersion())));
                    writer.write('\t');
                    writer.write(escape(nullToEmpty(e.allLatestReleaseDate())));
                    writer.write('\n');
                }
            }
            moveReplace(tmp, versionCacheFile);
            versionDirty = false;
        } catch (IOException ignored) {
            // best-effort
        }
    }

    private static void moveReplace(Path tmp, Path target) throws IOException {
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static Path resolveCacheDirectory() {
        Path jarDir = findJarDirectory();
        if (jarDir != null) {
            return jarDir;
        }
        return Path.of(System.getProperty("user.home"), ".jar-sha1-maven-tsv", "cache");
    }

    static Path findJarDirectory() {
        try {
            var codeSource = ResultCache.class.getProtectionDomain().getCodeSource();
            if (codeSource == null || codeSource.getLocation() == null) {
                return null;
            }
            Path location = Path.of(codeSource.getLocation().toURI()).toAbsolutePath().normalize();
            if (Files.isRegularFile(location)
                    && location.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
                return location.getParent();
            }
        } catch (Exception ignored) {
            // IDE / custom classloaders
        }
        return null;
    }

    private static String[] splitTsv(String line, int expectedCols) {
        String[] cols = line.split("\t", -1);
        return cols.length == expectedCols ? cols : null;
    }

    private static Integer parseInt(String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String escape(String value) {
        if (value.indexOf('\t') < 0 && value.indexOf('\n') < 0 && value.indexOf('\r') < 0) {
            return value;
        }
        return value.replace("\t", " ").replace("\r", " ").replace("\n", " ");
    }
}
