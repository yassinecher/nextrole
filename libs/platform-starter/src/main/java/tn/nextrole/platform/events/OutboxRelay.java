package tn.nextrole.platform.events;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;
import tn.nextrole.platform.db.Rls;

/**
 * Publishes the outbox to the exchange {@code nextrole.events}, oldest first, one batch at a time.
 * Each event waits for RabbitMQ's confirm before it is marked published; if RabbitMQ is down the
 * events stay and the next run tries again. Several replicas share the work (SKIP LOCKED).
 */
public class OutboxRelay {

    public static final String EXCHANGE = "nextrole.events";

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int BATCH = 50;

    private record Pending(UUID id, String type, String payload, OffsetDateTime createdAt) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Rls rls;
    private final RabbitTemplate rabbit;
    private long runs;

    public OutboxRelay(JdbcClient jdbc, TransactionTemplate tx, Rls rls, RabbitTemplate rabbit) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.rls = rls;
        this.rabbit = rabbit;
    }

    @Scheduled(fixedDelayString = "${nextrole.events.relay-delay:1000}", initialDelayString = "${nextrole.events.relay-delay:1000}")
    public void relay() {
        rls.asSystem(() -> {
            tx.executeWithoutResult(status -> publishBatch());
            if (++runs % 3600 == 0) {
                tx.executeWithoutResult(status -> jdbc.sql(
                        "delete from platform.outbox where published_at < now() - interval '7 days'").update());
            }
        });
    }

    private void publishBatch() {
        List<Pending> batch = jdbc.sql("""
                        select id, type, payload::text as payload, created_at from platform.outbox
                        where published_at is null order by created_at limit ? for update skip locked""")
                .param(BATCH)
                .query((rs, n) -> new Pending(rs.getObject("id", UUID.class), rs.getString("type"),
                        rs.getString("payload"), rs.getObject("created_at", OffsetDateTime.class)))
                .list();
        for (Pending event : batch) {
            try {
                rabbit.invoke(ops -> {
                    ops.send(EXCHANGE, event.type(), message(event));
                    ops.waitForConfirmsOrDie(5_000);
                    return null;
                });
                jdbc.sql("update platform.outbox set published_at = now(), attempts = attempts + 1, last_error = null where id = ?")
                        .param(event.id())
                        .update();
            } catch (AmqpException | IllegalStateException e) {
                jdbc.sql("update platform.outbox set attempts = attempts + 1, last_error = left(?, 300) where id = ?")
                        .params(e.getClass().getSimpleName() + ": " + e.getMessage(), event.id())
                        .update();
                log.warn("RabbitMQ did not take event {} ({}); retrying later", event.id(), e.getMessage());
                return;
            }
        }
    }

    private static Message message(Pending event) {
        String body = "{\"id\":\"" + event.id() + "\",\"type\":\"" + event.type() + "\",\"occurredAt\":\""
                + event.createdAt() + "\",\"payload\":" + event.payload() + "}";
        return MessageBuilder.withBody(body.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setContentEncoding("UTF-8")
                .setMessageId(event.id().toString())
                .setType(event.type())
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .build();
    }
}
