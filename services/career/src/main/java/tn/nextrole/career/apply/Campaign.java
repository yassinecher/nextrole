package tn.nextrole.career.apply;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tn.nextrole.career.apply.AutoApplyRepository.Item;
import tn.nextrole.career.apply.AutoApplyRepository.NewItem;
import tn.nextrole.career.apply.AutoApplyRepository.Seen;
import tn.nextrole.career.apply.AutoApplyRepository.Settings;
import tn.nextrole.career.clients.AccountClient;
import tn.nextrole.career.clients.AiClient;
import tn.nextrole.career.context.CandidateContext;
import tn.nextrole.career.cv.CvService;
import tn.nextrole.career.cv.target.ProfileQuestions;
import tn.nextrole.career.path.Evidence;
import tn.nextrole.career.path.Experience;
import tn.nextrole.career.path.PathService;
import tn.nextrole.career.profile.ProfileService;
import tn.nextrole.career.search.Companies;
import tn.nextrole.career.search.CompanyContacts;
import tn.nextrole.career.search.JobRepository;
import tn.nextrole.career.search.OfferFilter;
import tn.nextrole.career.search.SearchService;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * One search of « Candidatures automatiques » for one person. The open offers are judged against the jobs they chose and what
 * their CV shows; the AI then reads what the closest ones really ask; a company gets a few positions at most, the ones that
 * suit the person best; its address is looked for; and each chosen offer gets its own CV, letter and mail.
 *
 * <p>Nothing leaves from here: the mails wait for the person, or are planned when they chose « Envoi automatique » and nothing
 * has to be checked. Every offer judged is written down with the reason that kept it or left it aside.
 */
@Component
class Campaign {

    /** One offer to answer, with what makes it suit the person. */
    private record Pick(JobRepository.Job job, String companyKey, int score, String why, List<String> matched, List<String> missing,
                        Experience.Compared experience) {
    }

    /** What a search decided: the offers to answer, the best first, and those left aside. */
    /** tooSenior: the companies whose offer asks for more years than the person has, closest first: a spontaneous application suits them better. */
    private record Picked(int judged, List<Pick> order, List<Seen> left, List<String> tooSenior) {
    }

    /** Offers older than this are no longer answered. */
    private static final int DAYS = 14;
    private static final int POSITION_DAYS = 180;
    private static final int VACANCY_DAYS = 45;
    private static final int COMPANY_DAYS = 90;
    /** How many positions of one company are compared before the best ones are kept. */
    private static final int COMPARED = 3;
    private static final int READ_AGAIN_LEFT = 30;
    private static final int MAX_LEFT = 200;
    /** From this score, an offer that asks for more years is close to the person's work: its company may get a spontaneous application. */
    static final int SENIOR_SCORE = 50;
    static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");

    /** What stops the whole search; any other refusal is about one offer. */
    /** Times an application is made again, at most, before it waits for the person: each costs an AI answer or two. */
    static final int POLISH_ROUNDS = 2;

    static final Set<String> STOPS = Set.of("quota_reached", "ai_unavailable", "ai_not_configured", "no_cv", "rate_limited", "gmail_not_connected",
            "account_unavailable", "account_refused");
    private static final Logger log = LoggerFactory.getLogger(Campaign.class);

    private final AutoApplyRepository repo;
    private final ApplicationService applications;
    private final ApplicationRepository applicationRows;
    private final SearchService search;
    private final JobRepository jobs;
    private final CompanyContacts contacts;
    private final PathService paths;
    private final CvService cvs;
    private final ProfileService profiles;
    private final CandidateContext context;
    private final AiClient ai;
    private final AccountClient account;
    private final Sendings sendings;
    private final AsPerson person;
    private final RateLimiter limits;
    private final Rls rls;
    private final JsonMapper json;

    Campaign(AutoApplyRepository repo, ApplicationService applications, ApplicationRepository applicationRows, SearchService search, JobRepository jobs,
             CompanyContacts contacts, PathService paths, CvService cvs, ProfileService profiles, CandidateContext context, AiClient ai,
             AccountClient account, Sendings sendings, AsPerson person, RateLimiter limits, Rls rls, JsonMapper json) {
        this.repo = repo;
        this.applications = applications;
        this.applicationRows = applicationRows;
        this.search = search;
        this.jobs = jobs;
        this.contacts = contacts;
        this.paths = paths;
        this.cvs = cvs;
        this.profiles = profiles;
        this.context = context;
        this.ai = ai;
        this.account = account;
        this.sendings = sendings;
        this.person = person;
        this.limits = limits;
        this.rls = rls;
        this.json = json;
    }

    /**
     * @param room     how many applications the day still takes
     * @param stopping true when the service is shutting down
     */
    void run(UUID userId, UUID runId, Settings s, int room, ObjectNode result, BooleanSupplier stopping) {
        Map<String, Integer> count = new LinkedHashMap<>();
        List.of("review", "site", "planned", "failed").forEach(k -> count.put(k, 0));
        Picked picked = person.run(userId, () -> pick(userId, s, room));
        Set<String> refused = rls.asSystem(() -> repo.refusedFor(userId));
        List<Seen> seen = new ArrayList<>(picked.left());
        result.put("status", "done").put("judged", picked.judged());
        ArrayNode senior = result.putArray("tooSenior");
        picked.tooSenior().stream().limit(5).forEach(senior::add);
        int made = 0;
        int lookups = room * 2 + 4;
        boolean over = false;
        try {
            for (Pick p : picked.order()) {
                if (over || made >= room) {
                    seen.add(new Seen(p.job().id(), "kept", "later", p.why(), p.score()));
                    continue;
                }
                if (stopping.getAsBoolean()) {
                    stopped(result, "restart");
                    over = true;
                    continue;
                }
                CompanyContacts.Company company = contacts.of(p.job()).without(refused);
                if (company.best() == null && company.careers() == null && lookups > 0) {
                    lookups--;
                    company = contacts.search(p.job()).without(refused);
                }
                // A company with its own careers site is applied to there: no address needed
                if (company.best() == null && company.careers() == null && !s.withoutEmail()) {
                    seen.add(new Seen(p.job().id(), "left", "no_contact", "Aucune adresse publique pour postuler chez cette entreprise.", p.score()));
                    continue;
                }
                try {
                    CompanyContacts.Company at = company;
                    Item item = person.run(userId, () -> prepare(userId, runId, s, p, at));
                    seen.add(new Seen(p.job().id(), "kept", "prepared", p.why(), p.score()));
                    count.merge("site".equals(item.channel()) ? "site" : "planned".equals(item.status()) ? "planned" : "review", 1, Integer::sum);
                    made++;
                } catch (RuntimeException e) {
                    seen.add(new Seen(p.job().id(), "kept", "later", p.why(), p.score()));
                    if (e instanceof ApiException refusal && STOPS.contains(refusal.code())) {
                        stopped(result, refusal.code());
                        over = true;
                        continue;
                    }
                    // One odd offer never blocks the others, today or the next days.
                    log.warn("One offer left out of an automatic run: {}", e instanceof ApiException refusal ? refusal.code() : e.toString());
                    count.merge("failed", 1, Integer::sum);
                }
            }
        } finally {
            count.forEach(result::put);
            result.put("offers", made + count.get("failed"));
            result.put("left", (int) seen.stream().filter(x -> "left".equals(x.decision())).count());
            rls.asSystem(() -> repo.seen(userId, runId, seen));
        }
    }

    /** When new offers come: a search before finds the same ones. */
    OffsetDateTime nextOffers() {
        return search.nextPass();
    }

    static void stopped(ObjectNode result, String reason) {
        result.put("status", "stopped").put("reason", reason);
    }

    // ---------------------------------------------------------------- choosing

    /** The person's jobs (their own words and « Mes métiers ») and what their CV shows, as the filter reads them. */
    private OfferFilter.Wants wants(UUID userId, Settings s, JsonNode cv, JsonNode profile, Experience.Total experience) {
        Set<String> titles = new LinkedHashSet<>(s.keywords());
        for (PathService.Wanted w : paths.wanted(userId)) {
            titles.add(w.title());
            titles.addAll(w.keywords());
        }
        return new OfferFilter.Wants(s.zone(), List.copyOf(titles), s.excluded(), s.cities(), s.contracts(), s.modes(), s.hours(),
                experience.besides(), experience.development(), OfferFilter.spoken(ProfileQuestions.facts(cv, profile)));
    }

    /** The open offer of this company that suits the person best, or null: then only a spontaneous application is left. */
    SearchService.Judged vacancy(UUID userId, Settings s, String companyKey) {
        JsonNode cv = cvs.find(userId).map(CvService.CvView::tree).orElse(null);
        JsonNode profile = profiles.doc(userId);
        OfferFilter.Wants mine = wants(userId, s, cv, profile, Experience.total(cv, profile, YearMonth.now(TUNIS)));
        Set<UUID> known = applications.appliedJobs(userId).keySet();
        return search.judge(userId, new OfferFilter.Wants("all", mine.jobs(), mine.excluded(), List.of(), List.of(), List.of(), "any", mine.years(),
                        mine.freelance(), mine.languages()), VACANCY_DAYS).stream()
                .filter(j -> j.verdict().ok() && companyKey.equals(Companies.key(j.company())) && j.copies().stream().noneMatch(known::contains))
                .findFirst().orElse(null);
    }

    private Picked pick(UUID userId, Settings s, int room) {
        JsonNode cv = cvs.find(userId).map(CvService.CvView::tree).orElse(null);
        JsonNode profile = profiles.doc(userId);
        Experience.Total experience = Experience.total(cv, profile, YearMonth.now(TUNIS));
        OfferFilter.Wants wants = wants(userId, s, cv, profile, experience);
        List<SearchService.Judged> judged = search.judge(userId, wants, DAYS);
        Set<UUID> known = new HashSet<>(applications.appliedJobs(userId).keySet());
        known.addAll(repo.jobsOf(userId));
        OfferChoice.History history = history(userId);
        Map<UUID, Seen> read = repo.read(userId, READ_AGAIN_LEFT, DAYS);

        List<Seen> left = new ArrayList<>();
        Map<String, SearchService.Judged> senior = new LinkedHashMap<>();
        Map<UUID, SearchService.Judged> byId = new HashMap<>();
        List<OfferChoice.Candidate> close = new ArrayList<>();
        for (SearchService.Judged j : judged) {
            if (j.copies().stream().anyMatch(known::contains)) {
                continue;
            }
            if (!j.verdict().ok()) {
                if (tooSenior(j)) {
                    senior.merge(Companies.key(j.company()), j, (a, b) -> a.score() >= b.score() ? a : b);
                }
                if (!"title".equals(j.verdict().reason()) && left.size() < MAX_LEFT) {
                    left.add(new Seen(j.id(), "left", j.verdict().reason(), j.verdict().detail(), j.score()));
                }
                continue;
            }
            Seen before = read.get(j.id());
            if (before != null && "left".equals(before.decision())) {
                continue;
            }
            byId.put(j.id(), j);
            close.add(new OfferChoice.Candidate(j.id(), "", j.titleKey(), before == null ? j.score() : before.score()));
        }
        Map<UUID, JobRepository.Job> offers = jobs.all(byId.keySet()).stream().collect(Collectors.toMap(JobRepository.Job::id, Function.identity()));
        close = close.stream().filter(c -> offers.containsKey(c.jobId()))
                .map(c -> new OfferChoice.Candidate(c.jobId(), companyKey(offers.get(c.jobId())), c.position(), c.score())).toList();

        // A first choice, wide enough to compare the positions of one company, then the AI reads what they really ask
        List<OfferChoice.Candidate> shortList = new ArrayList<>();
        int toRead = Math.max(OfferReading.AT_ONCE, Math.min(OfferReading.AT_ONCE * 2, room * 2 + 6));
        for (OfferChoice.Decision d : OfferChoice.choose(close, history, s.perCompany() + COMPARED, toRead)) {
            if (d.chosen() && history.companies().getOrDefault(d.offer().company(), 0) < s.perCompany()) {
                shortList.add(d.offer());
            } else if (!"later".equals(d.reason())) {
                left.add(aside(d, s.perCompany()));
            }
        }
        Map<UUID, OfferReading.Opinion> opinions = opinions(userId, cv, profile, experience,
                shortList.stream().map(OfferChoice.Candidate::jobId).filter(id -> !read.containsKey(id)).map(offers::get).toList());

        List<OfferChoice.Candidate> scored = new ArrayList<>();
        for (OfferChoice.Candidate c : shortList) {
            OfferReading.Opinion o = opinions.get(c.jobId());
            int score = OfferReading.withYears(OfferReading.score(c.score(), o), compared(experience, offers.get(c.jobId())));
            if (o != null && (!o.relevant() || o.fit() < OfferReading.MIN_FIT)) {
                left.add(new Seen(c.jobId(), "left", "ai", o.why().isEmpty() ? "Le vrai travail de ce poste s’éloigne de votre parcours." : o.why(), score));
            } else {
                scored.add(new OfferChoice.Candidate(c.jobId(), c.company(), c.position(), score));
            }
        }
        List<Pick> order = new ArrayList<>();
        for (OfferChoice.Decision d : OfferChoice.choose(scored, history, s.perCompany(), scored.size())) {
            UUID id = d.offer().jobId();
            if (!d.chosen()) {
                left.add(aside(d, s.perCompany()));
                continue;
            }
            SearchService.Judged j = byId.get(id);
            OfferReading.Opinion o = opinions.get(id);
            Seen before = read.get(id);
            order.add(new Pick(offers.get(id), d.offer().company(), d.offer().score(),
                    o != null ? o.why() : before == null || before.detail() == null ? "" : before.detail(), j.matched(),
                    o == null || o.missing().isEmpty() ? j.missing() : o.missing(), compared(experience, offers.get(id))));
        }
        List<String> tooSenior = senior.values().stream().sorted(Comparator.comparingInt(SearchService.Judged::score).reversed())
                .map(SearchService.Judged::company).toList();
        return new Picked(judged.size(), order, left, tooSenior);
    }

    /**
     * An offer of a named company left out only for the years it asks: a lead or senior post, or more years than the person has
     * in a post close to their work. Its company may get a spontaneous application instead (the user, 2026-12-16).
     */
    static boolean tooSenior(SearchService.Judged j) {
        String reason = j.verdict().reason();
        return Companies.named(Companies.key(j.company())) && ("level".equals(reason) || "years".equals(reason) && j.score() >= SENIOR_SCORE);
    }

    private static Experience.Compared compared(Experience.Total experience, JobRepository.Job job) {
        return Experience.compare(experience, Experience.asked(job.title(), job.description()));
    }

    private static Seen aside(OfferChoice.Decision d, int perCompany) {
        String detail = d.detail() != null ? d.detail() : "Cette entreprise a déjà reçu " + perCompany + (perCompany > 1 ? " candidatures" : " candidature") + " de vous.";
        return new Seen(d.offer().jobId(), "left", d.reason() == null ? "company" : d.reason(), detail, d.offer().score());
    }

    /** The company of an offer; one that hides its name is known by the address it gives. */
    static String companyKey(JobRepository.Job job) {
        String key = Companies.key(job.company());
        if (Companies.named(key)) {
            return key;
        }
        String address = CompanyContacts.address(job);
        return address == null ? "" : "@" + address;
    }

    /** What this person already applied to or has ready: positions for six months, companies for three. */
    private OfferChoice.History history(UUID userId) {
        OffsetDateTime now = OffsetDateTime.now();
        Set<String> positions = new HashSet<>();
        Map<String, Integer> companies = new HashMap<>();
        Set<UUID> counted = new HashSet<>();
        for (ApplicationRepository.Row a : applicationRows.list(userId)) {
            if ("spontaneous".equals(a.source())) {
                // A position published since deserves its own answer
                counted.add(a.id());
                continue;
            }
            String key = Companies.key(a.company());
            if (Companies.named(key) && a.createdAt().isAfter(now.minusDays(POSITION_DAYS))) {
                positions.add(key + "|" + SearchService.titleKey(a.title()));
            }
            counted.add(a.id());
            if (Companies.named(key) && a.createdAt().isAfter(now.minusDays(COMPANY_DAYS)) && !"dropped".equals(a.stage())) {
                companies.merge(key, 1, Integer::sum);
            }
        }
        // The companies known by their address only, and the applications the person deleted since
        for (Item i : repo.since(userId, now.minusDays(POSITION_DAYS))) {
            if (i.companyKey().isEmpty() || "spontaneous".equals(i.type())) {
                continue;
            }
            positions.add(i.companyKey() + "|" + SearchService.titleKey(i.title()));
            if ((i.companyKey().startsWith("@") || !counted.contains(i.applicationId())) && !"skipped".equals(i.status())
                    && i.createdAt().isAfter(now.minusDays(COMPANY_DAYS))) {
                companies.merge(i.companyKey(), 1, Integer::sum);
            }
        }
        return new OfferChoice.History(positions, companies);
    }

    /** What the AI says of these offers; nothing when it does not answer: the rules' score stays. */
    private Map<UUID, OfferReading.Opinion> opinions(UUID userId, JsonNode cv, JsonNode profile, Experience.Total experience,
                                                     List<JobRepository.Job> offers) {
        Map<UUID, OfferReading.Opinion> out = new HashMap<>();
        if (offers.isEmpty()) {
            return out;
        }
        String candidate = context.of(userId, "fr", cv).text(CandidateContext.PROFILE);
        String facts = ProfileQuestions.facts(cv, profile);
        List<String> vocabulary = ProfileQuestions.vocabulary(cv, profile);
        List<String> names = account.nameParts(userId);
        for (int from = 0; from < offers.size(); from += OfferReading.AT_ONCE) {
            List<JobRepository.Job> some = offers.subList(from, Math.min(offers.size(), from + OfferReading.AT_ONCE));
            List<OfferReading.Offer> asked = some.stream().map(j -> new OfferReading.Offer(j.title(), j.company() == null ? "" : j.company(),
                    j.description() == null ? "" : j.description())).toList();
            limits.check("apply-select:" + userId, 12, Duration.ofHours(1));
            try {
                JsonNode data = ai.chat("apply.select", List.of(new AiClient.Message("system", OfferReading.SYSTEM),
                        new AiClient.Message("user", OfferReading.prompt(candidate, experience, asked))), 1600, 0.1, true, names).data();
                OfferReading.read(data, asked, facts, vocabulary).forEach((n, o) -> out.put(some.get(n).id(), o));
            } catch (ApiException e) {
                if ("quota_reached".equals(e.code())) {
                    throw e;
                }
                log.warn("The offers were not read by the AI: {} {}", e.status(), e.code());
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- preparing

    /**
     * « Préparer quand même »: an offer the person picks themself, whatever the search said of it (with their own token).
     *
     * @param address the recruitment address they found, or null
     */
    Item prepareOne(UUID userId, Settings s, JobRepository.Job job, String address) {
        CompanyContacts.Company company = contacts.search(job).without(repo.refusedFor(userId)).at(address);
        JsonNode cv = cvs.find(userId).map(CvService.CvView::tree).orElse(null);
        JsonNode profile = profiles.doc(userId);
        Experience.Total experience = Experience.total(cv, profile, YearMonth.now(TUNIS));
        OfferFilter.Wants wants = wants(userId, s, cv, profile, experience);
        SearchService.Judged j = search.judge(userId, new OfferFilter.Wants("all", wants.jobs(), List.of(), List.of(), List.of(), List.of(), "any",
                wants.years(), wants.freelance(), wants.languages()), 90).stream().filter(x -> x.copies().contains(job.id())).findFirst().orElse(null);
        Pick pick = new Pick(job, companyKey(job), j == null ? 0 : j.score(), "", j == null ? List.of() : j.matched(), j == null ? List.of() : j.missing(),
                compared(experience, job));
        // Chosen by hand, it is read by hand: « Envoi automatique » does not apply
        Item item = prepare(userId, null, reviewed(s), pick, company);
        repo.seen(userId, null, List.of(new Seen(job.id(), "kept", "prepared", null, pick.score())));
        return item;
    }

    /**
     * « Envoyer avec mon Gmail »: an application of « Candidatures » joins the automatic queue (the user, 2026-12-16: one
     * offer, one CV, one letter, one mail, wherever it was started). Its own CV and letter stay as the person left them; what
     * is missing is made. It waits for their yes like every other.
     *
     * @param address the recruitment address they found, or null: the one they saved, or the one the company publishes
     */
    Item queue(UUID userId, Settings s, ApplicationRepository.Row a, String address) {
        JobRepository.Job job = a.jobId() == null ? null : jobs.find(a.jobId()).orElse(null);
        if (job == null) {
            // An offer pasted by the person: its text says where to write
            job = new JobRepository.Job(null, "", a.source() == null ? "" : a.source(), "tunisia", a.title(), a.company() == null ? "" : a.company(),
                    a.city() == null ? "" : a.city(), a.url() == null ? "" : a.url(), a.text() == null ? "" : a.text(), "", false, null, null, null,
                    OffsetDateTime.now());
        }
        CompanyContacts.Company company = contacts.search(job).without(repo.refusedFor(userId)).at(address != null ? address : a.contactEmail());
        CompanyContacts.Contact to = company.best();
        if (!s.ownFile() && a.cv() == null) {
            applications.makeCv(userId, a.id(), s.lang());
        }
        ApplicationService.Written w = a.letter() == null || a.letter().isBlank()
                ? applications.makeMail(userId, a.id(), s.lang()) : applications.withOwnLetter(userId, a.id(), s.lang());
        boolean sure = to != null && "recruitment".equals(to.kind()) && ("published".equals(to.status()) || "person".equals(to.source()));
        ObjectNode fit = json.createObjectNode().put("why", "Vous l’avez préparée dans « Candidatures ».");
        fit.putArray("matched");
        fit.putArray("missing");
        UUID id = repo.add(userId, new NewItem(null, a.jobId(), a.id(), to == null ? "site" : "mail", AutoApplyService.line(a.title(), 200),
                AutoApplyService.line(a.company() == null ? "" : a.company(), 160), companyKey(job), OfferCv.cut(applyAt(a.url() == null ? "" : a.url(), company, to), 800),
                to == null ? null : to.email(), to == null ? null : AutoApplyService.line(w.subject(), 200),
                OfferCv.cut(to == null ? w.letter() : w.mail(), 8000), w.letter(), w.check(), null, fit, contact(company, json),
                to == null || sure ? null : "check_address", "offer"));
        // Scored, not remade: the letter may be the person's own
        return polish(userId, s, repo.item(id).orElseThrow(), 0);
    }

    /** The CV, the letter and the mail again, from a profile that says more than when they were made. */
    Item remake(UUID userId, Settings s, Item i) {
        if (!s.ownFile()) {
            applications.makeCv(userId, i.applicationId(), s.lang());
        }
        return remade(userId, i, applications.makeMail(userId, i.applicationId(), s.lang()));
    }

    /** What one remake did: the application now, what the AI said, and which parts it made again. */
    private record Remade(Item item, String answer, boolean cvMade, boolean letterMade) {
    }

    /** The CV, the letter and the e-mail made again with the requests, the latest last; the application waits for a yes again. */
    private Remade remakeWith(UUID userId, Settings s, Item i, Talk.Parts parts, java.util.List<String> requests) {
        boolean cvMade = parts.cv() && !s.ownFile();
        ApplicationService.CvMade cv = cvMade ? applications.makeCv(userId, i.applicationId(), s.lang(), Talk.wish(requests, null, null)) : null;
        ApplicationService.Written w = parts.letter()
                ? applications.makeMail(userId, i.applicationId(), s.lang(), Talk.wish(requests, i.letter(), "mail".equals(i.channel()) ? i.body() : null))
                : null;
        Item done = w != null ? remade(userId, i, w) : remadeAsIs(i);
        String answer = w != null && w.answer() != null ? w.answer() : cv != null && cv.answer() != null ? cv.answer() : Talk.plainAnswer(parts, cvMade);
        if (cv != null && cv.aiError() != null) {
            answer += " " + cv.aiError();
        }
        return new Remade(done, answer, cvMade, w != null);
    }

    /**
     * « Retravailler avec l’IA »: the person's request, and all their earlier ones for this application, make its CV, its letter
     * and its e-mail again; both messages stay with it. It waits for their yes again, even when it was planned. A letter asked
     * shorter that is not is written again once, told how many words.
     */
    Item talk(UUID userId, Settings s, Item i, String text, String asked) {
        Talk.Parts parts = Talk.parts(asked, text);
        java.util.List<String> requests = Talk.requests(i.talk(), text);
        Remade r = remakeWith(userId, s, i, parts, requests);
        int before = Quality.words(i.letter());
        if (r.letterMade() && Talk.shorter(text) && before > 0 && Quality.words(r.item().letter()) > before * 0.85) {
            java.util.List<String> again = new java.util.ArrayList<>(requests);
            again.add("La lettre doit faire au plus " + Math.max(120, (int) (before * 0.7)) + " mots : elle en fait " + Quality.words(r.item().letter()) + ".");
            Remade shorter = remakeWith(userId, s, r.item(), Talk.Parts.LETTER, again);
            r = new Remade(shorter.item(), r.answer(), r.cvMade(), true);
        }
        Item done = r.item();
        ArrayNode talk = i.talk() != null && i.talk().isArray() ? (ArrayNode) i.talk().deepCopy() : json.createArrayNode();
        String at = java.time.OffsetDateTime.now(TUNIS).toString();
        talk.addObject().put("role", "user").put("text", OfferCv.cut(text.strip(), Talk.MAX_TEXT)).put("at", at);
        talk.addObject().put("role", "assistant").put("text", r.answer())
                .put("parts", r.cvMade() && r.letterMade() ? "both" : r.cvMade() ? "cv" : r.letterMade() ? "letter" : "none").put("at", at);
        while (talk.size() > Talk.KEPT) {
            talk.remove(0);
        }
        repo.talked(done.id(), talk);
        repo.quality(done.id(), score(userId, repo.item(done.id()).orElseThrow()).json(json));
        return repo.item(done.id()).orElseThrow();
    }

    /** The score of the CV and the letter of one application, measured by the code. */
    Quality.Score score(UUID userId, Item i) {
        ApplicationService.Papers papers = i.applicationId() == null ? null : applications.papers(userId, i.applicationId());
        java.util.List<String> shown = i.fit() == null ? java.util.List.of() : i.fit().path("matched").valueStream().map(x -> x.asString("")).toList();
        return Quality.of(papers != null && papers.tailored() ? papers.cv() : null, papers == null ? "fr" : papers.lang(), i.title(), i.company(), shown,
                i.letter(), "mail".equals(i.channel()) ? i.body() : null, i.checkWords());
    }

    /**
     * Made better until the CV and the letter both reach {@link Quality#GOOD}, {@code rounds} times at most: the person's own
     * requests are told again each time, and a version that is not better is put back. The score stays with the application.
     */
    Item polish(UUID userId, Settings s, Item i, int rounds) {
        Item best = i;
        Quality.Score q = score(userId, best);
        for (int round = 0; round < rounds && !q.good() && best.applicationId() != null; round++) {
            Talk.Parts parts = q.parts();
            if (parts == Talk.Parts.CV && s.ownFile()) {
                break;
            }
            ApplicationService.Snapshot before = applications.snapshot(best.applicationId());
            Item was = best;
            Remade r;
            try {
                r = remakeWith(userId, s, best, parts, Talk.requests(best.talk(), q.ask()));
            } catch (RuntimeException e) {
                // The AI is out, or the person's quota: the version that was there stays
                log.warn("One application not made better: {}", e instanceof ApiException refusal ? refusal.code() : e.toString());
                applications.restore(before);
                repo.remade(was.id(), was.subject(), was.body(), was.letter(), was.checkWords(), was.fit());
                best = repo.item(was.id()).orElseThrow();
                break;
            }
            Quality.Score next = score(userId, r.item());
            if (next.total() > q.total()) {
                best = r.item();
                q = next;
            } else {
                log.info("A remade application is not better ({} then {}): {}", q.total(), next.total(),
                        next.left().stream().map(Quality.Point::text).toList());
                applications.restore(before);
                repo.remade(was.id(), was.subject(), was.body(), was.letter(), was.checkWords(), was.fit());
                best = repo.item(was.id()).orElseThrow();
                break;
            }
        }
        repo.quality(best.id(), q.json(json));
        return repo.item(best.id()).orElseThrow();
    }

    /** The texts as they are, back to « à relire »: the CV changed, the person approves again. */
    private Item remadeAsIs(Item i) {
        if (!repo.remade(i.id(), i.subject(), i.body(), i.letter(), i.checkWords(), i.fit())) {
            throw ApiException.conflict("already_decided", "Cette candidature est déjà partie ou écartée.");
        }
        return repo.item(i.id()).orElseThrow();
    }

    private Item remade(UUID userId, Item i, ApplicationService.Written w) {
        boolean mail = "mail".equals(i.channel());
        ObjectNode fit = i.fit() != null && i.fit().isObject() ? (ObjectNode) i.fit().deepCopy() : json.createObjectNode();
        Evidence evidence = applications.evidence(userId);
        List<String> asked = Stream.concat(fit.path("matched").valueStream(), fit.path("missing").valueStream()).map(x -> x.asString("")).distinct().toList();
        ArrayNode matched = fit.putArray("matched");
        ArrayNode missing = fit.putArray("missing");
        asked.forEach(x -> (evidence.shows(x) ? matched : missing).add(x));
        JobRepository.Job job = i.jobId() == null ? null : jobs.find(i.jobId()).orElse(null);
        if (job != null) {
            fit.set("experience", json.valueToTree(compared(Experience.total(cvs.find(userId).map(CvService.CvView::tree).orElse(null), profiles.doc(userId),
                    YearMonth.now(TUNIS)), job)));
        }
        if (!repo.remade(i.id(), mail ? AutoApplyService.line(w.subject(), 200) : null, OfferCv.cut(mail ? w.mail() : w.letter(), 8000), w.letter(), w.check(), fit)) {
            throw ApiException.conflict("already_decided", "Cette candidature est déjà partie ou écartée.");
        }
        return repo.item(i.id()).orElseThrow();
    }

    /** An offer prepared without an address, for which the person has found one: its mail is written, and waits for them. */
    Item addressed(UUID userId, Settings s, Item i, String address) {
        ApplicationService.Written w = applications.makeMail(userId, i.applicationId(), s.lang());
        if (!repo.addressed(i.id(), address, AutoApplyService.line(w.subject(), 200), OfferCv.cut(w.mail(), 8000), w.letter(), w.check(),
                json.createObjectNode().put("source", "person").put("status", "person"))) {
            throw ApiException.conflict("already_decided", "Cette candidature est déjà partie ou écartée.");
        }
        return repo.item(i.id()).orElseThrow();
    }

    private static Settings reviewed(Settings s) {
        return new Settings(s.enabled(), "review", s.perDay(), s.hour(), s.zone(), s.withoutEmail(), s.keywords(), s.cities(), s.contracts(), s.lang(),
                s.excluded(), s.modes(), s.hours(), s.fromHour(), s.toHour(), s.days(), s.timezone(), s.perCompany(), s.cvMode(), s.report(), s.spontaneous());
    }

    /** One offer: its application, its CV, its letter and its mail. Half-made, nothing stays in « Candidatures ». */
    private Item prepare(UUID userId, UUID runId, Settings s, Pick p, CompanyContacts.Company company) {
        UUID applicationId = applications.create(userId, new ApplicationService.NewApplication(null, null, null, null, null, p.job().id())).id();
        CompanyContacts.Contact to = company.best();
        boolean sure = to != null && "recruitment".equals(to.kind()) && "published".equals(to.status());
        UUID id;
        List<String> check;
        try {
            if (!s.ownFile()) {
                applications.makeCv(userId, applicationId, s.lang());
            }
            ApplicationService.Written w = applications.makeMail(userId, applicationId, s.lang());
            check = w.check();
            JobRepository.Job job = p.job();
            id = repo.add(userId, new NewItem(runId, job.id(), applicationId, to == null ? "site" : "mail", AutoApplyService.line(job.title(), 200),
                    AutoApplyService.line(job.company(), 160), p.companyKey(), OfferCv.cut(applyAt(job.url(), company, to), 800), to == null ? null : to.email(),
                    to == null ? null : AutoApplyService.line(w.subject(), 200), OfferCv.cut(to == null ? w.letter() : w.mail(), 8000), w.letter(), check,
                    p.score(), fit(p, applications.evidence(userId)), contact(company, json), to == null || sure ? null : "check_address", "offer"));
        } catch (RuntimeException e) {
            applications.delete(applicationId);
            throw e;
        }
        Item item = polish(userId, s, repo.item(id).orElseThrow(), POLISH_ROUNDS);
        if (s.auto() && sure && item.checkWords().isEmpty() && item.status().equals("review")) {
            sendings.plan(item, s, false);
            return repo.item(id).orElseThrow();
        }
        return item;
    }

    /**
     * Where the person applies without a mail: a company with its own careers site takes its applications there (the user,
     * 2026-12-21: « careers.dxc.com… la candidature est sur leur site web »), not on the job board that showed the offer.
     */
    static String applyAt(String offerUrl, CompanyContacts.Company company, CompanyContacts.Contact to) {
        if (to == null && company != null && company.careers() != null && (offerUrl == null || offerUrl.isBlank() || Companies.boardPage(offerUrl))) {
            return company.careers();
        }
        return offerUrl == null ? "" : offerUrl;
    }

    /** « GitLab CI » in the CV shows « CI/CD »: what another word of the CV shows is not missing. */
    private ObjectNode fit(Pick p, Evidence evidence) {
        ObjectNode fit = json.createObjectNode().put("why", p.why());
        ArrayNode matched = fit.putArray("matched");
        Stream.concat(p.matched().stream(), p.missing().stream().filter(evidence::shows)).distinct().limit(12).forEach(matched::add);
        ArrayNode missing = fit.putArray("missing");
        p.missing().stream().filter(m -> !evidence.shows(m)).limit(8).forEach(missing::add);
        fit.set("experience", json.valueToTree(p.experience()));
        return fit;
    }

    /** Where the address comes from, and the other ones the company publishes. */
    static ObjectNode contact(CompanyContacts.Company company, JsonMapper json) {
        CompanyContacts.Contact best = company.best();
        if (best == null) {
            return null;
        }
        if ("person".equals(best.source())) {
            return json.createObjectNode().put("source", "person").put("status", "person");
        }
        ObjectNode out = json.createObjectNode().put("source", best.source()).put("url", OfferCv.cut(best.sourceUrl(), 800)).put("kind", best.kind())
                .put("status", best.status()).put("foundAt", best.foundAt() == null ? null : best.foundAt().toString());
        ArrayNode others = out.putArray("others");
        company.contacts().stream().filter(c -> !c.email().equals(best.email()) && !"refused".equals(c.status())).limit(4)
                .forEach(c -> others.addObject().put("email", c.email()).put("kind", c.kind()).put("status", c.status())
                        .put("url", OfferCv.cut(c.sourceUrl(), 800)));
        return out;
    }
}
