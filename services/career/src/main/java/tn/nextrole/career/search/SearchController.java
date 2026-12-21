package tn.nextrole.career.search;

import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.career.apply.ApplicationService;
import tn.nextrole.career.path.PathService;
import tn.nextrole.platform.security.ActorContext;

/** The offers of the deep search for the candidate (S02, S25) and its runs for the admin (S19). */
@RestController
class SearchController {

    private final SearchService search;
    private final ApplicationService applications;
    private final Insights insights;
    private final PathService paths;

    SearchController(SearchService search, ApplicationService applications, Insights insights, PathService paths) {
        this.paths = paths;
        this.search = search;
        this.applications = applications;
        this.insights = insights;
    }

    @GetMapping("/api/career/search")
    SearchService.CandidateView offers(@RequestParam(defaultValue = "all") String zone,
                                       @RequestParam(defaultValue = "all") String contract,
                                       @RequestParam(defaultValue = "") String q,
                                       @RequestParam(defaultValue = "best") String sort,
                                       @RequestParam(defaultValue = "0") int days,
                                       @RequestParam(defaultValue = "false") boolean remote,
                                       @RequestParam(defaultValue = "") String source,
                                       @RequestParam(defaultValue = "false") boolean hideApplied,
                                       @RequestParam(defaultValue = "") String city,
                                       @RequestParam(defaultValue = "") String where,
                                       @RequestParam(defaultValue = "") String country,
                                       @RequestParam(defaultValue = "") String mode,
                                       @RequestParam(defaultValue = "") String exp,
                                       @RequestParam(defaultValue = "false") boolean salary,
                                       @RequestParam(defaultValue = "") String lang,
                                       @RequestParam(defaultValue = "false") boolean relocation,
                                       @RequestParam(defaultValue = "false") boolean sponsorship,
                                       @RequestParam(defaultValue = "") String skill,
                                       @RequestParam(defaultValue = "60") int limit,
                                       @RequestParam(defaultValue = "0") int page) {
        UUID me = ActorContext.current().userId();
        int size = Math.max(1, Math.min(limit, 100));
        int offset = Math.max(0, Math.min(page, 1000)) * size;
        var filters = new SearchService.Filters(zone, contract, q.length() > 120 ? q.substring(0, 120) : q, sort,
                Math.max(0, Math.min(days, 90)), remote, source.length() > 60 ? "" : source, hideApplied,
                city.length() > 60 ? "" : city, where.length() > 120 ? where.substring(0, 120) : where,
                new SearchService.More(country.matches("[A-Z]{2}|mine") ? country : "",
                        java.util.List.of("remote", "hybrid", "onsite").contains(mode) ? mode : "",
                        SearchService.EXPERIENCE.contains(exp) ? exp : "", salary,
                        java.util.List.of("fr", "en", "ar").contains(lang) ? lang : "", relocation, sponsorship,
                        skill.length() > 40 ? "" : skill.strip()));
        java.util.List<String> wanted = new java.util.ArrayList<>();
        paths.wanted(me).forEach(w -> {
            wanted.add(w.title());
            wanted.addAll(w.keywords());
        });
        return search.forCandidate(me, filters, offset, size, applications.appliedJobs(me), wanted);
    }

    /** The AI's summary and « pourquoi elle vous va » for one offer: asked once, then kept (lot F). */
    @PostMapping("/api/career/search/{id}/insight")
    Insights.Insight insight(@PathVariable UUID id) {
        return insights.of(ActorContext.current().userId(), id);
    }

    @GetMapping("/api/career/search/companies")
    SearchService.CompaniesView companies(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int limit) {
        UUID me = ActorContext.current().userId();
        int size = Math.max(1, Math.min(limit, 60));
        return search.companies(me, applications.appliedJobs(me), Math.max(0, Math.min(page, 500)) * size, size);
    }

    /** An employer's page: its public offers only (404 when no offer of the last weeks names it). */
    @GetMapping("/api/career/search/companies/{slug}")
    SearchService.CompanyPage company(@PathVariable String slug) {
        UUID me = ActorContext.current().userId();
        return search.company(me, slug, applications.appliedJobs(me)).orElseThrow(tn.nextrole.platform.web.ApiException::notFound);
    }

    @GetMapping("/api/career/admin/search")
    SearchService.AdminView admin() {
        return search.admin();
    }

    @GetMapping("/api/career/admin/overview")
    Map<String, Integer> overview() {
        return search.overview();
    }

    @PostMapping("/api/career/admin/search/run")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, UUID> run() {
        return Map.of("id", search.start(true));
    }
}
