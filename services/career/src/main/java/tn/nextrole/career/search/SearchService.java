package tn.nextrole.career.search;

import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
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

    record Ranked(UUID id, String title, String company, String location, String zone, String source, String url,
                  boolean remote, String employmentType, String postedAt, String foundAt, int score, List<String> matched,
                  List<String> missing, UUID applicationId) {
    }

    record CandidateView(List<Ranked> items, int total, List<String> keywords, String lastRun) {
    }

    /** The radar (S11): one employer seen in the offers found, with its offers ranked for this candidate. */
    record Company(String name, String location, String zone, int offers, int bestScore, List<Ranked> top) {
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
    private final String cron;
    private final int pagesPerRun;
    private final int maxAgeDays;
    private final boolean autoWhenEmpty;
    private final ExecutorService runner = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "deep-search");
        t.setDaemon(true);
        return t;
    });

    @Autowired
    SearchService(JobRepository jobs, ProfileService profiles, CvService cvs, Rls rls, JsonMapper json,
                  @Value("${career.search.cron:-}") String cron,
                  @Value("${career.search.pages-per-run:80}") int pagesPerRun,
                  @Value("${career.search.max-age-days:30}") int maxAgeDays,
                  @Value("${career.search.auto-when-empty:true}") boolean autoWhenEmpty) {
        this(jobs, profiles, cvs, rls, json, new Fetcher(), cron, pagesPerRun, maxAgeDays, autoWhenEmpty);
    }

    SearchService(JobRepository jobs, ProfileService profiles, CvService cvs, Rls rls, JsonMapper json, Fetcher fetcher,
                  String cron, int pagesPerRun, int maxAgeDays, boolean autoWhenEmpty) {
        this.jobs = jobs;
        this.profiles = profiles;
        this.cvs = cvs;
        this.rls = rls;
        this.json = json;
        this.fetcher = fetcher;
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
            List<String> keywords = jobs.memberKeywords();
            boolean world = jobs.someoneRemote();
            Set<String> known = Collections.synchronizedSet(jobs.knownKeys());
            note.accept("Recherche lancée : " + (keywords.isEmpty() ? "aucun mot-clé (toutes les offres)"
                    : keywords.size() + " mot(s)-clé(s) des membres") + (world ? ", Tunisie et monde" : ", Tunisie"));
            Sources.Options o = new Sources.Options(keywords, maxAgeDays, known::contains, budget, note);
            for (Sources.Source s : Sources.all()) {
                if (s.world() && !world) {
                    continue;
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
            jobs.finishRun(id, tried > 0 && failed == tried ? "failed" : "done", read, added, budget.used(), lines, bySource);
        } catch (RuntimeException e) {
            log.warn("Search {} failed", id, e);
            lines.add("Erreur : " + e.getMessage());
            jobs.finishRun(id, "failed", read, added, budget.used(), lines, bySource);
        }
    }

    /** The figures of career for the admin overview (S04). */
    Map<String, Integer> overview() {
        return rls.asSystem(jobs::overview);
    }

    AdminView admin() {
        return rls.asSystem(() -> {
            List<String> keywords = jobs.memberKeywords();
            String next = null;
            if (!"-".equals(cron)) {
                try {
                    var at = CronExpression.parse(cron).next(java.time.ZonedDateTime.now(TUNIS));
                    next = at == null ? null : at.toOffsetDateTime().toString();
                } catch (IllegalArgumentException e) {
                    next = null;
                }
            }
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
                    offers.stream().limit(3).toList()));
        });
        items.sort(Comparator.comparingInt(Company::bestScore).reversed().thenComparing(Comparator.comparingInt(Company::offers).reversed()));
        return new CompaniesView(items.stream().limit(60).toList(), items.size(), all.lastRun());
    }

    /** « Vermeg SA », « VERMEG » → « vermeg ». */
    static String companyKey(String name) {
        return java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(java.util.Locale.ROOT)
                .replaceAll("\\b(sarl|suarl|sa|sas|ltd|llc|inc|gmbh|group|groupe)\\b", " ")
                .replaceAll("[^a-z0-9]+", " ").strip();
    }

    /** The offers of the last weeks, ranked against the candidate's CV and profile (S02, S25). */
    CandidateView forCandidate(UUID userId, String zone, int limit, Map<UUID, UUID> applied) {
        return forCandidate(userId, zone, 0, limit, applied);
    }

    /** One page of the ranked offers: {@code offset} offers skipped, at most {@code limit} given. */
    CandidateView forCandidate(UUID userId, String zone, int offset, int limit, Map<UUID, UUID> applied) {
        JsonNode profile = profiles.doc(userId);
        JsonNode cv = cvs.find(userId).map(CvService.CvView::tree).orElse(null);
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
        List<String> vocab = Facts.vocabulary(own);
        List<Ranked> ranked = new ArrayList<>();
        int total = 0;
        for (JobRepository.Job j : jobs.recent(maxAgeDays, 1500)) {
            if (("tunisia".equals(zone) || "world".equals(zone)) && !zone.equals(j.zone())) {
                continue;
            }
            if (!targets.isEmpty() && !Text.containsAny(j.title(), targets) && Facts.titleCloseness(j.title(), targets) < 0.5) {
                continue;
            }
            total++;
            Facts.Match m = Facts.match(j.title(), j.description(), text.toString(), targets, vocab);
            ranked.add(new Ranked(j.id(), j.title(), j.company(), j.location(), j.zone(), j.source(), j.url(), j.remote(),
                    j.employmentType(), j.postedAt() == null ? null : j.postedAt().toString(), j.foundAt().toString(), m.score(),
                    m.matched().stream().limit(4).toList(), m.missing().stream().limit(3).toList(), applied.get(j.id())));
        }
        ranked.sort(Comparator.comparingInt(Ranked::score).reversed().thenComparing(Ranked::foundAt, Comparator.reverseOrder()));
        String lastRun = rls.asSystem(() -> jobs.runs(1).stream().findFirst()
                .map(r -> r.finishedAt() == null ? null : r.finishedAt().toString()).orElse(null));
        return new CandidateView(ranked.stream().skip(offset).limit(limit).toList(), total, targets, lastRun);
    }
}
