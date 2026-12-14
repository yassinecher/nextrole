package tn.nextrole.career.search;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import tn.nextrole.career.apply.Facts;
import tn.nextrole.platform.db.Rls;

/**
 * The offers indexed by nextrole, as « Progresser » (lot CV-3) counts them: the open offers found in
 * the last days whose title fits a wanted role, the same offer on several sites counted once. It only
 * reads what the deep search already stored: nothing is fetched. Kept in memory while the offers do
 * not change ({@link JobRepository#state}).
 */
@Service
public class MarketOffers {

    /** One offer, read once: {@code facts} holds the vocabulary terms its title and text name. */
    public record Offer(UUID id, String title, String company, String source, String url, LocalDate day, Facts.Offer facts) {
    }

    static final int MAX_OFFERS = 3000;
    private static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");

    private final JobRepository jobs;
    private final Rls rls;

    private record Snapshot(String state, int days, List<Offer> offers) {
    }

    private volatile Snapshot snapshot;

    MarketOffers(JobRepository jobs, Rls rls) {
        this.jobs = jobs;
        this.rls = rls;
    }

    /** The offers of the last {@code days} days whose title fits one of {@code roles}; no role: none. */
    public List<Offer> matching(List<String> roles, int days) {
        List<String> wanted = roles.stream().filter(r -> r != null && !r.isBlank()).map(String::strip).toList();
        if (wanted.isEmpty()) {
            return List.of();
        }
        return all(days).stream().filter(o -> Text.relevant(o.title(), wanted)).toList();
    }

    /** The same with a stricter title match ({@link Text#precise}): the offers of this very job, for « Mes métiers ». */
    public List<Offer> precise(List<String> roles, int days) {
        List<String> wanted = roles.stream().filter(r -> r != null && !r.isBlank()).map(String::strip).toList();
        return wanted.isEmpty() ? List.of() : all(days).stream().filter(o -> Text.precise(o.title(), wanted)).toList();
    }

    /** True when {@code title} names one of {@code roles} ({@link Text#precise}). */
    public static boolean names(String title, List<String> roles) {
        return Text.precise(title, roles);
    }

    /** Every open offer of the last {@code days} days, grouped as the search groups them. */
    List<Offer> all(int days) {
        String state = rls.asSystem(() -> jobs.state(days));
        Snapshot s = snapshot;
        if (s != null && s.days() == days && s.state().equals(state)) {
            return s.offers();
        }
        synchronized (this) {
            s = snapshot;
            if (s != null && s.days() == days && s.state().equals(state)) {
                return s.offers();
            }
            List<JobRepository.Job> open = rls.asSystem(() -> jobs.recent(days, MAX_OFFERS));
            List<List<JobRepository.Job>> groups = Duplicates.group(open,
                    j -> new Duplicates.Copy<>(j, j.title(), j.company(), j.location(), j.description()));
            List<Offer> out = new ArrayList<>(groups.size());
            for (List<JobRepository.Job> g : groups) {
                JobRepository.Job j = g.getFirst();
                LocalDate day = j.postedAt() != null ? j.postedAt() : j.foundAt().atZoneSameInstant(TUNIS).toLocalDate();
                out.add(new Offer(j.id(), j.title(), j.company(), j.source(), j.url(), day,
                        Facts.offer(j.title(), j.description() == null ? "" : j.description())));
            }
            List<Offer> offers = List.copyOf(out);
            snapshot = new Snapshot(state, days, offers);
            return offers;
        }
    }
}
