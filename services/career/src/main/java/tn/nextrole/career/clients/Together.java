package tn.nextrole.career.clients;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import tn.nextrole.platform.security.Actor;
import tn.nextrole.platform.security.ActorContext;
import tn.nextrole.platform.web.ApiException;

/**
 * A long answer asked in several short calls at once: the AI writes about 40 words a second, and one call is cut after 75
 * seconds (staging, 2026-12-14: ten jobs in one answer never arrived). Each call runs in the name of the person of this
 * thread; one that fails takes nothing from the others.
 */
public final class Together {

    private static final Logger log = LoggerFactory.getLogger(Together.class);

    /**
     * @param done   what arrived, in the order asked
     * @param silent the first refusal, null when everything arrived
     */
    public record Answers<T>(List<T> done, ApiException silent) {
    }

    private Together() {
    }

    public static <T> Answers<T> ask(List<Supplier<T>> calls) {
        Authentication person = SecurityContextHolder.getContext().getAuthentication();
        Actor actor = ActorContext.current();
        List<T> done = new ArrayList<>();
        ApiException silent = null;
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<T>> running = calls.stream().map(call -> threads.submit(() -> as(person, actor, call))).toList();
            for (Future<T> f : running) {
                try {
                    done.add(f.get());
                } catch (ExecutionException e) {
                    if (!(e.getCause() instanceof ApiException refused)) {
                        throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
                    }
                    log.warn("One call of {} without an answer: {} {}", calls.size(), refused.status(), refused.code());
                    silent = silent == null ? refused : silent;
                } catch (InterruptedException e) {
                    threads.shutdownNow();
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted while the AI writes", e);
                }
            }
        }
        return new Answers<>(List.copyOf(done), silent);
    }

    private static <T> T as(Authentication person, Actor actor, Supplier<T> call) {
        SecurityContext mine = SecurityContextHolder.createEmptyContext();
        mine.setAuthentication(person);
        SecurityContextHolder.setContext(mine);
        try {
            return ActorContext.callAs(actor, call);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
