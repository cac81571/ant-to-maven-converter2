package com.example.jarsha1;

/** Shared TSV column layout for CLI output and on-disk caches. */
public final class TsvFormat {
    public static final String HEADER =
            "jarName\tjarDirPath\tsha1\tsha1Hit\tgroupId\tartifactId\tversion\treleaseDate\t"
                    + "majorLatestVersion\tmajorLatestReleaseDate\tallLatestVersion\tallLatestReleaseDate\tstatus";

    /** SHA-1 keyed jar cache (no jarDirPath). */
    public static final String JAR_CACHE_HEADER =
            "sha1\tsha1Hit\tjarName\tgroupId\tartifactId\tversion\treleaseDate\tstatus";

    /** groupId+artifactId keyed version cache. */
    public static final String VERSION_CACHE_HEADER =
            "groupId\tartifactId\tmajor\tmajorLatestVersion\tmajorLatestReleaseDate\t"
                    + "allLatestVersion\tallLatestReleaseDate";

    /** Hand-edited GAV for internal / SHA-1-miss JARs (key=jarName). */
    public static final String OVERRIDE_JAR_HEADER =
            "jarName\tgroupId\tartifactId\tversion\treleaseDate";

    /**
     * Hand-edited pin by groupId+artifactId.
     * {@code adoptedVersion} / {@code adoptedReleaseDate} are reserved for future use.
     */
    public static final String PIN_VERSION_HEADER =
            "groupId,artifactId,major,adoptedVersion,adoptedReleaseDate";

    public static final int OUTPUT_COLUMNS = 13;
    public static final int JAR_CACHE_COLUMNS = 8;
    public static final int VERSION_CACHE_COLUMNS = 7;
    public static final int OVERRIDE_JAR_COLUMNS = 5;
    public static final int PIN_VERSION_COLUMNS = 5;

    private TsvFormat() {
    }
}
