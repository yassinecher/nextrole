package tn.nextrole.ai.model;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.EventHandler;
import tools.jackson.databind.JsonNode;

/** account owns the plans: ai keeps a copy of their limits and TN prices, and the plan of each account. */
final class PlanEvents {

    private PlanEvents() {
    }

    private static Integer number(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isNumber() ? v.asInt() : null;
    }

    @Component
    static class PlanUpdated implements EventHandler {

        private final JdbcClient jdbc;

        PlanUpdated(JdbcClient jdbc) {
            this.jdbc = jdbc;
        }

        @Override
        public String type() {
            return Event.Types.PLAN_UPDATED;
        }

        @Override
        public void handle(Event event) {
            JsonNode p = event.payload();
            JsonNode l = p.path("limits");
            JsonNode tn = p.path("pricesTn");
            jdbc.sql("""
                            insert into ai.plan_limits (code, name, status, chat_per_day, interviews_per_month, voice_minutes_day,
                                                        voice_minutes_week, voice_minutes_month, voice_session_minutes, cv_analyses_month,
                                                        cv_generations_month, matches_per_day, price_month_minor, price_quarter_minor,
                                                        price_year_minor, tokens_day, tokens_week, updated_at)
                            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now())
                            on conflict (code) do update set name = excluded.name, status = excluded.status,
                                chat_per_day = excluded.chat_per_day, interviews_per_month = excluded.interviews_per_month,
                                voice_minutes_day = excluded.voice_minutes_day, voice_minutes_week = excluded.voice_minutes_week,
                                voice_minutes_month = excluded.voice_minutes_month, voice_session_minutes = excluded.voice_session_minutes,
                                cv_analyses_month = excluded.cv_analyses_month, cv_generations_month = excluded.cv_generations_month,
                                matches_per_day = excluded.matches_per_day, price_month_minor = excluded.price_month_minor,
                                price_quarter_minor = excluded.price_quarter_minor, price_year_minor = excluded.price_year_minor,
                                tokens_day = excluded.tokens_day, tokens_week = excluded.tokens_week, updated_at = now()""")
                    .params(p.path("code").asString(), p.path("name").asString(), p.path("status").asString(),
                            number(l, "chatPerDay"), number(l, "interviewsPerMonth"), number(l, "voiceMinutesDay"),
                            number(l, "voiceMinutesWeek"), number(l, "voiceMinutesMonth"), number(l, "voiceSessionMinutes"),
                            number(l, "cvAnalysesMonth"), number(l, "cvGenerationsMonth"), number(l, "matchesPerDay"),
                            number(tn, "month"), number(tn, "quarter"), number(tn, "year"), number(l, "tokensDay"),
                            number(l, "tokensWeek"))
                    .update();
        }
    }

    @Component
    static class UserPlanChanged implements EventHandler {

        private final JdbcClient jdbc;

        UserPlanChanged(JdbcClient jdbc) {
            this.jdbc = jdbc;
        }

        @Override
        public String type() {
            return Event.Types.USER_PLAN_CHANGED;
        }

        @Override
        public void handle(Event event) {
            JsonNode p = event.payload();
            jdbc.sql("""
                            insert into ai.user_plans (user_id, plan) values (?, ?)
                            on conflict (user_id) do update set plan = excluded.plan, updated_at = now()""")
                    .params(UUID.fromString(p.path("userId").asString()), p.path("plan").asString("free"))
                    .update();
        }
    }
}
