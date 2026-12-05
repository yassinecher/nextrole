package tn.nextrole.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tn.nextrole.account.user.AuthService;
import tn.nextrole.platform.db.Rls;

/** career asks which GitHub account a user linked (CV-3, GitHub projects): with the internal key only. */
class InternalGithubTest extends AccountIntegrationTest {

    @Autowired
    AuthService auth;
    @Autowired
    Rls rls;
    @Autowired
    JdbcClient jdbc;

    @Test
    void theLinkedGithubIdForTheInternalKeyOnly() {
        UUID linked = auth.register("ghlink@example.test", "un-mot-de-passe-long", "Lina").user().id();
        UUID alone = auth.register("ghnone@example.test", "un-mot-de-passe-long", "Nadia").user().id();
        rls.asSystem(() -> jdbc.sql("insert into accounts.identities (provider, subject, user_id, email) values ('github', '98765', ?, ?)")
                .params(linked, "ghlink@example.test").update());

        var found = post("/internal/users/github", "{\"userId\":\"" + linked + "\"}", "X-Internal-Key", INTERNAL_KEY);
        assertThat(found.statusCode()).as(found.body()).isEqualTo(200);
        assertThat(read(found).get("id").asString()).isEqualTo("98765");
        assertThat(found.body()).doesNotContain("@");
        assertThat(post("/internal/users/github", "{\"userId\":\"" + alone + "\"}", "X-Internal-Key", INTERNAL_KEY).statusCode())
                .isEqualTo(404);
        assertThat(post("/internal/users/github", "{\"userId\":\"" + linked + "\"}", "X-Internal-Key", "wrong").statusCode())
                .isEqualTo(403);
        assertThat(post("/internal/users/github", "{\"userId\":\"" + linked + "\"}").statusCode()).isEqualTo(403);
    }
}
