package tn.nextrole.platform.events;

/**
 * A service handles one event type. It runs as the system actor, in a transaction that also records
 * the event in {@code platform.inbox}: a second delivery of the same event is skipped. Throwing sends
 * the event back, then to the service's dead-letter queue after the retries.
 */
public interface EventHandler {

    String type();

    void handle(Event event);
}
