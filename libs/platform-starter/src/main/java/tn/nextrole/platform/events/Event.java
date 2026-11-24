package tn.nextrole.platform.events;

import java.time.OffsetDateTime;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * An event between services. The payload carries ids and facts only, never a name, an e-mail or a
 * phone number (docs/architecture.md, section 4).
 *
 * @param id         unique; a consumer handles each id once (platform.inbox)
 * @param type       also the routing key, for example {@code account.pass_activated}
 * @param occurredAt when the producer wrote it
 */
public record Event(UUID id, String type, OffsetDateTime occurredAt, JsonNode payload) {

    /** Event types: one place, so producers and consumers agree. */
    public static final class Types {
        public static final String USER_DISABLED = "account.user_disabled";
        public static final String USER_DELETED = "account.user_deleted";
        public static final String PASS_ACTIVATED = "account.pass_activated";
        public static final String COACH_SESSION_PAID = "account.coach_session_paid";
        /** {"userId", "status"}: account gives or takes back the coach role. */
        public static final String COACH_STATUS_CHANGED = "coach.status_changed";
        /** {"bookingId", "orderId", "userId", "amountMillimes", "reason"}: account refunds the order. */
        public static final String BOOKING_REFUND_DUE = "coach.booking_refund_due";
        public static final String AUDIT_ENTRY = "audit.entry";

        private Types() {
        }
    }
}
