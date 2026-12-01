package com.example.jarsha1;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

public final class MavenCentralClient {
    private static final String SHA1_SEARCH_API = "https://search.maven.org/solrsearch/select";
    private static final String REPO_BASE = "https://repo1.maven.org/maven2";
    private static final String USER_AGENT = "jar-sha1-maven-tsv/1.0.0";
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 20_000;
    private static final int RETRY_COUNT = 2;
    private static final int RETRY_WAIT_MS = 1_000;
    private static final int RATE_LIMIT_BACKOFF_MS = 5_000;
    private static final int MIN_INTERVAL_MS = 200;
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);

    private final HttpClient httpClient;
    private final Object rateLock = new Object();
    private long nextRequestAtMs;

    public MavenCentralClient() {
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(CONNECT_TIMEOUT_MS))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public record Sha1Hit(String groupId, String artifactId, String version, String releaseDate) {
    }

    public Sha1Hit searchBySha1(String sha1) throws IOException, InterruptedException {
        String key = Sha1Calculator.normalize(sha1);
        return searchSolr("1:\"" + key + "\"");
    }

    /** Resolve GAV by artifactId + version (first Solr hit). */
    public Sha1Hit searchByArtifactVersion(String artifactId, String version)
            throws IOException, InterruptedException {
        if (artifactId == null || version == null || artifactId.isBlank() || version.isBlank()) {
            return null;
        }
        return searchSolr("a:\"" + artifactId + "\" AND v:\"" + version + "\"");
    }

    private Sha1Hit searchSolr(String query) throws IOException, InterruptedException {
        String encoded = URLEncoder.encode(query, StandardCharsets.UTF_8);
        String url = SHA1_SEARCH_API + "?q=" + encoded + "&rows=1&wt=json";
        String body = fetchText(url);
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        JsonObject response = root.getAsJsonObject("response");
        if (response == null || response.get("numFound").getAsInt() <= 0) {
            return null;
        }
        JsonArray docs = response.getAsJsonArray("docs");
        if (docs == null || docs.isEmpty()) {
            return null;
        }
        JsonObject doc = docs.get(0).getAsJsonObject();
        String g = text(doc, "g");
        String a = text(doc, "a");
        String v = text(doc, "v");
        if (g == null || a == null || v == null) {
            return null;
        }
        String releaseDate = formatTimestamp(doc.get("timestamp"));
        return new Sha1Hit(g, a, v, releaseDate);
    }

    public record LatestInfo(String version, String releaseDate) {
    }

    public record LatestPair(LatestInfo sameMajor, LatestInfo absolute) {
    }

    public LatestInfo findLatestStableSameMajorInfo(String groupId, String artifactId, String currentVersion)
            throws IOException, InterruptedException {
        return findLatestPair(groupId, artifactId, currentVersion).sameMajor();
    }

    /** Same-major latest and absolute (any major) latest, sharing one metadata fetch. */
    public LatestPair findLatestPair(String groupId, String artifactId, String currentVersion)
            throws IOException, InterruptedException {
        return findLatestPair(groupId, artifactId, currentVersion, null);
    }

    /**
     * Same as {@link #findLatestPair(String, String, String)} but {@code majorFilter} overrides
     * the major derived from {@code currentVersion} when non-null.
     */
    public LatestPair findLatestPair(String groupId, String artifactId, String currentVersion, Integer majorFilter)
            throws IOException, InterruptedException {
        String path = groupId.replace('.', '/') + "/" + artifactId + "/maven-metadata.xml";
        String url = REPO_BASE + "/" + path;
        String xml = fetchText(url);
        List<String> versions = parseVersions(xml);
        Integer major = majorFilter != null ? majorFilter : VersionSelector.getMajorVersion(currentVersion);
        String sameMajor = VersionSelector.selectLatestStableSameMajor(versions, major);
        String absolute = VersionSelector.selectLatestStable(versions);
        LatestInfo sameInfo = toLatestInfo(groupId, artifactId, sameMajor);
        LatestInfo absoluteInfo;
        if (absolute != null && absolute.equals(sameMajor)) {
            absoluteInfo = sameInfo;
        } else {
            absoluteInfo = toLatestInfo(groupId, artifactId, absolute);
        }
        return new LatestPair(sameInfo, absoluteInfo);
    }

    private LatestInfo toLatestInfo(String groupId, String artifactId, String version)
            throws IOException, InterruptedException {
        if (version == null || version.isBlank()) {
            return null;
        }
        String releaseDate = findReleaseDate(groupId, artifactId, version);
        return new LatestInfo(version, releaseDate == null ? "" : releaseDate);
    }

    /**
     * Release date for a GAV: Solr {@code timestamp} first, then repo1 JAR {@code Last-Modified}
     * (Search index can lag behind maven-metadata).
     */
    public String findReleaseDate(String groupId, String artifactId, String version)
            throws IOException, InterruptedException {
        String fromSolr = findReleaseDateFromSolr(groupId, artifactId, version);
        if (fromSolr != null && !fromSolr.isBlank()) {
            return fromSolr;
        }
        return findReleaseDateFromRepo(groupId, artifactId, version);
    }

    private String findReleaseDateFromSolr(String groupId, String artifactId, String version)
            throws IOException, InterruptedException {
        String query = "g:\"" + groupId + "\" AND a:\"" + artifactId + "\" AND v:\"" + version + "\"";
        String encoded = URLEncoder.encode(query, StandardCharsets.UTF_8);
        String url = SHA1_SEARCH_API + "?q=" + encoded + "&rows=1&wt=json";
        String body = fetchText(url);
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        JsonObject response = root.getAsJsonObject("response");
        if (response == null || response.get("numFound").getAsInt() <= 0) {
            return "";
        }
        JsonArray docs = response.getAsJsonArray("docs");
        if (docs == null || docs.isEmpty()) {
            return "";
        }
        return formatTimestamp(docs.get(0).getAsJsonObject().get("timestamp"));
    }

    private String findReleaseDateFromRepo(String groupId, String artifactId, String version)
            throws IOException, InterruptedException {
        String path = groupId.replace('.', '/') + "/" + artifactId + "/" + version
                + "/" + artifactId + "-" + version + ".jar";
        String url = REPO_BASE + "/" + path;
        Exception lastError = null;
        int attempts = Math.max(1, RETRY_COUNT);
        for (int i = 1; i <= attempts; i++) {
            try {
                waitForSlot();
                HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofMillis(READ_TIMEOUT_MS))
                        .header("User-Agent", USER_AGENT)
                        .method("HEAD", HttpRequest.BodyPublishers.noBody())
                        .build();
                HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
                int status = response.statusCode();
                if (status == 429 || status == 503) {
                    throw new IOException("HTTP " + status);
                }
                if (status >= 400) {
                    return "";
                }
                return response.headers().firstValue("Last-Modified")
                        .map(MavenCentralClient::formatHttpDate)
                        .orElse("");
            } catch (Exception e) {
                lastError = e;
                boolean timeout = e instanceof SocketTimeoutException
                        || (e.getCause() instanceof SocketTimeoutException);
                boolean rateLimited = e.getMessage() != null
                        && (e.getMessage().contains("HTTP 429") || e.getMessage().contains("HTTP 503"));
                if ((!timeout && !rateLimited) || i >= attempts) {
                    break;
                }
                Thread.sleep(rateLimited ? RATE_LIMIT_BACKOFF_MS : RETRY_WAIT_MS);
            }
        }
        if (lastError instanceof InterruptedException ie) {
            throw ie;
        }
        return "";
    }

    private static String formatHttpDate(String lastModified) {
        try {
            Instant instant = DateTimeFormatter.RFC_1123_DATE_TIME.parse(lastModified, Instant::from);
            return DATE_FMT.format(instant);
        } catch (Exception e) {
            return "";
        }
    }

    private static List<String> parseVersions(String xml) throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setExpandEntityReferences(false);
            Document doc = factory.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            NodeList nodes = doc.getElementsByTagName("version");
            List<String> versions = new ArrayList<>();
            for (int i = 0; i < nodes.getLength(); i++) {
                Node node = nodes.item(i);
                if (node != null && node.getParentNode() != null
                        && "versions".equals(node.getParentNode().getNodeName())) {
                    String text = node.getTextContent();
                    if (text != null && !text.isBlank()) {
                        versions.add(text.trim());
                    }
                }
            }
            return versions;
        } catch (Exception e) {
            throw new IOException("Failed to parse maven-metadata.xml: " + e.getMessage(), e);
        }
    }

    private String fetchText(String url) throws IOException, InterruptedException {
        Exception lastError = null;
        int attempts = Math.max(1, RETRY_COUNT);
        for (int i = 1; i <= attempts; i++) {
            try {
                waitForSlot();
                HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofMillis(READ_TIMEOUT_MS))
                        .header("User-Agent", USER_AGENT)
                        .GET()
                        .build();
                HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
                int status = response.statusCode();
                if (status == 429 || status == 503) {
                    throw new IOException("HTTP " + status);
                }
                if (status >= 400) {
                    throw new IOException("HTTP " + status);
                }
                try (InputStream in = response.body()) {
                    return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            } catch (Exception e) {
                lastError = e;
                boolean timeout = e instanceof SocketTimeoutException
                        || (e.getCause() instanceof SocketTimeoutException);
                boolean rateLimited = e.getMessage() != null
                        && (e.getMessage().contains("HTTP 429") || e.getMessage().contains("HTTP 503"));
                if ((!timeout && !rateLimited) || i >= attempts) {
                    break;
                }
                Thread.sleep(rateLimited ? RATE_LIMIT_BACKOFF_MS : RETRY_WAIT_MS);
            }
        }
        if (lastError instanceof IOException io) {
            throw io;
        }
        if (lastError instanceof InterruptedException ie) {
            throw ie;
        }
        throw new IOException(Objects.requireNonNullElse(lastError.getMessage(), "request failed"), lastError);
    }

    private void waitForSlot() throws InterruptedException {
        synchronized (rateLock) {
            long now = System.currentTimeMillis();
            long waitMs = nextRequestAtMs - now;
            if (waitMs > 0) {
                Thread.sleep(waitMs);
            }
            nextRequestAtMs = System.currentTimeMillis() + MIN_INTERVAL_MS;
        }
    }

    private static String text(JsonObject obj, String key) {
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull()) {
            return null;
        }
        String value = el.getAsString();
        return value == null || value.isBlank() ? null : value;
    }

    private static String formatTimestamp(JsonElement timestamp) {
        if (timestamp == null || timestamp.isJsonNull()) {
            return "";
        }
        try {
            long ms = timestamp.getAsLong();
            return DATE_FMT.format(Instant.ofEpochMilli(ms));
        } catch (Exception e) {
            return "";
        }
    }
}
