package tn.nextrole.platform.async;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskDecorator;
import tn.nextrole.platform.security.Actor;
import tn.nextrole.platform.security.ActorContext;

/**
 * Asynchronous work (module event listeners, jobs) runs as the system actor: it is set before the
 * listener's transaction opens its connection, so row-level security sees "system".
 */
@Configuration
class AsyncConfig {

    @Bean
    TaskDecorator systemActorTaskDecorator() {
        return runnable -> () -> ActorContext.runAs(Actor.SYSTEM, runnable);
    }
}
