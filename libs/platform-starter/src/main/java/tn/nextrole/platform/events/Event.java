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
        /** A plan's status, limits or TN prices changed (account owns the plans; ai keeps a copy to count against). */
        public static final String PLAN_UPDATED = "account.plan_updated";
        /** {"userId", "plan"}: an account moved to another plan. */
        public static final String USER_PLAN_CHANGED = "account.user_plan_changed";
        /** {"sessionId", "userId", "source", "mode", "language", "startedAt"}: a practice session opened (ai counts interviews). */
        public static final String PRACTICE_STARTED = "coach.practice_started";
        /** {"sessionId", "mode", "finishedAt"}: its report (summary) was written: the interview is completed. */
        public static final String PRACTICE_REPORTED = "coach.practice_reported";
        /** {"sessionId"}: the candidate deleted it. */
        public static final String PRACTICE_DELETED = "coach.practice_deleted";
        /**
         * {"userId", "kind", "link"?, "params"?}: account writes a notification for this user (in-app, then e-mail or SMS
         * per the user's choices). Ids and facts only: account writes the text in the user's language.
         */
        public static final String NOTIFY = "notify.requested";

        private Types() {
        }
    }
}
