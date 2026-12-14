package tn.nextrole.career.search;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.platform.security.ActorContext;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;

/** « Contact recrutement » of an offer: the public address for applications, with the page that shows it. */
@RestController
@RequestMapping("/api/career/search/{id}/contact")
class ContactController {

    /**
     * @param named  false when the offer hides the company: nothing can be looked for
     * @param status found, no_address, no_site or unreachable; null when nobody has looked yet
     * @param best   the address to write to, or null
     */
    record ContactView(String company, boolean named, String site, String siteSource, String status, OffsetDateTime checkedAt,
                       List<CompanyContacts.Contact> contacts, String best) {

        static ContactView of(CompanyContacts.Company c) {
            CompanyContacts.Contact best = c.best();
            return new ContactView(c.name(), c.named(), c.site(), c.siteSource(), c.status(), c.checkedAt(), c.contacts(), best == null ? null : best.email());
        }
    }

    private final CompanyContacts contacts;
    private final JobRepository jobs;
    private final RateLimiter limits;

    ContactController(CompanyContacts contacts, JobRepository jobs, RateLimiter limits) {
        this.contacts = contacts;
        this.jobs = jobs;
        this.limits = limits;
    }

    /** What is known now. */
    @GetMapping
    ContactView get(@PathVariable UUID id) {
        return ContactView.of(contacts.of(job(id)));
    }

    /** « Chercher le contact »: the company's official site is read, which takes a few seconds. */
    @PostMapping
    ContactView search(@PathVariable UUID id) {
        limits.check("contact:" + ActorContext.current().userId(), 20, Duration.ofHours(1));
        return ContactView.of(contacts.search(job(id)));
    }

    private JobRepository.Job job(UUID id) {
        return jobs.find(id).orElseThrow(ApiException::notFound);
    }
}
