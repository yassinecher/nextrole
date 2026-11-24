package tn.nextrole.platform.events;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tn.nextrole.platform.db.Rls;
import tools.jackson.databind.json.JsonMapper;

/**
 * Events for services with a database. {@link Outbox} is always there (writing an event needs only
 * the database); publishing and reading need RabbitMQ and {@code nextrole.events.enabled=true}.
 * <ul>
 *   <li>exchange {@code nextrole.events} (topic): the routing key is the event type;</li>
 *   <li>queue {@code <service>.events}, bound to the types the service has a handler for;</li>
 *   <li>queue {@code <service>.events.dlq}: what failed, kept for a person to look at.</li>
 * </ul>
 */
@AutoConfiguration(afterName = {
        "org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration",
        "org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration",
        "org.springframework.boot.rabbitmq.autoconfigure.RabbitAutoConfiguration",
        "org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration"})
@ConditionalOnClass(JdbcTemplate.class)
public class PlatformEventsAutoConfiguration {

    @Bean
    @ConditionalOnBean(JdbcTemplate.class)
    Outbox outbox(JdbcTemplate jdbc, JsonMapper json) {
        return new Outbox(JdbcClient.create(jdbc), json);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(RabbitTemplate.class)
    @ConditionalOnBean(JdbcTemplate.class)
    @ConditionalOnProperty(prefix = "nextrole.events", name = "enabled", havingValue = "true")
    @EnableScheduling
    static class RabbitEvents {

        static final String DEAD_LETTERS = "nextrole.events.dlx";

        @Bean
        OutboxRelay outboxRelay(JdbcTemplate jdbc, PlatformTransactionManager transactions, Rls rls, RabbitTemplate rabbit) {
            return new OutboxRelay(JdbcClient.create(jdbc), new TransactionTemplate(transactions), rls, rabbit);
        }

        @Bean
        String nextroleEventsQueueName(Environment env) {
            return env.getRequiredProperty("spring.application.name") + ".events";
        }

        @Bean
        Declarables nextroleEventsDeclarables(@Qualifier("nextroleEventsQueueName") String queueName,
                                              List<EventHandler> handlers) {
            TopicExchange events = new TopicExchange(OutboxRelay.EXCHANGE, true, false);
            DirectExchange deadLetters = new DirectExchange(DEAD_LETTERS, true, false);
            List<Declarable> all = new ArrayList<>(List.of(events, deadLetters));
            if (!handlers.isEmpty()) {
                Queue queue = QueueBuilder.durable(queueName)
                        .withArguments(Map.of("x-dead-letter-exchange", DEAD_LETTERS,
                                "x-dead-letter-routing-key", queueName + ".dlq"))
                        .build();
                Queue dlq = QueueBuilder.durable(queueName + ".dlq").build();
                all.add(queue);
                all.add(dlq);
                all.add(BindingBuilder.bind(dlq).to(deadLetters).with(queueName + ".dlq"));
                for (EventHandler handler : handlers) {
                    Binding binding = BindingBuilder.bind(queue).to(events).with(handler.type());
                    all.add(binding);
                }
            }
            return new Declarables(all);
        }

        @Bean
        @ConditionalOnBean(EventHandler.class)
        EventListener nextroleEventListener(List<EventHandler> handlers, JdbcTemplate jdbc,
                                            PlatformTransactionManager transactions, Rls rls, JsonMapper json) {
            return new EventListener(handlers, JdbcClient.create(jdbc), new TransactionTemplate(transactions), rls, json);
        }
    }
}
