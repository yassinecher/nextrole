package tn.nextrole.career.search;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import tn.nextrole.career.apply.Facts;
import tn.nextrole.career.cv.CvService;
import tn.nextrole.career.cv.CvTree;
import tn.nextrole.career.profile.ProfileService;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.ApiException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The deep search (S19, S02, S25): one search shared by every member, run by an admin or on a
 * schedule, through {@link Fetcher} only. Each candidate then sees the offers ranked against their
 * own CV and profile, computed on the fly: nothing about a candidate is stored with the offers.
 */
@Service
public class SearchService {

    /** Where the offer was found: one link per site that publishes it (lot F, duplicates merged). */
    record Link(String source, String url) {
    }

    record Ranked(UUID id, String title, String company, String location, String zone, String source, String url,
                  boolean remote, String employmentType, String postedAt, String foundAt, int score, List<String> matched,
                  List<String> missing, UUID applicationId, boolean fits, List<String> contracts, Boolean contractFits,
                  List<Link> links, String validThrough, String summary, String why, OfferFacts.Facts facts,
                  List<String> explain, Boolean inCountries, String left, String leftWhy, boolean forYou) {
    }

    /** How many offers each site gives, for the source filter. */
    record SourceCount(String name, int offers) {
    }

    /** One value of a filter and how many offers it gives with the other filters kept. */
    record Facet(String value, int offers) {
    }

    /**
     * The filters' menus (lot F): each value that has offers, with how many, counted in the same pass
     * as the list. A menu's counts keep every other filter, not its own (as job sites do).
     */
    record Facets(List<Facet> days, List<Facet> contracts, int remote, List<Facet> cities, List<Facet> sources,
                  List<Facet> countries, List<Facet> modes, List<Facet> experience, List<Facet> languages, List<Facet> skills,
                  int salary, int relocation, int sponsorship) {
    }

    /** @param forYou how many of the {@code total} offers are for the person's profile: with the best order, they come first */
    record CandidateView(List<Ranked> items, int total, List<String> keywords, String lastRun, List<SourceCount> sources,
                         Facets facets, List<String> countries, int forYou) {
    }

    /**
     * The offers page's filters (lot F). sort: best (contract, job, CV), recent, score, closing;
     * days: published in the last days (0: all); source: one site; hideApplied: not those already added.
     */
    record Filters(String zone, String contract, String q, String sort, int days, boolean remote, String source,
                   boolean hideApplied, String city, String where, More more) {
        static Filters of(String zone, String contract, String q) {
            return new Filters(zone, contract, q, "best", 0, false, "", false, "", "", More.NONE);
        }
    }

    /**
     * The filters read from what the offers state (sprint phase 3, {@link OfferFacts}). country: an ISO code, or « mine »
     * for the profile's countries; mode: remote, hybrid, onsite; exp: 0-1, 2-4 or 5+ years asked; lang: fr, en, ar;
     * salary, relocation, sponsorship: only the offers that state them; skill: one skill the offer names.
     */
    record More(String country, String mode, String exp, boolean salary, String lang, boolean relocation, boolean sponsorship,
                String skill) {
        static final More NONE = new More("", "", "", false, "", false, false, "");
    }

    /** The experience filter's choices: the years an offer asks for. */
    static final List<String> EXPERIENCE = List.of("0-1", "2-4", "5+");

    static String expBucket(Integer years) {
        return years == null ? null : years <= 1 ? "0-1" : years <= 4 ? "2-4" : "5+";
    }

    /** The date filter's choices, in days. */
    static final List<Integer> DAYS = List.of(1, 3, 7, 30);
    /** Words of the « Ville ou télétravail » box that mean remote work. */
    private static final Set<String> REMOTE_WORDS = Set.of("teletravail", "remote", "distance", "domicile", "full-remote");

    /** The radar (S11): one employer seen in the offers found, with its offers ranked for this candidate. */
    record Company(String name, String location, String zone, int offers, int bestScore, List<Ranked> top, String slug) {
    }

    /**
     * An employer's page (sprint phase 3): only what its public offers, found on the sites we may read, say about it. No
     * crawling of its own site or of social networks, no person's name or e-mail, nothing behind a login.
     */
    record CompanyPage(String name, String slug, int offers, List<String> places, List<String> countries, List<String> sources,
                       List<String> contracts, List<String> modes, String firstSeen, String lastSeen, List<Ranked> items) {
    }

    record CompaniesView(List<Company> items, int total, String lastRun) {
    }

    record AdminView(JobRepository.Counts counts, int members, List<String> keywords, boolean world, String cron,
                     String nextRun, List<JobRepository.Run> runs, List<Map<String, Object>> sources, int pagesPerRun) {
    }

    private static final Logger log = LoggerFactory.getLogger(SearchService.class);
    private static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");

    private final JobRepository jobs;
    private final ProfileService profiles;
    private final CvService cvs;
    private final Rls rls;
    private final JsonMapper json;
    private final Fetcher fetcher;
    private final Apify apify;
    private final String cron;
    private final int pagesPerRun;
    private final int maxAgeDays;
    private final boolean autoWhenEmpty;
    /** Offers older than this are checked again at their source (lot F). */
    private int checkAfterDays = 7;
    private final ExecutorService runner = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "deep-search");
        t.setDaemon(true);
        return t;
    });

    @Autowired
    SearchService(JobRepository jobs, ProfileService profiles, CvService cvs, Rls rls, JsonMapper json, Apify apify,
                  @Value("${career.search.cron:-}") String cron,
                  @Value("${career.search.pages-per-run:80}") int pagesPerRun,
                  @Value("${career.search.max-age-days:30}") int maxAgeDays,
                  @Value("${career.search.auto-when-empty:true}") boolean autoWhenEmpty,
                  @Value("${career.search.check-after-days:7}") int checkAfterDays) {
        this(jobs, profiles, cvs, rls, json, Fetcher.shared(), apify, cron, pagesPerRun, maxAgeDays, autoWhenEmpty);
        this.checkAfterDays = Math.max(1, Math.min(checkAfterDays, 60));
    }

    SearchService(JobRepository jobs, ProfileService profiles, CvService cvs, Rls rls, JsonMapper json, Fetcher fetcher,
                  Apify apify, String cron, int pagesPerRun, int maxAgeDays, boolean autoWhenEmpty) {
        this.jobs = jobs;
        this.profiles = profiles;
        this.cvs = cvs;
        this.rls = rls;
        this.json = json;
        this.fetcher = fetcher;
        this.apify = apify;
        this.cron = cron == null || cron.isBlank() ? "-" : cron;
        this.pagesPerRun = Math.max(5, Math.min(pagesPerRun, 200));
        this.maxAgeDays = Math.max(3, Math.min(maxAgeDays, 90));
        this.autoWhenEmpty = autoWhenEmpty;
    }

    // ---------------------------------------------------------------- runs

    /** Starts a run in the background; one at a time. */
    UUID start(boolean byAdmin) {
        UUID id;
        try {
            id = rls.asSystem(() -> {
                jobs.closeStale();
                return jobs.startRun(byAdmin);
            });
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("search_running", "Une recherche est déjà en cours.");
        }
        UUID runId = id;
        runner.submit(() -> rls.asSystem(() -> run(runId)));
        return id;
    }

    @Scheduled(cron = "${career.search.cron:-}", zone = "Africa/Tunis")
    void scheduled() {
        try {
            start(false);
        } catch (ApiException e) {
            log.info("Scheduled search skipped: {}", e.code());
        }
    }

    /**
     * No open offer at all (a new platform, or every offer expired): a run starts by itself, at most
     * once every 6 hours so sources that find nothing are not asked again and again.
     */
    @Scheduled(initialDelayString = "${career.search.auto-first-check:PT3M}", fixedDelayString = "PT1H")
    void whenEmpty() {
        if (!autoWhenEmpty) {
            return;
        }
        boolean due = rls.asSystem(() -> {
            if (jobs.countRecent(maxAgeDays) > 0) {
                return false;
            }
            OffsetDateTime last = jobs.lastRunStart();
            return last == null || last.isBefore(OffsetDateTime.now().minusHours(6));
        });
        if (due) {
            log.info("No open offer: the deep search starts by itself");
            try {
                start(false);
            } catch (ApiException e) {
                log.info("Automatic search skipped: {}", e.code());
            }
        }
    }

    private void run(UUID id) {
        List<String> lines = Collections.synchronizedList(new ArrayList<>());
        DateTimeFormatter hm = DateTimeFormatter.ofPattern("HH:mm:ss");
        Consumer<String> note = line -> {
            lines.add(LocalTime.now(TUNIS).format(hm) + " " + line);
            try {
                jobs.progress(id, new ArrayList<>(lines));
            } catch (RuntimeException e) {
                log.warn("Search log not saved: {}", e.getMessage());
            }
        };
        int read = 0;
        int added = 0;
        int failed = 0;
        int tried = 0;
        ObjectNode bySource = json.createObjectNode();
        Sources.Budget budget = new Sources.Budget(pagesPerRun, note);
        try {
            // « Engineer » or « Developer » alone lets every engineer's offer in (civil, chemistry): only the titles that say a job
            List<String> all = jobs.memberKeywords();
            List<String> specific = all.stream().filter(Text::specific).toList();
            List<String> keywords = specific.isEmpty() ? all : specific;
            boolean world = jobs.someoneRemote();
            Set<String> known = Collections.synchronizedSet(jobs.knownKeys());
            note.accept("Recherche lancée : " + (keywords.isEmpty() ? "aucun mot-clé (toutes les offres)"
                    : keywords.size() + " mot(s)-clé(s) des membres") + (world ? ", Tunisie et monde" : ", Tunisie"));
            Sources.Options o = new Sources.Options(keywords, maxAgeDays, known::contains, budget, note, apify);
            boolean apifyDue = apifyDue(note);
            for (Sources.Source s : Sources.all()) {
                if (s.world() && !world || s.apify() && !apifyDue) {
                    continue;
                }
                if (s.apify()) {
                    // when Apify was last asked, even if it failed: a paid source is not retried every pass
                    bySource.put(APIFY_AT, OffsetDateTime.now().toString());
                }
                tried++;
                try {
                    List<Sources.Found> found = s.run(fetcher, o);
                    int n = jobs.insert(id, found);
                    found.forEach(f -> known.add(f.key()));
                    read += found.size();
                    added += n;
                    bySource.put(s.name(), found.size());
                    note.accept("Source " + s.name() + " : " + found.size() + " offre(s), " + n + " nouvelle(s)");
                } catch (Exception e) {
                    failed++;
                    note.accept("Source " + s.name() + " en erreur : " + e.getMessage());
                }
            }
            checkOpen(budget, note);
            jobs.finishRun(id, tried > 0 && failed == tried ? "failed" : "done", read, added, budget.used(), lines, bySource);
            warm();
        } catch (RuntimeException e) {
            log.warn("Search {} failed", id, e);
            lines.add("Erreur : " + e.getMessage());
            jobs.finishRun(id, "failed", read, added, budget.used(), lines, bySource);
        }
    }

    /**
     * Expired offers out: the offers older than {@code check-after-days} of the sources that can be
     * read again cheaply get one page each, within what is left of the run's page budget (a quarter
     * of it at most), through {@link Fetcher} (robots.txt, 1 request per second per site).
     */
    void checkOpen(Sources.Budget budget, Consumer<String> note) {
        // Keejob lists every active offer in one page: the others are closed without opening them one by one
        try {
            Set<String> active = Sources.keejobActive(fetcher);
            if (!active.isEmpty()) {
                int gone = jobs.closeMissing("Keejob", active);
                if (gone > 0) {
                    note.accept("Keejob : " + gone + " offre(s) retirée(s) du site, fermées");
                }
            }
        } catch (IOException | RuntimeException e) {
            note.accept("Liste des offres actives de Keejob illisible : " + e.getMessage());
        }
        // LinkedIn is never opened from here: an offer past its end date, or published long ago, is closed
        int aged = jobs.closeAged(maxAgeDays + 15);
        if (aged > 0) {
            note.accept("Offres expirées fermées : " + aged);
        }
        int room = Math.min(budget.left(), Math.max(1, pagesPerRun / 4));
        List<JobRepository.ToCheck> due = jobs.toCheck(Sources.CHECKED, checkAfterDays, maxAgeDays, room);
        if (due.isEmpty()) {
            return;
        }
        int closed = 0;
        int known = 0;
        java.time.LocalDate today = java.time.LocalDate.now(TUNIS);
        for (JobRepository.ToCheck t : due) {
            if (!budget.take()) {
                break;
            }
            Sources.Check c = Sources.check(fetcher, t.source(), t.url(), today);
            if (c == null) {
                continue;
            }
            known++;
            jobs.checked(t.id(), c.closed(), c.validThrough());
            if (c.closed()) {
                closed++;
            }
        }
        note.accept("Offres anciennes vérifiées : " + known + ", fermées : " + closed);
    }

    /** The key, in a run's sources, of the time Apify was asked. */
    static final String APIFY_AT = "apifyAt";

    /** LinkedIn and Indeed (paid, through Apify): with a key, and once every {@code every-hours} at most. */
    private boolean apifyDue(Consumer<String> note) {
        if (apify == null || !apify.enabled()) {
            return false;
        }
        OffsetDateTime last = jobs.runs(60).stream().filter(r -> r.sources() != null && r.sources().has(APIFY_AT))
                .map(JobRepository.Run::startedAt).findFirst().orElse(null);
        OffsetDateTime next = last == null ? null : last.plusHours(apify.everyHours()).minusMinutes(10);
        if (next != null && OffsetDateTime.now().isBefore(next)) {
            note.accept("LinkedIn et Indeed (Apify) : prochain passage après "
                    + next.atZoneSameInstant(TUNIS).format(DateTimeFormatter.ofPattern("dd/MM HH:mm")));
            return false;
        }
        return true;
    }

    /** The figures of career for the admin overview (S04). */
    Map<String, Integer> overview() {
        return rls.asSystem(jobs::overview);
    }

    /** When the job boards are read next, so new offers come; null: never by itself. */
    public OffsetDateTime nextPass() {
        if ("-".equals(cron)) {
            return null;
        }
        try {
            var at = CronExpression.parse(cron).next(java.time.ZonedDateTime.now(TUNIS));
            return at == null ? null : at.toOffsetDateTime();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    AdminView admin() {
        return rls.asSystem(() -> {
            List<String> keywords = jobs.memberKeywords();
            OffsetDateTime pass = nextPass();
            String next = pass == null ? null : pass.toString();
            List<JobRepository.Run> runs = jobs.runs(20);
            List<Map<String, Object>> sources = new ArrayList<>();
            JsonNode last = runs.stream().filter(r -> "done".equals(r.status())).findFirst().map(JobRepository.Run::sources).orElse(null);
            for (Sources.Source s : Sources.all()) {
                Map<String, Object> m = new HashMap<>();
                m.put("name", s.name());
                m.put("world", s.world());
                m.put("last", last == null || !last.has(s.name()) ? null : last.get(s.name()).asInt());
                sources.add(m);
            }
            return new AdminView(jobs.counts(), jobs.members(), keywords, jobs.someoneRemote(), cron, next, runs, sources,
                    pagesPerRun);
        });
    }

    // ---------------------------------------------------------------- the candidate's offers

    /**
     * The radar (S11): the employers of the offers that fit the candidate, best match first. Learned
     * from the offers only: no crawling of company sites, no e-mail guessing.
     */
    CompaniesView companies(UUID userId, Map<UUID, UUID> applied) {
        return companies(userId, applied, 0, 60);
    }

    /** One page of the employers, the best for the person first (paged here, not in the browser). */
    CompaniesView companies(UUID userId, Map<UUID, UUID> applied, int offset, int limit) {
        CandidateView all = forCandidate(userId, "all", 1500, applied);
        Map<String, List<Ranked>> byCompany = new java.util.LinkedHashMap<>();
        Map<String, String> names = new HashMap<>();
        for (Ranked r : all.items()) {
            if (r.company() == null || r.company().isBlank()) {
                continue;
            }
            String key = companyKey(r.company());
            if (key.isEmpty()) {
                continue;
            }
            byCompany.computeIfAbsent(key, k -> new ArrayList<>()).add(r);
            names.putIfAbsent(key, r.company().strip());
        }
        List<Company> items = new ArrayList<>();
        byCompany.forEach((key, offers) -> {
            Ranked best = offers.getFirst();
            String location = offers.stream().map(Ranked::location).filter(l -> l != null && !l.isBlank()).findFirst().orElse(null);
            items.add(new Company(names.get(key), location, best.zone(), offers.size(), best.score(),
                    offers.stream().limit(3).toList(), slug(key)));
        });
        items.sort(Comparator.comparingInt(Company::bestScore).reversed().thenComparing(Comparator.comparingInt(Company::offers).reversed()));
        return new CompaniesView(items.stream().skip(offset).limit(limit).toList(), items.size(), all.lastRun());
    }

    static String slug(String companyKey) {
        return companyKey.strip().replace(' ', '-');
    }

    /** One employer's page, from the offers of the last weeks; empty when none of them names it. */
    java.util.Optional<CompanyPage> company(UUID userId, String slug, Map<UUID, UUID> applied) {
        String key = slug == null ? "" : slug.replace('-', ' ').strip();
        if (key.isEmpty() || key.length() > 120) {
            return java.util.Optional.empty();
        }
        List<Ranked> offers = forCandidate(userId, "all", 1500, applied).items().stream()
                .filter(r -> r.company() != null && companyKey(r.company()).equals(key)).toList();
        if (offers.isEmpty()) {
            return java.util.Optional.empty();
        }
        java.util.function.Function<java.util.function.Function<Ranked, java.util.stream.Stream<String>>, List<String>> values =
                fn -> offers.stream().flatMap(fn).filter(v -> v != null && !v.isBlank()).map(String::strip).distinct().sorted().toList();
        List<String> days = offers.stream().map(SearchService::day).sorted().toList();
        return java.util.Optional.of(new CompanyPage(offers.getFirst().company().strip(), slug(key), offers.size(),
                values.apply(r -> java.util.stream.Stream.of(r.location())),
                values.apply(r -> java.util.stream.Stream.of(r.facts() == null ? null : r.facts().country())),
                values.apply(r -> r.links().stream().map(Link::source)),
                values.apply(r -> r.contracts().stream()),
                values.apply(r -> java.util.stream.Stream.of(r.facts() == null ? null : r.facts().mode())),
                days.getFirst(), days.getLast(), offers.stream().limit(30).toList()));
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /** « Vermeg SA », « VERMEG » → « vermeg » ({@link Companies}). */
    static String companyKey(String name) {
        return Companies.key(name);
    }

    /** One offer as the career assistant reads it: what the search shows, nothing more. */
    public record Found(UUID id, String title, String company, String location, String url, int score, List<String> matched,
                        List<String> missing, List<String> explain, List<String> contracts, String mode, String country,
                        String salary, boolean applied) {
    }

    /** The search for the career assistant: the same ranking and filters as the offers page, best first. */
    public List<Found> forAssistant(UUID userId, String q, String country, String mode, boolean remote, int limit,
                                    Map<UUID, UUID> applied) {
        String c = country == null ? "" : country.strip();
        String m = mode == null ? "" : mode.strip();
        More more = new More(c.matches("[A-Z]{2}|mine") ? c : "", m.matches("remote|hybrid|onsite") ? m : "", "", false, "", false,
                false, "");
        Filters f = new Filters("all", "all", q == null ? "" : q.strip(), "best", 0, remote, "", false, "", "", more);
        return forCandidate(userId, f, 0, Math.max(1, Math.min(limit, 8)), applied).items().stream()
                .map(r -> new Found(r.id(), r.title(), r.company(), r.location(), r.url(), r.score(), r.matched(), r.missing(),
                        r.explain(), r.contracts(), r.facts() == null ? null : r.facts().mode(),
                        r.facts() == null ? null : r.facts().country(), r.facts() == null ? null : r.facts().salary(),
                        r.applicationId() != null))
                .toList();
    }

    /**
     * One offer judged for « Candidatures automatiques »: the same offer on several sites is one, with all its copies.
     *
     * @param titleKey the title written one way (« developpeur java »): the same position published again is recognised
     */
    public record Judged(UUID id, List<UUID> copies, String title, String titleKey, String company, int score, List<String> matched,
                         List<String> missing, OfferFilter.Verdict verdict) {
    }

    /** The open offers of the last {@code days} days, each with the reason that leaves it out or none, the closest to the CV first. */
    public List<Judged> judge(UUID userId, OfferFilter.Wants wants, int days) {
        Shown me = shown(profiles.doc(userId), cvs.find(userId).map(CvService.CvView::tree).orElse(null));
        String text = Facts.norm(me.text());
        Facts.Terms terms = Facts.terms(Facts.vocabulary(me.skills()));
        LocalDate since = LocalDate.now(TUNIS).minusDays(days);
        List<Judged> out = new ArrayList<>();
        for (Prepared p : prepared()) {
            JobRepository.Job j = p.lead();
            if (!"all".equals(wants.zone()) && !wants.zone().equals(j.zone()) || p.published().isBefore(since)) {
                continue;
            }
            Facts.Match m = Facts.match(p.offer(), j.title(), text, wants.jobs(), terms);
            String place = p.copies().stream().map(x -> nz(x.location())).filter(l -> !l.isBlank()).findFirst().orElse("");
            OfferFilter.Verdict v = OfferFilter.check(wants, new OfferFilter.Seen(j.title(), nz(j.employmentType()), j.zone(), p.contracts(),
                    p.remote(), p.facts(), p.offer().text(), place, m));
            out.add(new Judged(j.id(), p.copies().stream().map(JobRepository.Job::id).toList(), j.title(), Duplicates.title(j.title()),
                    nz(j.company()), m.score(), m.matched(), m.missing(), v));
        }
        out.sort(Comparator.comparingInt(Judged::score).reversed());
        return out;
    }

    /** The title of an offer written one way, to recognise the same position. */
    public static String titleKey(String title) {
        return Duplicates.title(title);
    }

    /** What the profile and the CV say of a person's skills: their names, and every line that may name one. */
    private record Shown(List<String> skills, String text) {
    }

    private static Shown shown(JsonNode profile, JsonNode cv) {
        List<String> own = new ArrayList<>();
        profile.path("skills").forEach(s -> own.add(s.path("name").asString("")));
        StringBuilder text = new StringBuilder();
        own.forEach(s -> text.append(s).append('\n'));
        for (JsonNode e : profile.path("entries")) {
            text.append(e.path("title").asString("")).append('\n').append(e.path("text").asString("")).append('\n');
            e.path("tools").forEach(t -> text.append(t.asString("")).append('\n'));
            e.path("bullets").forEach(t -> text.append(t.asString("")).append('\n'));
        }
        if (cv != null) {
            for (JsonNode s : cv.path("sections")) {
                for (JsonNode i : s.path("items")) {
                    i.path("terms").forEach(t -> {
                        own.add(CvTree.pick(t, "fr"));
                        text.append(CvTree.pick(t, "fr")).append('\n');
                    });
                    i.path("bullets").forEach(b -> text.append(CvTree.pick(b.get("text"), "fr")).append('\n'));
                }
            }
        }
        return new Shown(own, text.toString());
    }

    /** The offers of the last weeks, ranked against the candidate's CV and profile (S02, S25). */
    CandidateView forCandidate(UUID userId, String zone, int limit, Map<UUID, UUID> applied) {
        return forCandidate(userId, zone, "all", 0, limit, applied);
    }

    /** One page of the ranked offers: {@code offset} offers skipped, at most {@code limit} given. */
    CandidateView forCandidate(UUID userId, String zone, String contract, int offset, int limit, Map<UUID, UUID> applied) {
        return forCandidate(userId, Filters.of(zone, contract, ""), offset, limit, applied);
    }

    /** {@code q}: the words typed in the search box; only offers with all of them, those with them in the title first. */
    CandidateView forCandidate(UUID userId, String zone, String contract, String q, int offset, int limit,
                               Map<UUID, UUID> applied) {
        return forCandidate(userId, Filters.of(zone, contract, q), offset, limit, applied);
    }

    CandidateView forCandidate(UUID userId, Filters f, int offset, int limit, Map<UUID, UUID> applied) {
        return forCandidate(userId, f, offset, limit, applied, List.of());
    }

    /**
     * @param wanted the person's jobs in « Mes métiers », with their keywords: the automatic search looks for them, so the
     *               offers page ranks with them too (the user, 2026-12-16: the two pages must agree)
     */
    CandidateView forCandidate(UUID userId, Filters f, int offset, int limit, Map<UUID, UUID> applied, List<String> wanted) {
        JsonNode profile = profiles.doc(userId);
        JsonNode cv = cvs.find(userId).map(CvService.CvView::tree).orElse(null);
        // What the automatic search said of each offer it left aside, for the person to read on the card
        Map<UUID, String[]> leftAside = rls.asSystem(() -> jobs.leftAside(userId));
        List<Prepared> offers = prepared();
        // The next page, or the same filters again, is read from the ranking just made (the user, 2026-12-21: the page was slow)
        int left = leftAside.entrySet().stream().mapToInt(e -> e.getKey().hashCode() ^ java.util.Arrays.hashCode(e.getValue())).sum();
        RankKey key = new RankKey(userId, f, applied.hashCode(), List.copyOf(wanted), System.identityHashCode(offers), offers.size(),
                profile.hashCode(), cv == null ? 0 : cv.hashCode(), left);
        Ranking r = rankings.get(key);
        if (r == null) {
            r = rank(f, applied, wanted, profile, cv, leftAside, offers);
            rankings.put(key, r);
        }
        List<Ranked> page = withInsights(userId, profile, cv, r.ranked().stream().skip(offset).limit(limit).toList(), r.copies());
        String lastRun = rls.asSystem(jobs::lastRunEnd);
        return new CandidateView(page, r.ranked().size(), r.targets(), lastRun, r.sources(), r.facets(), r.countries(), r.forYou());
    }

    /** One person's ranking for one set of filters: what differs from one page to the next is only the slice. */
    private record RankKey(UUID userId, Filters filters, int applied, List<String> wanted, int offers, int count, int profile, int cv,
                           int leftAside) {
    }

    private record Ranking(List<Ranked> ranked, Map<UUID, List<UUID>> copies, List<String> targets, List<SourceCount> sources,
                           Facets facets, List<String> countries, int forYou) {
    }

    /** The last rankings, two minutes at most: a few people paging through the offers. About 1 MB each. */
    private final Recent<RankKey, Ranking> rankings = new Recent<>(24, java.time.Duration.ofMinutes(2));

    /** A small map that forgets the oldest entries and those older than its lifetime. */
    static final class Recent<K, V> {
        private record At<V>(V value, long until) {
        }

        private final int max;
        private final long lifeMillis;
        private final java.util.LinkedHashMap<K, At<V>> map = new java.util.LinkedHashMap<>(16, 0.75f, true);

        Recent(int max, java.time.Duration life) {
            this.max = max;
            this.lifeMillis = life.toMillis();
        }

        synchronized V get(K key) {
            At<V> at = map.get(key);
            if (at == null || at.until() < System.currentTimeMillis()) {
                map.remove(key);
                return null;
            }
            return at.value();
        }

        synchronized void put(K key, V value) {
            map.put(key, new At<>(value, System.currentTimeMillis() + lifeMillis));
            map.entrySet().removeIf(e -> e.getValue().until() < System.currentTimeMillis());
            while (map.size() > max) {
                map.remove(map.keySet().iterator().next());
            }
        }
    }

    private Ranking rank(Filters f, Map<UUID, UUID> applied, List<String> wanted, JsonNode profile, JsonNode cv,
                         Map<UUID, String[]> leftAside, List<Prepared> offers) {
        String zone = f.zone();
        String contract = f.contract();
        List<String> query = Text.queryWords(f.q());
        Set<UUID> inTitle = new java.util.HashSet<>();
        Shown me = shown(profile, cv);
        List<String> targets = new ArrayList<>();
        for (String k : List.of("target", "alsoOpen")) {
            for (String part : profile.path(k).asString("").split("[,;/]")) {
                if (!part.isBlank()) {
                    targets.add(part.strip());
                }
            }
        }
        profile.path("keywords").forEach(k -> {
            if (!k.asString("").isBlank()) {
                targets.add(k.asString("").strip());
            }
        });
        for (String w : wanted) {
            if (w != null && !w.isBlank() && targets.stream().noneMatch(t -> Facts.norm(t).equals(Facts.norm(w)))) {
                targets.add(w.strip());
            }
        }
        // « Engineer » or « Developer » alone says no job: only the roles that do decide « Pour votre profil »
        List<String> roles = Text.specificRoles(targets);
        List<String> wantedContracts = new ArrayList<>();
        profile.path("contracts").forEach(c -> wantedContracts.add(c.asString("")));
        Set<String> kinds = Text.wantedKinds(wantedContracts, targets);
        Set<String> countries = new java.util.LinkedHashSet<>();
        profile.path("countries").forEach(c -> countries.add(c.asString("")));
        More more = f.more() == null ? More.NONE : f.more();
        Map<String, Integer> perCountry = new TreeMap<>();
        Map<String, Integer> perMode = new HashMap<>();
        Map<String, Integer> perExp = new HashMap<>();
        Map<String, Integer> perLang = new HashMap<>();
        Map<String, Integer> perSkill = new HashMap<>();
        int[] stated = new int[3];
        List<String> vocab = Facts.vocabulary(me.skills());
        LocalDate today = LocalDate.now(TUNIS);
        String source = f.source() == null ? "" : f.source().strip();
        Map<String, Integer> perSource = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Map<String, Integer> perCity = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Map<String, Integer> perContract = new HashMap<>();
        int[] perDays = new int[DAYS.size()];
        int remoteCount = 0;
        String city = f.city() == null ? "" : f.city().strip();
        // « Ville ou télétravail »: « télétravail » asks for remote offers, the other words for the place
        List<String> whereWords = new ArrayList<>(Text.queryWords(f.where()));
        boolean whereRemote = whereWords.removeIf(w -> REMOTE_WORDS.contains(w) || w.startsWith("teletravail"));
        whereWords.removeIf(w -> w.equals("en") || w.equals("ou"));
        String candidate = Facts.norm(me.text());
        Facts.Terms terms = Facts.terms(vocab);
        List<Ranked> ranked = new ArrayList<>();
        Map<UUID, List<UUID>> copies = new HashMap<>();
        for (Prepared p : offers) {
            JobRepository.Job j = p.lead();
            if (("tunisia".equals(zone) || "world".equals(zone)) && !zone.equals(j.zone())) {
                continue;
            }
            if (!whereWords.isEmpty() && !Text.namesAll(p.place(), whereWords)) {
                continue;
            }
            UUID applicationId = p.copies().stream().map(x -> applied.get(x.id())).filter(Objects::nonNull).findFirst().orElse(null);
            if (f.hideApplied() && applicationId != null) {
                continue;
            }
            if (!query.isEmpty()) {
                if (Text.namesAll(p.head(), query)) {
                    inTitle.add(j.id());
                } else if (!Text.namesAll(p.words(), query)) {
                    continue;
                }
            }
            List<String> contracts = p.contracts();
            // The menus' filters: each counted with the others kept
            boolean okDays = f.days() <= 0 || !p.published().isBefore(today.minusDays(f.days()));
            // « autre »: the offer names no contract we know
            boolean okContract = Text.CONTRACTS.contains(contract) ? contracts.contains(contract)
                    : !"autre".equals(contract) || contracts.isEmpty();
            boolean okRemote = !(f.remote() || whereRemote) || p.remote();
            boolean okCity = city.isEmpty() || city.equalsIgnoreCase(nz(p.city()));
            boolean okSource = source.isEmpty() || p.links().stream().anyMatch(l -> l.source().equalsIgnoreCase(source));
            // What the offer states (phase 3): an offer that does not state it never passes that filter
            OfferFacts.Facts of = p.facts();
            boolean[] ok = {
                    more.country().isEmpty() || ("mine".equals(more.country()) ? countries.contains(of.country())
                            : more.country().equals(of.country())),
                    more.mode().isEmpty() || more.mode().equals(of.mode()),
                    more.exp().isEmpty() || more.exp().equals(expBucket(of.minYears())),
                    !more.salary() || of.salary() != null,
                    more.lang().isEmpty() || more.lang().equals(of.language()),
                    !more.relocation() || of.relocation(),
                    !more.sponsorship() || Boolean.TRUE.equals(of.sponsorship()),
                    more.skill().isEmpty() || p.offer().named().contains(Facts.norm(more.skill()))};
            boolean okMore = true;
            for (boolean b : ok) {
                okMore &= b;
            }
            boolean okBase = okDays && okContract && okRemote && okCity && okSource;
            if (okBase) {
                if (of.country() != null && allBut(ok, 0)) {
                    perCountry.merge(of.country(), 1, Integer::sum);
                }
                if (of.mode() != null && allBut(ok, 1)) {
                    perMode.merge(of.mode(), 1, Integer::sum);
                }
                if (of.minYears() != null && allBut(ok, 2)) {
                    perExp.merge(expBucket(of.minYears()), 1, Integer::sum);
                }
                if (of.salary() != null && allBut(ok, 3)) {
                    stated[0]++;
                }
                if (of.language() != null && allBut(ok, 4)) {
                    perLang.merge(of.language(), 1, Integer::sum);
                }
                if (of.relocation() && allBut(ok, 5)) {
                    stated[1]++;
                }
                if (Boolean.TRUE.equals(of.sponsorship()) && allBut(ok, 6)) {
                    stated[2]++;
                }
                if (allBut(ok, 7)) {
                    p.offer().named().forEach(n -> perSkill.merge(n, 1, Integer::sum));
                }
            }
            if (!okMore) {
                continue;
            }
            if (okContract && okRemote && okCity && okSource) {
                for (int i = 0; i < DAYS.size(); i++) {
                    if (!p.published().isBefore(today.minusDays(DAYS.get(i)))) {
                        perDays[i]++;
                    }
                }
            }
            if (okDays && okRemote && okCity && okSource) {
                if (contracts.isEmpty()) {
                    perContract.merge("autre", 1, Integer::sum);
                }
                contracts.forEach(c -> perContract.merge(c, 1, Integer::sum));
            }
            if (okDays && okContract && okCity && okSource && p.remote()) {
                remoteCount++;
            }
            if (okDays && okContract && okRemote && okSource && p.city() != null) {
                perCity.merge(p.city(), 1, Integer::sum);
            }
            if (okDays && okContract && okRemote && okCity) {
                p.links().forEach(l -> perSource.merge(l.source(), 1, Integer::sum));
            }
            if (!(okDays && okContract && okRemote && okCity && okSource)) {
                continue;
            }
            // Every offer stays visible (user, 2026-11-25): those close to the wanted jobs come first.
            boolean fits = targets.isEmpty() || Text.relevant(j.title(), targets);
            Facts.Match m = Facts.match(p.offer(), j.title(), candidate, targets, terms);
            Boolean contractFits = Text.kindFits(kinds, contracts);
            Boolean inCountries = countries.isEmpty() || of.country() == null ? null : countries.contains(of.country());
            String[] left = p.copies().stream().map(x -> leftAside.get(x.id())).filter(Objects::nonNull).findFirst().orElse(null);
            // « Pour votre profil »: one of their jobs (the automatic search's strict rule), a contract and a country they take, and
            // nothing the automatic search found against it
            // The automatic search's own rule (OfferFilter): the job in the title, or a CV that shows most of what the offer asks
            boolean job = Text.precise(j.title(), roles) || m.score() >= OfferFilter.TEXT_SCORE && m.matched().size() >= OfferFilter.TEXT_SKILLS;
            boolean forYou = !roles.isEmpty() && job && !Boolean.FALSE.equals(contractFits) && !Boolean.FALSE.equals(inCountries) && left == null;
            ranked.add(new Ranked(j.id(), j.title(), j.company(), j.location(), j.zone(), j.source(), j.url(), p.remote(),
                    j.employmentType(), j.postedAt() == null ? null : j.postedAt().toString(), j.foundAt().toString(), m.score(),
                    m.matched().stream().limit(4).toList(), m.missing().stream().limit(3).toList(), applicationId, fits, contracts,
                    contractFits, p.links(), p.until() == null ? null : p.until().toString(), null, null, of,
                    explain(m, j.title(), targets, contracts, contractFits, inCountries, of), inCountries, left == null ? null : left[0],
                    left == null ? null : left[1], forYou));
            if (p.copies().size() > 1) {
                copies.put(j.id(), p.copies().stream().map(JobRepository.Job::id).toList());
            }
        }
        ranked.sort(order(f.sort(), query, inTitle));
        List<SourceCount> sources = perSource.entrySet().stream().map(e -> new SourceCount(e.getKey(), e.getValue())).toList();
        List<Facet> days = new ArrayList<>();
        for (int i = 0; i < DAYS.size(); i++) {
            if (perDays[i] > 0) {
                days.add(new Facet(String.valueOf(DAYS.get(i)), perDays[i]));
            }
        }
        List<Facet> contractFacets = new ArrayList<>();
        for (String c : Text.CONTRACTS) {
            if (perContract.containsKey(c)) {
                contractFacets.add(new Facet(c, perContract.get(c)));
            }
        }
        if (perContract.containsKey("autre")) {
            contractFacets.add(new Facet("autre", perContract.get("autre")));
        }
        List<Facet> expFacets = EXPERIENCE.stream().filter(perExp::containsKey).map(e -> new Facet(e, perExp.get(e))).toList();
        List<Facet> skillFacets = byCount(perSkill).stream().limit(20)
                .map(x -> new Facet(Facts.SKILL_NAMES.getOrDefault(x.value(), x.value()), x.offers())).toList();
        Facets facets = new Facets(days, contractFacets, remoteCount, byCount(perCity), byCount(perSource), byCount(perCountry),
                byCount(perMode), expFacets, byCount(perLang), skillFacets, stated[0], stated[1], stated[2]);
        return new Ranking(List.copyOf(ranked), Map.copyOf(copies), List.copyOf(targets), sources, facets, List.copyOf(countries),
                (int) ranked.stream().filter(Ranked::forYou).count());
    }

    /**
     * One offer as every candidate sees it, its copies on other sites merged: all that does not depend
     * on the candidate, worked out once per state of the offers (lot F: about 0,25 s per search).
     */
    record Prepared(JobRepository.Job lead, List<JobRepository.Job> copies, Facts.Offer offer, List<String> contracts,
                    boolean remote, LocalDate published, List<Link> links, LocalDate until, String head, String words,
                    String city, String place, OfferFacts.Facts facts) {
    }

    /** At startup, in the background: the first candidate after a restart does not wait for it. */
    @EventListener(ApplicationReadyEvent.class)
    void warmAtStart() {
        Thread.ofVirtual().name("offers-warm").start(this::warm);
    }

    /** After a run: the offers are worked out now, not by the first candidate who opens the page. */
    private void warm() {
        try {
            prepared();
        } catch (RuntimeException e) {
            log.warn("Offers not prepared after the run: {}", e.getMessage());
        }
    }

    private record Snapshot(String state, List<Prepared> offers) {
    }

    private volatile Snapshot snapshot;

    /**
     * The open offers, grouped and read once, kept in memory while they do not change: a cheap
     * fingerprint of the offers (how many, the newest, a hash of their short fields) is read on each
     * search, and everything is worked out again only when a run, a check or an edit changed it.
     */
    List<Prepared> prepared() {
        String state = rls.asSystem(() -> jobs.state(maxAgeDays));
        Snapshot s = snapshot;
        if (s != null && s.state().equals(state)) {
            return s.offers();
        }
        java.util.concurrent.CompletableFuture<List<Prepared>> next = rebuild(state);
        if (s == null) {
            return next.join();
        }
        // The offers changed (a run, a check, the night's crawl): the new ones if they are ready soon, else the last ones,
        // never a page that waits for all of them to be read again (the user, 2026-12-21: 7 s)
        try {
            return next.get(REBUILD_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            return s.offers();
        } catch (java.util.concurrent.ExecutionException e) {
            log.warn("Offers not prepared again: {}", e.getCause() == null ? e.toString() : e.getCause().toString());
            return s.offers();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return s.offers();
        }
    }

    /** How long a page waits for the offers being read again before it shows the last ones. */
    private static final long REBUILD_WAIT_MS = 1500;
    private java.util.concurrent.CompletableFuture<List<Prepared>> building;
    /** Each group of copies as it was read last time, by a fingerprint of its fields: only new or changed offers are read again. */
    private volatile Map<String, Prepared> readBefore = Map.of();

    /** One reading at a time; a newer state is read by the next search once this one is done. */
    private synchronized java.util.concurrent.CompletableFuture<List<Prepared>> rebuild(String state) {
        if (building != null && !building.isDone()) {
            return building;
        }
        building = java.util.concurrent.CompletableFuture.supplyAsync(() -> build(state),
                task -> Thread.ofVirtual().name("offers-build").start(task));
        return building;
    }

    private List<Prepared> build(String state) {
        {
            List<JobRepository.Job> open = rls.asSystem(() -> jobs.recent(maxAgeDays, 1500));
            // The same offer on several sites is one card (lot F): the copy that says the most leads.
            List<List<JobRepository.Job>> groups = Duplicates.group(open,
                    j -> new Duplicates.Copy<>(j, j.title(), j.company(), j.location(), j.description()));
            List<Prepared> out = new ArrayList<>(groups.size());
            Map<String, Prepared> before = readBefore;
            Map<String, Prepared> now = new HashMap<>();
            for (List<JobRepository.Job> g : groups) {
                String print = fingerprint(g);
                Prepared known = before.get(print);
                if (known != null) {
                    out.add(known);
                    now.put(print, known);
                    continue;
                }
                JobRepository.Job j = g.getFirst();
                List<Link> links = new ArrayList<>();
                for (JobRepository.Job x : g) {
                    if (links.stream().noneMatch(l -> l.source().equalsIgnoreCase(x.source()))) {
                        links.add(new Link(x.source(), x.url()));
                    }
                }
                LocalDate published = g.stream()
                        .map(x -> x.postedAt() != null ? x.postedAt() : x.foundAt().atZoneSameInstant(TUNIS).toLocalDate())
                        .min(Comparator.naturalOrder()).orElseThrow();
                String head = Text.words(String.join(" ", j.title(), nz(j.company()), nz(j.location())));
                String d = nz(j.description());
                LocalDate until = g.stream().map(JobRepository.Job::validThrough).filter(Objects::nonNull)
                        .min(Comparator.naturalOrder()).orElse(null);
                Prepared made = new Prepared(j, List.copyOf(g), Facts.offer(j.title(), j.description()),
                        Text.contracts(j.employmentType(), j.title(), j.description()), g.stream().anyMatch(JobRepository.Job::remote),
                        published, List.copyOf(links), until, Text.searchable(head),
                        Text.searchable(head + " " + Text.words(d.length() > 8000 ? d.substring(0, 8000) : d)),
                        g.stream().map(x -> Duplicates.cityName(x.location())).filter(c -> !c.isEmpty()).findFirst().orElse(null),
                        Text.searchable(Text.words(String.join(" ", g.stream().map(x -> nz(x.location())).toList()))),
                        OfferFacts.read(j.title(), j.description(),
                                g.stream().map(x -> nz(x.location())).filter(l -> !l.isBlank()).findFirst().orElse(""), j.zone(),
                                g.stream().anyMatch(JobRepository.Job::remote)));
                out.add(made);
                now.put(print, made);
            }
            List<Prepared> offers = List.copyOf(out);
            readBefore = now;
            snapshot = new Snapshot(state, offers);
            return offers;
        }
    }

    /** The fields a group's reading depends on, for every copy in its order. */
    private static String fingerprint(List<JobRepository.Job> group) {
        StringBuilder b = new StringBuilder();
        for (JobRepository.Job x : group) {
            b.append(x.id()).append(':').append(Objects.hash(x.title(), x.company(), x.location(), x.zone(), x.source(), x.url(),
                    x.employmentType(), x.remote(), x.postedAt(), x.validThrough(), x.foundAt(), x.description())).append(',');
        }
        return b.toString();
    }

    /** Every filter but the one at {@code skip} lets the offer through (a menu counts with the others kept). */
    private static boolean allBut(boolean[] ok, int skip) {
        for (int i = 0; i < ok.length; i++) {
            if (i != skip && !ok[i]) {
                return false;
            }
        }
        return true;
    }

    static final Map<String, String> CONTRACT_LABELS = Map.of("cdi", "CDI", "cdd", "CDD", "sivp", "SIVP", "stage", "stage",
            "alternance", "alternance", "freelance", "freelance");

    /**
     * Why the score is what it is, in short lines (sprint phase 3): the skills (80 % of the score), the title (20 %),
     * then what the profile asks for: the contract and the countries. Only what was counted; nothing else.
     */
    static List<String> explain(Facts.Match m, String title, List<String> targets, List<String> contracts, Boolean contractFits,
                                Boolean inCountries, OfferFacts.Facts of) {
        List<String> out = new ArrayList<>();
        int asked = m.matched().size() + m.missing().size();
        out.add(asked == 0 ? "L’offre ne cite aucune compétence de votre profil."
                : "Compétences : vous en montrez " + m.matched().size() + " sur " + asked + " citées.");
        double t = Facts.titleCloseness(title, targets);
        if (!targets.isEmpty()) {
            out.add(t >= 0.99 ? "Le titre correspond au poste que vous visez."
                    : t > 0 ? "Le titre est proche du poste que vous visez." : "Le titre est loin du poste que vous visez.");
        }
        if (contractFits != null && !contracts.isEmpty()) {
            String c = contracts.stream().map(x -> CONTRACT_LABELS.getOrDefault(x, x)).collect(java.util.stream.Collectors.joining(", "));
            out.add(contractFits ? "Contrat voulu : " + c + "." : "Contrat différent de vos choix : " + c + ".");
        }
        if (inCountries != null) {
            out.add(inCountries ? "Dans un de vos pays." : "Hors de vos pays.");
        }
        if (of.minYears() != null) {
            out.add("L’offre demande " + of.minYears() + (of.minYears() > 1 ? " ans" : " an") + " d’expérience.");
        }
        return out;
    }

    /** The most offers first, then by name. */
    private static List<Facet> byCount(Map<String, Integer> counts) {
        return counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey(String.CASE_INSENSITIVE_ORDER)))
                .map(e -> new Facet(e.getKey(), e.getValue())).toList();
    }

    /** The day an offer was published, or found when the site gives no date. */
    private static String day(Ranked r) {
        return r.postedAt() != null ? r.postedAt() : r.foundAt().substring(0, 10);
    }

    static Comparator<Ranked> order(String sort, List<String> query, Set<UUID> inTitle) {
        Comparator<Ranked> newest = Comparator.comparing(SearchService::day).thenComparing(Ranked::foundAt).reversed();
        Comparator<Ranked> bestScore = Comparator.comparingInt(Ranked::score).reversed();
        return switch (nz(sort)) {
            case "recent" -> newest;
            case "score" -> bestScore.thenComparing(newest);
            // the ones that close soonest first; those with no end date after
            case "closing" -> Comparator.comparing(Ranked::validThrough, Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(bestScore);
            // A stage for someone who looks for a job (or the reverse) comes last (user, 2026-11-25), then the job, then the CV.
            // The offers for the person's profile first, then the others to explore (the user, 2026-12-16)
            default -> Comparator.comparing((Ranked r) -> !query.isEmpty() && !inTitle.contains(r.id()))
                    .thenComparing((Ranked r) -> !r.forYou())
                    .thenComparing((Ranked r) -> Boolean.FALSE.equals(r.contractFits()))
                    .thenComparing((Ranked r) -> Boolean.FALSE.equals(r.inCountries()))
                    .thenComparing(Comparator.comparing(Ranked::fits).reversed()).thenComparing(bestScore)
                    .thenComparing(Ranked::foundAt, Comparator.reverseOrder());
        };
    }

    /** The summaries and « pourquoi elle vous va » already kept for one page: read here, never asked. */
    private List<Ranked> withInsights(UUID userId, JsonNode profile, JsonNode cv, List<Ranked> page, Map<UUID, List<UUID>> copies) {
        if (page.isEmpty()) {
            return page;
        }
        List<UUID> ids = new ArrayList<>();
        page.forEach(r -> ids.addAll(copies.getOrDefault(r.id(), List.of(r.id()))));
        Map<UUID, String> summaries = jobs.summaries(ids);
        Map<UUID, String> fits = jobs.fits(userId, Insights.version(Insights.profileText(profile, cv)), ids);
        if (summaries.isEmpty() && fits.isEmpty()) {
            return page;
        }
        List<Ranked> out = new ArrayList<>(page.size());
        for (Ranked r : page) {
            List<UUID> all = copies.getOrDefault(r.id(), List.of(r.id()));
            String summary = all.stream().map(summaries::get).filter(Objects::nonNull).findFirst().orElse(null);
            String why = all.stream().map(fits::get).filter(Objects::nonNull).findFirst().orElse(null);
            out.add(new Ranked(r.id(), r.title(), r.company(), r.location(), r.zone(), r.source(), r.url(), r.remote(),
                    r.employmentType(), r.postedAt(), r.foundAt(), r.score(), r.matched(), r.missing(), r.applicationId(),
                    r.fits(), r.contracts(), r.contractFits(), r.links(), r.validThrough(), summary, why, r.facts(), r.explain(),
                    r.inCountries(), r.left(), r.leftWhy(), r.forYou()));
        }
        return out;
    }
}
