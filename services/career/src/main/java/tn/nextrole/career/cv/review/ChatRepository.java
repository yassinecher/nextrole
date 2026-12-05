package tn.nextrole.career.cv.review;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** SQL on career.cv_chat_messages. Every query names the candidate and the CV, on top of row-level security. */
@Repository
class ChatRepository {

    record Message(UUID id, String role, String text, String lang, JsonNode edits, JsonNode questions, JsonNode decisions,
                   int refused, int cvVersion, OffsetDateTime createdAt) {
    }

    /** Messages kept per CV; older ones are dropped. */
    static final int KEPT = 100;

    private static final String COLUMNS = """
            id, role, text, lang, edits::text as edits, questions::text as questions, decisions::text as decisions, refused,
            cv_version, created_at""";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    ChatRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    List<Message> list(UUID userId, UUID cvId) {
        return jdbc.sql("select " + COLUMNS + " from career.cv_chat_messages where user_id = ? and cv_id = ? order by created_at, id")
                .params(userId, cvId)
                .query((rs, n) -> row(rs))
                .list();
    }

    Optional<Message> get(UUID userId, UUID cvId, UUID messageId) {
        return jdbc.sql("select " + COLUMNS + " from career.cv_chat_messages where user_id = ? and cv_id = ? and id = ?")
                .params(userId, cvId, messageId)
                .query((rs, n) -> row(rs))
                .optional();
    }

    UUID add(UUID userId, UUID cvId, String role, String text, String lang, JsonNode edits, JsonNode questions, int refused,
             int cvVersion) {
        UUID id = jdbc.sql("""
                        insert into career.cv_chat_messages (user_id, cv_id, role, text, lang, edits, questions, refused, cv_version)
                        values (?, ?, ?, ?, ?, cast(? as jsonb), cast(? as jsonb), ?, ?) returning id""")
                .params(userId, cvId, role, text, lang, json.writeValueAsString(edits), json.writeValueAsString(questions), refused,
                        cvVersion)
                .query(UUID.class)
                .single();
        jdbc.sql("""
                        delete from career.cv_chat_messages where user_id = ? and cv_id = ? and id not in (
                            select id from career.cv_chat_messages where user_id = ? and cv_id = ? order by created_at desc, id limit ?)""")
                .params(userId, cvId, userId, cvId, KEPT)
                .update();
        return id;
    }

    void decided(UUID userId, UUID messageId, JsonNode decisions) {
        jdbc.sql("update career.cv_chat_messages set decisions = decisions || cast(? as jsonb) where user_id = ? and id = ?")
                .params(json.writeValueAsString(decisions), userId, messageId)
                .update();
    }

    /** Deletes the chat of one CV (« Effacer la discussion »). */
    void clear(UUID userId, UUID cvId) {
        jdbc.sql("delete from career.cv_chat_messages where user_id = ? and cv_id = ?").params(userId, cvId).update();
    }

    private Message row(ResultSet rs) throws SQLException {
        return new Message(rs.getObject("id", UUID.class), rs.getString("role"), rs.getString("text"), rs.getString("lang"),
                json.readTree(rs.getString("edits")), json.readTree(rs.getString("questions")), json.readTree(rs.getString("decisions")),
                rs.getInt("refused"), rs.getInt("cv_version"), rs.getObject("created_at", OffsetDateTime.class));
    }
}
