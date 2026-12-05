package tn.nextrole.career.photo;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL on career.photos; row-level security keeps each candidate to their own. */
@Repository
class PhotoRepository {

    record Photo(String mime, byte[] bytes) {
    }

    private final JdbcClient jdbc;

    PhotoRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Photo> find(UUID userId) {
        return jdbc.sql("select mime, bytes from career.photos where user_id = ?")
                .param(userId)
                .query((rs, n) -> new Photo(rs.getString("mime"), rs.getBytes("bytes")))
                .optional();
    }

    void put(UUID userId, Photo photo) {
        jdbc.sql("""
                        insert into career.photos (user_id, mime, bytes) values (?, ?, ?)
                        on conflict (user_id) do update set mime = excluded.mime, bytes = excluded.bytes, updated_at = now()""")
                .params(userId, photo.mime(), photo.bytes())
                .update();
    }

    void delete(UUID userId) {
        jdbc.sql("delete from career.photos where user_id = ?").param(userId).update();
    }
}
