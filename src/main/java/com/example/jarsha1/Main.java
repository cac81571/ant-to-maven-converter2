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
        ConfigFiles config = new ConfigFiles();

        if (options.dumpCache) {
            try (TsvWriter writer = new TsvWriter(options.outputFile)) {
                writer.writeAll(cache.listAll());
            } catch (IOException e) {
                System.err.println("Failed to write TSV: " + e.getMessage());
                return 1;
            }
            if (options.verbose) {
                System.err.println("Dumped cache from:");
                System.err.println("  " + cache.getJarCacheFile());
                System.err.println("  " + cache.getVersionCacheFile());
            }
            return 0;
        }

        Path projectDir = options.projectDir.toAbsolutePath().normalize();
        if (!Files.isDirectory(projectDir)) {
            System.err.println("Not a directory: " + projectDir);
            return 2;
        }

        if (options.verbose) {
            System.err.println("Scanning " + projectDir);
            System.err.println("exclude_dirs: " + config.getExcludeDirsFile()
                    + (config.getExcludeDirs().isEmpty() ? " (none)" : " " + config.getExcludeDirs()));
        }

        List<Path> jars;
        try {
            jars = JarScanner.findJars(projectDir, config.getExcludeDirs(),
                    options.verbose ? System.err : null);
        } catch (IOException e) {
            System.err.println("Failed to scan JARs: " + e.getMessage());
            return 1;
        }

        if (options.verbose) {
            System.err.println("Found " + jars.size() + " JAR(s) under " + projectDir);
            System.err.println("override_jar: " + config.getOverrideJarFile());
            System.err.println("pin_version:  " + config.getPinVersionFile());
        }

        MavenCentralClient client = new MavenCentralClient();
        List<LookupResult> results = new ArrayList<>(jars.size());

        int index = 0;
        for (Path jar : jars) {
            index++;
            if (options.verbose) {
                System.err.printf("[%d/%d] %s%n", index, jars.size(), jar);
            }
            results.add(lookup(projectDir, jar, cache, config, client, options.verbose));
        }

        try (TsvWriter writer = new TsvWriter(options.outputFile)) {
            writer.writeAll(results);
        } catch (IOException e) {
            System.err.println("Failed to write TSV: " + e.getMessage());
            return 1;
        }
        return 0;
    }

    private LookupResult lookup(Path projectDir, Path jar, ResultCache cache, ConfigFiles config,
                                MavenCentralClient client, boolean verbose) {
        String jarName = jar.getFileName().toString();
        String jarDirPath = jarDirPath(projectDir, jar);

        String sha1;
        try {
            sha1 = Sha1Calculator.sha1(jar);
        } catch (IOException e) {
            return LookupResult.error(jarName, jarDirPath, "", e.getMessage());
        }

        try {
            ResultCache.JarHit cachedJar = cache.lookupJar(sha1);

            String groupId;
            String artifactId;
            String version;
            String releaseDate;
            boolean fromOverride = false;

            if (cachedJar != null && cachedJar.isFound()) {
                groupId = cachedJar.groupId();
                artifactId = cachedJar.artifactId();
                version = cachedJar.version();
                releaseDate = cachedJar.releaseDate();
                if (verbose) {
                    System.err.println("  cache_jar: " + groupId + ":" + artifactId + ":" + version);
                }
            } else {
                boolean cacheNotFound = cachedJar != null && cachedJar.status() == LookupResult.Status.NOT_FOUND;
                if (cacheNotFound && verbose) {
                    System.err.println("  cache_jar: NOT_FOUND");
                }

                MavenCentralClient.Sha1Hit hit = null;
                if (!cacheNotFound) {
                    hit = client.searchBySha1(sha1);
                }

                if (hit != null) {
                    groupId = hit.groupId();
                    artifactId = hit.artifactId();
                    version = hit.version();
                    releaseDate = hit.releaseDate();
                    if (verbose) {
                        System.err.println("  FOUND " + groupId + ":" + artifactId + ":" + version);
                    }
                    cache.storeJar(LookupResult.found(
                            jarName, jarDirPath, sha1, groupId, artifactId, version,
                            nullToEmpty(releaseDate), "", "", "", ""));
                } else {
                    ConfigFiles.OverrideJar override = config.lookupOverride(jarName);
                    if (override != null) {
                        groupId = override.groupId();
                        artifactId = override.artifactId();
                        version = override.version();
                        releaseDate = override.releaseDate();
                        fromOverride = true;
                        if (verbose) {
                            System.err.println("  override_jar: " + groupId + ":" + artifactId + ":" + version);
                        }
                    } else {
                        if (verbose) {
                            System.err.println("  NOT_FOUND");
                        }
                        LookupResult result = LookupResult.notFound(jarName, jarDirPath, sha1);
                        cache.storeJar(result);
                        return result;
                    }
                }
            }

            ConfigFiles.PinVersion pin = config.lookupPin(groupId, artifactId);
            Integer derivedMajor = VersionSelector.getMajorVersion(version);
            Integer major = (pin != null && pin.major() != null) ? pin.major() : derivedMajor;
            if (verbose && pin != null && pin.major() != null) {
                System.err.println("  pin_version: major=" + pin.major()
                        + " (derived=" + derivedMajor + ")");
            }

            ResultCache.VersionHit cachedVer = cache.lookupVersion(groupId, artifactId);
            MavenCentralClient.LatestPair latest;
            if (cachedVer != null && cachedVer.hasLatest() && cachedVer.matchesMajor(major)) {
                if (verbose) {
                    System.err.println("  cache_version: majorLatest=" + cachedVer.majorLatestVersion()
                            + " allLatest=" + cachedVer.allLatestVersion());
                }
                latest = new MavenCentralClient.LatestPair(
                        new MavenCentralClient.LatestInfo(
                                cachedVer.majorLatestVersion(), cachedVer.majorLatestReleaseDate()),
                        new MavenCentralClient.LatestInfo(
                                cachedVer.allLatestVersion(), cachedVer.allLatestReleaseDate()));
            } else {
                latest = fetchLatest(client, groupId, artifactId, version, releaseDate, major, verbose, fromOverride);
                MavenCentralClient.LatestInfo same = latest == null ? null : latest.sameMajor();
                MavenCentralClient.LatestInfo absolute = latest == null ? null : latest.absolute();
                cache.storeVersion(
                        groupId,
                        artifactId,
                        major,
                        same == null ? null : same.version(),
                        same == null ? null : same.releaseDate(),
                        absolute == null ? null : absolute.version(),
                        absolute == null ? null : absolute.releaseDate());
            }

            LookupResult result = toFound(jarName, jarDirPath, sha1, groupId, artifactId, version, releaseDate,
                    latest, fromOverride);
            if (!fromOverride) {
                cache.storeJar(result);
            }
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
                                        MavenCentralClient.LatestPair latest, boolean fromOverride) {
        MavenCentralClient.LatestInfo same = latest == null ? null : latest.sameMajor();
        MavenCentralClient.LatestInfo absolute = latest == null ? null : latest.absolute();
        String majorLatestVersion = same == null ? "" : nullToEmpty(same.version());
        String majorLatestReleaseDate = same == null ? "" : nullToEmpty(same.releaseDate());
        String allLatestVersion = absolute == null ? "" : nullToEmpty(absolute.version());
        String allLatestReleaseDate = absolute == null ? "" : nullToEmpty(absolute.releaseDate());
        if (fromOverride) {
            return LookupResult.foundOverride(
                    jarName, jarDirPath, sha1, groupId, artifactId, version, nullToEmpty(releaseDate),
                    majorLatestVersion, majorLatestReleaseDate, allLatestVersion, allLatestReleaseDate);
        }
        return LookupResult.found(
                jarName, jarDirPath, sha1, groupId, artifactId, version, nullToEmpty(releaseDate),
                majorLatestVersion, majorLatestReleaseDate, allLatestVersion, allLatestReleaseDate);
    }

    private MavenCentralClient.LatestPair fetchLatest(MavenCentralClient client,
                                                      String groupId, String artifactId, String version,
                                                      String currentReleaseDate, Integer majorFilter,
                                                      boolean verbose, boolean softFail)
            throws IOException, InterruptedException {
        try {
            MavenCentralClient.LatestPair pair = client.findLatestPair(groupId, artifactId, version, majorFilter);
            MavenCentralClient.LatestInfo same = fillDateIfNeeded(pair.sameMajor(), version, currentReleaseDate);
            MavenCentralClient.LatestInfo absolute = fillDateIfNeeded(pair.absolute(), version, currentReleaseDate);
            if (verbose) {
                System.err.println("  majorLatest=" + (same == null ? null : same.version())
                        + " date=" + (same == null ? null : same.releaseDate()));
                System.err.println("  allLatest=" + (absolute == null ? null : absolute.version())
                        + " date=" + (absolute == null ? null : absolute.releaseDate()));
            }
            return new MavenCentralClient.LatestPair(same, absolute);
        } catch (IOException e) {
            if (!softFail) {
                throw e;
            }
            if (verbose) {
                System.err.println("  latest skipped: " + e.getMessage());
            }
            return new MavenCentralClient.LatestPair(null, null);
        }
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
        out.println("  java -jar dist/jar-sha1-maven-tsv-1.0.0.jar <projectDir> [-o out.tsv] [--no-cache] [-v]");
        out.println("  java -jar dist/jar-sha1-maven-tsv-1.0.0.jar --dump-cache [-o out.tsv]");
        out.println();
        out.println("  projectDir     Directory to scan recursively for .jar files");
        out.println("  -o FILE        Write TSV to FILE (default: stdout)");
        out.println("  --no-cache     Disable reading/writing the cache");
        out.println("  --dump-cache   Write cached rows as TSV (same columns as scan output, no projectDir)");
        out.println("  -v             Verbose progress on stderr");
        out.println("  -h, --help     Show this help");
        out.println();
        out.println("Files next to the executable JAR (dist/ when using java -jar):");
        out.println("  cache_jar.tsv      key=sha1");
        out.println("  cache_version.tsv  key=groupId+artifactId");
        out.println("  override_jar.tsv   key=jarName (manual GAV for internal / SHA-1 miss)");
        out.println("  pin_version.csv    key=groupId+artifactId (major pin; adopted* reserved)");
        out.println("  exclude_dirs.txt   directories to skip while scanning for JARs");
        out.println("IDE runs fall back to ~/.jar-sha1-maven-tsv/cache/.");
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
