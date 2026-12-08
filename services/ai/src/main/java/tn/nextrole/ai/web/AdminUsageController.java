package tn.nextrole.ai.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.ai.model.Catalog;
import tn.nextrole.ai.model.ChatGateway;
import tn.nextrole.ai.model.Prices;
import tn.nextrole.ai.model.Tasks;
import tn.nextrole.platform.events.Outbox;
import tn.nextrole.platform.web.ApiException;

/**
 * §8 Admin › Consommation: every request to an AI or another API with its cost, per day, provider, model, feature and
 * interview; the logs and their export; the price versions and the limits. Figures and ids only: never a prompt, an
 * answer, a CV or a conversation (they are not stored here at all), never a key. Days are counted in Tunis time.
 */
@RestController
@RequestMapping("/api/ai/admin/usage")
class AdminUsageController {

    static final ZoneId ZONE = ZoneId.of("Africa/Tunis");
    private static final int MAX_DAYS = 400;
    private static final int EXPORT_ROWS = 50_000;

    /** The filters of every view. Empty: all. */
    record Filter(LocalDate from, LocalDate to, String provider, String model, String feature, String kind, String status,
                  String language, String interviewType, String mode) {
    }

    record Totals(long requests, long failed, long incomplete, BigDecimal costUsd, long tokensIn, long tokensOut, long tokensCached,
                  BigDecimal seconds, BigDecimal characters, long users) {
    }

    record Day(String day, long requests, long failed, long incomplete, BigDecimal costUsd) {
    }

    record Group(String key, String label, long requests, long failed, long incomplete, BigDecimal costUsd, long tokensIn,
                 long tokensOut) {
    }

    /**
     * Interviews of the period (started in it). completed: their report was written; abandoned: open, nothing for
     * abandonAfterHours; costs are those of completed interviews whose every line has a known cost (partial: some lines
     * have none, their cost is a minimum).
     */
    record Interviews(long started, long completed, long abandoned, long open, long deleted, long failedRequests,
                      long completedPartial, BigDecimal costCompletedUsd, BigDecimal averageCompletedUsd,
                      BigDecimal targetUsd, boolean overTarget, int abandonAfterHours) {
    }

    record SessionCost(UUID sessionId, String type, String mode, String language, String status, OffsetDateTime startedAt,
                       long requests, long incomplete, BigDecimal costUsd) {
    }

    record Line(long id, OffsetDateTime at, String kind, String provider, String model, String feature, boolean ok, String error,
                int tokensIn, int tokensOut, int tokensCached, BigDecimal units, String unit, BigDecimal costUsd, String costSource,
                String incomplete, UUID priceId, int ms, UUID sessionId, String language, UUID userId) {
    }

    record Summary(Filter filter, Totals totals, List<Day> days, List<Group> byProvider, List<Group> byModel, List<Group> byFeature,
                   List<Group> byKind, Interviews interviews, List<SessionCost> topSessions, List<Line> topOperations,
                   BigDecimal monthSpentUsd, BigDecimal monthlyBudgetUsd, Map<String, List<String>> choices) {
    }

    record Page(List<Line> lines, long total, int page, int size) {
    }

    record PriceBody(@NotBlank @Size(max = 60) String provider, @NotBlank @Size(max = 120) String model,
                     @NotNull @Pattern(regexp = "token|character|second|request|result") String unit,
                     @DecimalMin("0") BigDecimal inputPer1m, @DecimalMin("0") BigDecimal outputPer1m,
                     @DecimalMin("0") BigDecimal cachedPer1m, @DecimalMin("0") BigDecimal unitPrice,
                     @NotBlank @Size(max = 300) String source) {
    }

    record LimitBody(@NotNull @Pattern(regexp = "provider|internal") String scope, @NotBlank @Size(max = 60) String provider,
                     @NotBlank @Size(max = 80) String metric, @NotNull @DecimalMin("0") BigDecimal value,
                     @NotNull @Pattern(regexp = "minute|hour|day|month|total") String period,
                     @Size(max = 300) String source, @Size(max = 300) String note) {
    }

    record Limit(UUID id, String scope, String provider, String metric, BigDecimal value, String period, String source, String note,
                 OffsetDateTime updatedAt, BigDecimal used) {
    }

    private final JdbcClient jdbc;
    private final Catalog catalog;
    private final ChatGateway gateway;
    private final Prices prices;
    private final Outbox outbox;

    AdminUsageController(JdbcClient jdbc, Catalog catalog, ChatGateway gateway, Prices prices, Outbox outbox) {
        this.jdbc = jdbc;
        this.catalog = catalog;
        this.gateway = gateway;
        this.prices = prices;
        this.outbox = outbox;
    }

    // ---------------------------------------------------------------- filters

    private static Filter filter(LocalDate from, LocalDate to, String provider, String model, String feature, String kind,
                                 String status, String language, String interviewType, String mode) {
        LocalDate end = to == null ? LocalDate.now(ZONE) : to;
        LocalDate start = from == null ? end.minusDays(29) : from;
        if (start.isAfter(end)) {
            throw ApiException.badRequest("bad_dates", "La date de début est après la date de fin.");
        }
        if (start.plusDays(MAX_DAYS).isBefore(end)) {
            throw ApiException.badRequest("too_long", "Choisissez " + MAX_DAYS + " jours au plus.");
        }
        return new Filter(start, end, blank(provider), blank(model), blank(feature), blank(kind), blank(status), blank(language),
                blank(interviewType), blank(mode));
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    /** The where clause on ai.usage u (left join ai.interviews i), and its parameters. */
    private record Where(String sql, List<Object> params) {

        Object[] array() {
            return params.toArray();
        }
    }

    private static Where where(Filter f) {
        StringBuilder sql = new StringBuilder("""
                 u.at >= (cast(? as date))::timestamp at time zone 'Africa/Tunis'
                 and u.at < (cast(? as date) + 1)::timestamp at time zone 'Africa/Tunis'""");
        List<Object> p = new ArrayList<>(List.of(f.from().toString(), f.to().toString()));
        if (f.provider() != null) {
            sql.append(" and lower(coalesce(u.provider, '')) = lower(?)");
            p.add(f.provider());
        }
        if (f.model() != null) {
            sql.append(" and u.model = ?");
            p.add(f.model());
        }
        if (f.feature() != null) {
            sql.append(" and u.task = ?");
            p.add(f.feature());
        }
        if (f.kind() != null) {
            sql.append(" and u.kind = ?");
            p.add(f.kind());
        }
        if (f.status() != null) {
            switch (f.status()) {
                case "ok" -> sql.append(" and u.ok and u.incomplete is null");
                case "failed" -> sql.append(" and not u.ok");
                case "incomplete" -> sql.append(" and u.incomplete is not null");
                default -> throw ApiException.badRequest("bad_status", "Statut inconnu.");
            }
        }
        if (f.language() != null) {
            sql.append(" and coalesce(i.language, u.language) in (?, ?)");
            p.add(f.language());
            p.add("tn".equals(f.language()) ? "ar-TN" : "ar-TN".equals(f.language()) ? "tn" : f.language());
        }
        if (f.interviewType() != null) {
            sql.append(" and i.source = ?");
            p.add(f.interviewType());
        }
        if (f.mode() != null) {
            sql.append(" and i.mode = ?");
            p.add(f.mode());
        }
        return new Where(sql.toString(), p);
    }

    private static final String FROM = " from ai.usage u left join ai.interviews i on i.session_id = u.session_id where ";
    private static final String DAY = "to_char((u.at at time zone 'Africa/Tunis')::date, 'YYYY-MM-DD')";

    // ---------------------------------------------------------------- summary

    @GetMapping("/summary")
    Summary summary(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
                    @RequestParam(required = false) String provider, @RequestParam(required = false) String model,
                    @RequestParam(required = false) String feature, @RequestParam(required = false) String kind,
                    @RequestParam(required = false) String status, @RequestParam(required = false) String language,
                    @RequestParam(required = false) String interviewType, @RequestParam(required = false) String mode) {
        Filter f = filter(from, to, provider, model, feature, kind, status, language, interviewType, mode);
        Where w = where(f);
        Totals totals = jdbc.sql("""
                        select count(*) filter (where u.model is not null) as requests, count(*) filter (where not u.ok) as failed,
                               count(*) filter (where u.incomplete is not null) as incomplete, coalesce(sum(u.cost_usd), 0) as cost,
                               coalesce(sum(u.tokens_in), 0) as tin, coalesce(sum(u.tokens_out), 0) as tout,
                               coalesce(sum(u.tokens_cached), 0) as tcached,
                               coalesce(sum(u.units) filter (where u.unit = 'second'), 0) as seconds,
                               coalesce(sum(u.units) filter (where u.unit = 'character'), 0) as chars,
                               count(distinct u.user_id) as users""" + FROM + w.sql())
                .params(w.array())
                .query((rs, n) -> new Totals(rs.getLong("requests"), rs.getLong("failed"), rs.getLong("incomplete"),
                        rs.getBigDecimal("cost"), rs.getLong("tin"), rs.getLong("tout"), rs.getLong("tcached"),
                        rs.getBigDecimal("seconds"), rs.getBigDecimal("chars"), rs.getLong("users")))
                .single();
        List<Day> days = jdbc.sql("select " + DAY + " " + """
                         as day, count(*) filter (where u.model is not null) as requests, count(*) filter (where not u.ok) as failed,
                         count(*) filter (where u.incomplete is not null) as incomplete, coalesce(sum(u.cost_usd), 0) as cost""" + FROM
                        + w.sql() + " group by 1 order by 1")
                .params(w.array())
                .query((rs, n) -> new Day(rs.getString("day"), rs.getLong("requests"), rs.getLong("failed"), rs.getLong("incomplete"),
                        rs.getBigDecimal("cost")))
                .list();
        List<Group> byProvider = group("coalesce(u.provider, '—')", w);
        List<Group> byModel = group("coalesce(u.provider, '—') || ' · ' || coalesce(u.model, '—')", w);
        List<Group> byFeature = group("u.task", w).stream()
                .map(g -> new Group(g.key(), Tasks.find(g.key()).map(Tasks.Task::label).orElse(featureLabel(g.key())), g.requests(),
                        g.failed(), g.incomplete(), g.costUsd(), g.tokensIn(), g.tokensOut()))
                .toList();
        List<Group> byKind = group("u.kind", w).stream()
                .map(g -> new Group(g.key(), KIND_LABEL.getOrDefault(g.key(), g.key()), g.requests(), g.failed(), g.incomplete(),
                        g.costUsd(), g.tokensIn(), g.tokensOut()))
                .toList();
        Catalog.Settings settings = catalog.settings();
        return new Summary(f, totals, days, byProvider, byModel, byFeature, byKind, interviews(f, settings), topSessions(f, w),
                lines(w, "u.cost_usd desc nulls last, u.at desc", 15, 0), gateway.monthSpent(), settings.monthlyBudgetUsd(), choices());
    }

    private static final Map<String, String> KIND_LABEL = Map.of("chat", "Texte (IA)", "stt", "Voix → texte", "tts", "Texte → voix",
            "live", "Appel vocal en direct", "api", "Autres API");

    private static String featureLabel(String feature) {
        return switch (feature) {
            case "voice.transcribe" -> "Voix : réponse enregistrée vers texte";
            case "voice.live" -> "Voix : appel, écoute nextrole";
            case "voice.speak" -> "Voix : lecture des questions";
            case "voice.live.ear" -> "Appel en direct : écoute";
            case "voice.live.voice" -> "Appel en direct : voix de la recruteuse";
            default -> feature;
        };
    }

    private List<Group> group(String key, Where w) {
        return jdbc.sql("select " + key + " " + """
                         as k, count(*) filter (where u.model is not null) as requests, count(*) filter (where not u.ok) as failed,
                         count(*) filter (where u.incomplete is not null) as incomplete, coalesce(sum(u.cost_usd), 0) as cost,
                         coalesce(sum(u.tokens_in), 0) as tin, coalesce(sum(u.tokens_out), 0) as tout""" + FROM + w.sql()
                        + " group by 1 order by cost desc, requests desc limit 40")
                .params(w.array())
                .query((rs, n) -> new Group(rs.getString("k"), rs.getString("k"), rs.getLong("requests"), rs.getLong("failed"),
                        rs.getLong("incomplete"), rs.getBigDecimal("cost"), rs.getLong("tin"), rs.getLong("tout")))
                .list();
    }

    /** The interviews started in the period, with the filters that apply to interviews. */
    private Interviews interviews(Filter f, Catalog.Settings settings) {
        StringBuilder sql = new StringBuilder("""
                with s as (
                    select i.*,
                           (select max(u.at) from ai.usage u where u.session_id = i.session_id) as last_at,
                           (select coalesce(sum(u.cost_usd), 0) from ai.usage u where u.session_id = i.session_id) as cost,
                           (select count(*) from ai.usage u where u.session_id = i.session_id and u.incomplete is not null) as incomplete,
                           (select count(*) from ai.usage u where u.session_id = i.session_id and not u.ok) as failed
                    from ai.interviews i
                    where i.started_at >= (cast(? as date))::timestamp at time zone 'Africa/Tunis'
                      and i.started_at < (cast(? as date) + 1)::timestamp at time zone 'Africa/Tunis'""");
        List<Object> p = new ArrayList<>(List.of(f.from().toString(), f.to().toString()));
        if (f.language() != null) {
            sql.append(" and i.language = ?");
            p.add("ar-TN".equals(f.language()) ? "tn" : f.language());
        }
        if (f.interviewType() != null) {
            sql.append(" and i.source = ?");
            p.add(f.interviewType());
        }
        if (f.mode() != null) {
            sql.append(" and i.mode = ?");
            p.add(f.mode());
        }
        sql.append("""
                )
                select count(*) as started,
                       count(*) filter (where completed_at is not null) as completed,
                       count(*) filter (where completed_at is null and deleted_at is null
                                        and greatest(started_at, coalesce(last_at, started_at)) < now() - make_interval(hours => ?)) as abandoned,
                       count(*) filter (where completed_at is null and deleted_at is not null) as deleted,
                       coalesce(sum(failed), 0) as failed,
                       count(*) filter (where completed_at is not null and incomplete > 0) as partial,
                       coalesce(sum(cost) filter (where completed_at is not null), 0) as cost_completed,
                       avg(cost) filter (where completed_at is not null and incomplete = 0) as average
                from s""");
        p.add(settings.abandonAfterHours());
        return jdbc.sql(sql.toString()).params(p.toArray()).query((rs, n) -> {
            long started = rs.getLong("started");
            long completed = rs.getLong("completed");
            long abandoned = rs.getLong("abandoned");
            long deleted = rs.getLong("deleted");
            BigDecimal average = rs.getBigDecimal("average");
            BigDecimal target = settings.targetCostPerInterviewUsd();
            boolean over = target != null && average != null && average.compareTo(target) > 0;
            return new Interviews(started, completed, abandoned, Math.max(0, started - completed - abandoned - deleted), deleted,
                    rs.getLong("failed"), rs.getLong("partial"), rs.getBigDecimal("cost_completed"),
                    average == null ? null : average.setScale(6, java.math.RoundingMode.HALF_UP), target, over,
                    settings.abandonAfterHours());
        }).single();
    }

    private List<SessionCost> topSessions(Filter f, Where w) {
        int hours = catalog.settings().abandonAfterHours();
        return jdbc.sql("""
                        select u.session_id, i.source, i.mode, coalesce(i.language, max(u.language)) as language, i.started_at,
                               i.completed_at, i.deleted_at, max(u.at) as last_at, count(*) as requests,
                               count(*) filter (where u.incomplete is not null) as incomplete, coalesce(sum(u.cost_usd), 0) as cost
                        """ + FROM + w.sql() + " " + """
                         and u.session_id is not null
                        group by u.session_id, i.source, i.mode, i.language, i.started_at, i.completed_at, i.deleted_at
                        order by cost desc, requests desc limit 15""")
                .params(w.array())
                .query((rs, n) -> {
                    OffsetDateTime last = rs.getObject("last_at", OffsetDateTime.class);
                    String state = rs.getObject("completed_at") != null ? "completed"
                            : rs.getObject("deleted_at") != null ? "deleted"
                            : rs.getObject("started_at") == null ? "unknown"
                            : last != null && last.isBefore(OffsetDateTime.now().minusHours(hours)) ? "abandoned" : "open";
                    return new SessionCost(rs.getObject("session_id", UUID.class), rs.getString("source"), rs.getString("mode"),
                            rs.getString("language"), state, rs.getObject("started_at", OffsetDateTime.class), rs.getLong("requests"),
                            rs.getLong("incomplete"), rs.getBigDecimal("cost"));
                })
                .list();
    }

    private List<Line> lines(Where w, String order, int limit, int offset) {
        List<Object> p = new ArrayList<>(w.params());
        p.add(limit);
        p.add(offset);
        return jdbc.sql("""
                        select u.id, u.at, u.kind, u.provider, u.model, u.task, u.ok, u.error, u.tokens_in, u.tokens_out, u.tokens_cached,
                               u.units, u.unit, u.cost_usd, u.cost_source, u.incomplete, u.price_id, u.ms, u.session_id, u.language, u.user_id
                        """ + FROM + w.sql() + " order by " + order + " limit ? offset ?")
                .params(p.toArray())
                .query((rs, n) -> new Line(rs.getLong("id"), rs.getObject("at", OffsetDateTime.class), rs.getString("kind"),
                        rs.getString("provider"), rs.getString("model"), rs.getString("task"), rs.getBoolean("ok"), rs.getString("error"),
                        rs.getInt("tokens_in"), rs.getInt("tokens_out"), rs.getInt("tokens_cached"), rs.getBigDecimal("units"),
                        rs.getString("unit"), rs.getBigDecimal("cost_usd"), rs.getString("cost_source"), rs.getString("incomplete"),
                        rs.getObject("price_id", UUID.class), rs.getInt("ms"), rs.getObject("session_id", UUID.class),
                        rs.getString("language"), rs.getObject("user_id", UUID.class)))
                .list();
    }

    /** What the filters can take, from the lines themselves. */
    private Map<String, List<String>> choices() {
        Map<String, List<String>> out = new LinkedHashMap<>();
        out.put("provider", jdbc.sql("select distinct provider from ai.usage where provider is not null order by 1").query(String.class).list());
        out.put("model", jdbc.sql("select distinct model from ai.usage where model is not null order by 1").query(String.class).list());
        out.put("feature", jdbc.sql("select distinct task from ai.usage order by 1").query(String.class).list());
        out.put("language", jdbc.sql("""
                        select distinct l from (select language as l from ai.usage union select language from ai.interviews) x
                        where l is not null order by 1""").query(String.class).list());
        return out;
    }

    // ---------------------------------------------------------------- logs and export

    @GetMapping("/logs")
    Page logs(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
              @RequestParam(required = false) String provider, @RequestParam(required = false) String model,
              @RequestParam(required = false) String feature, @RequestParam(required = false) String kind,
              @RequestParam(required = false) String status, @RequestParam(required = false) String language,
              @RequestParam(required = false) String interviewType, @RequestParam(required = false) String mode,
              @RequestParam(required = false) UUID session,
              @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size,
              @RequestParam(defaultValue = "recent") String sort) {
        Filter f = filter(from, to, provider, model, feature, kind, status, language, interviewType, mode);
        Where w = where(f);
        if (session != null) {
            List<Object> p = new ArrayList<>(w.params());
            p.add(session);
            w = new Where(w.sql() + " and u.session_id = ?", p);
        }
        int n = Math.max(1, Math.min(size, 200));
        int start = Math.max(0, page) * n;
        long total = jdbc.sql("select count(*)" + FROM + w.sql()).params(w.array()).query(Long.class).single();
        String order = "cost".equals(sort) ? "u.cost_usd desc nulls last, u.at desc" : "u.at desc, u.id desc";
        return new Page(lines(w, order, n, start), total, Math.max(0, page), n);
    }

    @GetMapping(path = "/export.csv", produces = "text/csv")
    ResponseEntity<byte[]> export(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
                                  @RequestParam(required = false) String provider, @RequestParam(required = false) String model,
                                  @RequestParam(required = false) String feature, @RequestParam(required = false) String kind,
                                  @RequestParam(required = false) String status, @RequestParam(required = false) String language,
                                  @RequestParam(required = false) String interviewType, @RequestParam(required = false) String mode) {
        Filter f = filter(from, to, provider, model, feature, kind, status, language, interviewType, mode);
        List<Line> lines = lines(where(f), "u.at desc, u.id desc", EXPORT_ROWS, 0);
        StringBuilder csv = new StringBuilder("﻿");
        csv.append("id,at,kind,provider,model,feature,ok,error,tokens_in,tokens_out,tokens_cached,units,unit,cost_usd,cost_source,")
                .append("incomplete,price_version,ms,session_id,language,user_id\n");
        for (Line l : lines) {
            csv.append(String.join(",", List.of(String.valueOf(l.id()), l.at().toString(), cell(l.kind()), cell(l.provider()),
                    cell(l.model()), cell(l.feature()), String.valueOf(l.ok()), cell(l.error()), String.valueOf(l.tokensIn()),
                    String.valueOf(l.tokensOut()), String.valueOf(l.tokensCached()), l.units() == null ? "" : l.units().toPlainString(),
                    cell(l.unit()), l.costUsd() == null ? "" : l.costUsd().toPlainString(), cell(l.costSource()), cell(l.incomplete()),
                    l.priceId() == null ? "" : l.priceId().toString(), String.valueOf(l.ms()),
                    l.sessionId() == null ? "" : l.sessionId().toString(), cell(l.language()),
                    l.userId() == null ? "" : l.userId().toString()))).append('\n');
        }
        String name = "nextrole-consommation-" + f.from() + "-" + f.to() + ".csv";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** A CSV cell; a value starting with = + - @ is kept as text (no formula in a spreadsheet). */
    static String cell(String v) {
        if (v == null) {
            return "";
        }
        String s = v.matches("^[=+\\-@\\t\\r].*") ? "'" + v : v;
        return s.matches(".*[\",\\n\\r].*") ? '"' + s.replace("\"", "\"\"") + '"' : s;
    }

    // ---------------------------------------------------------------- prices

    @GetMapping("/prices")
    List<Prices.Version> prices() {
        return prices.all();
    }

    /** A new version from now; lines already written keep theirs. */
    @PostMapping("/prices")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, UUID> setPrice(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PriceBody body) {
        boolean tokens = "token".equals(body.unit());
        if (tokens && (body.inputPer1m() == null || body.outputPer1m() == null)) {
            throw ApiException.badRequest("price_required", "Le prix des jetons lus et écrits est obligatoire.");
        }
        if (!tokens && body.unitPrice() == null) {
            throw ApiException.badRequest("price_required", "Le prix de l’unité est obligatoire.");
        }
        UUID id = prices.set(new Prices.NewPrice(body.provider().strip(), body.model().strip(), body.unit(),
                tokens ? body.inputPer1m() : null, tokens ? body.outputPer1m() : null, tokens ? body.cachedPer1m() : null,
                tokens ? null : body.unitPrice(), body.source().strip()), UUID.fromString(jwt.getSubject()));
        outbox.audit("ai.price_set", "ai_price", id, Map.of("provider", body.provider().strip(), "model", body.model().strip()));
        return Map.of("id", id);
    }

    // ---------------------------------------------------------------- limits

    @GetMapping("/limits")
    List<Limit> limits() {
        return jdbc.sql("""
                        select l.*, (select case
                                   when l.metric = 'cost_usd' then coalesce(sum(u.cost_usd), 0)
                                   when l.metric = 'tokens' then coalesce(sum(u.tokens_in + u.tokens_out), 0)
                                   else count(*) end
                               from ai.usage u
                               where lower(coalesce(u.provider, '')) = lower(l.provider) and u.model is not null
                                 and u.at >= case when l.period = 'total' then '-infinity'::timestamptz else now() - ('1 ' || l.period)::interval end) as used
                        from ai.limits l order by l.scope, lower(l.provider), l.metric""")
                .query((rs, n) -> new Limit(rs.getObject("id", UUID.class), rs.getString("scope"), rs.getString("provider"),
                        rs.getString("metric"), rs.getBigDecimal("value"), rs.getString("period"), rs.getString("source"),
                        rs.getString("note"), rs.getObject("updated_at", OffsetDateTime.class), rs.getBigDecimal("used")))
                .list();
    }

    /** A provider's limit needs the page that says it (https): a limit is never guessed. */
    @PostMapping("/limits")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, UUID> addLimit(@Valid @RequestBody LimitBody body) {
        if ("provider".equals(body.scope()) && (body.source() == null || !body.source().strip().startsWith("https://"))) {
            throw ApiException.badRequest("source_required", "Une limite du fournisseur demande l’adresse https:// de la page qui la donne.");
        }
        UUID id = jdbc.sql("""
                        insert into ai.limits (scope, provider, metric, value, period, source, note) values (?, ?, ?, ?, ?, ?, ?) returning id""")
                .params(body.scope(), body.provider().strip(), body.metric().strip(), body.value(), body.period(),
                        blank(body.source()), blank(body.note()))
                .query(UUID.class).single();
        outbox.audit("ai.limit_added", "ai_limit", id, Map.of("scope", body.scope(), "provider", body.provider().strip()));
        return Map.of("id", id);
    }

    @DeleteMapping("/limits/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteLimit(@PathVariable UUID id) {
        if (jdbc.sql("delete from ai.limits where id = ?").param(id).update() == 0) {
            throw ApiException.notFound();
        }
        outbox.audit("ai.limit_deleted", "ai_limit", id, Map.of());
    }
}
