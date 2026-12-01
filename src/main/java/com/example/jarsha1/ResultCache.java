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
import java.util.concurrent.TimeUnit;

/**
 * Cache file ({@code ~/.jar-sha1-maven-tsv/cache/cache.tsv}) matches output TSV
 * except {@code jarDirPath} is omitted and a trailing {@code ts} is added.
 */
public final class ResultCache {
    private static final long NOT_FOUND_TTL_MS = TimeUnit.DAYS.toMillis(30);
    private static final long LATEST_TTL_MS = TimeUnit.DAYS.toMillis(7);

    private final boolean enabled;
    private final Path cacheFile;
    private final Object lock = new Object();

    private Map<String, CacheRow> rows;
    private boolean dirty;

    public ResultCache(boolean enabled) {
        this.enabled = enabled;
        Path dir = Path.of(System.getProperty("user.home"), ".jar-sha1-maven-tsv", "cache");
        this.cacheFile = dir.resolve("cache.tsv");
    }

    public Path getCacheFile() {
        return cacheFile;
    }

    /** Cached row: full LookupResult fields + timestamp. */
    public record CacheRow(LookupResult result, long ts) {
        boolean isNotFoundFresh() {
            return result.getStatus() == LookupResult.Status.NOT_FOUND
                    && System.currentTimeMillis() - ts <= NOT_FOUND_TTL_MS;
        }

        boolean isFoundGavPresent() {
            return result.getStatus() == LookupResult.Status.FOUND
                    && result.getGroupId() != null && !result.getGroupId().isBlank();
        }

        boolean isLatestFresh() {
            return System.currentTimeMillis() - ts <= LATEST_TTL_MS
                    && result.getMajorLatestVersion() != null && !result.getMajorLatestVersion().isBlank()
                    && result.getAllLatestVersion() != null && !result.getAllLatestVersion().isBlank();
        }
    }

    public CacheRow lookup(String sha1) {
        if (!enabled) {
            return null;
        }
        String key = Sha1Calculator.normalize(sha1);
        synchronized (lock) {
            ensureLoaded();
            CacheRow row = rows.get(key);
            if (row == null) {
                return null;
            }
            if (row.result().getStatus() == LookupResult.Status.NOT_FOUND && !row.isNotFoundFresh()) {
                rows.remove(key);
                dirty = true;
                persist();
                return null;
            }
            return row;
        }
    }

    public void store(LookupResult result) {
        if (!enabled || result == null || result.getSha1() == null || result.getSha1().isBlank()) {
            return;
        }
        if (result.getStatus() == LookupResult.Status.ERROR) {
            return;
        }
        String key = Sha1Calculator.normalize(result.getSha1());
        synchronized (lock) {
            ensureLoaded();
            rows.put(key, new CacheRow(result, System.currentTimeMillis()));
            dirty = true;
            persist();
        }
    }

    /** All cached results in stable SHA-1 order (for --dump-cache). */
    public List<LookupResult> listAll() {
        synchronized (lock) {
            ensureLoaded();
            List<Map.Entry<String, CacheRow>> entries = new ArrayList<>(rows.entrySet());
            entries.sort(Comparator.comparing(Map.Entry::getKey));
            List<LookupResult> out = new ArrayList<>(entries.size());
            for (Map.Entry<String, CacheRow> e : entries) {
                out.add(e.getValue().result());
            }
            return out;
        }
    }

    private void ensureLoaded() {
        if (rows != null) {
            return;
        }
        rows = new HashMap<>();
        load(cacheFile, rows);
        dirty = false;
    }

    private static void load(Path file, Map<String, CacheRow> out) {
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                if (line.isBlank() || (i == 0 && line.startsWith("jarName\t"))) {
                    continue;
                }
                String[] cols = splitTsv(line, TsvFormat.CACHE_COLUMNS);
                if (cols == null) {
                    continue;
                }
                LookupResult result = parseResult(cols);
                if (result == null || result.getSha1().isBlank()) {
                    continue;
                }
                out.put(Sha1Calculator.normalize(result.getSha1()),
                        new CacheRow(result, parseLong(cols[12], 0L)));
            }
        } catch (Exception ignored) {
            out.clear();
        }
    }

    private static LookupResult parseResult(String[] cols) {
        // jarName sha1 sha1Hit groupId artifactId version releaseDate
        // majorLatestVersion majorLatestReleaseDate allLatestVersion allLatestReleaseDate status ts
        String statusText = cols[11].trim().toUpperCase(Locale.ROOT);
        LookupResult.Status status;
        try {
            status = LookupResult.Status.valueOf(statusText);
        } catch (Exception e) {
            return null;
        }
        String jarDirPath = ""; // not stored in cache
        return switch (status) {
            case FOUND -> LookupResult.found(
                    cols[0], jarDirPath, cols[1], cols[3], cols[4], cols[5], cols[6],
                    cols[7], cols[8], cols[9], cols[10]);
            case NOT_FOUND -> LookupResult.notFound(cols[0], jarDirPath, cols[1]);
            case ERROR -> null;
        };
    }

    private void persist() {
        if (!dirty) {
            return;
        }
        try {
            Files.createDirectories(cacheFile.getParent());
            Path tmp = cacheFile.resolveSibling(cacheFile.getFileName() + ".tmp");
            List<Map.Entry<String, CacheRow>> entries = new ArrayList<>(rows.entrySet());
            entries.sort(Comparator.comparing(Map.Entry::getKey));
            try (BufferedWriter writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                writer.write(TsvFormat.CACHE_HEADER);
                writer.write('\n');
                for (Map.Entry<String, CacheRow> entry : entries) {
                    LookupResult r = entry.getValue().result();
                    writer.write(escape(nullToEmpty(r.getJarName())));
                    writer.write('\t');
                    writer.write(escape(nullToEmpty(r.getSha1())));
                    writer.write('\t');
                    writer.write(escape(nullToEmpty(r.getSha1Hit())));
                    writer.write('\t');
                    writer.write(escape(nullToEmpty(r.getGroupId())));
                    writer.write('\t');
                    writer.write(escape(nullToEmpty(r.getArtifactId())));
                    writer.write('\t');
                    writer.write(escape(nullToEmpty(r.getVersion())));
                    writer.write('\t');
                    writer.write(escape(nullToEmpty(r.getReleaseDate())));
                    writer.write('\t');
                    writer.write(escape(nullToEmpty(r.getMajorLatestVersion())));
                    writer.write('\t');
                    writer.write(escape(nullToEmpty(r.getMajorLatestReleaseDate())));
                    writer.write('\t');
                    writer.write(escape(nullToEmpty(r.getAllLatestVersion())));
                    writer.write('\t');
                    writer.write(escape(nullToEmpty(r.getAllLatestReleaseDate())));
                    writer.write('\t');
                    writer.write(r.getStatus().name());
                    writer.write('\t');
                    writer.write(Long.toString(entry.getValue().ts()));
                    writer.write('\n');
                }
            }
            try {
                Files.move(tmp, cacheFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                Files.move(tmp, cacheFile, StandardCopyOption.REPLACE_EXISTING);
            }
            dirty = false;
        } catch (IOException ignored) {
            // best-effort
        }
    }

    private static String[] splitTsv(String line, int expectedCols) {
        String[] cols = line.split("\t", -1);
        return cols.length == expectedCols ? cols : null;
    }

    private static long parseLong(String value, long defaultValue) {
        try {
            return Long.parseLong(value.trim());
        } catch (Exception e) {
            return defaultValue;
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
