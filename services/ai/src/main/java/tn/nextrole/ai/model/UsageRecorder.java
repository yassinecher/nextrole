package tn.nextrole.ai.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tn.nextrole.platform.db.Rls;

/**
 * §8: one line in ai.usage for every request to a provider (chat, voice to text, text to voice, live voice, other APIs).
 * The cost is computed once, with the price version in force at that moment, and stored with that version: a later
 * price never changes it. Without a price, or without the provider's usage figures, the line is « incomplete » and its
 * cost stays empty, never 0. Never the prompt, never the answer.
 */
@Service
public class UsageRecorder {

    /**
     * @param kind      chat, stt, tts, live, api
     * @param userId    null for work without a user
     * @param feature   the task (practice.feedback, cv.write…) or the API's use (search.apify…)
     * @param providerId the AI provider's row, when there is one
     * @param usageKnown false when the provider gave no usage figures (tokens are then a guess, or zero)
     * @param units     characters, seconds or requests, for the units that are not tokens
     * @param providerCostUsd the provider's own figure of the cost (Apify), when it gives one
     */
    public record Line(String kind, UUID userId, String feature, UUID providerId, String provider, String model,
                       boolean ok, String error, int tokensIn, int tokensOut, int tokensCached, boolean usageKnown,
                       BigDecimal units, String unit, long ms, UUID sessionId, String language, BigDecimal providerCostUsd) {

        public static Line chat(UUID userId, String feature, UUID providerId, String provider, String model, boolean ok, String error,
                                int in, int out, int cached, boolean usageKnown, long ms, UUID sessionId, String language) {
            return new Line("chat", userId, feature, providerId, provider, model, ok, error, in, out, cached, usageKnown,
                    null, "token", ms, sessionId, language, null);
        }

        public static Line units(String kind, UUID userId, String feature, String provider, String model, boolean ok, String error,
                                 BigDecimal units, String unit, long ms, UUID sessionId, String language) {
            return new Line(kind, userId, feature, null, provider, model, ok, error, 0, 0, 0, units != null, units, unit, ms,
                    sessionId, language, null);
        }
    }

    public record Price(UUID id, String unit, BigDecimal inputPer1m, BigDecimal outputPer1m, BigDecimal cachedPer1m,
                        BigDecimal unitPrice) {
    }

    /** What was written: the line's id, its cost (null when unknown) and why it is incomplete. */
    public record Recorded(Long id, BigDecimal costUsd, String incomplete) {
    }

    private static final Logger log = LoggerFactory.getLogger(UsageRecorder.class);
    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);

    private final JdbcClient jdbc;
    private final Rls rls;

    UsageRecorder(JdbcClient jdbc, Rls rls) {
        this.jdbc = jdbc;
        this.rls = rls;
    }

    /** The price version of a provider's model in force at that moment. */
    public Optional<Price> priceAt(String provider, String model, OffsetDateTime at) {
        if (provider == null || model == null) {
            return Optional.empty();
        }
        return jdbc.sql("""
                        select id, unit, input_per_1m, output_per_1m, cached_per_1m, unit_price from ai.prices
                        where lower(provider) = lower(?) and model = ? and valid_from <= ? and (valid_to is null or valid_to > ?)
                        order by valid_from desc limit 1""")
                .params(provider, model, at, at)
                .query((rs, n) -> new Price(rs.getObject("id", UUID.class), rs.getString("unit"), rs.getBigDecimal("input_per_1m"),
                        rs.getBigDecimal("output_per_1m"), rs.getBigDecimal("cached_per_1m"), rs.getBigDecimal("unit_price")))
                .optional();
    }

    /**
     * The cost of a request with a price, or null when it cannot be known. Cached input tokens are billed at the cached
     * price when the provider has one, else as input.
     */
    static BigDecimal cost(Price price, Line line) {
        if (price == null) {
            return null;
        }
        if ("token".equals(price.unit())) {
            int cached = Math.min(line.tokensCached(), line.tokensIn());
            BigDecimal cachedPrice = price.cachedPer1m() == null ? price.inputPer1m() : price.cachedPer1m();
            return price.inputPer1m().multiply(BigDecimal.valueOf(line.tokensIn() - cached))
                    .add(cachedPrice.multiply(BigDecimal.valueOf(cached)))
                    .add(price.outputPer1m().multiply(BigDecimal.valueOf(line.tokensOut())))
                    .divide(MILLION, 6, RoundingMode.HALF_UP);
        }
        if (line.units() == null || !price.unit().equals(line.unit())) {
            return null;
        }
        return price.unitPrice().multiply(line.units()).setScale(6, RoundingMode.HALF_UP);
    }

    public Recorded record(Line line) {
        try {
            return rls.asSystem(() -> {
                OffsetDateTime now = OffsetDateTime.now();
                // No request reached a provider (no model configured): nothing to pay.
                boolean nothingSent = line.model() == null;
                Price price = nothingSent ? null : priceAt(line.provider(), line.model(), now).orElse(null);
                BigDecimal cost;
                String incomplete = null;
                if (nothingSent) {
                    cost = BigDecimal.ZERO;
                } else if (line.providerCostUsd() != null) {
                    cost = line.providerCostUsd().setScale(6, RoundingMode.HALF_UP);
                } else if (!line.usageKnown()) {
                    cost = null;
                    incomplete = "no_usage";
                } else if (price == null) {
                    cost = null;
                    incomplete = "no_price";
                } else {
                    cost = cost(price, line);
                    if (cost == null) {
                        incomplete = "no_usage";
                    }
                }
                Long id = jdbc.sql("""
                                insert into ai.usage (at, user_id, task, kind, provider_id, provider, model, ok, error, tokens_in, tokens_out,
                                                      tokens_cached, units, unit, price_id, cost_usd, cost_source, incomplete, ms, session_id, language,
                                                      plan)
                                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,
                                        case when cast(? as uuid) is null then null else %s end) returning id""".formatted(Quotas.PLAN_OF))
                        .params(now, line.userId(), cut(line.feature(), 60), line.kind(), line.providerId(), cut(line.provider(), 60),
                                line.model(), line.ok(), cut(line.error(), 60), line.tokensIn(), line.tokensOut(), line.tokensCached(),
                                line.units(), line.unit(), price == null ? null : price.id(), cost,
                                line.providerCostUsd() != null ? "provider" : "price", incomplete,
                                (int) Math.min(line.ms(), Integer.MAX_VALUE), line.sessionId(), cut(line.language(), 8), line.userId(),
                                line.userId())
                        .query(Long.class).single();
                return new Recorded(id, cost, incomplete);
            });
        } catch (RuntimeException e) {
            log.warn("Could not log a provider request", e);
            return new Recorded(null, null, "no_usage");
        }
    }

    /**
     * The usage figures of a request that came later (the live voice: Google gives them to the browser at the end).
     * Only once, only the user's own line, only a line still without figures. The price is the one of the request's time.
     */
    public boolean complete(long id, UUID userId, int tokensIn, int tokensOut, int tokensCached) {
        return rls.asSystem(() -> {
            record Row(OffsetDateTime at, String provider, String model) {
            }
            Optional<Row> row = jdbc.sql("""
                            select at, provider, model from ai.usage
                            where id = ? and user_id = ? and kind = 'live' and incomplete = 'no_usage'""")
                    .params(id, userId)
                    .query((rs, n) -> new Row(rs.getObject("at", OffsetDateTime.class), rs.getString("provider"), rs.getString("model")))
                    .optional();
            if (row.isEmpty()) {
                return false;
            }
            Price price = priceAt(row.get().provider(), row.get().model(), row.get().at()).orElse(null);
            Line line = Line.chat(userId, null, null, row.get().provider(), row.get().model(), true, null, tokensIn, tokensOut,
                    tokensCached, true, 0, null, null);
            BigDecimal cost = price == null || !"token".equals(price.unit()) ? null : cost(price, line);
            return jdbc.sql("""
                            update ai.usage set tokens_in = ?, tokens_out = ?, tokens_cached = ?, unit = 'token', price_id = ?, cost_usd = ?,
                                   incomplete = ? where id = ? and incomplete = 'no_usage'""")
                    .params(tokensIn, tokensOut, tokensCached, price == null ? null : price.id(), cost,
                            cost == null ? "no_price" : null, id)
                    .update() == 1;
        });
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
