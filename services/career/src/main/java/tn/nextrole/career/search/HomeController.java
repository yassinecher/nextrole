package tn.nextrole.career.search;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.career.apply.ApplicationService;
import tn.nextrole.platform.security.ActorContext;

/**
 * The candidate's home (S01, lot C): in one call, the offers found since the last visit, the best
 * offers for the CV and the last things done on the applications. The figures of the applications
 * themselves come from {@code /api/career/applications}, the coach sessions from coach.
 */
@RestController
class HomeController {

    /** One line of « Activité récente »: an event of one of the candidate's applications. */
    record Activity(UUID applicationId, String title, String company, String kind, String text, String at) {
    }

    record HomeView(int total, int fresh, List<SearchService.Ranked> newest, List<SearchService.Ranked> best,
                    List<String> keywords, String lastRun, List<Activity> activity) {
    }

    private final SearchService search;
    private final ApplicationService applications;
    private final JdbcClient jdbc;

    HomeController(SearchService search, ApplicationService applications, JdbcClient jdbc) {
        this.search = search;
        this.applications = applications;
        this.jdbc = jdbc;
    }

    /** {@code since}: the start of the last visit (ISO date-time); by default, the last 7 days. */
    @GetMapping("/api/career/home")
    HomeView home(@RequestParam(defaultValue = "") String since) {
        UUID me = ActorContext.current().userId();
        OffsetDateTime from = since(since);
        // The same ranking as the search page (≈ 0,25 s), read once
        SearchService.CandidateView all = search.forCandidate(me, "all", 1500, applications.appliedJobs(me));
        List<SearchService.Ranked> fresh = all.items().stream().filter(r -> OffsetDateTime.parse(r.foundAt()).isAfter(from)).toList();
        List<SearchService.Ranked> best = all.items().stream()
                .filter(r -> r.applicationId() == null && !Boolean.FALSE.equals(r.contractFits()) && r.fits())
                .limit(5).toList();
        return new HomeView(all.total(), fresh.size(), fresh.stream().limit(5).toList(), best, all.keywords(), all.lastRun(),
                activity(me));
    }

    private static OffsetDateTime since(String value) {
        OffsetDateTime week = OffsetDateTime.now().minusDays(7);
        if (value.isBlank()) {
            return week;
        }
        try {
            OffsetDateTime at = OffsetDateTime.parse(value);
            // Never older than the offers kept, never in the future
            return at.isBefore(OffsetDateTime.now().minusDays(60)) ? OffsetDateTime.now().minusDays(60)
                    : at.isAfter(OffsetDateTime.now()) ? week : at;
        } catch (DateTimeParseException e) {
            return week;
        }
    }

    /** The last 6 events of the candidate's applications (row-level security keeps them to their own). */
    private List<Activity> activity(UUID me) {
        return jdbc.sql("""
                        select e.application_id, a.title, a.company, e.kind, e.text, e.at
                        from career.application_events e join career.applications a on a.id = e.application_id
                        where e.user_id = ? order by e.at desc, e.id desc limit 6""")
                .param(me)
                .query((rs, n) -> new Activity(rs.getObject("application_id", UUID.class), rs.getString("title"),
                        rs.getString("company"), rs.getString("kind"), rs.getString("text"),
                        rs.getObject("at", OffsetDateTime.class).toString()))
                .list();
    }
}
