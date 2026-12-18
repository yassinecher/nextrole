package tn.nextrole.ai.model;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tn.nextrole.ai.AiProperties;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.ApiException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * One OpenAI-compatible client (POST {base}/chat/completions) for every provider. A task follows its
 * chain: a model that fails (timeout, 429, 5xx, empty answer, broken JSON) hands over to the next.
 * Each attempt is logged in ai.usage with tokens, time and cost, never with the prompt or the answer.
 */
@Service
public class ChatGateway {

    public record Message(String role, String content) {
    }

    /**
     * @param json   the answer must be JSON (an object or an array); it comes back parsed in {@code data}
     * @param schema the JSON schema the answer must follow, or null
     * @param redact names to take out of the prompt, on top of e-mails, links and phone numbers
     */
    public record Request(String task, List<Message> messages, Integer maxTokens, Double temperature, boolean json,
                          JsonNode schema, List<String> redact, UUID sessionId, String language) {

        public Request(String task, List<Message> messages, Integer maxTokens, Double temperature, boolean json,
                       JsonNode schema, List<String> redact) {
            this(task, messages, maxTokens, temperature, json, schema, redact, null, null);
        }
    }

    public record Result(String text, JsonNode data, String provider, String model, long ms) {
    }

    private record Step(Catalog.Model model, Catalog.Provider provider) {
    }

    /** @param usageKnown the provider said how many tokens it read and wrote (an HTTP error bills nothing) */
    private record Attempt(boolean ok, String text, String error, Integer status, int tokensIn, int tokensOut, long ms,
                           int tokensCached, boolean usageKnown) {

        Attempt(boolean ok, String text, String error, Integer status, int tokensIn, int tokensOut, long ms) {
            this(ok, text, error, status, tokensIn, tokensOut, ms, 0, status != null);
        }
    }

    private static final Logger log = LoggerFactory.getLogger(ChatGateway.class);
    private static final Pattern THINK = Pattern.compile("(?s)<think>.*?(?:</think>|\\z)");
    private static final long RETIRE_MS = 30 * 60_000;

    private final Catalog catalog;
    private final SecretBox box;
    private final Rls rls;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final AiProperties properties;
    private final UsageRecorder usage;
    private final Quotas quotas;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    /** Models a provider said it does not have (404, 410): skipped for 30 minutes. */
    private final Map<UUID, Long> retired = new ConcurrentHashMap<>();

    ChatGateway(Catalog catalog, SecretBox box, Rls rls, JdbcClient jdbc, JsonMapper json, AiProperties properties,
                UsageRecorder usage, Quotas quotas) {
        this.usage = usage;
        this.quotas = quotas;
        this.catalog = catalog;
        this.box = box;
        this.rls = rls;
        this.jdbc = jdbc;
        this.json = json;
        this.properties = properties;
    }

    public Result run(Request request, UUID userId) {
        if (!Tasks.known(request.task())) {
            throw ApiException.badRequest("unknown_task", "Tâche inconnue.");
        }
        try (Quotas.Pass pass = quotas.take(userId, request.task())) {
            return runChain(request, userId);
        }
    }

    private Result runChain(Request request, UUID userId) {
        // A call the provider failed (a 503, a timeout) gave the person nothing: only answered calls count in their day
        List<Step> chain = rls.asSystem(() -> {
            if (userId != null) {
                long today = jdbc.sql("""
                                select count(*) from ai.usage
                                where user_id = ? and at >= date_trunc('day', now()) and model is not null and ok and task <> ?""")
                        .params(userId, Tasks.LISTEN).query(Long.class).single();
                if (today >= catalog.settings().dailyCallsPerUser()) {
                    throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "ai_quota",
                            "Vous avez beaucoup utilisé l’IA aujourd’hui. Réessayez demain.");
                }
            }
            return chain(request.task());
        });
        if (chain.isEmpty()) {
            record(userId, request, null, new Attempt(false, null, "no_model", null, 0, 0, 0, 0, true));
            throw ApiException.unavailable("ai_not_configured", "L’IA n’est pas encore configurée. Prévenez l’administrateur.");
        }
        List<Message> messages = request.messages().stream()
                .map(m -> "system".equals(m.role()) ? m : new Message(m.role(), Scrubber.scrub(m.content(), request.redact())))
                .toList();
        for (Step step : chain) {
            Attempt attempt = callWithRetry(step, request, messages, patience(request, step == chain.getLast()));
            if (attempt.ok()) {
                JsonNode data = null;
                if (request.json()) {
                    data = extractJson(attempt.text());
                    if (data == null) {
                        record(userId, request, step, new Attempt(false, null, "bad_json", attempt.status(),
                                attempt.tokensIn(), attempt.tokensOut(), attempt.ms(), attempt.tokensCached(), attempt.usageKnown()));
                        continue;
                    }
                }
                record(userId, request, step, attempt);
                return new Result(attempt.text(), data, step.provider().name(), step.model().model(), attempt.ms());
            }
            record(userId, request, step, attempt);
        }
        throw ApiException.unavailable("ai_unavailable", "L’IA ne répond pas pour le moment. Réessayez dans quelques minutes.");
    }

    /** One short call, for the admin's « Tester » button. Room for the models that think before they answer. */
    private Attempt probe(Catalog.Provider provider, Catalog.Model model) {
        Request request = new Request("*", List.of(new Message("user", "Réponds seulement : OK")), 256, 0.0, false, null, List.of());
        return call(new Step(model, provider), request, request.messages(), properties.callTimeout(), false);
    }

    public record Probe(boolean ok, String error, long ms) {
    }

    public Probe test(Catalog.Provider provider, Catalog.Model model) {
        Attempt a = probe(provider, model);
        return new Probe(a.ok(), a.error(), a.ms());
    }

    private List<Step> chain(String task) {
        Map<String, List<UUID>> chains = catalog.chains();
        List<UUID> own = chains.getOrDefault(task, List.of());
        if (own.isEmpty() && Tasks.SAME_CHAIN_AS.containsKey(task)) {
            own = chains.getOrDefault(Tasks.SAME_CHAIN_AS.get(task), List.of());
        }
        List<UUID> ids = own.isEmpty() ? chains.getOrDefault(Tasks.DEFAULT, List.of()) : own;
        Map<UUID, Catalog.Provider> providers = new HashMap<>();
        catalog.providers().forEach(p -> providers.put(p.id(), p));
        Map<UUID, Catalog.Model> models = new HashMap<>();
        catalog.models().forEach(m -> models.put(m.id(), m));
        Catalog.Settings settings = catalog.settings();
        boolean overBudget = settings.monthlyBudgetUsd() != null && monthSpent().compareTo(settings.monthlyBudgetUsd()) >= 0;
        long now = System.currentTimeMillis();
        List<Step> steps = new ArrayList<>();
        for (UUID id : ids) {
            Catalog.Model model = models.get(id);
            if (model == null || !model.enabled() || retired.getOrDefault(id, 0L) > now || (overBudget && !model.free())) {
                continue;
            }
            Catalog.Provider provider = providers.get(model.providerId());
            if (provider != null && provider.enabled() && provider.keySealed() != null) {
                steps.add(new Step(model, provider));
            }
        }
        if (own.isEmpty() && Tasks.live(task) && steps.size() > 1) {
            Map<String, Double> pace = pace();
            steps.sort(Comparator.comparingDouble(s -> pace.getOrDefault(s.model().model(), Double.MAX_VALUE)));
        }
        return steps;
    }

    /**
     * Milliseconds per written token of each model over its last calls (a failed call counts as a very slow
     * one). On 2026-12-03 the first model of the default chain took 26 s to write interview questions, the
     * second one 3 s: the candidate waited for nothing.
     */
    private Map<String, Double> pace() {
        Map<String, Double> pace = new HashMap<>();
        jdbc.sql("""
                        select model, percentile_cont(0.5) within group (
                                   order by case when ok then ms::float8 / greatest(tokens_out, 50) else 1000 end) as pace
                        from (select model, ok, ms, tokens_out from ai.usage
                              where model is not null and at > now() - interval '30 days' order by at desc limit 1000) u
                        group by model having count(*) >= 3""")
                .query(rs -> {
                    pace.put(rs.getString("model"), rs.getDouble("pace"));
                });
        return pace;
    }

    /** In front of somebody, a model much slower than its answer needs is stuck: the next one takes over. */
    private Duration patience(Request request, boolean last) {
        Duration full = properties.callTimeout();
        if (Tasks.LISTEN.equals(request.task())) {
            return Duration.ofSeconds(5);
        }
        if (last || !Tasks.live(request.task())) {
            return full;
        }
        Duration enough = Duration.ofMillis(10_000 + 20L * maxTokens(request));
        return enough.compareTo(full) < 0 ? enough : full;
    }

    private static int maxTokens(Request request) {
        return request.maxTokens() == null ? 1200 : Math.min(request.maxTokens(), 6000);
    }

    public BigDecimal monthSpent() {
        return jdbc.sql("select coalesce(sum(cost_usd), 0) from ai.usage where at >= date_trunc('month', now())")
                .query(BigDecimal.class).single();
    }

    private Attempt callWithRetry(Step step, Request request, List<Message> messages, Duration timeout) {
        Attempt attempt = call(step, request, messages, timeout, request.json());
        if (request.json() && Integer.valueOf(400).equals(attempt.status())) {
            attempt = call(step, request, messages, timeout, false); // a model without the JSON mode, or without schemas
        }
        Integer status = attempt.status();
        boolean retry = !attempt.ok() && ("network".equals(attempt.error())
                || (status != null && (status == 429 || status >= 500)));
        if (retry) {
            sleep(status != null && status == 429 ? 1500 : 500);
            attempt = call(step, request, messages, timeout, request.json());
        }
        if (attempt.status() != null && (attempt.status() == 404 || attempt.status() == 410)) {
            retired.put(step.model().id(), System.currentTimeMillis() + RETIRE_MS);
        }
        return attempt;
    }

    private Attempt call(Step step, Request request, List<Message> messages, Duration timeout, boolean jsonMode) {
        long started = System.currentTimeMillis();
        String key;
        try {
            key = box.open(step.provider().keySealed(), step.provider().id());
        } catch (IllegalStateException e) {
            return new Attempt(false, null, "key_unreadable", null, 0, 0, 0, 0, true);
        }
        ObjectNode body = json.createObjectNode();
        body.put("model", step.model().model());
        ArrayNode list = body.putArray("messages");
        for (Message m : messages) {
            list.addObject().put("role", m.role()).put("content", m.content());
        }
        body.put("max_tokens", maxTokens(request));
        body.put("temperature", request.temperature() == null ? 0.3 : request.temperature());
        body.put("stream", false);
        if (step.provider().baseUrl().contains("nvidia.com")) {
            // No « thinking » first on the free NVIDIA models: JSON took 4 to 30 s instead of timing out
            // (CV import), and a cover letter came back empty after 25 s of thinking (both seen 2026-11-25).
            body.putObject("chat_template_kwargs").put("enable_thinking", false);
        }
        if (jsonMode) {
            // Without it, one brace too many broke every Arabic feedback of the quick model (4 of 4, seen 2026-12-03).
            ObjectNode format = body.putObject("response_format");
            if (request.schema() == null) {
                format.put("type", "json_object");
            } else {
                // Without it, the quick model ended 1 feedback in 5 before the corrected answers (seen 2026-12-04).
                format.put("type", "json_schema").putObject("json_schema").put("name", "answer").put("strict", true)
                        .set("schema", request.schema());
            }
        }
        HttpRequest call = HttpRequest.newBuilder(URI.create(step.provider().baseUrl() + "/chat/completions"))
                .timeout(timeout)
                .header("Authorization", "Bearer " + key)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();
        try {
            HttpResponse<String> response = http.send(call, HttpResponse.BodyHandlers.ofString());
            long ms = System.currentTimeMillis() - started;
            if (response.statusCode() != 200) {
                return new Attempt(false, null, "http_" + response.statusCode(), response.statusCode(), 0, 0, ms);
            }
            JsonNode answer = json.readTree(response.body());
            JsonNode content = answer.path("choices").path(0).path("message").path("content");
            String text = content.isString() ? THINK.matcher(content.asString()).replaceAll("").strip() : "";
            // The provider's own figures; without them the tokens are a guess (for the pace only) and the cost stays unknown.
            JsonNode tokens = answer.path("usage");
            boolean known = tokens.path("prompt_tokens").isNumber() && tokens.path("completion_tokens").isNumber();
            int in = tokens.path("prompt_tokens").asInt(estimate(messages));
            int out = tokens.path("completion_tokens").asInt(Math.max(1, text.length() / 4));
            int cached = tokens.path("prompt_tokens_details").path("cached_tokens").asInt(0);
            if (text.isEmpty()) {
                return new Attempt(false, null, "empty_reply", 200, in, out, ms, cached, known);
            }
            return new Attempt(true, text, null, 200, in, out, ms, cached, known);
        } catch (HttpTimeoutException e) {
            return new Attempt(false, null, "timeout", null, 0, 0, System.currentTimeMillis() - started);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Attempt(false, null, "interrupted", null, 0, 0, System.currentTimeMillis() - started);
        } catch (Exception e) {
            log.debug("Model call failed", e);
            return new Attempt(false, null, "network", null, 0, 0, System.currentTimeMillis() - started);
        }
    }

    /** The first JSON object or array of an answer (models like to wrap it in ``` or prose). */
    JsonNode extractJson(String text) {
        String t = text.strip();
        int start = -1;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '{' || c == '[') {
                start = i;
                break;
            }
        }
        if (start < 0) {
            return null;
        }
        char open = t.charAt(start);
        char close = open == '{' ? '}' : ']';
        int end = t.lastIndexOf(close);
        while (end > start) {
            try {
                JsonNode node = json.readTree(t.substring(start, end + 1));
                if (node != null && (node.isObject() || node.isArray())) {
                    return node;
                }
            } catch (RuntimeException e) {
                // try a shorter span
            }
            end = t.lastIndexOf(close, end - 1);
        }
        return null;
    }

    private void record(UUID userId, Request request, Step step, Attempt a) {
        usage.record(UsageRecorder.Line.chat(userId, request.task(), step == null ? null : step.provider().id(),
                step == null ? null : step.provider().name(), step == null ? null : step.model().model(), a.ok(), a.error(),
                a.tokensIn(), a.tokensOut(), a.tokensCached(), a.usageKnown(), a.ms(), request.sessionId(), request.language()));
    }

    private static int estimate(List<Message> messages) {
        return Math.max(1, messages.stream().mapToInt(m -> m.content().length()).sum() / 4);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    Optional<Long> retiredUntil(UUID modelId) {
        return Optional.ofNullable(retired.get(modelId));
    }
}
