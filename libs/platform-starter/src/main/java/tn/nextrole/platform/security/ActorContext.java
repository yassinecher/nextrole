package tn.nextrole.platform.security;

import java.util.function.Supplier;

/** The actor of the current thread. Inside a transaction, use {@code Rls} to change it. */
public final class ActorContext {

    private static final ThreadLocal<Actor> CURRENT = new ThreadLocal<>();

    private ActorContext() {
    }

    public static Actor current() {
        Actor actor = CURRENT.get();
        return actor == null ? Actor.ANONYMOUS : actor;
    }

    public static void set(Actor actor) {
        if (actor == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(actor);
        }
    }

    public static void clear() {
        CURRENT.remove();
    }

    public static <T> T callAs(Actor actor, Supplier<T> work) {
        Actor previous = CURRENT.get();
        CURRENT.set(actor);
        try {
            return work.get();
        } finally {
            set(previous);
        }
    }

    public static void runAs(Actor actor, Runnable work) {
        callAs(actor, () -> {
            work.run();
            return null;
        });
    }
}
