package tn.nextrole.account.oauth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.account.AccountProperties;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.InternalKey;

/**
 * For career only (internal key): the GitHub account linked to a user by « Se connecter avec GitHub »,
 * as GitHub's durable numeric id. career then reads that account's public repositories. Never an e-mail.
 */
@RestController
class InternalGithubController {

    record Request(@NotNull UUID userId) {
    }

    private final JdbcClient jdbc;
    private final Rls rls;
    private final InternalKey key;

    InternalGithubController(JdbcClient jdbc, Rls rls, AccountProperties account) {
        this.jdbc = jdbc;
        this.rls = rls;
        this.key = new InternalKey(account.internalApiKey());
    }

    /** {@code {"id": "583231"}}, or 404 when no GitHub account is linked. */
    @PostMapping("/internal/users/github")
    ResponseEntity<Map<String, String>> github(@RequestHeader(name = InternalKey.HEADER, required = false) String presented,
                                               @Valid @RequestBody Request body) {
        key.require(presented);
        return rls.asSystem(() -> jdbc.sql("""
                                select subject from accounts.identities where provider = 'github' and user_id = ?
                                order by last_used_at desc limit 1""")
                        .param(body.userId()).query(String.class).optional())
                .map(id -> ResponseEntity.ok(Map.of("id", id)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
