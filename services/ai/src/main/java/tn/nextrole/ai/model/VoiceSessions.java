package tn.nextrole.ai.model;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.ApiException;

/**
 * The minutes of voice (ai.voice_sessions, V3): a call opens a row with a grant, beats while connected, ends. The time is
 * the server's: between two beats, at most {@link #MAX_GAP}; never more than the grant. A refresh closes the open row (its
 * time stays counted) and opens a new one, with what is left: nothing is given twice.
 */
@Service
public class VoiceSessions {

    /** The browser beats every 10 s; a longer gap is a lost connection, counted up to this. */
    static final int MAX_GAP = 20;
    /** No beat for that long: the call is over (closed when next read). */
    static final Duration STALE = Duration.ofMinutes(2);
    /** Under that, no call opens: it would end at once. */
    static final int MIN_GRANT = 15;
    /** Calls opened and never connected, per day: past it, a broken or looping page stops asking for doors. */
    static final int UNCONNECTED_PER_DAY = 10;

    public record Opened(UUID id, int grantedSeconds, Integer sessionLeftSeconds, String limitedBy) {
    }

    public record Beat(int usedSeconds, int leftSeconds, boolean stop, String reason) {
    }

    private final JdbcClient jdbc;
    private final Rls rls;
    private final Quotas quotas;
    private final TransactionTemplate tx;

    VoiceSessions(JdbcClient jdbc, Rls rls, Quotas quotas, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.rls = rls;
        this.quotas = quotas;
        this.tx = tx;
    }

    /** Seconds used today, this week, this month (Tunis time). Closes the calls that stopped beating. */
    public Quotas.VoiceUse use(UUID userId) {
        ZonedDateTime now = Quotas.now();
        return rls.asSystem(() -> {
            expire(userId);
            return new Quotas.VoiceUse(sum(userId, Quotas.start(Quotas.Period.DAY, now)),
                    sum(userId, Quotas.start(Quotas.Period.WEEK, now)), sum(userId, Quotas.start(Quotas.Period.MONTH, now)));
        });
    }

    private long sum(UUID userId, OffsetDateTime from) {
        return jdbc.sql("select coalesce(sum(used_seconds), 0) from ai.voice_sessions where user_id = ? and opened_at >= ?")
                .params(userId, from).query(Long.class).single();
    }

    private void expire(UUID userId) {
        jdbc.sql("""
                        update ai.voice_sessions set closed_at = now(), end_reason = 'expired'
                        where user_id = ? and closed_at is null and coalesce(last_beat_at, opened_at) < now() - make_interval(secs => ?)""")
                .params(userId, STALE.toSeconds()).update();
    }

    /** Seconds left for one more call of this practice session (null: no session, or no cap per session). */
    public Opened open(UUID userId, UUID practiceSession, String mode) {
        String m = "own".equals(mode) ? "own" : "live";
        try {
            return tx.execute(status -> rls.asSystem(() -> openNow(userId, practiceSession, m)));
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "voice_busy", "Un autre appel est en cours. Réessayez dans un instant.");
        }
    }

    private Opened openNow(UUID userId, UUID practiceSession, String mode) {
        // A refresh or a second tab: the open call ends here, its time stays counted.
        jdbc.sql("""
                        update ai.voice_sessions set closed_at = now(),
                               end_reason = case when coalesce(last_beat_at, opened_at) < now() - make_interval(secs => ?) then 'expired' else 'left' end
                        where user_id = ? and closed_at is null""")
                .params(STALE.toSeconds(), userId).update();
        ZonedDateTime now = Quotas.now();
        long unconnected = jdbc.sql("""
                        select count(*) from ai.voice_sessions where user_id = ? and connected_at is null and opened_at >= ?""")
                .params(userId, Quotas.start(Quotas.Period.DAY, now)).query(Long.class).single();
        if (unconnected >= UNCONNECTED_PER_DAY) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "voice_retry_limit",
                    "Trop d’appels interrompus aujourd’hui. Réessayez demain ou répondez par écrit.");
        }
        Quotas.Limits l = quotas.limitsOf(userId);
        long day = sum(userId, Quotas.start(Quotas.Period.DAY, now));
        long week = sum(userId, Quotas.start(Quotas.Period.WEEK, now));
        long month = sum(userId, Quotas.start(Quotas.Period.MONTH, now));
        long grant = 7200;
        String by = null;
        Quotas.Period period = null;
        Integer dayCap = Quotas.minutes(l.voiceMinutesDay());
        Integer weekCap = Quotas.minutes(l.voiceMinutesWeek());
        Integer monthCap = Quotas.minutes(l.voiceMinutesMonth());
        Integer sessionCap = Quotas.minutes(l.voiceSessionMinutes());
        if (monthCap != null && monthCap - month < grant) {
            grant = monthCap - month;
            by = "month";
            period = Quotas.Period.MONTH;
        }
        if (weekCap != null && weekCap - week < grant) {
            grant = weekCap - week;
            by = "week";
            period = Quotas.Period.WEEK;
        }
        if (dayCap != null && dayCap - day < grant) {
            grant = dayCap - day;
            by = "day";
            period = Quotas.Period.DAY;
        }
        // The token budget of the day and the week: a second of voice counts as voice_tokens_per_second tokens.
        Quotas.VoiceRoom room = quotas.voiceRoom(userId);
        if (room.period() != null && room.seconds() < grant) {
            grant = room.seconds();
            by = room.period() == Quotas.Period.DAY ? "day" : "week";
            period = room.period();
        }
        Integer sessionLeft = null;
        if (sessionCap != null) {
            long inSession = practiceSession == null ? 0 : jdbc.sql(
                            "select coalesce(sum(used_seconds), 0) from ai.voice_sessions where user_id = ? and session_id = ?")
                    .params(userId, practiceSession).query(Long.class).single();
            sessionLeft = (int) Math.max(0, sessionCap - inSession);
            if (sessionLeft <= grant) {
                grant = sessionLeft;
                by = "session";
                period = null;
            }
        }
        grant = Math.max(0, grant);
        if (grant < MIN_GRANT) {
            if ("session".equals(by)) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "quota_reached",
                        "Le temps de voix de cette séance est écoulé. Terminez-la par écrit.");
            }
            throw Quotas.reached(period == null ? Quotas.Period.DAY : period, now);
        }
        UUID id = jdbc.sql("""
                        insert into ai.voice_sessions (user_id, plan, session_id, mode, granted_seconds)
                        values (?, ?, ?, ?, ?) returning id""")
                .params(userId, l.code(), practiceSession, mode, (int) grant).query(UUID.class).single();
        return new Opened(id, (int) grant, sessionLeft, by);
    }

    /** One beat: the time since the last one (at most {@link #MAX_GAP}) is added. stop: the grant is used up. */
    public Beat beat(UUID userId, UUID id) {
        return tx.execute(status -> rls.asSystem(() -> advance(userId, id, null)));
    }

    /** The call ended: its last seconds are added and the row is closed. */
    public Beat end(UUID userId, UUID id, String reason) {
        String r = reason != null && java.util.List.of("done", "error", "left").contains(reason) ? reason : "done";
        return tx.execute(status -> rls.asSystem(() -> advance(userId, id, r)));
    }

    private Beat advance(UUID userId, UUID id, String endReason) {
        record Row(int granted, int used, OffsetDateTime connected, OffsetDateTime lastBeat, OffsetDateTime closed, String reason) {
        }
        Row row = jdbc.sql("""
                        select granted_seconds, used_seconds, connected_at, last_beat_at, closed_at, end_reason
                        from ai.voice_sessions where id = ? and user_id = ? for update""")
                .params(id, userId)
                .query((rs, n) -> new Row(rs.getInt(1), rs.getInt(2), rs.getObject(3, OffsetDateTime.class),
                        rs.getObject(4, OffsetDateTime.class), rs.getObject(5, OffsetDateTime.class), rs.getString(6)))
                .optional().orElseThrow(ApiException::notFound);
        if (row.closed() != null) {
            return new Beat(row.used(), Math.max(0, row.granted() - row.used()), true, row.reason());
        }
        OffsetDateTime now = OffsetDateTime.now();
        if (row.connected() == null) {
            if (endReason != null) {
                jdbc.sql("update ai.voice_sessions set closed_at = now(), end_reason = ? where id = ?").params(endReason, id).update();
                return new Beat(0, row.granted(), true, endReason);
            }
            jdbc.sql("update ai.voice_sessions set connected_at = now(), last_beat_at = now() where id = ?").param(id).update();
            return new Beat(0, row.granted(), false, null);
        }
        long gap = Math.max(0, Duration.between(row.lastBeat(), now).toSeconds());
        if (gap > STALE.toSeconds()) {
            // Too late: the call was already over, the time after the last beat is not counted.
            gap = 0;
            endReason = endReason == null ? "expired" : endReason;
        }
        int used = (int) Math.min(row.granted(), row.used() + Math.min(gap, MAX_GAP));
        String reason = endReason != null ? endReason : used >= row.granted() ? "limit" : null;
        jdbc.sql("""
                        update ai.voice_sessions set used_seconds = ?, last_beat_at = now(),
                               closed_at = case when ? then now() end, end_reason = ? where id = ?""")
                .params(used, reason != null, reason, id).update();
        return new Beat(used, row.granted() - used, reason != null, reason);
    }

    /**
     * The seconds the current call may still last, for a Gemini door (its token ends then): a door opens only inside an
     * open call with time left.
     */
    public int requireOpen(UUID userId) {
        Integer left = rls.asSystem(() -> {
            expire(userId);
            return jdbc.sql("""
                            select granted_seconds - used_seconds from ai.voice_sessions
                            where user_id = ? and closed_at is null and used_seconds < granted_seconds""")
                    .param(userId).query(Integer.class).optional().orElse(null);
        });
        if (left == null) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "voice_closed",
                    "L’appel est terminé ou la limite de voix est atteinte.");
        }
        return left;
    }
}
