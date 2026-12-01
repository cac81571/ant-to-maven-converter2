package com.example.jarsha1.model;

public final class LookupResult {
    public enum Status {
        FOUND, NOT_FOUND, ERROR
    }

    private final String jarName;
    private final String jarDirPath;
    private final String sha1;
    private final String sha1Hit;
    private final String groupId;
    private final String artifactId;
    private final String version;
    private final String releaseDate;
    private final String majorLatestVersion;
    private final String majorLatestReleaseDate;
    private final String allLatestVersion;
    private final String allLatestReleaseDate;
    private final Status status;
    private final String errorMessage;

    private LookupResult(String jarName, String jarDirPath, String sha1, String sha1Hit,
                         String groupId, String artifactId,
                         String version, String releaseDate, String majorLatestVersion, String majorLatestReleaseDate,
                         String allLatestVersion, String allLatestReleaseDate,
                         Status status, String errorMessage) {
        this.jarName = jarName;
        this.jarDirPath = jarDirPath;
        this.sha1 = sha1;
        this.sha1Hit = sha1Hit;
        this.groupId = groupId;
        this.artifactId = artifactId;
        this.version = version;
        this.releaseDate = releaseDate;
        this.majorLatestVersion = majorLatestVersion;
        this.majorLatestReleaseDate = majorLatestReleaseDate;
        this.allLatestVersion = allLatestVersion;
        this.allLatestReleaseDate = allLatestReleaseDate;
        this.status = status;
        this.errorMessage = errorMessage;
    }

    public static LookupResult found(String jarName, String jarDirPath, String sha1, String groupId, String artifactId,
                                     String version, String releaseDate,
                                     String majorLatestVersion, String majorLatestReleaseDate,
                                     String allLatestVersion, String allLatestReleaseDate) {
        return found(jarName, jarDirPath, sha1, true, groupId, artifactId, version, releaseDate,
                majorLatestVersion, majorLatestReleaseDate, allLatestVersion, allLatestReleaseDate);
    }

    /** Manual GAV from override_jar.tsv — status FOUND but sha1Hit stays MISS. */
    public static LookupResult foundOverride(String jarName, String jarDirPath, String sha1,
                                             String groupId, String artifactId, String version, String releaseDate,
                                             String majorLatestVersion, String majorLatestReleaseDate,
                                             String allLatestVersion, String allLatestReleaseDate) {
        return found(jarName, jarDirPath, sha1, false, groupId, artifactId, version, releaseDate,
                majorLatestVersion, majorLatestReleaseDate, allLatestVersion, allLatestReleaseDate);
    }

    private static LookupResult found(String jarName, String jarDirPath, String sha1, boolean sha1Matched,
                                      String groupId, String artifactId, String version, String releaseDate,
                                      String majorLatestVersion, String majorLatestReleaseDate,
                                      String allLatestVersion, String allLatestReleaseDate) {
        return new LookupResult(jarName, jarDirPath, sha1, sha1Matched ? "HIT" : "MISS",
                groupId, artifactId, version, releaseDate,
                majorLatestVersion, majorLatestReleaseDate, allLatestVersion, allLatestReleaseDate,
                Status.FOUND, null);
    }

    public static LookupResult notFound(String jarName, String jarDirPath, String sha1) {
        return new LookupResult(jarName, jarDirPath, sha1, "MISS", "", "", "", "", "", "", "", "",
                Status.NOT_FOUND, null);
    }

    public static LookupResult error(String jarName, String jarDirPath, String sha1, String message) {
        return new LookupResult(jarName, jarDirPath, sha1 == null ? "" : sha1, "MISS",
                "", "", "", "", "", "", "", "", Status.ERROR, message);
    }

    public String getJarName() {
        return jarName;
    }

    public String getJarDirPath() {
        return jarDirPath;
    }

    public String getSha1() {
        return sha1;
    }

    /** {@code HIT} when Maven Central matched the SHA-1, otherwise {@code MISS}. */
    public String getSha1Hit() {
        return sha1Hit;
    }

    public String getGroupId() {
        return groupId;
    }

    public String getArtifactId() {
        return artifactId;
    }

    public String getVersion() {
        return version;
    }

    public String getReleaseDate() {
        return releaseDate;
    }

    public String getMajorLatestVersion() {
        return majorLatestVersion;
    }

    public String getMajorLatestReleaseDate() {
        return majorLatestReleaseDate;
    }

    public String getAllLatestVersion() {
        return allLatestVersion;
    }

    public String getAllLatestReleaseDate() {
        return allLatestReleaseDate;
    }

    public Status getStatus() {
        return status;
    }

    public String getErrorMessage() {
        return errorMessage;
    }
}
