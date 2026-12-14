package tn.nextrole.career.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import tn.nextrole.platform.security.Actor;
import tn.nextrole.platform.security.ActorContext;
import tn.nextrole.platform.security.Role;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.ServiceClients;

/** Several calls at once: at the same time, in the person's name, and one failure takes nothing from the others. */
class TogetherTest {

    @AfterEach
    void nobody() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theCallsRunAtTheSameTimeInTheNameOfThePerson() {
        UUID sarra = UUID.randomUUID();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(
                Jwt.withTokenValue("hers").header("alg", "none").subject(sarra.toString()).build()));
        CountDownLatch all = new CountDownLatch(3);
        Supplier<String> call = () -> {
            all.countDown();
            try {
                // Nobody gets through alone
                assertThat(all.await(5, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return ServiceClients.currentBearer().orElse("nobody") + " " + sarra.equals(ActorContext.current().userId());
        };
        Together.Answers<String> answers = ActorContext.callAs(Actor.of(sarra, Role.CANDIDATE), () -> Together.ask(List.of(call, call, call)));
        assertThat(answers.done()).containsExactly("Bearer hers true", "Bearer hers true", "Bearer hers true");
        assertThat(answers.silent()).isNull();
    }

    @Test
    void whatArrivedIsKeptInTheOrderAsked() {
        Supplier<String> down = () -> {
            throw ApiException.unavailable("ai_unavailable", "L’IA ne répond pas.");
        };
        Together.Answers<String> answers = Together.ask(List.of(() -> "a", down, () -> "c"));
        assertThat(answers.done()).containsExactly("a", "c");
        assertThat(answers.silent().code()).isEqualTo("ai_unavailable");
        assertThatThrownBy(() -> Together.ask(List.<Supplier<String>>of(() -> {
            throw new IllegalArgumentException("a bug is not a silence");
        }))).isInstanceOf(IllegalArgumentException.class);
    }
}
