package tn.nextrole.career.apply;

import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import tn.nextrole.career.apply.AutoApplyRepository.Item;
import tn.nextrole.career.apply.AutoApplyRepository.NewItem;
import tn.nextrole.career.apply.AutoApplyRepository.Pdf;
import tn.nextrole.career.apply.AutoApplyRepository.Row;
import tn.nextrole.career.apply.AutoApplyRepository.Settings;
import tn.nextrole.career.clients.AccountClient;
import tn.nextrole.career.cv.CvService;
import tn.nextrole.career.cv.CvTree;
import tn.nextrole.career.profile.ProfileService;
import tn.nextrole.career.search.JobRepository;
import tn.nextrole.career.search.SearchService;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.Outbox;
import tn.nextrole.platform.security.Actor;
import tn.nextrole.platform.security.ActorContext;
import tn.nextrole.platform.security.Role;
import tn.nextrole.platform.web.ApiException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * « Candidatures automatiques »: once a day, at the hour the person chose, the search's offers that fit their jobs get a
 * letter written from their CV. An offer that gives an address is answered by e-mail, from the person's own Gmail (account)
 * with their CV as a PDF; the others wait with their letter ready, and the person applies on the offer's site.
 *
 * <p>By default every mail waits for the person. « Envoi automatique » lets it leave at once, except when something must be
 * checked: a fact of the letter that the CV does not show, or an address that may not be the one for applications.
 *
 * <p>Limits that protect the person and the employers: 10 offers a day at most, one application to a company or an address
 * every 30 days, never an address that takes no answer.
 */
@Service
public class AutoApplyService {

    record PdfInfo(String name, int size, OffsetDateTime at) {
    }

    /**
     * @param missing    what the run needs and does not have: gmail, cv, cv_pdf, keywords
     * @param nextRunAt  null when it is off
     * @param waiting    applications that wait for the person
     * @param suggested  the jobs and the city of the profile, to start from
     */
    record View(Settings settings, PdfInfo cvPdf, AccountClient.GmailStatus gmail, List<String> missing, boolean running,
                OffsetDateTime lastRunAt, JsonNode lastResult, OffsetDateTime nextRunAt, int waiting, Suggested suggested) {
    }

    record Suggested(List<String> keywords, List<String> cities) {
    }

    /** One offer chosen by a run. to: null when the offer gives no address; sure: the address is clearly for applications. */
    record Chosen(JobRepository.Job job, String to, boolean sure) {
    }

    /** What became of one offer: the number it counts in, and what ends the whole run after it (null to go on). */
    private record Outcome(String counted, String stop) {
    }

    static final Set<String> CONTRACTS = Set.of("cdi", "cdd", "sivp", "stage", "freelance");
    static final int MAX_KEYWORDS = 8;
    static final int MAX_CITIES = 10;
    private static final int QUIET_DAYS = 30;
    /** After a short failure (the AI or Gmail silent, a restart), the day's run is tried again during these hours. */
    private static final int RETRY_HOURS = 4;
    private static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");

    /** What stops the whole run; any other refusal is about one offer. */
    private static final Set<String> STOPS = Set.of("quota_reached", "ai_unavailable", "ai_not_configured", "no_cv", "rate_limited",
            "gmail_not_connected", "gmail_reconnect", "gmail_unavailable", "gmail_daily_limit", "gmail_google_limit", "gmail_failed", "gmail_not_open",
            "account_unavailable", "account_refused");
    private static final Set<String> SHORT_FAILURES = Set.of("ai_unavailable", "gmail_unavailable", "account_unavailable", "restart");

    private static final Pattern ADDRESS = Pattern.compile("[a-z0-9][a-z0-9._%+'-]{0,63}@[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.[a-z]{2,24}");
    /** Addresses that take no application, whatever the offer says around them. */
    private static final Pattern NOT_FOR_APPLICATIONS = Pattern.compile("^(?:no[._-]?reply|do[._-]?not[._-]?reply|ne[._-]?pas[._-]?repondre"
            + "|mailer-daemon|postmaster|bounces?|abuse|webmaster|privacy|rgpd|gdpr|dpo|donnees[._-]?personnelles|unsubscribe"
            + "|newsletters?|press|presse|legal|accommodations?|accessibility|support|helpdesk)(?:[._+-].*)?@.*");
    private static final Pattern FOR_APPLICATIONS = Pattern.compile("(?:^|[^a-z])(?:d?rh|hr|cv|jobs?)(?:$|[^a-z])|recru|career|carriere"
            + "|emploi|candidat|talent|stages?|apply|hiring|human|ressources|postul");
    private static final Pattern ASKS_FOR_A_CV = Pattern.compile("\\bcv\\b|\\bc\\.v\\b|curriculum|\\bresume|candidat|postul|\\bapply"
            + "|\\bapplication|motivation");
    private static final Pattern LEGAL_FORM = Pattern.compile("\\b(?:sarl|suarl|sa|sas|ste|societe|ltd|llc|inc|gmbh|group|groupe|tunisie|tunisia)\\b");
    private static final Set<String> UNNAMED = Set.of("", "confidentiel", "confidentielle", "entreprise confidentielle", "confidential",
            "anonyme", "entreprise anonyme", "entreprise", "recruteur", "non precise");
    private static final Logger log = LoggerFactory.getLogger(AutoApplyService.class);

    private final AutoApplyRepository repo;
    private final ApplicationService applications;
    private final ApplicationRepository applicationRows;
    private final SearchService search;
    private final JobRepository jobs;
    private final CvService cvs;
    private final ProfileService profiles;
    private final AccountClient account;
    private final Outbox outbox;
    private final Rls rls;
    private final JsonMapper json;
    private final boolean scheduled;
    /** Two people at a time: the runs share the AI with everyone. */
    private final ExecutorService runner = Executors.newFixedThreadPool(2, Thread.ofPlatform().name("auto-apply-", 0).daemon().factory());
    private final Set<UUID> queued = ConcurrentHashMap.newKeySet();

    AutoApplyService(AutoApplyRepository repo, ApplicationService applications, ApplicationRepository applicationRows,
                     SearchService search, JobRepository jobs, CvService cvs, ProfileService profiles, AccountClient account,
                     Outbox outbox, Rls rls, JsonMapper json, @Value("${career.auto-apply.scheduled:true}") boolean scheduled) {
        this.repo = repo;
        this.applications = applications;
        this.applicationRows = applicationRows;
        this.search = search;
        this.jobs = jobs;
        this.cvs = cvs;
        this.profiles = profiles;
        this.account = account;
        this.outbox = outbox;
        this.rls = rls;
        this.json = json;
        this.scheduled = scheduled;
    }

    @PreDestroy
    void stop() throws InterruptedException {
        runner.shutdown();
        if (!runner.awaitTermination(20, TimeUnit.SECONDS)) {
            runner.shutdownNow();
        }
    }

    // ---------------------------------------------------------------- the person's page

    View view(UUID userId) {
        Row row = repo.find(userId).orElse(null);
        Settings s = row == null ? Settings.DEFAULT : row.settings();
        AccountClient.GmailStatus gmail = account.gmailStatus(userId);
        boolean running = row != null && row.runningSince() != null
                && row.runningSince().isAfter(OffsetDateTime.now().minusMinutes(30));
        String city = profiles.doc(userId).path("city").asString("").strip();
        return new View(s, row == null || row.pdfName() == null ? null : new PdfInfo(row.pdfName(), row.pdfSize(), row.pdfAt()),
                gmail, missing(userId, s, row, gmail), running, row == null ? null : row.lastRunAt(),
                row == null ? null : row.lastResult(), row == null ? null : nextRun(row, ZonedDateTime.now(TUNIS)), repo.waiting(userId),
                new Suggested(words(applications.targets(userId), MAX_KEYWORDS), city.isEmpty() ? List.of() : List.of(city)));
    }

    View save(UUID userId, Settings wanted) {
        Settings s = new Settings(wanted.enabled(), wanted.mode(), wanted.perDay(), wanted.hour(), wanted.zone(), wanted.withoutEmail(),
                words(wanted.keywords(), MAX_KEYWORDS), words(wanted.cities(), MAX_CITIES),
                wanted.contracts().stream().filter(CONTRACTS::contains).distinct().sorted().toList(), wanted.lang());
        if (s.enabled()) {
            requireReady(missing(userId, s, repo.find(userId).orElse(null), account.gmailStatus(userId)));
        }
        repo.save(userId, s);
        return view(userId);
    }

    View savePdf(UUID userId, String name, byte[] bytes) {
        repo.savePdf(userId, name, bytes);
        return view(userId);
    }

    View deletePdf(UUID userId) {
        repo.deletePdf(userId);
        return view(userId);
    }

    Pdf pdf(UUID userId) {
        return repo.pdf(userId).orElseThrow(ApiException::notFound);
    }

    private List<String> missing(UUID userId, Settings s, Row row, AccountClient.GmailStatus gmail) {
        List<String> out = new ArrayList<>();
        if (!gmail.working()) {
            out.add("gmail");
        }
        if (cvs.find(userId).isEmpty()) {
            out.add("cv");
        }
        if (row == null || row.pdfName() == null) {
            out.add("cv_pdf");
        }
        if (s.keywords().isEmpty()) {
            out.add("keywords");
        }
        return out;
    }

    private static void requireReady(List<String> missing) {
        if (!missing.isEmpty()) {
            Map<String, String> names = Map.of("gmail", "connectez votre Gmail", "cv", "créez votre CV dans Profil et CV",
                    "cv_pdf", "ajoutez votre CV en PDF", "keywords", "écrivez au moins un métier");
            throw ApiException.conflict("auto_apply_not_ready", "Avant de commencer : "
                    + missing.stream().map(names::get).collect(Collectors.joining(", ")) + ".");
        }
    }

    /** Today when the hour has not come or the run is about to start, else tomorrow. */
    static OffsetDateTime nextRun(Row row, ZonedDateTime now) {
        Settings s = row.settings();
        if (!s.enabled()) {
            return null;
        }
        ZonedDateTime today = now.toLocalDate().atTime(s.hour(), 0).atZone(TUNIS);
        boolean done = row.lastRunOn() != null && !row.lastRunOn().isBefore(now.toLocalDate());
        return (done ? today.plusDays(1) : today.isBefore(now) ? now : today).toOffsetDateTime();
    }

    // ---------------------------------------------------------------- what the person decides

    List<Item> items(UUID userId) {
        repo.endStuckSendings(userId);
        return repo.items(userId, 100);
    }

    /** « Envoyer »: the mail as the person left it, from their Gmail, with their CV. */
    Item send(UUID userId, UUID id, String to, String subject, String body) {
        Item item = repo.item(id).orElseThrow(ApiException::notFound);
        if (!"mail".equals(item.channel())) {
            throw ApiException.conflict("not_a_mail", "Cette offre ne donne pas d’adresse : postulez sur son site.");
        }
        String address = to == null || to.isBlank() ? item.to() : to.strip().toLowerCase(Locale.ROOT);
        if (!ADDRESS.matcher(address).matches()) {
            throw ApiException.badRequest("bad_address", "Cette adresse e-mail n’est pas valide.");
        }
        String title = subject == null || subject.isBlank() ? item.subject() : line(subject, 200);
        String text = body == null || body.isBlank() ? item.body() : cut(body.replace("\r\n", "\n").strip(), 8000);
        Pdf pdf = repo.pdf(userId).orElseThrow(() -> ApiException.conflict("cv_pdf_missing", "Ajoutez d’abord votre CV en PDF."));
        if (!repo.takeForSending(id, address, title, text)) {
            throw ApiException.conflict("already_decided", "Cette candidature est déjà partie ou écartée.");
        }
        deliver(userId, id, item.applicationId(), address, title, text, pdf);
        return repo.item(id).orElseThrow(ApiException::notFound);
    }

    /** « J’ai postulé », for an offer answered on its site. */
    Item applied(UUID userId, UUID id) {
        Item item = repo.item(id).orElseThrow(ApiException::notFound);
        if (!repo.appliedOnSite(id)) {
            throw ApiException.conflict("already_decided", "Cette candidature est déjà notée.");
        }
        moveTo(userId, item.applicationId(), "sent");
        return repo.item(id).orElseThrow(ApiException::notFound);
    }

    /** « Passer »: the offer is not proposed again, its application goes to « Abandonnée ». */
    Item skip(UUID userId, UUID id) {
        Item item = repo.item(id).orElseThrow(ApiException::notFound);
        if (!repo.skip(id)) {
            throw ApiException.conflict("already_decided", "Cette candidature est déjà partie ou écartée.");
        }
        moveTo(userId, item.applicationId(), "dropped");
        return repo.item(id).orElseThrow(ApiException::notFound);
    }

    private void moveTo(UUID userId, UUID applicationId, String stage) {
        if (applicationId == null) {
            return;
        }
        try {
            applications.stage(userId, applicationId, stage);
        } catch (ApiException e) {
            log.info("The application of an automatic item is no longer there: {}", e.code());
        }
    }

    private void deliver(UUID userId, UUID itemId, UUID applicationId, String to, String subject, String body, Pdf pdf) {
        try {
            String id = account.gmailSend(new AccountClient.Mail(userId, "application", to, subject, body, pdf.name(),
                    Base64.getEncoder().encodeToString(pdf.bytes())));
            repo.sent(itemId, id);
        } catch (ApiException e) {
            // Gmail silent: the mail may have left all the same, so it is never sent again by itself.
            repo.notSent(itemId, "gmail_unavailable".equals(e.code()) ? "failed" : "review", e.code());
            throw e;
        }
        if (applicationId != null) {
            try {
                applications.sentByMail(userId, applicationId, to);
            } catch (ApiException e) {
                log.info("The application of a sent mail is no longer there: {}", e.code());
            }
        }
    }

    // ---------------------------------------------------------------- runs

    /** Every replica asks; the table says who takes each person's run. */
    @Scheduled(initialDelayString = "${career.auto-apply.first-check:PT2M}", fixedDelayString = "${career.auto-apply.every:PT10M}")
    void runDue() {
        if (!scheduled) {
            return;
        }
        ZonedDateTime now = ZonedDateTime.now(TUNIS);
        for (UUID userId : rls.asSystem(() -> repo.due(now.getHour(), now.toLocalDate()))) {
            if (queued.add(userId)) {
                runner.execute(() -> {
                    try {
                        if (rls.asSystem(() -> repo.take(userId, true, LocalDate.now(TUNIS)))) {
                            run(userId);
                        }
                    } catch (RuntimeException e) {
                        log.warn("An automatic run did not start ({})", e.getClass().getSimpleName());
                    } finally {
                        queued.remove(userId);
                    }
                });
            }
        }
    }

    /** « Lancer maintenant »: the day's run, at once. The answer comes back before its end. */
    View runNow(UUID userId) {
        Row row = repo.find(userId).orElse(null);
        requireReady(missing(userId, row == null ? Settings.DEFAULT : row.settings(), row, account.gmailStatus(userId)));
        if (!repo.take(userId, false, LocalDate.now(TUNIS))) {
            throw ApiException.conflict("auto_apply_running", "La recherche est déjà en cours.");
        }
        runner.execute(() -> run(userId));
        return view(userId);
    }

    private void run(UUID userId) {
        ObjectNode result = json.createObjectNode();
        try {
            prepare(userId, result);
        } catch (ApiException e) {
            log.warn("Automatic applications stopped: {} {}", e.status(), e.code());
            stopped(result, e.code());
        } catch (RuntimeException e) {
            log.warn("Automatic applications failed", e);
            stopped(result, "error");
        }
        result.put("at", OffsetDateTime.now(TUNIS).toString());
        rls.asSystem(() -> {
            boolean again = SHORT_FAILURES.contains(result.path("reason").asString(""))
                    && ZonedDateTime.now(TUNIS).getHour() < repo.find(userId).map(r -> r.settings().hour()).orElse(0) + RETRY_HOURS;
            repo.finish(userId, result, again);
        });
        tell(userId, "auto_apply_review", result.path("review").asInt(0) + result.path("site").asInt(0));
        tell(userId, "auto_apply_sent", result.path("sent").asInt(0));
    }

    private void prepare(UUID userId, ObjectNode result) {
        Row row = rls.asSystem(() -> repo.find(userId)).orElseThrow(ApiException::notFound);
        Settings s = row.settings();
        Pdf pdf = rls.asSystem(() -> repo.pdf(userId)).orElse(null);
        AccountClient.GmailStatus gmail = account.gmailStatus(userId);
        if (!gmail.working() || pdf == null || s.keywords().isEmpty()) {
            stopped(result, !gmail.working() ? "gmail_not_connected" : pdf == null ? "cv_pdf" : "keywords");
            return;
        }
        OffsetDateTime midnight = LocalDate.now(TUNIS).atStartOfDay(TUNIS).toOffsetDateTime();
        int room = s.perDay() - rls.asSystem(() -> repo.countSince(userId, midnight));
        if (room <= 0) {
            stopped(result, "day_full");
            return;
        }
        List<Chosen> chosen = asPerson(userId, () -> choose(userId, s, room));
        Map<String, Integer> count = new LinkedHashMap<>(Map.of("review", 0, "site", 0, "sent", 0, "failed", 0));
        result.put("status", "done").put("offers", chosen.size());
        count.forEach(result::put);
        for (Chosen c : chosen) {
            if (runner.isShutdown()) {
                stopped(result, "restart");
                break;
            }
            try {
                Outcome o = asPerson(userId, () -> apply(userId, s, c, pdf));
                count.merge(o.counted(), 1, Integer::sum);
                if (o.stop() != null) {
                    stopped(result, o.stop());
                    break;
                }
            } catch (RuntimeException e) {
                if (e instanceof ApiException refusal && STOPS.contains(refusal.code())) {
                    stopped(result, refusal.code());
                    break;
                }
                // One odd offer never blocks the others, today or the next days.
                log.warn("One offer left out of an automatic run: {}", e instanceof ApiException refusal ? refusal.code() : e.toString());
                count.merge("failed", 1, Integer::sum);
            } finally {
                count.forEach(result::put);
            }
        }
    }

    private static void stopped(ObjectNode result, String reason) {
        result.put("status", "stopped").put("reason", reason);
    }

    /** One offer: its application, its letter, then the mail (waiting or sent) or the letter ready for the offer's site. */
    private Outcome apply(UUID userId, Settings s, Chosen c, Pdf pdf) {
        UUID applicationId = applications.create(userId, new ApplicationService.NewApplication(null, null, null, null, null, c.job().id())).id();
        NewItem item;
        UUID id;
        try {
            item = itemOf(userId, s, c, applications.makeLetter(userId, applicationId, s.lang()));
            id = repo.add(userId, item);
        } catch (RuntimeException e) {
            // Nothing half-made stays in « Candidatures »: the offer goes back to the search.
            applications.delete(applicationId);
            throw e;
        }
        if (!"sending".equals(item.status())) {
            if (c.to() != null && !c.sure()) {
                repo.notSent(id, "review", "check_address");
            }
            return new Outcome(c.to() == null ? "site" : "review", null);
        }
        try {
            deliver(userId, id, applicationId, item.to(), item.subject(), item.body(), pdf);
            return new Outcome("sent", null);
        } catch (ApiException e) {
            // The mail stays with the person. A refused address is about this mail only; a Gmail that stops ends the run.
            return new Outcome("review", STOPS.contains(e.code()) ? e.code() : null);
        }
    }

    private NewItem itemOf(UUID userId, Settings s, Chosen c, ApplicationService.Detail a) {
        JobRepository.Job job = c.job();
        List<String> check = a.letterProblems().valueStream().map(w -> w.asString("")).filter(w -> !w.isBlank()).limit(20).toList();
        String title = line(job.title(), 200);
        String company = line(job.company(), 160);
        String url = cut(job.url(), 800);
        if (c.to() == null) {
            return new NewItem(job.id(), a.id(), "site", title, company, url, null, null, a.letter(), check, "review");
        }
        boolean en = "en".equals(a.letterLang());
        String subject = line((en ? "Application: " : "Candidature : ") + job.title(), 180);
        boolean now = s.auto() && check.isEmpty() && c.sure();
        return new NewItem(job.id(), a.id(), "mail", title, company, url, c.to(), subject, mailBody(userId, a.letter(), en), check,
                now ? "sending" : "review");
    }

    /** The letter (it ends with the name), the phone of the CV, then what is attached. */
    private String mailBody(UUID userId, String letter, boolean en) {
        String phone = cvs.find(userId).map(cv -> CvTree.pick(cv.tree().path("header").get("phone"), en ? "en" : "fr")).orElse("").strip();
        return cut(letter.strip() + (phone.isEmpty() || letter.contains(phone) ? "" : "\n" + phone)
                + (en ? "\n\nAttached: my CV (PDF)." : "\n\nPièce jointe : mon CV (PDF)."), 8000);
    }

    /** The best offers of the search for this person, those that give an address first. */
    private List<Chosen> choose(UUID userId, Settings s, int room) {
        OffsetDateTime quiet = OffsetDateTime.now().minusDays(QUIET_DAYS);
        Set<String> companies = new HashSet<>();
        Set<String> addresses = new HashSet<>();
        for (ApplicationRepository.Row a : applicationRows.list(userId)) {
            if (a.createdAt().isAfter(quiet) || (a.sentAt() != null && a.sentAt().isAfter(quiet.toLocalDate()))) {
                companies.add(companyKey(a.company()));
                if (a.contactEmail() != null) {
                    addresses.add(a.contactEmail().toLowerCase(Locale.ROOT));
                }
            }
        }
        for (Item i : repo.since(userId, quiet)) {
            companies.add(companyKey(i.company()));
            if (i.to() != null) {
                addresses.add(i.to());
            }
        }
        companies.removeAll(UNNAMED);
        Set<UUID> seen = repo.jobsOf(userId);
        List<UUID> picks = search.forAutoApply(userId, s.zone(), s.keywords(), s.cities(), s.contracts(),
                applications.appliedJobs(userId), 200).stream().map(SearchService.Pick::id).filter(id -> !seen.contains(id)).toList();
        Map<UUID, JobRepository.Job> byId = jobs.all(picks).stream().collect(Collectors.toMap(JobRepository.Job::id, Function.identity()));
        List<Chosen> byMail = new ArrayList<>();
        List<Chosen> onSite = new ArrayList<>();
        for (UUID id : picks) {
            JobRepository.Job job = byId.get(id);
            if (job == null) {
                continue;
            }
            String company = companyKey(job.company());
            String to = address(job);
            if (companies.contains(company) || (to != null && addresses.contains(to)) || (to == null && !s.withoutEmail())
                    || (to == null ? onSite : byMail).size() >= room) {
                continue;
            }
            (to == null ? onSite : byMail).add(new Chosen(job, to, to != null && clearlyForApplications(job, to)));
            if (!UNNAMED.contains(company)) {
                companies.add(company);
            }
            if (to != null) {
                addresses.add(to);
            }
        }
        List<Chosen> out = new ArrayList<>(byMail);
        onSite.stream().limit(room - byMail.size()).forEach(out::add);
        return out;
    }

    /** The address the offer gives for applications, in lower case; null when it gives none that takes them. */
    static String address(JobRepository.Job job) {
        List<String> given = new ArrayList<>();
        if (job.applyEmail() != null) {
            given.add(job.applyEmail());
        }
        given.addAll(Facts.contactEmails(job.description()));
        return given.stream().map(a -> a.strip().toLowerCase(Locale.ROOT))
                .filter(a -> ADDRESS.matcher(a).matches() && !NOT_FOR_APPLICATIONS.matcher(a).matches())
                .findFirst().orElse(null);
    }

    /** The address says it (« rh@ », « recrutement@ »), or the sentence before it asks for a CV or an application. */
    static boolean clearlyForApplications(JobRepository.Job job, String address) {
        if (FOR_APPLICATIONS.matcher(address.substring(0, address.indexOf('@'))).find()) {
            return true;
        }
        String text = job.description() == null ? "" : job.description().toLowerCase(Locale.ROOT);
        int at = text.indexOf(address);
        return at >= 0 && ASKS_FOR_A_CV.matcher(Facts.norm(text.substring(Math.max(0, at - 200), at))).find();
    }

    static String companyKey(String company) {
        return LEGAL_FORM.matcher(Facts.norm(company == null ? "" : company).replaceAll("[^a-z0-9]+", " ")).replaceAll(" ")
                .replaceAll("\\s+", " ").strip();
    }

    /**
     * Runs as the person: their rows only (row-level security), and the AI called in their name with a 5-minute token that
     * account gives while their Gmail is connected.
     */
    private <T> T asPerson(UUID userId, Supplier<T> work) {
        AccountClient.BackgroundToken token = account.backgroundToken(userId);
        Instant now = Instant.now();
        Jwt jwt = Jwt.withTokenValue(token.token()).header("alg", "ES256").subject(userId.toString()).issuedAt(now)
                .expiresAt(now.plusSeconds(Math.max(30, token.expiresIn()))).build();
        SecurityContext before = SecurityContextHolder.getContext();
        SecurityContext mine = SecurityContextHolder.createEmptyContext();
        mine.setAuthentication(new JwtAuthenticationToken(jwt));
        SecurityContextHolder.setContext(mine);
        try {
            return ActorContext.callAs(Actor.of(userId, Role.fromDb(token.role())), work);
        } finally {
            SecurityContextHolder.setContext(before);
        }
    }

    private void tell(UUID userId, String kind, int count) {
        if (count > 0) {
            rls.asSystem(() -> outbox.add(Event.Types.NOTIFY, Map.of("userId", userId, "kind", kind, "link", "/app/candidatures/auto",
                    "params", Map.of("count", String.valueOf(count)))));
        }
    }

    // ---------------------------------------------------------------- helpers

    /** What the person typed as a list: one line each, no doubles, 60 characters at most. */
    static List<String> words(List<String> typed, int max) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String w : typed) {
            String clean = line(w, 60);
            if (clean.length() >= 2) {
                out.putIfAbsent(Facts.norm(clean), clean);
            }
        }
        return out.values().stream().limit(max).toList();
    }

    private static String line(String text, int max) {
        return cut((text == null ? "" : text).replaceAll("[\\p{Cntrl}\\s]+", " ").strip(), max);
    }

    private static String cut(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max).stripTrailing();
    }
}
