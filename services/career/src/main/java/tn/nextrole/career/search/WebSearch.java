package tn.nextrole.career.search;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tn.nextrole.career.clients.UsageClient;
import tn.nextrole.platform.db.Rls;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * A web search through a provider's official API, to find where a company takes applications. nextrole never calls Google
 * itself: « tavily » and « brave » have their own index, « apify » hands over Google's public results. Off without a provider
 * and its key, and never more than {@code per-month} searches, spread over the month: the nightly look takes two thirds of
 * them at most, so that a person who asks always finds some left. Only a company's name is ever sent.
 */
@Component
class WebSearch {

    record Hit(String url, String title, String text) {
    }

    /** The network, replaced in tests: the body of the answer. */
    interface Transport {
        String send(HttpRequest request) throws IOException, InterruptedException;
    }

    private static final Logger log = LoggerFactory.getLogger(WebSearch.class);
    private static final int RESULTS = 8;
    private static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String provider;
    private final String key;
    private final int perMonth;
    private final CompanyRepository repo;
    private final Rls rls;
    private final UsageClient usage;
    private final Transport transport;
    /** After a refusal (a wrong key, the provider's own limit), nothing is asked for an hour. */
    private volatile Instant closedUntil = Instant.MIN;

    @org.springframework.beans.factory.annotation.Autowired
    WebSearch(@Value("${career.web-search.provider:}") String provider, @Value("${career.web-search.key:}") String key,
              @Value("${career.apify.token:}") String apify, @Value("${career.web-search.per-month:900}") int perMonth, CompanyRepository repo,
              Rls rls, UsageClient usage) {
        this(provider, key == null || key.isBlank() ? "apify".equalsIgnoreCase(provider) ? apify : "" : key, perMonth, repo, rls, usage, http());
    }

    WebSearch(String provider, String key, int perMonth, CompanyRepository repo, Rls rls, UsageClient usage, Transport transport) {
        this.provider = provider == null ? "" : provider.strip().toLowerCase(Locale.ROOT);
        this.key = key == null ? "" : key.strip();
        this.perMonth = Math.max(0, perMonth);
        this.repo = repo;
        this.rls = rls;
        this.usage = usage;
        this.transport = transport;
    }

    boolean on() {
        return !key.isEmpty() && perMonth > 0 && List.of("tavily", "brave", "apify").contains(provider);
    }

    /** A search can be made now. */
    boolean ready(boolean night) {
        LocalDate today = LocalDate.now(TUNIS);
        return open() && rls.asSystem(() -> repo.webSearches(YearMonth.from(today).toString())) < allowed(perMonth, today, night);
    }

    /** How many searches may have been made by this day of the month: a third is there from the first day for the people alone. */
    static int allowed(int perMonth, LocalDate day, boolean night) {
        int days = day.lengthOfMonth();
        int forNight = perMonth * 2 / 3 * day.getDayOfMonth() / days;
        return night ? forNight : Math.min(perMonth, forNight + perMonth - perMonth * 2 / 3);
    }

    private boolean open() {
        return on() && Instant.now().isAfter(closedUntil);
    }

    /** The first results; empty when no search was made: off, the number reached, or no answer from the provider. */
    Optional<List<Hit>> ask(String query, boolean tunisia, boolean night) {
        LocalDate today = LocalDate.now(TUNIS);
        if (!open() || !rls.asSystem(() -> repo.takeWebSearch(YearMonth.from(today).toString(), allowed(perMonth, today, night)))) {
            return Optional.empty();
        }
        long started = System.currentTimeMillis();
        String error = null;
        try {
            return Optional.of(read(provider, JSON.readTree(transport.send(request(query, tunisia)))));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            error = "interrompu";
        } catch (IOException | RuntimeException e) {
            log.warn("The web search does not answer: {}", e.getMessage());
            error = e.getMessage();
            closedUntil = Instant.now().plus(Duration.ofHours(1));
        } finally {
            if (usage != null) {
                usage.record("company.search", provider, "search", error == null, error, BigDecimal.ONE, "request", null,
                        System.currentTimeMillis() - started);
            }
        }
        return Optional.empty();
    }

    private HttpRequest request(String query, boolean tunisia) {
        Duration wait = Duration.ofSeconds("apify".equals(provider) ? 60 : 15);
        if ("brave".equals(provider)) {
            return HttpRequest.newBuilder(URI.create("https://api.search.brave.com/res/v1/web/search?count=" + RESULTS + "&q="
                            + URLEncoder.encode(query, StandardCharsets.UTF_8)))
                    .timeout(wait).header("X-Subscription-Token", key).header("Accept", "application/json").GET().build();
        }
        ObjectNode body = JSON.createObjectNode();
        String url;
        if ("tavily".equals(provider)) {
            url = "https://api.tavily.com/search";
            body.put("query", query).put("search_depth", "basic").put("max_results", RESULTS);
            if (tunisia) {
                body.put("country", "tunisia");
            }
        } else {
            url = Apify.API + "apify~google-search-scraper/run-sync-get-dataset-items?format=json&clean=true&timeout=55";
            body.put("queries", query).put("maxPagesPerQuery", 1).put("resultsPerPage", 10).put("countryCode", "tn").put("languageCode", "fr");
        }
        return HttpRequest.newBuilder(URI.create(url)).timeout(wait).header("Authorization", "Bearer " + key)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build();
    }

    /** The results as each provider writes them. */
    static List<Hit> read(String provider, JsonNode answer) {
        List<JsonNode> found = new ArrayList<>();
        switch (provider) {
            case "tavily" -> answer.path("results").forEach(found::add);
            case "brave" -> answer.path("web").path("results").forEach(found::add);
            default -> answer.forEach(page -> page.path("organicResults").forEach(found::add));
        }
        return found.stream()
                .map(r -> new Hit(r.path("url").asString(""), Text.htmlToText(r.path("title").asString("")),
                        Text.htmlToText(r.path("tavily".equals(provider) ? "content" : "description").asString(""))))
                .filter(h -> h.url().startsWith("http")).limit(RESULTS).toList();
    }

    private static Transport http() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        return request -> {
            HttpResponse<String> r = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() >= 300) {
                throw new IOException("réponse " + r.statusCode());
            }
            return r.body();
        };
    }
}
