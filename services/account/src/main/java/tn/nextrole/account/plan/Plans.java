package tn.nextrole.account.plan;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tn.nextrole.account.audit.AuditLog;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.Outbox;
import tn.nextrole.platform.web.ApiException;

/**
 * The plans Free, Pro and Premium (payments.plans, V8). Account owns them: their limits, their prices per country and
 * their status. ai keeps a copy (account.plan_updated) and counts against it.
 *
 * <p>Billing is off (nextrole.payments.billing-enabled=false, the default): Free is the only active plan and every account
 * is on it. A paid plan cannot be turned on and nobody can be moved to it; nothing here takes a payment.
 */
@Service
public class Plans {

    public static final String FREE = "free";
    public static final String TN = "TN";

    /** A price in the currency's smallest unit (millimes for TND): never converted from another currency. */
    public record Price(String country, String currency, String period, int amountMinor) {
    }

    /**
     * A null limit: no limit of that kind. tokensDay and tokensWeek are the budget the candidate sees (one meter, in %);
     * the counts per feature are optional caps for the admin.
     */
    public record Limits(Integer chatPerDay, Integer interviewsPerMonth, Integer voiceMinutesDay, Integer voiceMinutesWeek,
                         Integer voiceMinutesMonth, Integer voiceSessionMinutes, Integer cvAnalysesMonth,
                         Integer cvGenerationsMonth, Integer matchesPerDay, Integer tokensDay, Integer tokensWeek) {
    }

    public record Plan(String code, String name, String tagline, List<String> features, String status, int position,
                       Limits limits, List<Price> prices, OffsetDateTime updatedAt) {
    }

    private final JdbcClient jdbc;
    private final Outbox outbox;
    private final AuditLog audit;
    private final boolean billingEnabled;

    Plans(JdbcClient jdbc, Outbox outbox, AuditLog audit,
          @Value("${nextrole.payments.billing-enabled:false}") boolean billingEnabled) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.audit = audit;
        this.billingEnabled = billingEnabled;
    }

    public boolean billingEnabled() {
        return billingEnabled;
    }

    public List<Plan> all() {
        List<Price> none = List.of();
        Map<String, List<Price>> prices = new LinkedHashMap<>();
        jdbc.sql("select plan, country, currency, billing_period, amount_minor from payments.plan_prices order by plan, country, "
                        + "array_position(array['month','quarter','year'], billing_period)")
                .query(rs -> {
                    prices.computeIfAbsent(rs.getString("plan"), k -> new ArrayList<>()).add(new Price(rs.getString("country"),
                            rs.getString("currency"), rs.getString("billing_period"), rs.getInt("amount_minor")));
                });
        return jdbc.sql("select * from payments.plans order by position, code")
                .query((rs, n) -> new Plan(rs.getString("code"), rs.getString("name"), rs.getString("tagline"),
                        Arrays.asList((String[]) rs.getArray("features").getArray()), rs.getString("status"), rs.getInt("position"),
                        new Limits(integer(rs, "chat_per_day"), integer(rs, "interviews_per_month"), integer(rs, "voice_minutes_day"),
                                integer(rs, "voice_minutes_week"), integer(rs, "voice_minutes_month"),
                                integer(rs, "voice_session_minutes"), integer(rs, "cv_analyses_month"),
                                integer(rs, "cv_generations_month"), integer(rs, "matches_per_day"), integer(rs, "tokens_day"),
                                integer(rs, "tokens_week")),
                        prices.getOrDefault(rs.getString("code"), none), rs.getObject("updated_at", OffsetDateTime.class)))
                .list();
    }

    public Plan get(String code) {
        return all().stream().filter(p -> p.code().equals(code)).findFirst().orElseThrow(ApiException::notFound);
    }

    /** The plan an account works with: its own when active, else Free. */
    public String effective(UUID userId) {
        return jdbc.sql("""
                        select coalesce((select p.code from accounts.users u join payments.plans p on p.code = u.plan
                                         where u.id = ? and p.status = 'active'), 'free')""")
                .param(userId).query(String.class).single();
    }

    /** How many accounts on each plan. */
    public Map<String, Long> members() {
        Map<String, Long> out = new LinkedHashMap<>();
        jdbc.sql("select plan, count(*) from accounts.users group by plan")
                .query(rs -> {
                    out.put(rs.getString(1), rs.getLong(2));
                });
        return out;
    }

    /** A change from the admin: any field left null stays as it is. */
    public record Change(String name, String tagline, List<String> features, String status, Limits limits, List<Price> prices) {
    }

    @Transactional
    public Plan update(UUID admin, String code, Change change) {
        Plan before = get(code);
        String status = change.status() == null ? before.status() : change.status();
        if (!List.of("active", "disabled").contains(status)) {
            throw ApiException.badRequest("bad_status", "Statut inconnu.");
        }
        if (FREE.equals(code) && !"active".equals(status)) {
            throw new ApiException(HttpStatus.CONFLICT, "free_required", "Le forfait Gratuit reste toujours actif.");
        }
        if (!FREE.equals(code) && "active".equals(status) && !"active".equals(before.status()) && !billingEnabled) {
            throw new ApiException(HttpStatus.CONFLICT, "billing_disabled",
                    "Le paiement est désactivé : seul le forfait Gratuit peut être actif.");
        }
        Limits l = change.limits() == null ? before.limits() : change.limits();
        check(l);
        List<String> features = change.features() == null ? before.features()
                : change.features().stream().map(String::strip).filter(f -> !f.isEmpty()).toList();
        if (features.size() > 20 || features.stream().anyMatch(f -> f.length() > 120)) {
            throw ApiException.badRequest("bad_features", "20 lignes au plus, 120 caractères chacune.");
        }
        jdbc.sql("""
                        update payments.plans set name = ?, tagline = ?, features = ?, status = ?, chat_per_day = ?,
                               interviews_per_month = ?, voice_minutes_day = ?, voice_minutes_week = ?, voice_minutes_month = ?,
                               voice_session_minutes = ?, cv_analyses_month = ?, cv_generations_month = ?, matches_per_day = ?,
                               tokens_day = ?, tokens_week = ?, updated_at = now(), updated_by = ?
                        where code = ?""")
                .params(change.name() == null ? before.name() : change.name().strip(),
                        change.tagline() == null ? before.tagline() : change.tagline().strip(),
                        features.toArray(String[]::new), status, l.chatPerDay(), l.interviewsPerMonth(), l.voiceMinutesDay(),
                        l.voiceMinutesWeek(), l.voiceMinutesMonth(), l.voiceSessionMinutes(), l.cvAnalysesMonth(),
                        l.cvGenerationsMonth(), l.matchesPerDay(), l.tokensDay(), l.tokensWeek(), admin, code)
                .update();
        if (change.prices() != null) {
            for (Price p : change.prices()) {
                if (!List.of("month", "quarter", "year").contains(p.period()) || p.amountMinor() < 0 || p.amountMinor() > 100_000_000
                        || p.country() == null || !p.country().matches("[A-Z]{2}") || p.currency() == null
                        || !p.currency().matches("[A-Z]{3}")) {
                    throw ApiException.badRequest("bad_price", "Prix invalide.");
                }
                if (FREE.equals(code) && p.amountMinor() != 0) {
                    throw ApiException.badRequest("free_is_free", "Le forfait Gratuit reste à 0.");
                }
                jdbc.sql("""
                                insert into payments.plan_prices (plan, country, currency, billing_period, amount_minor)
                                values (?, ?, ?, ?, ?)
                                on conflict (plan, country, billing_period)
                                do update set currency = excluded.currency, amount_minor = excluded.amount_minor, updated_at = now()""")
                        .params(code, p.country(), p.currency(), p.period(), p.amountMinor())
                        .update();
            }
        }
        Plan after = get(code);
        audit.record("billing.plan_updated", "plan", code, Map.of("status", after.status(), "before", summary(before),
                "after", summary(after)));
        outbox.add(Event.Types.PLAN_UPDATED, event(after));
        if ("disabled".equals(after.status()) && "active".equals(before.status())) {
            // Accounts on a plan turned off go back to Free.
            List<UUID> moved = jdbc.sql("update accounts.users set plan = 'free' where plan = ? returning id").param(code)
                    .query(UUID.class).list();
            moved.forEach(id -> outbox.add(Event.Types.USER_PLAN_CHANGED, Map.of("userId", id, "plan", FREE)));
        }
        return after;
    }

    /** The admin moves an account: only to an active plan (Free, while billing is off). No payment, no charge. */
    @Transactional
    public void assign(UUID userId, String code) {
        Plan plan = get(code);
        if (!"active".equals(plan.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "plan_disabled", "Ce forfait n’est pas actif.");
        }
        int n = jdbc.sql("update accounts.users set plan = ? where id = ?").params(code, userId).update();
        if (n == 0) {
            throw ApiException.notFound();
        }
        audit.record("account.user_plan_changed", "user", userId, Map.of("plan", code));
        outbox.add(Event.Types.USER_PLAN_CHANGED, Map.of("userId", userId, "plan", code));
    }

    static Map<String, Object> event(Plan p) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("code", p.code());
        e.put("name", p.name());
        e.put("status", p.status());
        e.put("limits", p.limits());
        Map<String, Integer> tn = new LinkedHashMap<>();
        p.prices().stream().filter(x -> TN.equals(x.country())).forEach(x -> tn.put(x.period(), x.amountMinor()));
        e.put("pricesTn", tn);
        return e;
    }

    private static Map<String, Object> summary(Plan p) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("limits", p.limits());
        s.put("prices", p.prices().stream().map(x -> x.country() + ":" + x.period() + "=" + x.amountMinor()).toList());
        return s;
    }

    private static void check(Limits l) {
        for (Integer v : new Integer[] {l.chatPerDay(), l.interviewsPerMonth(), l.voiceMinutesDay(), l.voiceMinutesWeek(),
                l.voiceMinutesMonth(), l.cvAnalysesMonth(), l.cvGenerationsMonth(), l.matchesPerDay()}) {
            if (v != null && (v < 0 || v > 100_000)) {
                throw ApiException.badRequest("bad_limit", "Limite invalide.");
            }
        }
        for (Integer v : new Integer[] {l.tokensDay(), l.tokensWeek()}) {
            if (v != null && (v < 0 || v > 1_000_000_000)) {
                throw ApiException.badRequest("bad_limit", "Budget de jetons invalide.");
            }
        }
        if (l.voiceSessionMinutes() != null && (l.voiceSessionMinutes() < 1 || l.voiceSessionMinutes() > 120)) {
            throw ApiException.badRequest("bad_limit", "Durée d’un appel : de 1 à 120 minutes.");
        }
    }

    private static Integer integer(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        int v = rs.getInt(column);
        return rs.wasNull() ? null : v;
    }
}
