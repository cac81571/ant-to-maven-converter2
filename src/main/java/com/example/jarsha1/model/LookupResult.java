package com.example.jarsha1.model;

public final class LookupResult {
    public enum Status {
        FOUND, NOT_FOUND, ERROR
    }

    private final String jarName;
    private final String jarDirPath;
    private final String sha1;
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

    private LookupResult(String jarName, String jarDirPath, String sha1, String groupId, String artifactId,
                         String version, String releaseDate, String majorLatestVersion, String majorLatestReleaseDate,
                         String allLatestVersion, String allLatestReleaseDate,
                         Status status, String errorMessage) {
        this.jarName = jarName;
        this.jarDirPath = jarDirPath;
        this.sha1 = sha1;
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
        return new LookupResult(jarName, jarDirPath, sha1, groupId, artifactId, version, releaseDate,
                majorLatestVersion, majorLatestReleaseDate, allLatestVersion, allLatestReleaseDate,
                Status.FOUND, null);
    }

    public static LookupResult notFound(String jarName, String jarDirPath, String sha1) {
        return new LookupResult(jarName, jarDirPath, sha1, "", "", "", "", "", "", "", "", Status.NOT_FOUND, null);
    }

    public static LookupResult error(String jarName, String jarDirPath, String sha1, String message) {
        return new LookupResult(jarName, jarDirPath, sha1 == null ? "" : sha1, "", "", "", "", "", "", "", "",
                Status.ERROR, message);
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
        return status == Status.FOUND ? "HIT" : "MISS";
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
