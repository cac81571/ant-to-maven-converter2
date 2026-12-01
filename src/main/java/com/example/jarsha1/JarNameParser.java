package com.example.jarsha1;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parse {@code artifactId-version.jar} style file names. */
public final class JarNameParser {
    private static final Pattern ARTIFACT_VERSION =
            Pattern.compile("^(.+)-(\\d.*)$");

    private JarNameParser() {
    }

    public record Parsed(String artifactId, String version) {
    }

    /**
     * @param jarName file name or path; basename is used
     * @return parsed artifactId + version, or {@code null} if not parseable
     */
    public static Parsed parse(String jarName) {
        if (jarName == null || jarName.isBlank()) {
            return null;
        }
        String name = jarName.trim().replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        String lower = name.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".jar")) {
            return null;
        }
        String base = name.substring(0, name.length() - 4);
        Matcher m = ARTIFACT_VERSION.matcher(base);
        if (!m.matches()) {
            return null;
        }
        String artifactId = m.group(1);
        String version = m.group(2);
        if (artifactId.isBlank() || version.isBlank()) {
            return null;
        }
        return new Parsed(artifactId, version);
    }
}
