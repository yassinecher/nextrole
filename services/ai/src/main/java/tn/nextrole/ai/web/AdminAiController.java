package tn.nextrole.ai.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.ai.AiProperties;
import tn.nextrole.ai.model.Catalog;
import tn.nextrole.ai.model.ChatGateway;
import tn.nextrole.ai.model.SecretBox;
import tn.nextrole.ai.model.Tasks;
import tn.nextrole.platform.events.Outbox;
import tn.nextrole.platform.web.ApiException;

/**
 * S18 Admin : IA, clés et budget. Runs as the admin (RLS). A key is written, never read back: the page
 * shows its hint only. Every change goes to the journal (S21) through the outbox.
 */
@RestController
@RequestMapping("/api/ai/admin")
class AdminAiController {

    record ProviderView(UUID id, String name, String baseUrl, String keyHint, OffsetDateTime keyChangedAt, boolean enabled) {
    }

    record ModelView(UUID id, UUID providerId, String provider, String model, BigDecimal inputPer1m,
                     BigDecimal outputPer1m, boolean enabled) {
    }

    record ChainView(String task, String label, String hint, List<UUID> modelIds, boolean own) {
    }

    record TaskCost(String task, String label, BigDecimal usd, long calls) {
    }

    record Overview(List<ProviderView> providers, List<ModelView> models, List<ChainView> chains,
                    Catalog.Settings settings, BigDecimal monthSpentUsd, List<TaskCost> byTask,
                    long calls24h, long errors24h) {
    }

    record ProviderBody(@NotBlank @Size(max = 60) String name,
                        @Size(max = 200) String baseUrl,
                        @Size(min = 8, max = 400) String apiKey,
                        Boolean enabled) {
    }

    record ModelBody(@NotNull UUID providerId, @NotBlank @Size(max = 120) String model,
                     @DecimalMin("0") BigDecimal inputPer1m, @DecimalMin("0") BigDecimal outputPer1m) {
    }

    record ModelPatch(Boolean enabled, @DecimalMin("0") BigDecimal inputPer1m, @DecimalMin("0") BigDecimal outputPer1m) {
    }

    record ChainBody(@NotNull @Size(max = 8) List<UUID> modelIds) {
    }

    /** targetCostPerInterviewUsd is changed only when the field is sent (null then removes the target). */
    record SettingsBody(@Min(1) @Max(10000) int dailyCallsPerUser, @DecimalMin("0") BigDecimal monthlyBudgetUsd,
                        @DecimalMin("0") BigDecimal targetCostPerInterviewUsd, Boolean setTarget,
                        @Min(1) @Max(720) Integer abandonAfterHours) {
    }

    record DayUsage(String day, long calls, long errors, BigDecimal usd) {
    }

    record RecentError(OffsetDateTime at, String task, String model, String error, int ms) {
    }

    record Usage(List<DayUsage> days, List<RecentError> errors) {
    }

    private final Catalog catalog;
    private final ChatGateway gateway;
    private final SecretBox box;
    private final JdbcClient jdbc;
    private final Outbox outbox;
    private final AiProperties properties;

    AdminAiController(Catalog catalog, ChatGateway gateway, SecretBox box, JdbcClient jdbc, Outbox outbox,
                      AiProperties properties) {
        this.properties = properties;
        this.catalog = catalog;
        this.gateway = gateway;
        this.box = box;
        this.jdbc = jdbc;
        this.outbox = outbox;
    }

    @GetMapping("/overview")
    Overview overview() {
        Map<UUID, String> names = new LinkedHashMap<>();
        List<ProviderView> providers = catalog.providers().stream().map(p -> {
            names.put(p.id(), p.name());
            return new ProviderView(p.id(), p.name(), p.baseUrl(), p.keyHint(), p.keyChangedAt(), p.enabled());
        }).toList();
        List<ModelView> models = catalog.models().stream().map(m -> new ModelView(m.id(), m.providerId(),
                names.getOrDefault(m.providerId(), "?"), m.model(), m.inputPer1m(), m.outputPer1m(), m.enabled())).toList();
        Map<String, List<UUID>> chains = catalog.chains();
        List<UUID> fallback = chains.getOrDefault(Tasks.DEFAULT, List.of());
        List<ChainView> chainViews = new java.util.ArrayList<>();
        chainViews.add(new ChainView(Tasks.DEFAULT, "Toutes les autres tâches", "La chaîne par défaut.", fallback, true));
        for (Tasks.Task t : Tasks.ALL) {
            List<UUID> own = chains.get(t.id());
            chainViews.add(new ChainView(t.id(), t.label(), t.hint(), own == null ? fallback : own, own != null));
        }
        List<TaskCost> byTask = jdbc.sql("""
                        select task, coalesce(sum(cost_usd), 0) as usd, count(*) filter (where model is not null) as calls
                        from ai.usage where at >= date_trunc('month', now()) group by task order by usd desc, calls desc""")
                .query((rs, n) -> new TaskCost(rs.getString("task"),
                        Tasks.find(rs.getString("task")).map(Tasks.Task::label).orElse(rs.getString("task")),
                        rs.getBigDecimal("usd"), rs.getLong("calls")))
                .list();
        long calls = jdbc.sql("select count(*) from ai.usage where at > now() - interval '24 hours' and model is not null")
                .query(Long.class).single();
        long errors = jdbc.sql("select count(*) from ai.usage where at > now() - interval '24 hours' and not ok")
                .query(Long.class).single();
        return new Overview(providers, models, chainViews, catalog.settings(), gateway.monthSpent(), byTask, calls, errors);
    }

    @PostMapping("/providers")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    ProviderView createProvider(@Valid @RequestBody ProviderBody body) {
        if (body.apiKey() == null) {
            throw ApiException.badRequest("key_required", "La clé est obligatoire.");
        }
        UUID id = catalog.insertProvider(UUID.randomUUID(), body.name().strip(), checkedUrl(body.baseUrl()));
        catalog.setKey(id, box.seal(body.apiKey().strip(), id), SecretBox.hint(body.apiKey().strip()));
        outbox.audit("ai.provider_created", "ai_provider", id, Map.of("name", body.name().strip()));
        return view(id);
    }

    @PatchMapping("/providers/{id}")
    @Transactional
    ProviderView updateProvider(@PathVariable UUID id, @RequestBody ProviderBody body) {
        catalog.provider(id).orElseThrow(ApiException::notFound);
        String baseUrl = body.baseUrl() == null ? null : checkedUrl(body.baseUrl());
        catalog.updateProvider(id, body.name() == null ? null : body.name().strip(), baseUrl, body.enabled());
        Map<String, Object> details = new LinkedHashMap<>();
        if (body.apiKey() != null && !body.apiKey().isBlank()) {
            catalog.setKey(id, box.seal(body.apiKey().strip(), id), SecretBox.hint(body.apiKey().strip()));
            details.put("key", "changed");
        }
        if (body.enabled() != null) {
            details.put("enabled", body.enabled());
        }
        outbox.audit("ai.provider_updated", "ai_provider", id, details);
        return view(id);
    }

    @DeleteMapping("/providers/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteProvider(@PathVariable UUID id) {
        if (catalog.deleteProvider(id) == 0) {
            throw ApiException.notFound();
        }
        outbox.audit("ai.provider_deleted", "ai_provider", id, Map.of());
    }

    @PostMapping("/models")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, UUID> createModel(@Valid @RequestBody ModelBody body) {
        catalog.provider(body.providerId()).orElseThrow(ApiException::notFound);
        UUID id = catalog.insertModel(body.providerId(), body.model().strip(),
                body.inputPer1m() == null ? BigDecimal.ZERO : body.inputPer1m(),
                body.outputPer1m() == null ? BigDecimal.ZERO : body.outputPer1m());
        outbox.audit("ai.model_added", "ai_model", id, Map.of("model", body.model().strip()));
        return Map.of("id", id);
    }

    @PatchMapping("/models/{id}")
    @Transactional
    void updateModel(@PathVariable UUID id, @Valid @RequestBody ModelPatch body) {
        if (catalog.updateModel(id, body.enabled(), body.inputPer1m(), body.outputPer1m()) == 0) {
            throw ApiException.notFound();
        }
        outbox.audit("ai.model_updated", "ai_model", id, body.enabled() == null ? Map.of() : Map.of("enabled", body.enabled()));
    }

    @DeleteMapping("/models/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteModel(@PathVariable UUID id) {
        if (catalog.deleteModel(id) == 0) {
            throw ApiException.notFound();
        }
        outbox.audit("ai.model_deleted", "ai_model", id, Map.of());
    }

    /** Test one model of a provider with a tiny prompt. */
    @PostMapping("/models/{id}/test")
    ChatGateway.Probe testModel(@PathVariable UUID id) {
        Catalog.Model model = catalog.models().stream().filter(m -> m.id().equals(id)).findFirst()
                .orElseThrow(ApiException::notFound);
        Catalog.Provider provider = catalog.provider(model.providerId()).orElseThrow(ApiException::notFound);
        if (provider.keySealed() == null) {
            throw ApiException.badRequest("key_required", "Ce fournisseur n’a pas de clé.");
        }
        return gateway.test(provider, model);
    }

    /** An empty list for a task removes its own chain: it follows the default one again. */
    @PutMapping("/chains/{task}")
    @Transactional
    void setChain(@PathVariable String task, @Valid @RequestBody ChainBody body) {
        if (!Tasks.known(task)) {
            throw ApiException.notFound();
        }
        List<UUID> known = catalog.models().stream().map(Catalog.Model::id).toList();
        if (!known.containsAll(body.modelIds())) {
            throw ApiException.badRequest("unknown_model", "Modèle inconnu.");
        }
        if (body.modelIds().isEmpty() && !Tasks.DEFAULT.equals(task)) {
            catalog.deleteChain(task);
        } else {
            catalog.setChain(task, body.modelIds());
        }
        outbox.audit("ai.chain_updated", "ai_chain", task, Map.of("models", body.modelIds().size()));
    }

    @PutMapping("/settings")
    @Transactional
    Catalog.Settings setSettings(@Valid @RequestBody SettingsBody body) {
        catalog.setSettings(body.dailyCallsPerUser(), body.monthlyBudgetUsd(), body.targetCostPerInterviewUsd(),
                Boolean.TRUE.equals(body.setTarget()), body.abandonAfterHours());
        outbox.audit("ai.settings_updated", "ai_settings", null, Map.of("dailyCallsPerUser", body.dailyCallsPerUser()));
        return catalog.settings();
    }

    @GetMapping("/usage")
    Usage usage() {
        List<DayUsage> days = jdbc.sql("""
                        select to_char(date_trunc('day', at), 'YYYY-MM-DD') as day,
                               count(*) filter (where model is not null) as calls, count(*) filter (where not ok) as errors,
                               coalesce(sum(cost_usd), 0) as usd
                        from ai.usage where at > now() - interval '30 days' group by 1 order by 1""")
                .query((rs, n) -> new DayUsage(rs.getString("day"), rs.getLong("calls"), rs.getLong("errors"), rs.getBigDecimal("usd")))
                .list();
        List<RecentError> errors = jdbc.sql("""
                        select at, task, model, error, ms from ai.usage where not ok order by at desc limit 20""")
                .query((rs, n) -> new RecentError(rs.getObject("at", OffsetDateTime.class), rs.getString("task"),
                        rs.getString("model"), rs.getString("error"), rs.getInt("ms")))
                .list();
        return new Usage(days, errors);
    }

    private ProviderView view(UUID id) {
        Catalog.Provider p = catalog.provider(id).orElseThrow(ApiException::notFound);
        return new ProviderView(p.id(), p.name(), p.baseUrl(), p.keyHint(), p.keyChangedAt(), p.enabled());
    }

    /** https only (the key travels in it); plain http on localhost for the tests when allowed. */
    private String checkedUrl(String url) {
        String u = trimSlash(url == null ? "" : url);
        boolean local = properties.allowLocalHttp() && u.matches("http://(localhost|127\\.0\\.0\\.1)(:\\d+)?(/\\S*)?");
        if (!local && !u.matches("https://[^\\s/]+(/\\S*)?")) {
            throw ApiException.badRequest("invalid_url", "Une adresse https:// est obligatoire.");
        }
        return u;
    }

    private static String trimSlash(String url) {
        String u = url.strip();
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        return u;
    }
}
