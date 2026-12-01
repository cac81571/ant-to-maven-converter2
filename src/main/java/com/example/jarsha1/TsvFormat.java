package com.example.jarsha1;

/** Shared TSV column layout for CLI output and on-disk cache. */
public final class TsvFormat {
    public static final String HEADER =
            "jarName\tjarDirPath\tsha1\tsha1Hit\tgroupId\tartifactId\tversion\treleaseDate\t"
                    + "majorLatestVersion\tmajorLatestReleaseDate\tallLatestVersion\tallLatestReleaseDate\tstatus";

    /**
     * Cache omits {@code jarDirPath} (path is project-specific) and adds {@code ts}.
     * <pre>
     * jarName sha1 sha1Hit groupId artifactId version releaseDate
     * majorLatestVersion majorLatestReleaseDate allLatestVersion allLatestReleaseDate status ts
     * </pre>
     */
    public static final String CACHE_HEADER =
            "jarName\tsha1\tsha1Hit\tgroupId\tartifactId\tversion\treleaseDate\t"
                    + "majorLatestVersion\tmajorLatestReleaseDate\tallLatestVersion\tallLatestReleaseDate\tstatus\tts";

    public static final int OUTPUT_COLUMNS = 13;
    public static final int CACHE_COLUMNS = 13;

    private TsvFormat() {
    }
}
