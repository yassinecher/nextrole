package tn.nextrole.platform.events;

import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import tn.nextrole.platform.db.Rls;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reads the service's queue and hands each event to its {@link EventHandler}, once. */
public class EventListener {

    private static final Logger log = LoggerFactory.getLogger(EventListener.class);

    private final Map<String, EventHandler> handlers;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Rls rls;
    private final JsonMapper json;

    public EventListener(java.util.List<EventHandler> handlers, JdbcClient jdbc, TransactionTemplate tx, Rls rls,
                         JsonMapper json) {
        this.handlers = handlers.stream().collect(Collectors.toMap(EventHandler::type, Function.identity()));
        this.jdbc = jdbc;
        this.tx = tx;
        this.rls = rls;
        this.json = json;
    }

    @RabbitListener(queues = "#{@nextroleEventsQueueName}")
    public void onMessage(Message message) {
        Event event = parse(message);
        EventHandler handler = handlers.get(event.type());
        if (handler == null) {
            log.debug("No handler for {}", event.type());
            return;
        }
        rls.asSystem(() -> tx.executeWithoutResult(status -> {
            int first = jdbc.sql("insert into platform.inbox (event_id, type) values (?, ?) on conflict do nothing")
                    .params(event.id(), event.type())
                    .update();
            if (first == 1) {
                handler.handle(event);
            }
        }));
    }

    private Event parse(Message message) {
        try {
            JsonNode node = json.readTree(message.getBody());
            return new Event(UUID.fromString(node.get("id").asString()), node.get("type").asString(),
                    java.time.OffsetDateTime.parse(node.get("occurredAt").asString()), node.get("payload"));
        } catch (RuntimeException e) {
            // A message that cannot be read never will: straight to the dead-letter queue.
            throw new AmqpRejectAndDontRequeueException("Unreadable event", e);
        }
    }
}
