package com.example.jarsha1;

import com.example.jarsha1.model.LookupResult;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class Main {
    public static void main(String[] args) {
        int code = new Main().run(args);
        System.exit(code);
    }

    int run(String[] args) {
        CliOptions options;
        try {
            options = CliOptions.parse(args);
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            printUsage(System.err);
            return 2;
        }

        if (options.help) {
            printUsage(System.out);
            return 0;
        }

        ResultCache cache = new ResultCache(!options.noCache);

        if (options.dumpCache) {
            try (TsvWriter writer = new TsvWriter(options.outputFile)) {
                writer.writeAll(cache.listAll());
            } catch (IOException e) {
                System.err.println("Failed to write TSV: " + e.getMessage());
                return 1;
            }
            if (options.verbose) {
                System.err.println("Dumped cache: " + cache.getCacheFile());
            }
            return 0;
        }

        Path projectDir = options.projectDir.toAbsolutePath().normalize();
        if (!Files.isDirectory(projectDir)) {
            System.err.println("Not a directory: " + projectDir);
            return 2;
        }

        List<Path> jars;
        try {
            jars = JarScanner.findJars(projectDir);
        } catch (IOException e) {
            System.err.println("Failed to scan JARs: " + e.getMessage());
            return 1;
        }

        if (options.verbose) {
            System.err.println("Found " + jars.size() + " JAR(s) under " + projectDir);
        }

        MavenCentralClient client = new MavenCentralClient();
        List<LookupResult> results = new ArrayList<>(jars.size());

        int index = 0;
        for (Path jar : jars) {
            index++;
            if (options.verbose) {
                System.err.printf("[%d/%d] %s%n", index, jars.size(), jar);
            }
            results.add(lookup(projectDir, jar, cache, client, options.verbose));
        }

        try (TsvWriter writer = new TsvWriter(options.outputFile)) {
            writer.writeAll(results);
        } catch (IOException e) {
            System.err.println("Failed to write TSV: " + e.getMessage());
            return 1;
        }
        return 0;
    }

    private LookupResult lookup(Path projectDir, Path jar, ResultCache cache, MavenCentralClient client, boolean verbose) {
        String jarName = jar.getFileName().toString();
        String jarDirPath = jarDirPath(projectDir, jar);

        String sha1;
        try {
            sha1 = Sha1Calculator.sha1(jar);
        } catch (IOException e) {
            return LookupResult.error(jarName, jarDirPath, "", e.getMessage());
        }

        try {
            ResultCache.CacheRow cached = cache.lookup(sha1);
            if (cached != null && cached.result().getStatus() == LookupResult.Status.NOT_FOUND) {
                if (verbose) {
                    System.err.println("  cache: NOT_FOUND");
                }
                LookupResult result = LookupResult.notFound(jarName, jarDirPath, sha1);
                cache.store(result);
                return result;
            }

            if (cached != null && cached.isFoundGavPresent()) {
                LookupResult c = cached.result();
                if (verbose) {
                    System.err.println("  cache: " + c.getGroupId() + ":" + c.getArtifactId() + ":" + c.getVersion());
                }
                if (cached.isLatestFresh()) {
                    LookupResult result = LookupResult.found(
                            jarName, jarDirPath, sha1, c.getGroupId(), c.getArtifactId(), c.getVersion(),
                            c.getReleaseDate(), c.getMajorLatestVersion(), c.getMajorLatestReleaseDate(),
                            c.getAllLatestVersion(), c.getAllLatestReleaseDate());
                    cache.store(result);
                    if (verbose) {
                        System.err.println("  majorLatest(cache)=" + c.getMajorLatestVersion());
                        System.err.println("  allLatest(cache)=" + c.getAllLatestVersion());
                    }
                    return result;
                }

                MavenCentralClient.LatestPair latest = fetchLatest(
                        client, c.getGroupId(), c.getArtifactId(), c.getVersion(), c.getReleaseDate(), verbose);
                LookupResult result = toFound(jarName, jarDirPath, sha1, c.getGroupId(), c.getArtifactId(),
                        c.getVersion(), c.getReleaseDate(), latest);
                cache.store(result);
                return result;
            }

            MavenCentralClient.Sha1Hit hit = client.searchBySha1(sha1);
            if (hit == null) {
                if (verbose) {
                    System.err.println("  NOT_FOUND");
                }
                LookupResult result = LookupResult.notFound(jarName, jarDirPath, sha1);
                cache.store(result);
                return result;
            }

            if (verbose) {
                System.err.println("  FOUND " + hit.groupId() + ":" + hit.artifactId() + ":" + hit.version());
            }
            MavenCentralClient.LatestPair latest = fetchLatest(
                    client, hit.groupId(), hit.artifactId(), hit.version(), hit.releaseDate(), verbose);
            LookupResult result = toFound(jarName, jarDirPath, sha1, hit.groupId(), hit.artifactId(),
                    hit.version(), hit.releaseDate(), latest);
            cache.store(result);
            return result;
        } catch (Exception e) {
            if (verbose) {
                System.err.println("  ERROR: " + e.getMessage());
            }
            return LookupResult.error(jarName, jarDirPath, sha1, e.getMessage());
        }
    }

    private static LookupResult toFound(String jarName, String jarDirPath, String sha1,
                                        String groupId, String artifactId, String version, String releaseDate,
                                        MavenCentralClient.LatestPair latest) {
        MavenCentralClient.LatestInfo same = latest == null ? null : latest.sameMajor();
        MavenCentralClient.LatestInfo absolute = latest == null ? null : latest.absolute();
        return LookupResult.found(
                jarName, jarDirPath, sha1, groupId, artifactId, version, nullToEmpty(releaseDate),
                same == null ? "" : nullToEmpty(same.version()),
                same == null ? "" : nullToEmpty(same.releaseDate()),
                absolute == null ? "" : nullToEmpty(absolute.version()),
                absolute == null ? "" : nullToEmpty(absolute.releaseDate())
        );
    }

    private MavenCentralClient.LatestPair fetchLatest(MavenCentralClient client,
                                                      String groupId, String artifactId, String version,
                                                      String currentReleaseDate, boolean verbose)
            throws IOException, InterruptedException {
        MavenCentralClient.LatestPair pair = client.findLatestPair(groupId, artifactId, version);
        MavenCentralClient.LatestInfo same = fillDateIfNeeded(pair.sameMajor(), version, currentReleaseDate);
        MavenCentralClient.LatestInfo absolute = fillDateIfNeeded(pair.absolute(), version, currentReleaseDate);
        if (verbose) {
            System.err.println("  majorLatest=" + (same == null ? null : same.version())
                    + " date=" + (same == null ? null : same.releaseDate()));
            System.err.println("  allLatest=" + (absolute == null ? null : absolute.version())
                    + " date=" + (absolute == null ? null : absolute.releaseDate()));
        }
        return new MavenCentralClient.LatestPair(same, absolute);
    }

    private static MavenCentralClient.LatestInfo fillDateIfNeeded(MavenCentralClient.LatestInfo info,
                                                                  String matchedVersion, String matchedReleaseDate) {
        if (info == null) {
            return null;
        }
        if ((info.releaseDate() == null || info.releaseDate().isBlank())
                && info.version().equals(matchedVersion)
                && matchedReleaseDate != null && !matchedReleaseDate.isBlank()) {
            return new MavenCentralClient.LatestInfo(info.version(), matchedReleaseDate);
        }
        return info;
    }

    private static String jarDirPath(Path projectDir, Path jar) {
        Path relative = relativize(projectDir, jar);
        Path parent = relative.getParent();
        if (parent == null) {
            return ".";
        }
        return parent.toString();
    }

    private static Path relativize(Path base, Path file) {
        try {
            return base.relativize(file.toAbsolutePath().normalize());
        } catch (IllegalArgumentException e) {
            return file.toAbsolutePath().normalize();
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static void printUsage(PrintStream out) {
        out.println("Usage:");
        out.println("  java -jar jar-sha1-maven-tsv-1.0.0.jar <projectDir> [-o out.tsv] [--no-cache] [-v]");
        out.println("  java -jar jar-sha1-maven-tsv-1.0.0.jar --dump-cache [-o out.tsv]");
        out.println();
        out.println("  projectDir     Directory to scan recursively for .jar files");
        out.println("  -o FILE        Write TSV to FILE (default: stdout)");
        out.println("  --no-cache     Disable reading/writing the cache");
        out.println("  --dump-cache   Write cached rows as TSV (same columns as scan output, no projectDir)");
        out.println("  -v             Verbose progress on stderr");
        out.println("  -h, --help     Show this help");
        out.println();
        out.println("Cache (~/.jar-sha1-maven-tsv/cache/cache.tsv) stores scan results without jarDirPath,");
        out.println("with a trailing ts column. A warm cache avoids Maven Central API calls on rescan.");
    }

    static final class CliOptions {
        final Path projectDir;
        final Path outputFile;
        final boolean noCache;
        final boolean dumpCache;
        final boolean verbose;
        final boolean help;

        private CliOptions(Path projectDir, Path outputFile, boolean noCache, boolean dumpCache,
                           boolean verbose, boolean help) {
            this.projectDir = projectDir;
            this.outputFile = outputFile;
            this.noCache = noCache;
            this.dumpCache = dumpCache;
            this.verbose = verbose;
            this.help = help;
        }

        static CliOptions parse(String[] args) {
            if (args == null || args.length == 0) {
                throw new IllegalArgumentException("Missing projectDir or --dump-cache");
            }

            Path projectDir = null;
            Path outputFile = null;
            boolean noCache = false;
            boolean dumpCache = false;
            boolean verbose = false;
            boolean help = false;

            for (int i = 0; i < args.length; i++) {
                String arg = args[i];
                switch (arg) {
                    case "-h", "--help" -> help = true;
                    case "--no-cache" -> noCache = true;
                    case "--dump-cache" -> dumpCache = true;
                    case "-v", "--verbose" -> verbose = true;
                    case "-o" -> {
                        if (i + 1 >= args.length) {
                            throw new IllegalArgumentException("Missing value for -o");
                        }
                        outputFile = Path.of(args[++i]);
                    }
                    default -> {
                        if (arg.startsWith("-")) {
                            throw new IllegalArgumentException("Unknown option: " + arg);
                        }
                        if (projectDir != null) {
                            throw new IllegalArgumentException("Unexpected argument: " + arg);
                        }
                        projectDir = Path.of(arg);
                    }
                }
            }

            if (help) {
                return new CliOptions(null, null, false, false, false, true);
            }
            if (dumpCache) {
                if (noCache) {
                    throw new IllegalArgumentException("--dump-cache cannot be used with --no-cache");
                }
                return new CliOptions(null, outputFile, false, true, verbose, false);
            }
            if (projectDir == null) {
                throw new IllegalArgumentException("Missing projectDir");
            }
            return new CliOptions(projectDir, outputFile, noCache, false, verbose, false);
        }
    }
}
