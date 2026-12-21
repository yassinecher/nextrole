package tn.nextrole.career.search;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tn.nextrole.career.apply.Facts;
import tn.nextrole.platform.db.Rls;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Where a company takes applications. The offer's own address comes first; without one, the company's official site is found
 * (in the offer, on its public Keejob page, in Apify's answer, in Wikidata, at last by its name) and its home, careers and
 * contact pages are read, through {@link Fetcher} only: robots.txt, one request a second, never Google, LinkedIn or Facebook.
 * When the site publishes no address for applications, a web search is made through {@link WebSearch}, if one is set up, at most
 * once in two months for one company.
 *
 * <p>An address is kept only when a page really shows it, with that page's link. Nothing is guessed. When the site itself was
 * found by the company's name alone, its addresses are « à vérifier »: no mail leaves to them without the person's yes.
 */
@Service
public class CompanyContacts {

    /**
     * @param kind      recruitment or general
     * @param source    offer, site (the company's own), web (another page, found by a web search) or person (they gave it)
     * @param sourceUrl the offer or the page that shows the address
     * @param status    published, to_check or refused (a mail to it came back)
     */
    public record Contact(String email, String kind, String source, String sourceUrl, String status, OffsetDateTime foundAt) {
    }

    /**
     * @param named     false for « Entreprise anonyme »: nothing can be looked for
     * @param status    found, no_address, no_site or unreachable; null when nobody has looked yet
     * @param hours     the opening hours the site states, or null
     */
    /** careers: its own careers site (careers.dxc.com, its Workday page): applications go there, never by mail. */
    public record Company(String key, String name, boolean named, String site, String siteSource, JsonNode hours, String status,
                          OffsetDateTime checkedAt, List<Contact> contacts, String careers) {

        /**
         * The address to write to: for recruitment first, one read in an offer or on a sure site before one to check. Never a general
         * mailbox that only a web search gave (« contact@ » of a parent group abroad, of a site guessed from the name): it reaches
         * nobody who recruits, and the offer's own « Postuler » is better. The person can still give it themself.
         */
        public Contact best() {
            // A company with its own careers site takes applications there (the user, 2026-12-21): only an address the person gave counts
            return contacts.stream().filter(c -> !"refused".equals(c.status())).filter(c -> careers == null || "person".equals(c.source()))
                    .filter(c -> "person".equals(c.source()) || !("general".equals(c.kind()) && "to_check".equals(c.status())))
                    .min(Comparator.comparing((Contact c) -> !"person".equals(c.source())).thenComparing(c -> "to_check".equals(c.status()))
                            .thenComparing(c -> !"recruitment".equals(c.kind())).thenComparing(c -> !"offer".equals(c.source()))).orElse(null);
        }

        /** The same company, written to at an address the person found themself: for them alone, never kept for anyone else. */
        public Company at(String email) {
            if (email == null) {
                return this;
            }
            List<Contact> all = new ArrayList<>(List.of(new Contact(email, "recruitment", "person", null, "published", OffsetDateTime.now())));
            contacts.stream().filter(c -> !c.email().equals(email)).forEach(all::add);
            return new Company(key, name, named, site, siteSource, hours, status, checkedAt, all, careers);
        }

        /** The same company, where these addresses no longer count: a mail of this person came back from them. */
        public Company without(Set<String> emails) {
            return emails.isEmpty() ? this : new Company(key, name, named, site, siteSource, hours, status, checkedAt, contacts.stream()
                    .map(c -> emails.contains(c.email()) ? new Contact(c.email(), c.kind(), c.source(), c.sourceUrl(), "refused", c.foundAt()) : c).toList(), careers);
        }
    }

    private record Site(String url, String source) {
    }

    /** Who is looked for; job: one of its offers, or null when it has none. */
    private record Who(String key, String name, boolean tunisia, JobRepository.Job job) {
    }

    private static final Logger log = LoggerFactory.getLogger(CompanyContacts.class);
    private static final Pattern ADDRESS = Pattern.compile("[a-z0-9][a-z0-9._%+'-]{0,63}@[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.[a-z]{2,24}");
    private static final Pattern ASKS_FOR_A_CV = Pattern.compile("\\bcv\\b|\\bc\\.v\\b|curriculum|\\bresume|candidat|postul|\\bapply"
            + "|\\bapplication|motivation");
    private static final Pattern KEEJOB_COMPANY = Pattern.compile("\\]\\((https://www\\.keejob\\.com/offres-emploi/entreprises/[^)\\s]+)\\)");
    private static final Pattern KEEJOB_SITE = Pattern.compile("Site web</span>[\\s\\S]{0,600}?href=\"(https?://[^\"]+)\"");
    /** How long an answer stays good, in days, by status. */
    private static final Map<String, Integer> GOOD_FOR = Map.of("found", 60, "no_address", 30, "no_site", 30, "unreachable", 4);
    private static final int PAGES = 5;
    private static final int WEB_DAYS = 60;
    private static final long SECONDS = 40;

    private final CompanyRepository repo;
    private final JobRepository jobs;
    private final Rls rls;
    private final Fetcher fetcher;
    private final WebSearch web;
    private final int perPass;
    /** Off: only what the offers say is used, no site is read. */
    private final boolean looking;
    private final Map<String, Object> locks = new ConcurrentHashMap<>();

    @Autowired
    CompanyContacts(CompanyRepository repo, JobRepository jobs, Rls rls, WebSearch web, @Value("${career.contacts.per-pass:40}") int perPass,
                    @Value("${career.contacts.look:true}") boolean looking) {
        this(repo, jobs, rls, Fetcher.shared(), web, perPass, looking);
    }

    CompanyContacts(CompanyRepository repo, JobRepository jobs, Rls rls, Fetcher fetcher, WebSearch web, int perPass, boolean looking) {
        this.repo = repo;
        this.jobs = jobs;
        this.rls = rls;
        this.fetcher = fetcher;
        this.web = web;
        this.perPass = Math.max(0, Math.min(perPass, 200));
        this.looking = looking;
    }

    // ---------------------------------------------------------------- what the offer says

    /** The address the offer gives for applications, in lower case; null when it gives none that takes them. */
    public static String address(JobRepository.Job job) {
        List<String> given = new ArrayList<>();
        if (job.applyEmail() != null) {
            given.add(job.applyEmail());
        }
        given.addAll(Facts.contactEmails(job.description()));
        return given.stream().map(a -> a.strip().toLowerCase(Locale.ROOT)).filter(CompanyContacts::usable).findFirst().orElse(null);
    }

    public static boolean usable(String address) {
        return address != null && ADDRESS.matcher(address).matches() && ContactPages.takesMail(address);
    }

    /** The address says it (« rh@ », « recrutement@ »), or the sentence before it asks for a CV or an application. */
    public static boolean clearlyForApplications(JobRepository.Job job, String address) {
        if (ContactPages.recruits(address)) {
            return true;
        }
        String text = job.description() == null ? "" : job.description().toLowerCase(Locale.ROOT);
        int at = text.indexOf(address);
        return at >= 0 && ASKS_FOR_A_CV.matcher(Facts.norm(text.substring(Math.max(0, at - 200), at))).find();
    }

    // ---------------------------------------------------------------- reading

    /** What is known now, nothing looked for: the offer's address first, then the company's other ones. */
    public Company of(JobRepository.Job job) {
        return of(who(job));
    }

    /** The same for a company by its name, with or without an offer in nextrole. */
    public Company of(String name) {
        return of(who(name));
    }

    private static Who who(JobRepository.Job job) {
        return new Who(Companies.key(job.company()), job.company() == null ? "" : job.company(), "tunisia".equals(job.zone()), job);
    }

    private Who who(String name) {
        String key = Companies.key(name);
        JobRepository.Job job = Companies.named(key) ? rls.asSystem(() -> jobs.newestOf(key)).orElse(null) : null;
        return job != null ? who(job) : new Who(key, name.strip(), true, null);
    }

    private Company of(Who who) {
        String key = who.key();
        JobRepository.Job job = who.job();
        boolean named = Companies.named(key);
        Company known = named ? rls.asSystem(() -> repo.find(key)).orElse(null) : null;
        Map<String, Contact> all = new LinkedHashMap<>();
        String given = job == null ? null : address(job);
        if (given != null && !Companies.boardAddress(given)) {
            all.put(given, new Contact(given, clearlyForApplications(job, given) ? "recruitment" : "general", "offer", job.url(),
                    rls.asSystem(() -> repo.isRefused(given)) ? "refused" : "published", job.foundAt()));
        }
        if (known != null) {
            for (Contact c : known.contacts()) {
                if (Companies.boardAddress(c.email())) {
                    continue;
                }
                if ("refused".equals(c.status())) {
                    all.put(c.email(), c);
                } else {
                    all.putIfAbsent(c.email(), c);
                }
            }
        }
        return new Company(key, job == null && known != null ? known.name() : who.name(), named, known == null ? null : known.site(),
                known == null ? null : known.siteSource(), known == null ? null : known.hours(), known == null ? null : known.status(),
                known == null ? null : known.checkedAt(), List.copyOf(all.values()), known == null ? null : known.careers());
    }

    /** {@link #of}, after a search when nobody looked lately. Takes a few seconds: never inside a transaction. */
    public Company search(JobRepository.Job job) {
        return search(who(job), false);
    }

    public Company search(String name) {
        return search(who(name), false);
    }

    private Company search(Who who, boolean night) {
        Company now = of(who);
        if (!due(who, now, night)) {
            return now;
        }
        synchronized (locks.computeIfAbsent(now.key(), k -> new Object())) {
            Company again = of(who);
            if (!fresh(again)) {
                look(who, night);
            } else if (webDue(who, again, night)) {
                lookOnTheWeb(who, again, night);
            }
        }
        locks.remove(now.key());
        return of(who);
    }

    private boolean due(Who who, Company now, boolean night) {
        return looking && now.named() && (!fresh(now) || webDue(who, now, night));
    }

    /**
     * A web search is worth it: no address for applications is known, and none was looked for lately. At night, only for the
     * companies here that have no address at all: the searches are counted.
     */
    private boolean webDue(Who who, Company now, boolean night) {
        boolean known = now.contacts().stream().anyMatch(c -> !"refused".equals(c.status()) && (night || "recruitment".equals(c.kind())));
        return !known && webDue(who, night);
    }

    private boolean webDue(Who who, boolean night) {
        return web != null && (!night || who.tunisia()) && web.ready(night) && !rls.asSystem(() -> repo.searchedOnTheWeb(who.key(), WEB_DAYS));
    }

    /** The keys of the companies that publish an address for applications. */
    public List<String> withRecruitment() {
        return repo.withRecruitment();
    }

    /** The opening hours this company's site states, or null. */
    public JsonNode hours(String key) {
        return Companies.named(key) ? rls.asSystem(() -> repo.find(key)).map(Company::hours).orElse(null) : null;
    }

    private static boolean fresh(Company c) {
        return c.status() != null && c.checkedAt().isAfter(OffsetDateTime.now().minusDays(GOOD_FOR.getOrDefault(c.status(), 30)));
    }

    /** Mails of several people to this address came back: nobody is sent there again. key: the company's, or « @address ». */
    public void refused(String key, String name, String email, String sourceUrl) {
        rls.asSystem(() -> repo.refused(key, name, email.toLowerCase(Locale.ROOT), sourceUrl));
    }

    // ---------------------------------------------------------------- looking

    /** A few companies at each pass, those of the newest offers first, so that an offer already shows its contact when it is opened. */
    @Scheduled(cron = "${career.contacts.cron:-}", zone = "Africa/Tunis")
    void pass() {
        if (!looking) {
            return;
        }
        List<JobRepository.Job> due = rls.asSystem(() -> jobs.withoutContact(1500));
        int done = 0;
        Set<String> seen = new HashSet<>();
        for (JobRepository.Job job : due) {
            String key = Companies.key(job.company());
            if (done >= perPass || !Companies.named(key) || !seen.add(key)) {
                continue;
            }
            try {
                Who who = who(job);
                if (due(who, of(who), true)) {
                    search(who, true);
                    done++;
                }
            } catch (RuntimeException e) {
                log.warn("No contact looked for at one company: {}", e.toString());
            }
        }
        log.info("Contacts looked for: {} companies", done);
    }

    private void look(Who who, boolean night) {
        String key = who.key();
        JobRepository.Job job = who.job();
        Instant end = Instant.now().plusSeconds(SECONDS);
        String offerAddress = job == null ? null : address(job);
        Site site = null;
        String status;
        List<Contact> found = new ArrayList<>();
        ObjectNode hours = null;
        try {
            site = siteOf(who);
            if (site == null) {
                status = "no_site";
            } else {
                boolean sure = !"name".equals(site.source());
                String home = fetcher.page(site.url(), null).text();
                if (!sure || "wikidata".equals(site.source())) {
                    // Found by a name: the site must say it is this company, and here
                    boolean same = ContactPages.names(home, key) && (!who.tunisia() || ContactPages.tunisian(home));
                    if (!same && !sure) {
                        throw new NotTheirs();
                    }
                    sure = sure && same;
                }
                hours = ContactPages.hours(home);
                Map<String, Contact> all = new LinkedHashMap<>();
                read(home, site.url(), site.url(), sure, all);
                for (String link : ContactPages.links(home, site.url(), PAGES)) {
                    if (Instant.now().isAfter(end) || all.values().stream().anyMatch(c -> "recruitment".equals(c.kind())) && all.size() >= 2) {
                        break;
                    }
                    try {
                        String page = fetcher.page(link, null).text();
                        read(page, link, site.url(), sure, all);
                        hours = hours == null ? ContactPages.hours(page) : hours;
                    } catch (IOException e) {
                        log.debug("One page of a company's site not read: {}", e.getMessage());
                    }
                }
                found.addAll(all.values());
                status = found.isEmpty() ? "no_address" : "found";
            }
        } catch (NotTheirs e) {
            site = null;
            status = "no_site";
        } catch (Fetcher.Refused e) {
            // robots.txt says no: nothing is read, and it is not asked again for a month
            status = "no_address";
        } catch (IOException | RuntimeException e) {
            log.debug("A company's site does not answer: {}", e.getMessage());
            status = "unreachable";
        }
        boolean searched = false;
        if (found.stream().noneMatch(c -> night || "recruitment".equals(c.kind()))
                && (offerAddress == null || !night && !clearlyForApplications(job, offerAddress)) && webDue(who, night)) {
            Map<String, Contact> more = new LinkedHashMap<>();
            found.forEach(c -> more.put(c.email(), c));
            Seen seen = fromTheWeb(who, site, more, night);
            searched = seen.searched();
            site = seen.site();
            found.clear();
            found.addAll(more.values());
            status = after(status, site, found);
        }
        if (offerAddress != null) {
            found.addFirst(new Contact(offerAddress, clearlyForApplications(job, offerAddress) ? "recruitment" : "general", "offer",
                    job.url(), "published", OffsetDateTime.now()));
            status = "found";
        }
        save(who, site, hours, status, found, searched);
    }

    /** Its site was read lately and gives no address for applications: only the web search is left. */
    private void lookOnTheWeb(Who who, Company now, boolean night) {
        Map<String, Contact> all = new LinkedHashMap<>();
        now.contacts().stream().filter(c -> !"refused".equals(c.status())).forEach(c -> all.put(c.email(), c));
        Seen seen = fromTheWeb(who, now.site() == null ? null : new Site(now.site(), now.siteSource()), all, night);
        if (seen.searched()) {
            List<Contact> found = new ArrayList<>(all.values());
            save(who, seen.site(), null, after(now.status(), seen.site(), found), found, true);
        }
    }

    private static String after(String status, Site site, List<Contact> found) {
        return !found.isEmpty() ? "found" : site != null && "no_site".equals(status) ? "no_address" : status;
    }

    private void save(Who who, Site site, ObjectNode hours, String status, List<Contact> found, boolean searched) {
        rls.asSystem(() -> {
            repo.save(who.key(), who.name(), site == null ? null : site.url(), site == null ? null : site.source(), hours, status, found);
            if (searched) {
                repo.searchedOnTheWeb(who.key());
            }
        });
    }

    /** What a web search gave besides the addresses; searched: false when none could be made. */
    private record Seen(Site site, boolean searched) {
    }

    /**
     * « "Red Tic" recrutement RH email »: what a web search finds. Its own pages are read like the rest of its site; on another
     * page, an address counts only at the company's domain, or when the company's name is in it. The pages that refuse robots
     * (LinkedIn, Facebook) are never opened: only what the search itself shows of them is read. One search at night, two for
     * someone who asks.
     */
    private Seen fromTheWeb(Who who, Site known, Map<String, Contact> all, boolean night) {
        Instant end = Instant.now().plusSeconds(SECONDS);
        Site site = known;
        Set<String> opened = new HashSet<>();
        String place = who.tunisia() ? " Tunisie" : "";
        boolean searched = false;
        for (String words : night ? List.of(" recrutement RH email") : List.of(" recrutement RH email", " careers contact email")) {
            if (Instant.now().isAfter(end) || recruits(all)) {
                break;
            }
            Optional<List<WebSearch.Hit>> hits = web.ask("\"" + who.name().replace("\"", " ") + "\"" + words + place, who.tunisia(), night);
            if (hits.isEmpty()) {
                break;
            }
            searched = true;
            for (WebSearch.Hit h : hits.get()) {
                if (Instant.now().isAfter(end) || recruits(all)) {
                    break;
                }
                String host = ContactPages.host(h.url());
                String shown = h.title() + " " + h.text();
                boolean own = ContactPages.belongs(host, who.key());
                String page = "";
                if (opened.size() < PAGES && opened.add(h.url())) {
                    try {
                        page = fetcher.page(h.url(), null).text();
                    } catch (IOException | RuntimeException e) {
                        log.debug("One result of a web search not read: {}", e.getMessage());
                    }
                }
                if (own && !page.isEmpty() && ContactPages.names(page, who.key())) {
                    boolean here = !who.tunisia() || ContactPages.tunisian(page);
                    if (site == null && here) {
                        site = new Site(ContactPages.root(h.url()), "web");
                    }
                    read(page, h.url(), h.url(), here, all);
                }
                String domain = site == null ? "" : ContactPages.host(site.url());
                for (ContactPages.Address a : ContactPages.mentioned(page.isEmpty() || !ContactPages.names(page, who.key()) ? shown : shown + "\n" + page,
                        who.key(), domain)) {
                    boolean sure = !domain.isEmpty() && ContactPages.sameSite(a.email().substring(a.email().indexOf('@') + 1), domain);
                    all.putIfAbsent(a.email(), new Contact(a.email(), a.kind(), "web", h.url(), sure ? "published" : "to_check", OffsetDateTime.now()));
                }
            }
        }
        return new Seen(site, searched);
    }

    private static boolean recruits(Map<String, Contact> all) {
        return all.values().stream().anyMatch(c -> "recruitment".equals(c.kind()));
    }

    /** The site found by the company's name belongs to someone else. */
    private static final class NotTheirs extends RuntimeException {
        NotTheirs() {
            super("not theirs", null, false, false);
        }
    }

    private static void read(String html, String url, String site, boolean sure, Map<String, Contact> all) {
        for (ContactPages.Address a : ContactPages.addresses(html, ContactPages.host(site), ContactPages.jobsPage(url))) {
            Contact before = all.get(a.email());
            if (before == null || "general".equals(before.kind()) && "recruitment".equals(a.kind())) {
                all.put(a.email(), new Contact(a.email(), a.kind(), "site", url, sure ? "published" : "to_check", OffsetDateTime.now()));
            }
        }
    }

    /** The official site, from the surest source to the least. */
    private Site siteOf(Who who) {
        String key = who.key();
        JobRepository.Job job = who.job();
        if (job != null) {
            Site said = siteOf(key, job);
            if (said != null) {
                return said;
            }
        }
        String open = wikidata(key, who.name());
        if (open != null) {
            return new Site(open, "wikidata");
        }
        String byName = byName(key, who.tunisia());
        return byName == null ? null : new Site(byName, "name");
    }

    /** What one of its offers says, or the site that published it. */
    private Site siteOf(String key, JobRepository.Job job) {
        String written = ContactPages.officialSite(job.description(), key);
        if (written != null) {
            return new Site(written, "offer");
        }
        String address = address(job);
        String domain = address == null ? "" : address.substring(address.indexOf('@') + 1);
        if (ContactPages.belongs(domain, key)) {
            return new Site("https://" + (domain.startsWith("www.") ? "" : "www.") + domain + "/", "offer");
        }
        JobRepository.CompanyLinks links = rls.asSystem(() -> jobs.companyLinks(job.id()));
        if (links != null && links.site() != null && !ContactPages.publishesForOthers(ContactPages.host(links.site()))) {
            String root = ContactPages.root(links.site());
            if (root != null) {
                return new Site(root, "linkedin");
            }
        }
        if ("Keejob".equals(job.source())) {
            String site = keejobSite(job, links == null ? null : links.page());
            if (site != null) {
                return new Site(site, "keejob");
            }
        }
        return null;
    }

    /** The company's public page on Keejob gives its website for about half of them. */
    private String keejobSite(JobRepository.Job job, String page) {
        try {
            String link = page;
            if (link == null) {
                Matcher m = KEEJOB_COMPANY.matcher(fetcher.page(job.url().replaceAll("/+$", "") + ".md", "text/markdown,text/plain").text());
                link = m.find() ? m.group(1) : null;
                if (link != null) {
                    String found = link;
                    rls.asSystem(() -> jobs.companyPage(job.id(), found));
                }
            }
            if (link == null) {
                return null;
            }
            Matcher m = KEEJOB_SITE.matcher(fetcher.page(link, null).text());
            String site = m.find() ? ContactPages.root(Text.decodeEntities(m.group(1))) : null;
            return site == null || ContactPages.publishesForOthers(ContactPages.host(site)) ? null : site;
        } catch (IOException | RuntimeException e) {
            log.debug("No Keejob company page: {}", e.getMessage());
            return null;
        }
    }

    /** The official website Wikidata gives (open data) for a company of exactly this name. */
    private String wikidata(String key, String name) {
        try {
            String api = "https://www.wikidata.org/w/api.php?format=json&action=";
            JsonNode hits = fetcher.api(api + "wbsearchentities&type=item&limit=5&language=fr&uselang=fr&search="
                    + URLEncoder.encode(name.strip(), StandardCharsets.UTF_8)).path("search");
            List<String> ids = hits.valueStream().filter(h -> Companies.key(h.path("label").asString("")).equals(key))
                    .map(h -> h.path("id").asString("")).filter(id -> id.matches("Q\\d+")).limit(3).toList();
            if (ids.isEmpty()) {
                return null;
            }
            JsonNode entities = fetcher.api(api + "wbgetentities&props=claims&ids=" + String.join("%7C", ids)).path("entities");
            for (String id : ids) {
                JsonNode site = entities.path(id).path("claims").path("P856").path(0).path("mainsnak").path("datavalue").path("value");
                String root = ContactPages.root(site.asString(""));
                if (root != null && !ContactPages.publishesForOthers(ContactPages.host(root))) {
                    return root;
                }
            }
        } catch (IOException | RuntimeException e) {
            log.debug("Wikidata does not answer: {}", e.getMessage());
        }
        return null;
    }

    /** « vermeg.com.tn », « vermeg.tn », « vermeg.com »: the first that answers. What it says is checked by {@link #look}. */
    private String byName(String key, boolean tunisia) {
        String label = key.replace(" ", "");
        if (label.length() < 5 || label.length() > 30) {
            return null;
        }
        for (String end : tunisia ? List.of(".com.tn", ".tn", ".com") : List.of(".com")) {
            String url = "https://www." + label + end + "/";
            try {
                String home = fetcher.page(url, null).text();
                if (ContactPages.names(home, key) && (!tunisia || ContactPages.tunisian(home))) {
                    return url;
                }
            } catch (IOException | RuntimeException e) {
                // no such site
            }
        }
        return null;
    }
}
