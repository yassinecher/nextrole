package tn.nextrole.coach.coaching;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.coach.coaching.CoachingRepository.BookingRow;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.EventHandler;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.InternalKey;

/** What account tells coach about coaching: a paid session (a deleted account: see PracticeEvents). Runs as the system. */
@Configuration
class CoachingEvents {

    /** {"bookingId", "orderId", "paidAt"}: the booking waits for the coach's answer. */
    @Bean
    EventHandler coachSessionPaid(BookingService bookings) {
        return new EventHandler() {
            @Override
            public String type() {
                return Event.Types.COACH_SESSION_PAID;
            }

            @Override
            public void handle(Event event) {
                var p = event.payload();
                OffsetDateTime paidAt = p.hasNonNull("paidAt") ? OffsetDateTime.parse(p.get("paidAt").asString()) : event.occurredAt();
                bookings.paid(UUID.fromString(p.get("bookingId").asString()), UUID.fromString(p.get("orderId").asString()), paidAt);
            }
        };
    }

    /** account reads a booking before it asks Konnect for the payment: the amount comes from here, never from the browser. */
    @RestController
    @RequestMapping("/internal/bookings")
    static class InternalBookings {

        private final CoachingRepository repo;
        private final InternalKey key;
        private final Rls rls;

        InternalBookings(CoachingRepository repo, InternalKey key, Rls rls) {
            this.repo = repo;
            this.key = key;
            this.rls = rls;
        }

        @GetMapping("/{id}")
        Map<String, Object> booking(@RequestHeader(name = InternalKey.HEADER, required = false) String presented,
                                    @PathVariable UUID id) {
            key.require(presented);
            BookingRow b = rls.asSystem(() -> repo.booking(id)).orElseThrow(ApiException::notFound);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", b.id());
            result.put("candidateId", b.candidateId());
            result.put("coachId", b.coachId());
            result.put("title", b.formatTitle());
            result.put("priceMillimes", b.priceMillimes());
            result.put("startsAt", b.startsAt());
            result.put("status", b.status());
            result.put("createdAt", b.createdAt());
            return result;
        }
    }
}
