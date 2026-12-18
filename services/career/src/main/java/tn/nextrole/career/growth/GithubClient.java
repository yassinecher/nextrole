package tn.nextrole.career.growth;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tn.nextrole.platform.web.ApiException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * GitHub's official REST API (api.github.com), read-only and for public data only: never a clone, never
 * an HTML page. One request per second at most for the whole service, answers kept in memory for half
 * an hour, and no call at all while GitHub says to wait (403 or 429 with x-ratelimit-remaining 0,
 * retry-after or x-ratelimit-reset: docs.github.com, « Rate limits for the REST API », read 2026-12-02).
 * <p>
 * Without credentials GitHub allows 60 requests an hour per IP. With the client id and secret of the
 * GitHub OAuth app already used for sign-in (GITHUB_CLIENT_ID, GITHUB_CLIENT_SECRET, sent as HTTP Basic,
 * as GitHub documents for an OAuth app reading public data) or a token (GITHUB_TOKEN), 5 000 an hour.
 * These values live in .env only.
 * <p>
 * The text of a few files of code (a deep read, 2026-12-15) comes from GitHub's own file host, raw.githubusercontent.com: plain
 * files of a public repository, outside the API's hourly limit, ten at most per read.
 */
@Component
public class GithubClient {

    /** GitHub asks to wait: nothing is sent before {@code until}. */
    public static class Busy extends RuntimeException {
        final Instant until;

        Busy(Instant until) {
            super("GitHub rate limit until " + until);
            this.until = until;
        }
    }

    /** One answer: its status (404 for missing, empty or blocked), body and the pagination link. */
    record Answer(int status, byte[] body, String link) {
        boolean found() {
            return status < 300 && body != null;
        }

        String text() {
            return body == null ? "" : new String(body, StandardCharsets.UTF_8);
        }
    }

    static final String JSON_TYPE = "application/vnd.github+json";
    static final String RAW_TYPE = "application/vnd.github.raw+json";
    static final String API_VERSION = "2022-11-28";
    static final int MAX_BODY = 512 * 1024;
    static final Duration CACHE = Duration.ofMinutes(30);
    private static final Logger log = LoggerFactory.getLogger(GithubClient.class);
    private static final Pattern LAST = Pattern.compile("<([^>]+)>;\\s*rel=\"last\"");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private record Cached(Instant at, Answer answer) {
    }

    private final RestClient http;
    private final String base;
    private final String rawBase;
    private final String authorization;
    private final long minIntervalMs;
    private final Map<String, Cached> cache = new LinkedHashMap<>(256, 0.75f, true);
    private long nextAt;
    private volatile Instant blockedUntil = Instant.EPOCH;

    GithubClient(@Value("${career.github.api-url:https://api.github.com}") String base,
                 @Value("${GITHUB_CLIENT_ID:}") String clientId,
                 @Value("${GITHUB_CLIENT_SECRET:}") String clientSecret,
                 @Value("${GITHUB_TOKEN:}") String token,
                 @Value("${career.github.min-interval-ms:1000}") long minIntervalMs,
                 @Value("${career.github.raw-url:https://raw.githubusercontent.com}") String rawBase) {
        this.base = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        this.rawBase = rawBase.endsWith("/") ? rawBase.substring(0, rawBase.length() - 1) : rawBase;
        this.http = RestClient.builder()
                .requestFactory(new org.springframework.http.client.SimpleClientHttpRequestFactory() {
                    {
                        setConnectTimeout((int) Duration.ofSeconds(5).toMillis());
                        setReadTimeout((int) Duration.ofSeconds(15).toMillis());
                    }
                })
                .build();
        if (!clientId.isBlank() && !clientSecret.isBlank()) {
            this.authorization = "Basic " + Base64.getEncoder().encodeToString((clientId + ":" + clientSecret)
                    .getBytes(StandardCharsets.UTF_8));
        } else if (!token.isBlank()) {
            this.authorization = "Bearer " + token;
        } else {
            this.authorization = null;
        }
        this.minIntervalMs = Math.max(0, minIntervalMs);
    }

    /** What the pages say about the limit: with or without the app's credentials. */
    String mode() {
        return authorization == null ? "anonymous" : "app";
    }

    JsonNode json(String path) {
        Answer a = get(path, JSON_TYPE);
        return a.found() ? JSON.readTree(a.body()) : null;
    }

    /** A raw file or README (application/vnd.github.raw+json), or null. */
    String raw(String path) {
        Answer a = get(path, RAW_TYPE);
        return a.found() ? a.text() : null;
    }

    private static final Pattern PART = Pattern.compile("[A-Za-z0-9._-]{1,100}");

    /**
     * The text of one file of a public repository, from GitHub's file host, or null. Never through the API: the hourly limit stays
     * for the pages that need it. Kept in memory like the API's answers.
     */
    String code(String owner, String repo, String branch, String file) {
        if (!PART.matcher(owner).matches() || !PART.matcher(repo).matches() || !branch.matches("[A-Za-z0-9._/-]{1,100}") || branch.contains("..")
                || file.contains("..") || file.startsWith("/")) {
            return null;
        }
        String url = rawBase + "/" + owner + "/" + repo + "/" + org.springframework.web.util.UriUtils.encodePath(branch + "/" + file, StandardCharsets.UTF_8);
        String key = "raw " + url;
        synchronized (cache) {
            Cached c = cache.get(key);
            if (c != null && c.at().plus(CACHE).isAfter(Instant.now())) {
                return c.answer().found() ? c.answer().text() : null;
            }
        }
        long started = System.currentTimeMillis();
        Answer answer;
        try {
            answer = http.get().uri(URI.create(url)).header(HttpHeaders.USER_AGENT, "nextrole")
                    .exchange((req, res) -> res.getStatusCode().value() < 300 ? new Answer(res.getStatusCode().value(), read(res.getBody()), null)
                            : new Answer(404, null, null));
        } catch (ResourceAccessException e) {
            count(false, "network", started);
            return null;
        }
        count(answer.found(), answer.found() ? null : "http_404", started);
        synchronized (cache) {
            cache.put(key, new Cached(Instant.now(), answer));
        }
        return answer.found() ? answer.text() : null;
    }

    /** The URL of the last page, from the Link header (GitHub's pagination), or null. */
    static String lastPage(String link) {
        Matcher m = LAST.matcher(link == null ? "" : link);
        return m.find() ? m.group(1) : null;
    }

    Answer get(String pathOrUrl, String accept) {
        String url = pathOrUrl.startsWith("http") ? pathOrUrl : base + pathOrUrl;
        if (!url.startsWith(base + "/")) {
            throw new IllegalArgumentException("Only " + base);
        }
        String key = accept + " " + url;
        synchronized (cache) {
            Cached c = cache.get(key);
            if (c != null && c.at().plus(CACHE).isAfter(Instant.now())) {
                return c.answer();
            }
        }
        Answer answer = send(url, accept);
        synchronized (cache) {
            cache.put(key, new Cached(Instant.now(), answer));
            if (cache.size() > 3000) {
                var it = cache.keySet().iterator();
                for (int i = 0; i < 500 && it.hasNext(); i++) {
                    it.next();
                    it.remove();
                }
            }
        }
        return answer;
    }

    /** §8: each request to GitHub is counted in Admin › Consommation (free, limited per hour). */
    private tn.nextrole.career.clients.UsageClient usage;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void usage(tn.nextrole.career.clients.UsageClient usage) {
        this.usage = usage;
    }

    private Answer send(String url, String accept) {
        if (blockedUntil.isAfter(Instant.now())) {
            throw new Busy(blockedUntil);
        }
        throttle();
        long started = System.currentTimeMillis();
        try {
            Answer answer = exchange(url, accept);
            count(answer.status() < 400, answer.status() < 400 ? null : "http_" + answer.status(), started);
            return answer;
        } catch (Busy e) {
            count(false, "rate_limited", started);
            throw e;
        } catch (ApiException e) {
            count(false, "network", started);
            throw e;
        }
    }

    private void count(boolean ok, String error, long started) {
        if (usage != null) {
            usage.record("github.read", "GitHub", "REST API", ok, error, java.math.BigDecimal.ONE, "request", null,
                    System.currentTimeMillis() - started);
        }
    }

    private Answer exchange(String url, String accept) {
        try {
            RestClient.RequestHeadersSpec<?> request = http.get().uri(URI.create(url))
                    .header(HttpHeaders.ACCEPT, accept)
                    .header(HttpHeaders.USER_AGENT, "nextrole")
                    .header("X-GitHub-Api-Version", API_VERSION);
            if (authorization != null) {
                request = request.header(HttpHeaders.AUTHORIZATION, authorization);
            }
            return request.exchange((req, res) -> {
                int status = res.getStatusCode().value();
                HttpHeaders h = res.getHeaders();
                if (status == 403 || status == 429) {
                    Instant until = waitUntil(h, status);
                    if (until != null) {
                        blockedUntil = until;
                        log.warn("GitHub asks to wait until {}", until);
                        throw new Busy(until);
                    }
                    return new Answer(404, null, null);
                }
                if (status >= 400) {
                    return new Answer(404, null, null);
                }
                return new Answer(status, read(res.getBody()), h.getFirst(HttpHeaders.LINK));
            });
        } catch (ResourceAccessException e) {
            throw ApiException.unavailable("github_unavailable", "GitHub ne répond pas pour le moment. Réessayez plus tard.");
        }
    }

    /** When GitHub's limit ends, or null for a 403 that is not about the limit (a blocked repository). */
    static Instant waitUntil(HttpHeaders h, int status) {
        Instant now = Instant.now();
        String retry = h.getFirst("retry-after");
        if (retry != null && retry.matches("\\d{1,6}")) {
            return now.plusSeconds(Long.parseLong(retry));
        }
        String remaining = h.getFirst("x-ratelimit-remaining");
        String reset = h.getFirst("x-ratelimit-reset");
        if ("0".equals(remaining) && reset != null && reset.matches("\\d{1,12}")) {
            return Instant.ofEpochSecond(Long.parseLong(reset)).plusSeconds(1);
        }
        return status == 429 || "0".equals(remaining) ? now.plusSeconds(60) : null;
    }

    private static byte[] read(InputStream in) throws IOException {
        return in.readNBytes(MAX_BODY);
    }

    /** One request per {@code minIntervalMs} for the whole service. */
    private void throttle() {
        long wait;
        synchronized (this) {
            long now = System.currentTimeMillis();
            long at = Math.max(now, nextAt);
            nextAt = at + minIntervalMs;
            wait = at - now;
        }
        if (wait > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw ApiException.unavailable("github_unavailable", "Lecture GitHub interrompue.");
            }
        }
    }
}
