package tn.nextrole.career.assistant;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** SQL on the assistant's conversations. Every query names the candidate, on top of row-level security. */
@Repository
class AssistantRepository {

    record Thread(UUID id, String title, OffsetDateTime createdAt, OffsetDateTime updatedAt, int messages) {
    }

    record Message(UUID id, String role, String text, JsonNode tools, JsonNode cards, OffsetDateTime createdAt) {
    }

    /** Conversations kept per candidate, and messages per conversation: the oldest go. */
    static final int THREADS = 50;
    static final int MESSAGES = 200;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    AssistantRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    List<Thread> threads(UUID userId) {
        return jdbc.sql("""
                        select t.id, t.title, t.created_at, t.updated_at,
                               (select count(*) from career.assistant_messages m where m.thread_id = t.id) as messages
                        from career.assistant_threads t where t.user_id = ? order by t.updated_at desc, t.id limit ?""")
                .params(userId, THREADS)
                .query((rs, n) -> new Thread(rs.getObject("id", UUID.class), rs.getString("title"),
                        rs.getObject("created_at", OffsetDateTime.class), rs.getObject("updated_at", OffsetDateTime.class),
                        rs.getInt("messages")))
                .list();
    }

    Optional<Thread> thread(UUID userId, UUID id) {
        return jdbc.sql("select id, title, created_at, updated_at from career.assistant_threads where user_id = ? and id = ?")
                .params(userId, id)
                .query((rs, n) -> new Thread(rs.getObject("id", UUID.class), rs.getString("title"),
                        rs.getObject("created_at", OffsetDateTime.class), rs.getObject("updated_at", OffsetDateTime.class), 0))
                .optional();
    }

    UUID newThread(UUID userId, String title) {
        UUID id = jdbc.sql("insert into career.assistant_threads (user_id, title) values (?, ?) returning id")
                .params(userId, title)
                .query(UUID.class)
                .single();
        jdbc.sql("""
                        delete from career.assistant_threads where user_id = ? and id not in (
                            select id from career.assistant_threads where user_id = ? order by updated_at desc, id limit ?)""")
                .params(userId, userId, THREADS)
                .update();
        return id;
    }

    List<Message> messages(UUID userId, UUID threadId) {
        return jdbc.sql("""
                        select id, role, text, tools::text as tools, cards::text as cards, created_at
                        from career.assistant_messages where user_id = ? and thread_id = ? order by created_at, id""")
                .params(userId, threadId)
                .query((rs, n) -> new Message(rs.getObject("id", UUID.class), rs.getString("role"), rs.getString("text"),
                        json.readTree(rs.getString("tools")), json.readTree(rs.getString("cards")),
                        rs.getObject("created_at", OffsetDateTime.class)))
                .list();
    }

    UUID add(UUID userId, UUID threadId, String role, String text, JsonNode tools, JsonNode cards) {
        UUID id = jdbc.sql("""
                        insert into career.assistant_messages (thread_id, user_id, role, text, tools, cards)
                        values (?, ?, ?, ?, cast(? as jsonb), cast(? as jsonb)) returning id""")
                .params(threadId, userId, role, text, json.writeValueAsString(tools), json.writeValueAsString(cards))
                .query(UUID.class)
                .single();
        jdbc.sql("update career.assistant_threads set updated_at = now() where user_id = ? and id = ?").params(userId, threadId).update();
        jdbc.sql("""
                        delete from career.assistant_messages where user_id = ? and thread_id = ? and id not in (
                            select id from career.assistant_messages where user_id = ? and thread_id = ? order by created_at desc, id limit ?)""")
                .params(userId, threadId, userId, threadId, MESSAGES)
                .update();
        return id;
    }

    boolean delete(UUID userId, UUID threadId) {
        return jdbc.sql("delete from career.assistant_threads where user_id = ? and id = ?").params(userId, threadId).update() > 0;
    }
}
