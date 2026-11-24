package tn.nextrole.career;

import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tn.nextrole.career.profile.ProfileRepository;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.EventHandler;

/** What account tells career: a deleted account loses everything here. Runs as the system actor. */
@Configuration
class CareerEvents {

    @Bean
    EventHandler userDeleted(ProfileRepository profiles) {
        return new EventHandler() {
            @Override
            public String type() {
                return Event.Types.USER_DELETED;
            }

            @Override
            public void handle(Event event) {
                profiles.deleteEverythingOf(UUID.fromString(event.payload().get("userId").asString()));
            }
        };
    }
}
