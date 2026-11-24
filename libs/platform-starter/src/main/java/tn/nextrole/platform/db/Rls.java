package tn.nextrole.platform.db;

import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tn.nextrole.platform.security.Actor;
import tn.nextrole.platform.security.ActorContext;

/**
 * Runs a piece of work as another actor, usually {@link Actor#SYSTEM} for a module's own checks
 * (a session lookup, a coach reading what a candidate chose to share). Works inside or outside a
 * transaction.
 */
public class Rls {

    private static final Logger log = LoggerFactory.getLogger(Rls.class);

    private final JdbcTemplate jdbc;

    public Rls(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public <T> T asSystem(Supplier<T> work) {
        return as(Actor.SYSTEM, work);
    }

    public void asSystem(Runnable work) {
        as(Actor.SYSTEM, () -> {
            work.run();
            return null;
        });
    }

    public void as(Actor actor, Runnable work) {
        as(actor, () -> {
            work.run();
            return null;
        });
    }

    public <T> T as(Actor actor, Supplier<T> work) {
        Actor previous = ActorContext.current();
        boolean inTransaction = TransactionSynchronizationManager.isActualTransactionActive();
        ActorContext.set(actor);
        try {
            if (inTransaction) {
                RlsDataSource.apply(jdbc, actor);
            }
            return work.get();
        } finally {
            ActorContext.set(previous);
            if (inTransaction) {
                try {
                    RlsDataSource.apply(jdbc, previous);
                } catch (RuntimeException e) {
                    // The transaction failed and will roll back; the next checkout sets the actor again.
                    log.debug("Could not restore the actor on an aborted transaction", e);
                }
            }
        }
    }
}
