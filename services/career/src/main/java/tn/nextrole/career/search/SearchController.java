package tn.nextrole.career.search;

import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.career.apply.ApplicationService;
import tn.nextrole.platform.security.ActorContext;

/** The offers of the deep search for the candidate (S02, S25) and its runs for the admin (S19). */
@RestController
class SearchController {

    private final SearchService search;
    private final ApplicationService applications;

    SearchController(SearchService search, ApplicationService applications) {
        this.search = search;
        this.applications = applications;
    }

    @GetMapping("/api/career/search")
    SearchService.CandidateView offers(@RequestParam(defaultValue = "all") String zone,
                                       @RequestParam(defaultValue = "60") int limit,
                                       @RequestParam(defaultValue = "0") int page) {
        UUID me = ActorContext.current().userId();
        int size = Math.max(1, Math.min(limit, 100));
        int offset = Math.max(0, Math.min(page, 1000)) * size;
        return search.forCandidate(me, zone, offset, size, applications.appliedJobs(me));
    }

    @GetMapping("/api/career/search/companies")
    SearchService.CompaniesView companies() {
        UUID me = ActorContext.current().userId();
        return search.companies(me, applications.appliedJobs(me));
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
