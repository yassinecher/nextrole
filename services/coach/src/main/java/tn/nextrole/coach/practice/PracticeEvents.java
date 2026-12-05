package tn.nextrole.coach.practice;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.EventHandler;

/** What account tells coach: a paid Pass Coach, a deleted account. Runs as the system actor. */
@Configuration
class PracticeEvents {

    /** {"userId", "orderId", "days", "paidAt"}: the pass starts when the current one ends. */
    @Bean
    EventHandler passActivated(PracticeRepository repo) {
        return new EventHandler() {
            @Override
            public String type() {
                return Event.Types.PASS_ACTIVATED;
            }

            @Override
            public void handle(Event event) {
                var p = event.payload();
                OffsetDateTime paidAt = p.hasNonNull("paidAt") ? OffsetDateTime.parse(p.get("paidAt").asString()) : event.occurredAt();
                repo.addPass(UUID.fromString(p.get("orderId").asString()), UUID.fromString(p.get("userId").asString()),
                        p.get("days").asInt(), paidAt);
            }
        };
    }

    @Bean
    EventHandler userDeleted(PracticeRepository repo, tn.nextrole.coach.coaching.CoachingRepository coaching,
                             tn.nextrole.coach.coaching.BookingService bookings) {
        return new EventHandler() {
            @Override
            public String type() {
                return Event.Types.USER_DELETED;
            }

            @Override
            public void handle(Event event) {
                UUID userId = UUID.fromString(event.payload().get("userId").asString());
                bookings.closeAccount(userId);
                repo.deleteEverythingOf(userId);
                coaching.deleteEverythingOf(userId);
            }
        };
    }
}
