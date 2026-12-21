package tn.nextrole.career.search;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * LinkedIn and Indeed offers through Apify (the user's choice, 2026-11-25): nextrole never calls those
 * sites itself, Apify's actors read them and its API hands over the offers. Apify is paid per result,
 * so it runs at most once every {@code every-hours} with a small cap per pass. Off without APIFY_TOKEN.
 * API: https://docs.apify.com/api/v2 (Bearer token, run-sync-get-dataset-items, 300 s at most).
 */
@Component
public class Apify {

    static final String API = "https://api.apify.com/v2/actors/";

    private final String token;
    private final int everyHours;
    private final int linkedinMax;
    private final int indeedMax;
    private final String linkedinActor;
    private final String indeedActor;
    private final String indeedCountry;
    private final String indeedLocation;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
    private final JsonMapper json = JsonMapper.builder().build();

    Apify(@Value("${career.apify.token:}") String token,
          @Value("${career.apify.every-hours:24}") int everyHours,
          @Value("${career.apify.linkedin-max:60}") int linkedinMax,
          @Value("${career.apify.indeed-max:30}") int indeedMax,
          @Value("${career.apify.linkedin-actor:curious_coder~linkedin-jobs-scraper}") String linkedinActor,
          @Value("${career.apify.indeed-actor:misceres~indeed-scraper}") String indeedActor,
          @Value("${career.apify.indeed-country:FR}") String indeedCountry,
          @Value("${career.apify.indeed-location:Télétravail}") String indeedLocation) {
        this.token = token == null ? "" : token.strip();
        this.everyHours = Math.max(6, everyHours);
        this.linkedinMax = Math.max(0, Math.min(linkedinMax, 500));
        this.indeedMax = Math.max(0, Math.min(indeedMax, 500));
        this.linkedinActor = linkedinActor;
        this.indeedActor = indeedActor;
        this.indeedCountry = indeedCountry;
        this.indeedLocation = indeedLocation == null ? "" : indeedLocation;
    }

    boolean enabled() {
        return !token.isBlank();
    }

    int everyHours() {
        return everyHours;
    }

    /** At most {@code n} searches: each one costs, so a few member keywords, or one search for every offer. */
    static List<String> searches(List<String> keywords, int n) {
        Set<String> out = new LinkedHashSet<>();
        for (String k : keywords) {
            if (k != null && !k.isBlank() && out.size() < n) {
                out.add(k.strip());
            }
        }
        return out.isEmpty() ? List.of("") : new ArrayList<>(out);
    }

    /**
     * The searches of one day: the members' job titles (the specific ones first, each once), cut in groups that
     * LinkedIn reads with OR, a different slice each day: every title is searched within a few days, not only the first three.
     */
    static List<String> rotated(List<String> keywords, int searches, int perSearch, long day) {
        List<String> titles = new ArrayList<>();
        Set<String> seen = new java.util.HashSet<>();
        List<String> specific = keywords.stream().filter(k -> k != null && Text.specific(k)).toList();
        for (String k : specific.isEmpty() ? keywords : specific) {
            String t = k == null ? "" : k.strip();
            if (!t.isBlank() && seen.add(OfferFacts.norm(t))) {
                titles.add(t);
            }
        }
        if (titles.isEmpty()) {
            return List.of("");
        }
        int per = Math.max(1, perSearch);
        int groups = (titles.size() + per - 1) / per;
        List<String> out = new ArrayList<>();
        for (int g = 0; g < Math.min(searches, groups); g++) {
            int start = (int) (((day * searches + g) % groups) * per);
            List<String> part = titles.subList(start, Math.min(titles.size(), start + per));
            out.add(part.size() == 1 ? part.getFirst() : String.join(" OR ", part.stream().map(p -> "\"" + p.replace("\"", "") + "\"").toList()));
        }
        return out;
    }

    /** LinkedIn's public job search in Tunisia, offers of the last pass only (« f_TPR » in seconds). */
    static String linkedinUrl(String keyword, int everyHours) {
        return "https://www.linkedin.com/jobs/search/?keywords=" + URLEncoder.encode(keyword, StandardCharsets.UTF_8)
                + "&location=Tunisia&f_TPR=r" + Math.max(86_400, everyHours * 3600);
    }

    /** The items of LinkedIn's offers, as Apify's actor gives them. */
    JsonNode linkedin(List<String> keywords) throws IOException {
        if (linkedinMax == 0) {
            return json.createArrayNode();
        }
        List<String> kws = rotated(keywords, 3, 7, java.time.LocalDate.now().toEpochDay());
        ObjectNode input = json.createObjectNode();
        ArrayNode urls = input.putArray("urls");
        kws.forEach(k -> urls.add(linkedinUrl(k, everyHours)));
        input.put("limitPerSource", Math.max(5, linkedinMax / kws.size()));
        input.put("scrapeCompany", false);
        return run(linkedinActor, input, linkedinMax);
    }

    /**
     * The items of Indeed's offers: one run per search, the actor takes one job title at a time. Indeed has
     * no site for Tunisia (« TN » is refused): by default, remote offers of Indeed France.
     */
    List<JsonNode> indeed(List<String> keywords) throws IOException {
        List<JsonNode> out = new ArrayList<>();
        if (indeedMax == 0) {
            return out;
        }
        // Indeed takes one title a search: two titles a day, others the next day
        List<String> kws = rotated(keywords, 2, 1, java.time.LocalDate.now().toEpochDay());
        int per = Math.max(5, indeedMax / kws.size());
        for (String k : kws) {
            ObjectNode input = json.createObjectNode();
            input.put("position", k);
            input.put("country", indeedCountry);
            input.put("location", indeedLocation);
            input.put("maxItemsPerSearch", per);
            input.put("parseCompanyDetails", false);
            input.put("saveOnlyUniqueItems", true);
            run(indeedActor, input, per).forEach(out::add);
        }
        return out;
    }

    /** Apify's own words on a refusal (« Input is not valid: … »), short. */
    private String reason(String body) {
        try {
            return Text.cut(json.readTree(body).path("error").path("message").asString(""), 200);
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** §8: each run is counted in Admin › Consommation (Apify bills per result; its price is set there). */
    private tn.nextrole.career.clients.UsageClient usage;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void usage(tn.nextrole.career.clients.UsageClient usage) {
        this.usage = usage;
    }

    private JsonNode run(String actor, ObjectNode input, int maxItems) throws IOException {
        long started = System.currentTimeMillis();
        try {
            JsonNode items = runOnce(actor, input, maxItems);
            count(actor, true, null, items.size(), started);
            return items;
        } catch (IOException e) {
            count(actor, false, e.getMessage(), null, started);
            throw e;
        }
    }

    /** results null: unknown (a failed run may still have used paid time): the line stays incomplete. */
    private void count(String actor, boolean ok, String error, Integer results, long started) {
        if (usage != null) {
            usage.record("search.apify", "Apify", actor, ok, error, results == null ? null : java.math.BigDecimal.valueOf(results), "result", null,
                    System.currentTimeMillis() - started);
        }
    }

    /** Runs an actor and waits for its dataset (Apify answers within 300 s). */
    private JsonNode runOnce(String actor, ObjectNode input, int maxItems) throws IOException {
        URI uri = URI.create(API + actor + "/run-sync-get-dataset-items?format=json&clean=true&timeout=280&maxItems=" + maxItems);
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(320))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(input))).build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Apify : interrompu");
        }
        return switch (response.statusCode()) {
            case 200, 201 -> {
                JsonNode items = json.readTree(response.body());
                yield items.isArray() ? items : json.createArrayNode();
            }
            case 401 -> throw new IOException("Apify : clé refusée (APIFY_TOKEN)");
            case 402 -> throw new IOException("Apify : crédit épuisé");
            case 403 -> throw new IOException("Apify : accès refusé à " + actor);
            case 408 -> throw new IOException("Apify : plus de 5 minutes, passage annulé");
            default -> throw new IOException("Apify : réponse " + response.statusCode() + " " + reason(response.body()));
        };
    }
}
