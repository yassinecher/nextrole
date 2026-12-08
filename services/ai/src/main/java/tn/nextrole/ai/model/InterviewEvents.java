package tn.nextrole.ai.model;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.EventHandler;
import tools.jackson.databind.JsonNode;

/**
 * The practice sessions of coach, to count interviews and their cost (§8). One row per session id: a session resumed or
 * finished twice is still one interview. Completed = its report was written (the first time counts); abandoned = still
 * open after the admin's delay (computed when reading); deleted by the candidate = kept apart.
 */
final class InterviewEvents {

    private InterviewEvents() {
    }

    private static OffsetDateTime time(JsonNode node, String field) {
        String v = node.path(field).asString("");
        return v.isEmpty() ? OffsetDateTime.now() : OffsetDateTime.parse(v);
    }

    private static String text(JsonNode node, String field, String fallback, int max) {
        String v = node.path(field).asString("");
        v = v.isBlank() ? fallback : v;
        return v.length() > max ? v.substring(0, max) : v;
    }

    @Component
    static class Started implements EventHandler {

        private final JdbcClient jdbc;

        Started(JdbcClient jdbc) {
            this.jdbc = jdbc;
        }

        @Override
        public String type() {
            return Event.Types.PRACTICE_STARTED;
        }

        @Override
        public void handle(Event event) {
            JsonNode p = event.payload();
            jdbc.sql("""
                            insert into ai.interviews (session_id, user_id, source, mode, language, started_at)
                            values (?, ?, ?, ?, ?, ?) on conflict (session_id) do nothing""")
                    .params(UUID.fromString(p.path("sessionId").asString()), UUID.fromString(p.path("userId").asString()),
                            text(p, "source", "general", 20), text(p, "mode", "text", 10), text(p, "language", "fr", 8),
                            time(p, "startedAt"))
                    .update();
        }
    }

    @Component
    static class Reported implements EventHandler {

        private final JdbcClient jdbc;

        Reported(JdbcClient jdbc) {
            this.jdbc = jdbc;
        }

        @Override
        public String type() {
            return Event.Types.PRACTICE_REPORTED;
        }

        @Override
        public void handle(Event event) {
            JsonNode p = event.payload();
            // Also opens the row when this event comes first: the same payload as the start, plus the end.
            jdbc.sql("""
                            insert into ai.interviews (session_id, user_id, source, mode, language, started_at, completed_at)
                            values (?, ?, ?, ?, ?, ?, ?)
                            on conflict (session_id) do update set completed_at = coalesce(ai.interviews.completed_at, excluded.completed_at),
                                mode = excluded.mode, updated_at = now()""")
                    .params(UUID.fromString(p.path("sessionId").asString()), UUID.fromString(p.path("userId").asString()),
                            text(p, "source", "general", 20), text(p, "mode", "text", 10), text(p, "language", "fr", 8),
                            time(p, "startedAt"), time(p, "finishedAt"))
                    .update();
        }
    }

    @Component
    static class Deleted implements EventHandler {

        private final JdbcClient jdbc;

        Deleted(JdbcClient jdbc) {
            this.jdbc = jdbc;
        }

        @Override
        public String type() {
            return Event.Types.PRACTICE_DELETED;
        }

        @Override
        public void handle(Event event) {
            jdbc.sql("update ai.interviews set deleted_at = coalesce(deleted_at, now()), updated_at = now() where session_id = ?")
                    .param(UUID.fromString(event.payload().path("sessionId").asString()))
                    .update();
        }
    }
}
