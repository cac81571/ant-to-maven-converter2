import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tiny local server: static files + Maven Central proxy (avoids browser CORS).
 *
 *   javac ProxyServer.java
 *   java ProxyServer [port]
 *
 * Then open http://127.0.0.1:8765/
 */
public class ProxyServer {
    private static final String REPO = "https://repo1.maven.org/maven2";
    private static final String SEARCH = "https://search.maven.org/solrsearch/select";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);
    private static final Pattern VERSION_TAG = Pattern.compile("<version>([^<]+)</version>");
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8765;
        Path root = Path.of("").toAbsolutePath();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);

        server.createContext("/", exchange -> {
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                send(exchange, 405, "text/plain; charset=utf-8", "Method Not Allowed");
                return;
            }
            String path = exchange.getRequestURI().getPath();
            if (path.equals("/")) {
                path = "/index.html";
            }
            if (path.contains("..")) {
                send(exchange, 400, "text/plain; charset=utf-8", "Bad path");
                return;
            }
            Path file = root.resolve(path.substring(1)).normalize();
            if (!file.startsWith(root) || !Files.isRegularFile(file)) {
                send(exchange, 404, "text/plain; charset=utf-8", "Not Found");
                return;
            }
            byte[] bytes = Files.readAllBytes(file);
            send(exchange, 200, contentType(file.getFileName().toString()), bytes);
        });

        server.createContext("/api/versions", exchange -> {
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                send(exchange, 405, "application/json; charset=utf-8", "{\"error\":\"Method Not Allowed\"}");
                return;
            }
            try {
                Map<String, String> q = query(exchange.getRequestURI());
                String g = q.getOrDefault("g", "").trim();
                String a = q.getOrDefault("a", "").trim();
                if (g.isEmpty() || a.isEmpty()) {
                    send(exchange, 400, "application/json; charset=utf-8",
                            "{\"error\":\"g and a query params are required\"}");
                    return;
                }
                String json = buildVersionsJson(g, a);
                send(exchange, 200, "application/json; charset=utf-8", json);
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                send(exchange, 502, "application/json; charset=utf-8",
                        "{\"error\":" + jsonString(msg) + "}");
            }
        });

        server.createContext("/api/suggest", exchange -> {
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                send(exchange, 405, "application/json; charset=utf-8", "{\"error\":\"Method Not Allowed\"}");
                return;
            }
            try {
                Map<String, String> q = query(exchange.getRequestURI());
                String raw = q.getOrDefault("q", "").trim();
                if (raw.isEmpty()) {
                    send(exchange, 200, "application/json; charset=utf-8",
                            "{\"mode\":\"none\",\"candidates\":[]}");
                    return;
                }
                send(exchange, 200, "application/json; charset=utf-8", buildSuggestJson(raw));
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                send(exchange, 502, "application/json; charset=utf-8",
                        "{\"error\":" + jsonString(msg) + "}");
            }
        });

        server.start();
        System.out.println("Maven Version Browser");
        System.out.println("  http://127.0.0.1:" + port + "/");
        System.out.println("  serving " + root);
        System.out.println("  Ctrl+C to stop");
    }

    /**
     * Suggest groupId:artifactId candidates.
     * <ul>
     *   <li>{@code gson} → artifactId search (and groupId if few hits)</li>
     *   <li>{@code com.google.code.gson} → groupId search</li>
     *   <li>{@code com.google.code.gson:} → groupId only</li>
     *   <li>{@code :gson} → artifactId only</li>
     * </ul>
     */
    private static String buildSuggestJson(String raw) throws IOException, InterruptedException {
        String groupId = "";
        String artifactId = "";
        String mode;
        int colon = raw.indexOf(':');
        if (colon >= 0) {
            groupId = raw.substring(0, colon).trim();
            artifactId = raw.substring(colon + 1).trim();
            if (!groupId.isEmpty() && artifactId.isEmpty()) {
                mode = "group";
            } else if (groupId.isEmpty() && !artifactId.isEmpty()) {
                mode = "artifact";
            } else if (!groupId.isEmpty()) {
                mode = "both"; // refine within group by artifact prefix client-side; search by group
            } else {
                mode = "none";
            }
        } else if (raw.contains(".")) {
            // dotted token is usually a groupId
            groupId = raw;
            mode = "group";
        } else {
            artifactId = raw;
            mode = "artifact";
        }

        LinkedHashMap<String, SuggestHit> hits = new LinkedHashMap<>();
        if ("artifact".equals(mode)) {
            mergeSuggest(hits, searchArtifacts("a:" + artifactId));
            if (hits.size() < 5 && artifactId.length() >= 3) {
                mergeSuggest(hits, searchArtifacts("g:" + artifactId));
            }
        } else if ("group".equals(mode)) {
            mergeSuggest(hits, searchArtifacts("g:" + groupId));
        } else if ("both".equals(mode)) {
            mergeSuggest(hits, searchArtifacts("g:" + groupId));
            if (!artifactId.isEmpty()) {
                String prefix = artifactId.toLowerCase();
                hits.entrySet().removeIf(e -> !e.getValue().artifactId.toLowerCase().startsWith(prefix));
            }
        }

        StringBuilder sb = new StringBuilder(256 + hits.size() * 64);
        sb.append('{');
        sb.append("\"mode\":").append(jsonString(mode)).append(',');
        sb.append("\"query\":").append(jsonString(raw)).append(',');
        sb.append("\"candidates\":[");
        boolean first = true;
        int count = 0;
        for (SuggestHit hit : hits.values()) {
            if (count >= 30) break;
            if (!first) sb.append(',');
            first = false;
            count++;
            sb.append('{')
                    .append("\"groupId\":").append(jsonString(hit.groupId)).append(',')
                    .append("\"artifactId\":").append(jsonString(hit.artifactId)).append(',')
                    .append("\"latestVersion\":").append(jsonString(hit.latestVersion)).append(',')
                    .append("\"versionCount\":").append(hit.versionCount)
                    .append('}');
        }
        sb.append("]}");
        return sb.toString();
    }

    private static final class SuggestHit {
        final String groupId;
        final String artifactId;
        final String latestVersion;
        final int versionCount;

        SuggestHit(String groupId, String artifactId, String latestVersion, int versionCount) {
            this.groupId = groupId;
            this.artifactId = artifactId;
            this.latestVersion = latestVersion;
            this.versionCount = versionCount;
        }

        String key() {
            return groupId + ":" + artifactId;
        }
    }

    private static void mergeSuggest(Map<String, SuggestHit> into, List<SuggestHit> more) {
        for (SuggestHit hit : more) {
            into.putIfAbsent(hit.key(), hit);
        }
    }

    private static List<SuggestHit> searchArtifacts(String solrQuery) throws IOException, InterruptedException {
        String url = SEARCH + "?q=" + URLEncoder.encode(solrQuery, StandardCharsets.UTF_8)
                + "&rows=20&wt=json";
        String body = fetchText(url);
        List<SuggestHit> out = new ArrayList<>();
        int docsAt = body.indexOf("\"docs\"");
        if (docsAt < 0) {
            return out;
        }
        int arrStart = body.indexOf('[', docsAt);
        int arrEnd = findMatchingBracket(body, arrStart);
        if (arrStart < 0 || arrEnd < 0) {
            return out;
        }
        String docsBody = body.substring(arrStart + 1, arrEnd);
        int pos = 0;
        while (pos < docsBody.length()) {
            int objStart = docsBody.indexOf('{', pos);
            if (objStart < 0) break;
            int objEnd = findMatchingBrace(docsBody, objStart);
            if (objEnd < 0) break;
            String doc = docsBody.substring(objStart, objEnd + 1);
            pos = objEnd + 1;
            String g = jsonStringField(doc, "g");
            String a = jsonStringField(doc, "a");
            if (g == null || a == null) continue;
            String latest = jsonStringField(doc, "latestVersion");
            if (latest == null) latest = jsonStringField(doc, "v");
            int vc = jsonIntField(doc, "versionCount");
            out.add(new SuggestHit(g, a, latest == null ? "" : latest, vc));
        }
        return out;
    }

    private static int findMatchingBracket(String s, int openIdx) {
        if (openIdx < 0 || openIdx >= s.length() || s.charAt(openIdx) != '[') return -1;
        int depth = 0;
        for (int i = openIdx; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '[') depth++;
            else if (c == ']') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    private static int findMatchingBrace(String s, int openIdx) {
        if (openIdx < 0 || openIdx >= s.length() || s.charAt(openIdx) != '{') return -1;
        int depth = 0;
        boolean inStr = false;
        for (int i = openIdx; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' && (i == 0 || s.charAt(i - 1) != '\\')) {
                inStr = !inStr;
                continue;
            }
            if (inStr) continue;
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    private static String jsonStringField(String json, String field) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(field) + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        return m.find() ? m.group(1) : null;
    }

    private static int jsonIntField(String json, String field) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(field) + "\"\\s*:\\s*(\\d+)").matcher(json);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    private static String buildVersionsJson(String groupId, String artifactId) throws IOException, InterruptedException {
        String path = groupId.replace('.', '/') + "/" + artifactId + "/maven-metadata.xml";
        String metadataUrl = REPO + "/" + path;
        String xml = fetchText(metadataUrl);
        List<String> versions = parseVersions(xml);
        String datesQuery = "g:\"" + groupId + "\" AND a:\"" + artifactId + "\"";
        String datesUrl = SEARCH + "?q=" + URLEncoder.encode(datesQuery, StandardCharsets.UTF_8)
                + "&core=gav&rows=200&start=0&wt=json";
        Map<String, String> dates = fetchPublishedDates(groupId, artifactId);
        // Solr GAV can lag or omit versions (e.g. jaxen 2.0.1). Fill every gap from repo1 Last-Modified.
        fillMissingDatesFromRepo(groupId, artifactId, versions, dates);

        String repoDirUrl = REPO + "/" + groupId.replace('.', '/') + "/" + artifactId + "/";
        String centralUrl = "https://central.sonatype.com/artifact/" + groupId + "/" + artifactId;

        StringBuilder sb = new StringBuilder(512 + versions.size() * 24);
        sb.append('{');
        sb.append("\"groupId\":").append(jsonString(groupId)).append(',');
        sb.append("\"artifactId\":").append(jsonString(artifactId)).append(',');
        sb.append("\"hintMajorVersion\":").append(jsonString(versions.isEmpty() ? "" : versions.get(versions.size() - 1))).append(',');
        sb.append("\"sources\":{");
        sb.append("\"metadata\":").append(jsonString(metadataUrl)).append(',');
        sb.append("\"dates\":").append(jsonString(datesUrl)).append(',');
        sb.append("\"repo\":").append(jsonString(repoDirUrl)).append(',');
        sb.append("\"central\":").append(jsonString(centralUrl));
        sb.append("},");
        sb.append("\"versions\":[");
        for (int i = 0; i < versions.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(jsonString(versions.get(i)));
        }
        sb.append("],\"dates\":{");
        boolean first = true;
        for (Map.Entry<String, String> e : dates.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append(jsonString(e.getKey())).append(':').append(jsonString(e.getValue()));
        }
        sb.append("}}");
        return sb.toString();
    }

    /** Bulk published dates via Solr GAV core (one version per doc + timestamp). */
    private static Map<String, String> fetchPublishedDates(String groupId, String artifactId)
            throws IOException, InterruptedException {
        Map<String, String> dates = new LinkedHashMap<>();
        String query = "g:\"" + groupId + "\" AND a:\"" + artifactId + "\"";
        int start = 0;
        int rows = 200;
        while (true) {
            String url = SEARCH + "?q=" + URLEncoder.encode(query, StandardCharsets.UTF_8)
                    + "&core=gav&rows=" + rows + "&start=" + start + "&wt=json";
            String body = fetchText(url);
            Matcher num = Pattern.compile("\"numFound\"\\s*:\\s*(\\d+)").matcher(body);
            int numFound = num.find() ? Integer.parseInt(num.group(1)) : 0;
            Matcher doc = Pattern.compile(
                    "\"v\"\\s*:\\s*\"([^\"]+)\".*?\"timestamp\"\\s*:\\s*(\\d+)"
                            + "|\"timestamp\"\\s*:\\s*(\\d+).*?\"v\"\\s*:\\s*\"([^\"]+)\"",
                    Pattern.DOTALL).matcher(body);
            int matched = 0;
            while (doc.find()) {
                matched++;
                String v = doc.group(1) != null ? doc.group(1) : doc.group(4);
                String ts = doc.group(2) != null ? doc.group(2) : doc.group(3);
                if (v != null && ts != null) {
                    dates.put(v, DAY.format(Instant.ofEpochMilli(Long.parseLong(ts))));
                }
            }
            // Fallback line-oriented parse if regex across fields failed
            if (matched == 0) {
                Matcher vs = Pattern.compile("\"v\"\\s*:\\s*\"([^\"]+)\"").matcher(body);
                Matcher tss = Pattern.compile("\"timestamp\"\\s*:\\s*(\\d+)").matcher(body);
                List<String> vv = new ArrayList<>();
                List<Long> tt = new ArrayList<>();
                while (vs.find()) vv.add(vs.group(1));
                while (tss.find()) tt.add(Long.parseLong(tss.group(1)));
                int n = Math.min(vv.size(), tt.size());
                for (int i = 0; i < n; i++) {
                    dates.put(vv.get(i), DAY.format(Instant.ofEpochMilli(tt.get(i))));
                }
            }
            start += rows;
            if (start >= numFound || numFound == 0) {
                break;
            }
        }
        return dates;
    }

    private static List<String> parseVersions(String xml) {
        int start = xml.indexOf("<versions>");
        int end = xml.indexOf("</versions>");
        String block = (start >= 0 && end > start) ? xml.substring(start, end) : xml;
        List<String> unique = new ArrayList<>();
        Matcher m = VERSION_TAG.matcher(block);
        while (m.find()) {
            String v = m.group(1).trim();
            if (!v.isEmpty() && !unique.contains(v)) {
                unique.add(v);
            }
        }
        return unique;
    }

    private static void fillMissingDatesFromRepo(String g, String a, List<String> versions, Map<String, String> dates)
            throws InterruptedException {
        List<String> missing = new ArrayList<>();
        for (String v : versions) {
            if (!dates.containsKey(v) || dates.get(v) == null || dates.get(v).isBlank()) {
                missing.add(v);
            }
        }
        if (missing.isEmpty()) {
            return;
        }
        int threads = Math.min(8, missing.size());
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>(missing.size());
            for (String v : missing) {
                futures.add(pool.submit(() -> {
                    try {
                        String d = findReleaseDateFromRepo(g, a, v);
                        if (d != null && !d.isBlank()) {
                            synchronized (dates) {
                                dates.put(v, d);
                            }
                        }
                    } catch (Exception ignored) {
                        // leave as missing
                    }
                }));
            }
            for (Future<?> f : futures) {
                try {
                    f.get(30, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static String findReleaseDateFromRepo(String g, String a, String v) throws IOException, InterruptedException {
        String base = REPO + "/" + g.replace('.', '/') + "/" + a + "/" + v + "/" + a + "-" + v;
        String date = headLastModified(base + ".jar");
        if (date == null || date.isBlank()) {
            date = headLastModified(base + ".pom");
        }
        return date == null ? "" : date;
    }

    private static String headLastModified(String url) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .method("HEAD", HttpRequest.BodyPublishers.noBody())
                .header("User-Agent", "maven-version-browser/1.0")
                .build();
        HttpResponse<Void> res = HTTP.send(req, HttpResponse.BodyHandlers.discarding());
        if (res.statusCode() >= 400) {
            return "";
        }
        return res.headers().firstValue("Last-Modified")
                .map(ProxyServer::formatHttpDate)
                .orElse("");
    }

    private static String formatHttpDate(String lastModified) {
        try {
            Instant instant = DateTimeFormatter.RFC_1123_DATE_TIME.parse(lastModified, Instant::from);
            return DAY.format(instant);
        } catch (Exception e) {
            return "";
        }
    }

    private static String fetchText(String url) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("User-Agent", "maven-version-browser/1.0")
                .GET()
                .build();
        HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() >= 400) {
            throw new IOException("Upstream HTTP " + res.statusCode() + " for " + url);
        }
        return res.body();
    }

    private static Map<String, String> query(URI uri) {
        Map<String, String> map = new LinkedHashMap<>();
        String raw = uri.getRawQuery();
        if (raw == null || raw.isBlank()) {
            return map;
        }
        for (String part : raw.split("&")) {
            int eq = part.indexOf('=');
            if (eq < 0) {
                map.put(decode(part), "");
            } else {
                map.put(decode(part.substring(0, eq)), decode(part.substring(eq + 1)));
            }
        }
        return map;
    }

    private static String decode(String s) {
        return java.net.URLDecoder.decode(s, StandardCharsets.UTF_8);
    }

    private static String contentType(String name) {
        String lower = name.toLowerCase();
        if (lower.endsWith(".html")) return "text/html; charset=utf-8";
        if (lower.endsWith(".css")) return "text/css; charset=utf-8";
        if (lower.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        return "application/octet-stream";
    }

    private static void send(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        send(exchange, status, contentType, body.getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange exchange, int status, String contentType, byte[] body) throws IOException {
        Headers h = exchange.getResponseHeaders();
        h.set("Content-Type", contentType);
        h.set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(body);
        }
    }

    private static String jsonString(String s) {
        if (s == null) s = "";
        StringBuilder sb = new StringBuilder(s.length() + 8);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
