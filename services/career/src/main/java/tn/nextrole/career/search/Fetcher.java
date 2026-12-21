package tn.nextrole.career.search;

import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Every automatic request of the deep search goes through here (from Job Hunter's fetcher):
 * <ul>
 * <li>never to the sites below, where automation is forbidden or could put an account at risk;</li>
 * <li>web pages only where robots.txt allows it, also for the AI bots' rules (documented public APIs
 * follow their own terms);</li>
 * <li>at most one request per second per site, with a User-Agent that says what nextrole is;</li>
 * <li>never to a private or local address, only ports 80 and 443, 5 MB at most.</li>
 * </ul>
 */
class Fetcher {

    static final String USER_AGENT = "nextrole/0.1 (+https://thenextrole.tech; job search for job seekers; low volume)";
    private static final List<String> AGENTS = List.of("nextrole", "ClaudeBot", "anthropic-ai", "GPTBot", "CCBot",
            "Google-Extended", "PerplexityBot");
    private static final int MAX_BYTES = 5_000_000;

    private static final Map<String, Pattern> BLOCKED = Map.of(
            "LinkedIn", Pattern.compile("(^|\\.)(linkedin\\.com|lnkd\\.in)$"),
            "Indeed", Pattern.compile("(^|\\.)indeed\\.[a-z.]+$"),
            "Bayt", Pattern.compile("(^|\\.)bayt\\.com$"),
            "EmploiTunisie", Pattern.compile("(^|\\.)emploitunisie\\.com$"),
            "Facebook", Pattern.compile("(^|\\.)(facebook\\.com|fb\\.com|fb\\.me|messenger\\.com|instagram\\.com)$"),
            "Google", Pattern.compile("(^|\\.)google\\.[a-z.]+$"));

    /** A request that is never made: a blocked site, robots.txt, a private address. */
    static class Refused extends IOException {
        Refused(String message) {
            super(message);
        }
    }

    /** The page is gone (404 or 410): the offer was taken down. */
    static class Gone extends IOException {
        Gone(String message) {
            super(message);
        }
    }

    record Fetched(String url, String text) {
    }

    /** The network, replaced in tests. */
    interface Transport {
        Response get(URI uri, String accept) throws IOException, InterruptedException;

        /** A JSON query the site's own pages send (Workday's job list); none by default. */
        default Response post(URI uri, String jsonBody) throws IOException, InterruptedException {
            return new Response(405, null, "text/plain", new byte[0]);
        }

        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    record Response(int status, String location, String contentType, byte[] body) {
    }

    private final Transport transport;
    private final long gapMillis;
    private final Map<String, Long> nextSlot = new ConcurrentHashMap<>();
    private final Map<String, CachedRobots> robots = new ConcurrentHashMap<>();
    private final JsonMapper json = JsonMapper.builder().build();

    private record CachedRobots(Robots robots, long until) {
    }

    Fetcher() {
        this(httpTransport(), 1000);
    }

    private static final class Shared {
        private static final Fetcher ONE = new Fetcher();
    }

    /** The one every reader uses: one request a second per site, whoever asks. */
    static Fetcher shared() {
        return Shared.ONE;
    }

    Fetcher(Transport transport, long gapMillis) {
        this.transport = transport;
        this.gapMillis = gapMillis;
    }

    static String blockedSite(String url) {
        try {
            String host = URI.create(url).getHost();
            if (host == null) {
                return null;
            }
            String h = host.toLowerCase(Locale.ROOT);
            return BLOCKED.entrySet().stream().filter(e -> e.getValue().matcher(h).find()).map(Map.Entry::getKey).findFirst()
                    .orElse(null);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** 10/8, 127/8, 169.254/16, 172.16/12, 192.168/16, 100.64/10, 0/8, multicast; ::1, fc00::/7, fe80::/10. */
    static boolean isPrivate(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress()
                || a.isMulticastAddress()) {
            return true;
        }
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) {
            int x = b[0] & 0xff;
            int y = b[1] & 0xff;
            return x == 0 || (x == 100 && y >= 64 && y <= 127) || (x == 192 && y == 0) || (x == 198 && (y == 18 || y == 19)) || x >= 224;
        }
        return (b[0] & 0xfe) == 0xfc;
    }

    private void checkHost(URI uri) throws IOException {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new Refused(scheme + " n’est pas lu");
        }
        if (uri.getPort() != -1 && uri.getPort() != 80 && uri.getPort() != 443) {
            throw new Refused("le port " + uri.getPort() + " n’est pas lu");
        }
        InetAddress[] addresses;
        try {
            addresses = transport.resolve(uri.getHost());
        } catch (UnknownHostException e) {
            throw new IOException(uri.getHost() + " introuvable");
        }
        for (InetAddress a : addresses) {
            if (isPrivate(a)) {
                throw new Refused(uri.getHost() + " est une adresse privée");
            }
        }
    }

    private void waitTurn(URI uri) throws IOException {
        String origin = uri.getScheme() + "://" + uri.getHost();
        long now = System.currentTimeMillis();
        long at;
        synchronized (nextSlot) {
            at = Math.max(now, nextSlot.getOrDefault(origin, 0L));
            nextSlot.put(origin, at + gapMillis);
        }
        if (at > now) {
            try {
                Thread.sleep(at - now);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrompu");
            }
        }
    }

    private Robots robotsFor(URI uri) {
        String origin = uri.getScheme() + "://" + uri.getHost();
        CachedRobots cached = robots.get(origin);
        if (cached != null && cached.until() > System.currentTimeMillis()) {
            return cached.robots();
        }
        Robots parsed = null;
        try {
            Response r = follow(URI.create(origin + "/robots.txt"), "text/plain", false);
            if (r.status() >= 200 && r.status() < 300) {
                String text = new String(r.body(), StandardCharsets.UTF_8);
                parsed = Robots.parse(text.length() > 500_000 ? text.substring(0, 500_000) : text);
            } else if (r.status() >= 400 && r.status() < 500) {
                parsed = Robots.parse("");
            }
        } catch (IOException | RuntimeException e) {
            // unreachable: not allowed until the next try
        }
        robots.put(origin, new CachedRobots(parsed, System.currentTimeMillis() + (parsed != null ? 12 : 1) * 3_600_000L));
        return parsed;
    }

    boolean robotsAllow(String url) {
        Robots r = robotsFor(URI.create(url));
        return r != null && AGENTS.stream().allMatch(a -> r.allows(url, a));
    }

    /** A web page, where its robots.txt allows it. */
    Fetched page(String url, String accept) throws IOException {
        return get(url, accept, true);
    }

    /** A documented public API, used within its own terms. */
    JsonNode api(String url) throws IOException {
        Fetched f = get(url, "application/json", false);
        return json.readTree(f.text());
    }

    /**
     * The JSON query a careers site's own pages send to list its offers (Workday), where its robots.txt allows the address.
     * No redirect is followed.
     */
    JsonNode postJson(String url, String jsonBody) throws IOException {
        URI uri = URI.create(url);
        String blocked = blockedSite(url);
        if (blocked != null) {
            throw new Refused(blocked + " n’est jamais lu automatiquement");
        }
        if (!robotsAllow(url)) {
            throw new Refused("robots.txt de " + uri.getHost() + " n’autorise pas " + uri.getPath());
        }
        checkHost(uri);
        waitTurn(uri);
        Response r;
        try {
            r = transport.post(uri, jsonBody);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrompu");
        }
        if (r.status() < 200 || r.status() >= 300) {
            throw new IOException("HTTP " + r.status() + " pour " + url);
        }
        return json.readTree(decode(r.body(), r.contentType()));
    }

    private Fetched get(String url, String accept, boolean page) throws IOException {
        URI uri = URI.create(url);
        String blocked = blockedSite(url);
        if (blocked != null) {
            throw new Refused(blocked + " n’est jamais lu automatiquement");
        }
        if (page && !robotsAllow(url)) {
            throw new Refused("robots.txt de " + uri.getHost() + " n’autorise pas " + uri.getPath());
        }
        Response r = follow(uri, accept, page);
        if (r.status() == 404 || r.status() == 410) {
            throw new Gone("HTTP " + r.status() + " pour " + url);
        }
        if (r.status() < 200 || r.status() >= 300) {
            throw new IOException("HTTP " + r.status() + " pour " + url);
        }
        return new Fetched(r.location() == null ? url : r.location(), decode(r.body(), r.contentType()));
    }

    /** Redirects followed by hand, each address checked like the first. The final address is in {@code location}. */
    private Response follow(URI start, String accept, boolean page) throws IOException {
        URI current = start;
        for (int hop = 0; hop < 5; hop++) {
            String blocked = blockedSite(current.toString());
            if (blocked != null) {
                throw new Refused(blocked + " n’est jamais lu automatiquement");
            }
            checkHost(current);
            if (page && hop > 0 && !current.getPath().equals("/robots.txt") && !robotsAllow(current.toString())) {
                throw new Refused("robots.txt de " + current.getHost() + " n’autorise pas " + current.getPath());
            }
            waitTurn(current);
            Response r;
            try {
                r = transport.get(current, accept);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrompu");
            }
            if (r.status() >= 300 && r.status() < 400 && r.location() != null) {
                current = current.resolve(r.location().replace(" ", "%20"));
                continue;
            }
            return new Response(r.status(), current.toString(), r.contentType(), r.body());
        }
        throw new IOException("Trop de redirections pour " + start);
    }

    private static final Pattern CHARSET = Pattern.compile("charset=([\\w-]+)", Pattern.CASE_INSENSITIVE);

    private static String decode(byte[] body, String contentType) {
        Charset cs = StandardCharsets.UTF_8;
        if (contentType != null) {
            Matcher m = CHARSET.matcher(contentType);
            if (m.find()) {
                try {
                    cs = Charset.forName(m.group(1));
                } catch (RuntimeException ignored) {
                    // keep UTF-8
                }
            }
        }
        return new String(body, cs);
    }

    static Transport httpTransport() {
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(15))
                .build();
        return new Transport() {
            @Override
            public Response get(URI uri, String accept) throws IOException, InterruptedException {
                HttpRequest request = HttpRequest.newBuilder(uri)
                        .timeout(Duration.ofSeconds(30))
                        .header("User-Agent", USER_AGENT)
                        .header("Accept", accept == null ? "text/html,application/xhtml+xml,*/*;q=0.8" : accept)
                        .header("Accept-Language", "fr,en;q=0.8")
                        .GET()
                        .build();
                HttpResponse<InputStream> res = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
                try (InputStream in = res.body()) {
                    byte[] body = in.readNBytes(MAX_BYTES);
                    return new Response(res.statusCode(), res.headers().firstValue("location").orElse(null),
                            res.headers().firstValue("content-type").orElse(null), body);
                }
            }

            @Override
            public Response post(URI uri, String jsonBody) throws IOException, InterruptedException {
                HttpRequest request = HttpRequest.newBuilder(uri)
                        .timeout(Duration.ofSeconds(30))
                        .header("User-Agent", USER_AGENT)
                        .header("Accept", "application/json")
                        .header("Content-Type", "application/json")
                        .header("Accept-Language", "fr,en;q=0.8")
                        .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                        .build();
                HttpResponse<InputStream> res = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
                try (InputStream in = res.body()) {
                    return new Response(res.statusCode(), null, res.headers().firstValue("content-type").orElse(null), in.readNBytes(MAX_BYTES));
                }
            }

            @Override
            public InetAddress[] resolve(String host) throws UnknownHostException {
                return InetAddress.getAllByName(host);
            }
        };
    }
}
