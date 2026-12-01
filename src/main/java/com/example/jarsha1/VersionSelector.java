package com.example.jarsha1;

import org.apache.maven.artifact.versioning.ComparableVersion;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class VersionSelector {
    private static final Pattern MAJOR_PATTERN = Pattern.compile("[^\\d]*(\\d+)");
    private static final List<String> DEFAULT_PRE_RELEASE_PATTERNS = List.of(
            "alpha", "beta", "-rc", ".rc", "snapshot", "milestone", "preview"
    );

    private VersionSelector() {
    }

    public static Integer getMajorVersion(String version) {
        if (version == null || version.isBlank()) {
            return null;
        }
        Matcher m = MAJOR_PATTERN.matcher(version.trim());
        if (!m.find()) {
            return null;
        }
        return Integer.parseInt(m.group(1));
    }

    public static boolean isPreReleaseVersion(String version) {
        if (version == null || version.isBlank()) {
            return false;
        }
        String v = version.trim().toLowerCase(Locale.ROOT);
        for (String pattern : DEFAULT_PRE_RELEASE_PATTERNS) {
            if (v.contains(pattern)) {
                return true;
            }
        }
        return false;
    }

    /** Latest stable version across all majors. */
    public static String selectLatestStable(List<String> versions) {
        return selectMaxStable(versions, null);
    }

    /**
     * Among versions, keep same major as currentVersion (if parseable) and stable builds, then pick max.
     */
    public static String selectLatestStableSameMajor(List<String> versions, String currentVersion) {
        return selectLatestStableSameMajor(versions, getMajorVersion(currentVersion));
    }

    /** Among versions, keep the given major (if non-null) and stable builds, then pick max. */
    public static String selectLatestStableSameMajor(List<String> versions, Integer major) {
        return selectMaxStable(versions, major);
    }

    private static String selectMaxStable(List<String> versions, Integer majorFilter) {
        if (versions == null || versions.isEmpty()) {
            return null;
        }
        List<String> candidates = new ArrayList<>();
        for (String version : versions) {
            if (version == null || version.isBlank()) {
                continue;
            }
            String trimmed = version.trim();
            if (isPreReleaseVersion(trimmed)) {
                continue;
            }
            if (majorFilter != null) {
                Integer vMajor = getMajorVersion(trimmed);
                if (vMajor == null || !vMajor.equals(majorFilter)) {
                    continue;
                }
            }
            candidates.add(trimmed);
        }
        if (candidates.isEmpty()) {
            return null;
        }
        ComparableVersion max = null;
        String maxVer = null;
        for (String candidate : candidates) {
            ComparableVersion cv = new ComparableVersion(candidate);
            if (max == null || cv.compareTo(max) > 0) {
                max = cv;
                maxVer = candidate;
            }
        }
        return maxVer;
    }
}
