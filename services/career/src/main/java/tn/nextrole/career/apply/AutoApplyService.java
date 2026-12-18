package tn.nextrole.career.apply;

import jakarta.annotation.PreDestroy;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tn.nextrole.career.apply.AutoApplyRepository.Company;
import tn.nextrole.career.apply.AutoApplyRepository.Day;
import tn.nextrole.career.apply.AutoApplyRepository.Item;
import tn.nextrole.career.apply.AutoApplyRepository.Left;
import tn.nextrole.career.apply.AutoApplyRepository.Pdf;
import tn.nextrole.career.apply.AutoApplyRepository.Row;
import tn.nextrole.career.apply.AutoApplyRepository.Run;
import tn.nextrole.career.apply.AutoApplyRepository.Settings;
import tn.nextrole.career.clients.AccountClient;
import tn.nextrole.career.cv.CvService;
import tn.nextrole.career.path.PathService;
import tn.nextrole.career.profile.ProfileService;
import tn.nextrole.career.search.CompanyContacts;
import tn.nextrole.career.search.JobRepository;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.ApiException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * « Candidatures automatiques », as the person sees and decides it: their choices, the day's search ({@link Campaign}), each
 * prepared application to read, change, approve or set aside, what is planned and what left ({@link Sendings}), the offers
 * left aside with the reason, and the overview.
 *
 * <p>By default every mail waits for the person's yes. « Envoi automatique » is their own standing yes, and still keeps for
 * them what has to be checked: a fact the CV does not show, or an address that may not be the one for applications.
 */
@Service
public class AutoApplyService {

    record PdfInfo(String name, int size, OffsetDateTime at) {
    }

    /**
     * @param missing    what the search needs and does not have: gmail, cv, cv_pdf, keywords
     * @param nextRunAt  null when it is off
     * @param waiting    applications that wait for the person
     * @param planned    mails that will leave
     * @param suggested  the jobs and the city of the profile, to start from
     * @param jobs       the jobs chosen in « Mes métiers »: the search uses them too
     */
    record View(Settings settings, PdfInfo cvPdf, AccountClient.GmailStatus gmail, List<String> missing, boolean running,
                OffsetDateTime lastRunAt, JsonNode lastResult, OffsetDateTime nextRunAt, int waiting, int planned, Suggested suggested,
                List<PathService.Wanted> jobs, OffsetDateTime nextOffersAt) {
    }

    record Suggested(List<String> keywords, List<String> cities) {
    }

    /** What the person changes in a mail; null: as it was. letter: empty when none goes with it. */
    record Edit(String to, String subject, String body, String letter) {
        static final Edit NONE = new Edit(null, null, null, null);
    }

    record Next(String title, String company, OffsetDateTime at) {
    }

    /**
     * @param prepared  applications prepared since the beginning
     * @param judged    offers looked at in the last 30 days; left: those left aside
     * @param contacted the companies that got an application, the last first
     * @param days      how many left each day of the last four weeks
     */
    record Overview(int prepared, int waiting, int planned, int sent, int failed, int skipped, int answers, int interviews, int judged, int left,
                    Next next, List<Company> contacted, List<Day> days) {
    }

    static final Set<String> CONTRACTS = Set.of("cdi", "cdd", "sivp", "stage", "freelance");
    static final Set<String> MODES = Set.of("onsite", "hybrid", "remote");
    static final int MAX_KEYWORDS = 8;
    static final int MAX_CITIES = 10;
    /** After a short failure (the AI silent, a restart), the day's search is tried again during these hours. */
    private static final int RETRY_HOURS = 6;
    /** Spontaneous applications one search prepares at most, within the day's number: each costs a few AI answers. */
    static final int SPONTANEOUS_PER_RUN = 3;
    private static final int DAYS_SHOWN = 28;
    private static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");
    private static final Set<String> SHORT_FAILURES = Set.of("ai_unavailable", "account_unavailable", "restart");
    private static final Set<String> GMAIL_FULL = Set.of("gmail_daily_limit", "gmail_google_limit");
    private static final Logger log = LoggerFactory.getLogger(AutoApplyService.class);

    private final AutoApplyRepository repo;
    private final ApplicationService applications;
    private final Campaign campaign;
    private final CompanyFiles companies;
    private final Sendings sendings;
    private final CompanyContacts contacts;
    private final JobRepository jobs;
    private final PathService paths;
    private final CvService cvs;
    private final ProfileService profiles;
    private final AccountClient account;
    private final Rls rls;
    private final JsonMapper json;
    private final boolean scheduled;
    /** Two people at a time: the searches share the AI with everyone. */
    private final ExecutorService runner = Executors.newFixedThreadPool(2, Thread.ofPlatform().name("auto-apply-", 0).daemon().factory());
    private final Set<UUID> queued = ConcurrentHashMap.newKeySet();

    AutoApplyService(AutoApplyRepository repo, ApplicationService applications, Campaign campaign, CompanyFiles companies, Sendings sendings, CompanyContacts contacts,
                     JobRepository jobs, PathService paths, CvService cvs, ProfileService profiles, AccountClient account, Rls rls, JsonMapper json,
                     @Value("${career.auto-apply.scheduled:true}") boolean scheduled) {
        this.repo = repo;
        this.applications = applications;
        this.campaign = campaign;
        this.companies = companies;
        this.sendings = sendings;
        this.contacts = contacts;
        this.jobs = jobs;
        this.paths = paths;
        this.cvs = cvs;
        this.profiles = profiles;
        this.account = account;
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

    // ---------------------------------------------------------------- the choices

    View view(UUID userId) {
        Row row = repo.find(userId).orElse(null);
        Settings s = settings(row);
        AccountClient.GmailStatus gmail = account.gmailStatus(userId);
        boolean running = row != null && row.runningSince() != null && row.runningSince().isAfter(OffsetDateTime.now().minusMinutes(30));
        String city = profiles.doc(userId).path("city").asString("").strip();
        Map<String, Integer> count = repo.byStatus(userId);
        List<PathService.Wanted> chosen = paths.wanted(userId);
        return new View(s, row == null || row.pdfName() == null ? null : new PdfInfo(row.pdfName(), row.pdfSize(), row.pdfAt()),
                gmail, missing(userId, s, row, gmail, chosen), running, row == null ? null : row.lastRunAt(),
                row == null ? null : row.lastResult(), row == null ? null : nextRun(row, ZonedDateTime.now(TUNIS)),
                count.getOrDefault("review", 0) + count.getOrDefault("failed", 0), count.getOrDefault("planned", 0),
                new Suggested(words(applications.targets(userId), MAX_KEYWORDS), city.isEmpty() ? List.of() : List.of(city)), chosen,
                campaign.nextOffers());
    }

    View save(UUID userId, Settings w) {
        Settings s = new Settings(w.enabled(), w.mode(), w.perDay(), w.hour(), w.zone(), w.withoutEmail(), words(w.keywords(), MAX_KEYWORDS),
                words(w.cities(), MAX_CITIES), w.contracts().stream().filter(CONTRACTS::contains).distinct().sorted().toList(), w.lang(),
                words(w.excluded(), MAX_CITIES), w.modes().stream().filter(MODES::contains).distinct().sorted().toList(), w.hours(), w.fromHour(),
                w.toHour(), w.days().stream().filter(d -> d >= 1 && d <= 7).distinct().sorted().toList(), w.timezone(), w.perCompany(), w.cvMode(),
                w.report(), w.spontaneous());
        if (s.toHour() - s.fromHour() < 2) {
            throw ApiException.badRequest("bad_window", "Choisissez au moins deux heures entre le début et la fin des envois.");
        }
        if (s.days().isEmpty()) {
            throw ApiException.badRequest("no_day", "Choisissez au moins un jour d’envoi.");
        }
        if (!ZoneId.getAvailableZoneIds().contains(s.timezone())) {
            throw ApiException.badRequest("bad_timezone", "Ce fuseau horaire n’existe pas.");
        }
        Row before = repo.find(userId).orElse(null);
        if (s.enabled()) {
            requireReady(missing(userId, s, before, account.gmailStatus(userId), paths.wanted(userId)));
        }
        repo.save(userId, s);
        if (!s.auto() || !s.enabled()) {
            // What « Envoi automatique » had planned by itself waits for a yes; what the person approved still leaves
            repo.holdUnapproved(userId);
        }
        if (before != null && !Sendings.window(before.settings()).equals(Sendings.window(s))) {
            // New hours or a new daily number: each planned mail gets a moment that respects them, in the same order
            repo.planned(userId).forEach(i -> sendings.plan(i, s, false));
        }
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

    private static Settings settings(Row row) {
        return row == null ? Settings.DEFAULT : row.settings();
    }

    private Settings settings(UUID userId) {
        return settings(repo.find(userId).orElse(null));
    }

    private List<String> missing(UUID userId, Settings s, Row row, AccountClient.GmailStatus gmail, List<PathService.Wanted> chosen) {
        List<String> out = new ArrayList<>();
        if (!gmail.working()) {
            out.add("gmail");
        }
        if (cvs.find(userId).isEmpty()) {
            out.add("cv");
        }
        if (s.ownFile() && (row == null || row.pdfName() == null)) {
            out.add("cv_pdf");
        }
        if (s.keywords().isEmpty() && chosen.isEmpty()) {
            out.add("keywords");
        }
        return out;
    }

    private static void requireReady(List<String> missing) {
        if (!missing.isEmpty()) {
            Map<String, String> names = Map.of("gmail", "connectez votre Gmail", "cv", "créez votre CV dans Profil et CV",
                    "cv_pdf", "ajoutez votre CV en PDF", "keywords", "choisissez au moins un métier");
            throw ApiException.conflict("auto_apply_not_ready", "Avant de commencer : "
                    + missing.stream().map(names::get).collect(Collectors.joining(", ")) + ".");
        }
    }

    /** Today when the hour has not come or the search is about to start, else tomorrow. */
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
        List<Item> all = repo.items(userId, 200);
        // Those measured with older rules: checked and measured again once (no AI), so that each shows today's
        boolean scored = false;
        for (Item i : all) {
            if (Set.of("review", "planned", "failed").contains(i.status()) && i.applicationId() != null && (i.fit() == null || i.fit().path("quality").path("v").asInt(0) != Quality.VERSION)) {
                try {
                    // The rules changed: the words to check are read again with them (no AI), then the score
                    String body = "mail".equals(i.channel()) ? i.body() : null;
                    repo.checked(i.id(), applications.check(userId, i.applicationId(), body == null ? "" : body, i.letter()));
                    repo.quality(i.id(), campaign.score(userId, own(i.id())).json(json));
                    scored = true;
                } catch (RuntimeException e) {
                    log.warn("One application not scored: {}", e.toString());
                }
            }
        }
        return scored ? repo.items(userId, 200) : all;
    }

    private Item own(UUID id) {
        return repo.item(id).orElseThrow(ApiException::notFound);
    }

    /** The person's words in the mail and the letter; what they state and the CV does not show is marked again. */
    Item edit(UUID userId, UUID id, Edit e) {
        Item i = own(id);
        if ("site".equals(i.channel())) {
            // Without an address there is only the letter, which lives with the application
            if (e.letter() != null && !e.letter().isBlank() && i.applicationId() != null) {
                applications.saveLetter(userId, i.applicationId(), e.letter());
            }
            return own(id);
        }
        requireMail(i);
        String to = e.to() == null || e.to().isBlank() ? i.to() : e.to().strip().toLowerCase(Locale.ROOT);
        if (!CompanyContacts.usable(to)) {
            throw ApiException.badRequest("bad_address", "Cette adresse e-mail n’est pas valide.");
        }
        String subject = e.subject() == null || e.subject().isBlank() ? i.subject() : line(e.subject(), 200);
        String body = e.body() == null || e.body().isBlank() ? i.body() : text(e.body(), 8000);
        String letter = e.letter() == null ? i.letter() : e.letter().isBlank() ? null : text(e.letter(), 6000);
        boolean same = body.equals(i.body()) && Objects.equals(letter, i.letter());
        List<String> check = same || i.applicationId() == null ? i.checkWords() : applications.check(userId, i.applicationId(), body, letter);
        JsonNode contact = to.equals(i.to()) ? i.contact() : json.createObjectNode().put("source", "person").put("status", "person");
        if (letter != null && !letter.equals(i.letter()) && i.applicationId() != null) {
            applications.saveLetter(userId, i.applicationId(), letter);
        }
        if (!repo.write(id, to, subject, body, letter, check, contact)) {
            throw decided();
        }
        return own(id);
    }

    /** The letter was changed in « Candidatures »: its queued mail carries the same letter, measured again, and waits for a new yes. */
    void letterChanged(UUID userId, UUID applicationId, String letter) {
        Item i = repo.ofApplication(applicationId).orElse(null);
        if (i == null || !userId.equals(i.userId()) || !Set.of("review", "failed", "planned").contains(i.status()) || Objects.equals(i.letter(), letter)) {
            return;
        }
        List<String> check = applications.check(userId, applicationId, "mail".equals(i.channel()) ? i.body() : "", letter);
        if (repo.newLetter(applicationId, letter, check)) {
            repo.quality(i.id(), campaign.score(userId, own(i.id())).json(json));
        }
    }

    /** « Approuver »: the mail is planned in the person's hours, not sent at once. */
    Item approve(UUID userId, UUID id, Edit e) {
        requireMail(own(id));
        Settings s = settings(userId);
        requireFile(userId, s);
        requireGmail(userId);
        Item i = Edit.NONE.equals(e) ? own(id) : edit(userId, id, e);
        requireAddress(i);
        if (!sendings.plan(i, s, true)) {
            throw decided();
        }
        return own(id);
    }

    /** « Approuver la sélection »: each gets its own moment; those already decided are passed over. */
    List<Item> approve(UUID userId, List<UUID> ids) {
        List<Item> mine = ids.stream().distinct().map(this::own).toList();
        Settings s = settings(userId);
        requireFile(userId, s);
        requireGmail(userId);
        List<Item> out = new ArrayList<>();
        for (Item i : mine) {
            if ("mail".equals(i.channel()) && Set.of("review", "failed").contains(i.status()) && !i.toAnotherAddress() && sendings.plan(i, s, true)) {
                out.add(own(i.id()));
            }
        }
        return out;
    }

    private void requireFile(UUID userId, Settings s) {
        if (s.ownFile() && repo.pdf(userId).isEmpty()) {
            throw ApiException.conflict("cv_pdf_missing", "Ajoutez d’abord votre CV en PDF, ou choisissez le CV adapté à chaque offre.");
        }
    }

    private void requireGmail(UUID userId) {
        AccountClient.GmailStatus gmail = account.gmailStatus(userId);
        if (gmail.available() && !gmail.working()) {
            throw ApiException.conflict("gmail_not_connected", "Connectez d’abord votre Gmail.");
        }
    }

    /** « Reprendre »: the mail leaves the plan and waits again. */
    Item hold(UUID id) {
        own(id);
        if (!repo.hold(id)) {
            throw decided();
        }
        return own(id);
    }

    /** « Envoyer maintenant »: the mail as the person left it, from their Gmail, with their CV and the letter. */
    Item send(UUID userId, UUID id, Edit e) {
        requireMail(own(id));
        requireFile(userId, settings(userId));
        Item i = Edit.NONE.equals(e) ? own(id) : edit(userId, id, e);
        requireAddress(i);
        try {
            sendings.now(i);
        } catch (ApiException refusal) {
            if (GMAIL_FULL.contains(refusal.code())) {
                repo.notSent(id, "review", refusal.code());
            }
            throw refusal;
        }
        return own(id);
    }

    /** « J’ai postulé », for an offer answered on its site. */
    Item applied(UUID userId, UUID id) {
        Item item = own(id);
        if (!repo.appliedOnSite(id)) {
            throw ApiException.conflict("already_decided", "Cette candidature est déjà notée.");
        }
        moveTo(userId, item.applicationId(), "sent");
        return own(id);
    }

    /** « Passer »: the offer is not proposed again, its application goes to « Abandonnée ». */
    Item skip(UUID userId, UUID id) {
        Item item = own(id);
        if (!repo.skip(id)) {
            throw decided();
        }
        moveTo(userId, item.applicationId(), "dropped");
        return own(id);
    }

    /**
     * « Remettre en attente »: the application waits again for the person's yes. Its address is kept only if it is still one to
     * write to: a general mailbox that only a web search gave goes, the offer's own « Postuler » is used instead.
     */
    Item restore(UUID userId, UUID id) {
        Item item = own(id);
        boolean keep = "mail".equals(item.channel()) && item.to() != null && !onlyAGuess(item);
        if (!repo.restore(id, keep)) {
            throw ApiException.conflict("not_skipped", "Cette candidature n’est pas écartée.");
        }
        moveTo(userId, item.applicationId(), "to_send");
        return own(id);
    }

    private boolean onlyAGuess(Item item) {
        try {
            return contacts.of(item.company()).contacts().stream().anyMatch(c -> c.email().equalsIgnoreCase(item.to()) && "general".equals(c.kind())
                    && "to_check".equals(c.status()) && !"person".equals(c.source()));
        } catch (RuntimeException e) {
            log.info("Contacts not read on restore: {}", e.toString());
            return false;
        }
    }

    /** « Le mail est revenu »: the application waits for another address, and this one is no longer used for this person. */
    Item bounced(UUID userId, UUID id) {
        Item item = own(id);
        if (!repo.bounced(id)) {
            throw ApiException.conflict("not_sent", "Ce mail n’est pas encore parti.");
        }
        if (!item.companyKey().isEmpty() && rls.asSystem(() -> repo.toldRefused(item.to())) >= 2) {
            contacts.refused(item.companyKey(), item.company(), item.to(), item.url());
        }
        moveTo(userId, item.applicationId(), "to_send");
        return own(id);
    }

    /** « Refaire avec mes réponses »: the CV, the letter and the mail say what the person has added since. */
    Item remake(UUID userId, UUID id) {
        Item i = own(id);
        if (!Set.of("review", "failed", "planned").contains(i.status()) || i.applicationId() == null) {
            throw decided();
        }
        return campaign.remake(userId, settings(userId), i);
    }

    /** « Retravailler avec l’IA »: the person's request makes this application again; it then waits for their yes. */
    Item talk(UUID userId, UUID id, String text, String parts) {
        Item i = own(id);
        if (!Set.of("review", "failed", "planned").contains(i.status()) || i.applicationId() == null) {
            throw decided();
        }
        String said = text == null ? "" : text.strip();
        if (said.isEmpty()) {
            throw ApiException.badRequest("empty_message", "Écrivez ce que vous voulez changer.");
        }
        return campaign.talk(userId, settings(userId), i, said, parts);
    }

    /**
     * « C’est vrai pour moi »: a word the check marked (« revues de code ») is a fact of the person. It joins the skills of their
     * profile, so that no application marks it again, and this one is measured again.
     */
    Item confirm(UUID userId, UUID id, String word) {
        Item i = own(id);
        if (!Set.of("review", "failed", "planned").contains(i.status()) || i.applicationId() == null) {
            throw decided();
        }
        String fact = word == null ? "" : word.replaceAll("\\s*\\(.*\\)\\s*$", "").strip();
        if (fact.isEmpty() || fact.length() > 40 || i.checkWords().stream().noneMatch(w -> w.equals(word))) {
            throw ApiException.badRequest("unknown_word", "Ce mot n’est pas dans la liste à vérifier.");
        }
        ObjectNode proposal = json.createObjectNode();
        proposal.putArray("skills").addObject().put("name", fact).put("group", "").put("evidence", "Confirmé par vous sur une candidature");
        profiles.add(userId, proposal, "confirmed");
        String body = "mail".equals(i.channel()) ? i.body() : null;
        repo.checked(id, applications.check(userId, i.applicationId(), body == null ? "" : body, i.letter()));
        repo.quality(id, campaign.score(userId, own(id)).json(json));
        return own(id);
    }

    /** « Améliorer jusqu’à 90 % »: the CV and the letter are made again until both reach the score, the best version stays. */
    Item polish(UUID userId, UUID id) {
        Item i = own(id);
        if (!Set.of("review", "failed", "planned").contains(i.status()) || i.applicationId() == null) {
            throw decided();
        }
        return campaign.polish(userId, settings(userId), i, Campaign.POLISH_ROUNDS + 1);
    }

    /** An address the person found themself (a search on Google, a card…): checked by its form, and never one that came back. */
    static String address(AutoApplyRepository repo, UUID userId, String email) {
        if (email == null || email.isBlank()) {
            return null;
        }
        String to = email.strip().toLowerCase(Locale.ROOT);
        if (!CompanyContacts.usable(to)) {
            throw ApiException.badRequest("bad_address", "Cette adresse e-mail n’est pas valide.");
        }
        if (repo.refusedFor(userId).contains(to)) {
            throw ApiException.badRequest("bounced_address", "Un mail à cette adresse est déjà revenu. Écrivez une autre adresse.");
        }
        return to;
    }

    /** « J’ai trouvé une adresse »: the offer that waited without one becomes a mail. */
    Item addressed(UUID userId, UUID id, String email) {
        Item i = own(id);
        String to = address(repo, userId, email);
        if (to == null) {
            throw ApiException.badRequest("bad_address", "Écrivez l’adresse e-mail.");
        }
        if (!"site".equals(i.channel()) || !Set.of("review", "failed").contains(i.status()) || i.applicationId() == null) {
            throw decided();
        }
        return campaign.addressed(userId, settings(userId), i, to);
    }

    /** « Préparer quand même »: one offer the person picks, from « Écartées » or from the search. */
    Item prepare(UUID userId, UUID jobId, String email) {
        String to = address(repo, userId, email);
        JobRepository.Job job = jobs.find(jobId).orElseThrow(ApiException::notFound);
        if (cvs.find(userId).isEmpty()) {
            throw ApiException.conflict("no_cv", "Créez d’abord votre CV dans Profil et CV : le CV d’une offre et la lettre en sont tirés.");
        }
        if (repo.jobsOf(userId).contains(jobId) || applications.appliedJobs(userId).containsKey(jobId)) {
            throw prepared();
        }
        try {
            return campaign.prepareOne(userId, settings(userId), job, to);
        } catch (DuplicateKeyException e) {
            throw prepared();
        }
    }

    /**
     * « Envoyer avec mon Gmail » on an application of « Candidatures »: it joins the queue with its CV and letter, and waits
     * for the person's yes in « À relire ». Without a public address, it waits as a recommendation (the offer's own site).
     */
    Item queue(UUID userId, UUID applicationId, String email) {
        String to = address(repo, userId, email);
        ApplicationRepository.Row a = applications.rowOf(userId, applicationId);
        if (!"to_send".equals(a.stage())) {
            throw ApiException.conflict("already_sent", "Cette candidature n’est plus « à envoyer » : elle est déjà partie.");
        }
        Item had = repo.ofApplication(applicationId).orElse(null);
        if (had != null) {
            throw "skipped".equals(had.status())
                    ? ApiException.conflict("auto_apply_skipped", "Vous l’aviez passée : remettez-la en attente dans Candidatures automatiques › Passées par vous.")
                    : ApiException.conflict("auto_apply_queued", "Elle est déjà dans la file d’envoi.");
        }
        if (cvs.find(userId).isEmpty()) {
            throw ApiException.conflict("no_cv", "Créez d’abord votre CV dans Profil et CV : le CV d’une offre et la lettre en sont tirés.");
        }
        if (a.jobId() != null && repo.jobsOf(userId).contains(a.jobId())) {
            throw prepared();
        }
        try {
            return campaign.queue(userId, settings(userId), a, to);
        } catch (DuplicateKeyException e) {
            throw prepared();
        }
    }

    Pdf cvOf(UUID id) {
        return sendings.filesOf(own(id)).cv();
    }

    Pdf letterOf(UUID id) {
        Pdf letter = sendings.filesOf(own(id)).letter();
        if (letter == null) {
            throw ApiException.notFound();
        }
        return letter;
    }

    private static void requireMail(Item i) {
        if (!"mail".equals(i.channel())) {
            throw ApiException.conflict("not_a_mail", "Cette offre ne donne pas d’adresse : postulez sur son site.");
        }
        if (!Set.of("review", "failed", "planned").contains(i.status())) {
            throw decided();
        }
    }

    private static void requireAddress(Item i) {
        if (i.toAnotherAddress()) {
            throw ApiException.badRequest("bounced_address", "Un mail à cette adresse est déjà revenu. Écrivez une autre adresse.");
        }
    }

    private static ApiException decided() {
        return ApiException.conflict("already_decided", "Cette candidature est déjà partie ou écartée.");
    }

    private static ApiException prepared() {
        return ApiException.conflict("already_prepared", "Vous avez déjà une candidature pour cette offre.");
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

    // ---------------------------------------------------------------- history and overview

    List<Run> runs(UUID userId) {
        return repo.runs(userId, 20);
    }

    List<Left> left(UUID userId) {
        return repo.left(userId, 150);
    }

    Overview overview(UUID userId) {
        repo.endStuckSendings(userId);
        Map<String, Integer> n = repo.byStatus(userId);
        int[] judged = repo.judged(userId);
        int[] answers = repo.answers(userId);
        Next next = repo.planned(userId).stream().findFirst().map(i -> new Next(i.title(), i.company(), i.sendAt())).orElse(null);
        return new Overview(n.values().stream().mapToInt(Integer::intValue).sum(), n.getOrDefault("review", 0), n.getOrDefault("planned", 0),
                n.getOrDefault("sent", 0), n.getOrDefault("failed", 0), n.getOrDefault("skipped", 0), answers[0], answers[1], judged[0], judged[1], next,
                repo.companies(userId, 60), repo.sentByDay(userId, DAYS_SHOWN));
    }

    // ---------------------------------------------------------------- searches

    /** Every replica asks; the table says who takes each person's search. */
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
                            run(userId, rls.asSystem(() -> repo.startRun(userId, false)));
                        }
                    } catch (RuntimeException e) {
                        log.warn("An automatic search did not start ({})", e.getClass().getSimpleName());
                    } finally {
                        queued.remove(userId);
                    }
                });
            }
        }
    }

    /** « Lancer maintenant »: the day's search, at once. The answer comes back before its end. */
    View runNow(UUID userId) {
        Row row = repo.find(userId).orElse(null);
        requireReady(missing(userId, settings(row), row, account.gmailStatus(userId), paths.wanted(userId)));
        if (row == null) {
            repo.save(userId, Settings.DEFAULT);
        }
        if (!repo.take(userId, false, LocalDate.now(TUNIS))) {
            throw ApiException.conflict("auto_apply_running", "La recherche est déjà en cours.");
        }
        UUID runId = repo.startRun(userId, true);
        runner.execute(() -> run(userId, runId));
        return view(userId);
    }

    private void run(UUID userId, UUID runId) {
        ObjectNode result = json.createObjectNode();
        try {
            search(userId, runId, result);
        } catch (ApiException e) {
            log.warn("Automatic applications stopped: {} {}", e.status(), e.code());
            Campaign.stopped(result, e.code());
        } catch (RuntimeException e) {
            log.warn("Automatic applications failed", e);
            Campaign.stopped(result, "error");
        }
        result.put("at", OffsetDateTime.now(TUNIS).toString());
        rls.asSystem(() -> {
            boolean again = SHORT_FAILURES.contains(result.path("reason").asString(""))
                    && ZonedDateTime.now(TUNIS).getHour() < repo.find(userId).map(r -> r.settings().hour()).orElse(0) + RETRY_HOURS;
            repo.finish(userId, runId, result, again);
        });
        sendings.tell(userId, "auto_apply_review", result.path("review").asInt(0) + result.path("site").asInt(0), null);
    }

    private void search(UUID userId, UUID runId, ObjectNode result) {
        Row row = rls.asSystem(() -> repo.find(userId)).orElseThrow(ApiException::notFound);
        Settings s = row.settings();
        List<String> missing = rls.asSystem(() -> missing(userId, s, row, account.gmailStatus(userId), paths.wanted(userId)));
        if (!missing.isEmpty()) {
            Campaign.stopped(result, "gmail".equals(missing.getFirst()) ? "gmail_not_connected" : missing.getFirst());
            return;
        }
        OffsetDateTime midnight = LocalDate.now(TUNIS).atStartOfDay(TUNIS).toOffsetDateTime();
        int room = s.perDay() - rls.asSystem(() -> repo.countSince(userId, midnight));
        if (room <= 0) {
            Campaign.stopped(result, "day_full");
            return;
        }
        // A pile nobody reads: preparing more would spend the AI for nothing
        if (!s.auto() && rls.asSystem(() -> repo.byStatus(userId)).getOrDefault("review", 0) >= Math.max(6, s.perDay() * 3)) {
            Campaign.stopped(result, "waiting_full");
            return;
        }
        campaign.run(userId, runId, s, room, result, runner::isShutdown);
        spontaneous(userId, runId, s, midnight, result);
    }

    /**
     * After the published offers, what is left of the day's number goes to spontaneous applications (the user, 2026-12-16: « even
     * when there are no offers, a spontaneous application can be effective »): first the companies whose offer asked for more years
     * than the person has, then, if they want it, the companies whose work fits theirs. Each waits for the person, whatever the mode.
     * An AI that does not answer stops the search, so the page says so and a scheduled search is tried again.
     */
    private void spontaneous(UUID userId, UUID runId, Settings s, OffsetDateTime midnight, ObjectNode result) {
        List<String> senior = result.path("tooSenior").valueStream().map(x -> x.asString("")).filter(x -> !x.isBlank()).toList();
        boolean instead = !senior.isEmpty();
        boolean daily = s.spontaneous();
        int made = 0;
        while ((instead || daily) && made < SPONTANEOUS_PER_RUN && "done".equals(result.path("status").asString("")) && !runner.isShutdown()
                && rls.asSystem(() -> repo.countSince(userId, midnight)) < s.perDay()) {
            Item item = null;
            try {
                if (instead) {
                    item = companies.instead(userId, runId, senior);
                    instead = item != null;
                }
                if (item == null && daily) {
                    item = companies.daily(userId, runId);
                    daily = item != null;
                }
            } catch (RuntimeException e) {
                String code = e instanceof ApiException refusal ? refusal.code() : e.toString();
                log.warn("No more spontaneous applications in this search: {}", code);
                if (Campaign.STOPS.contains(code)) {
                    Campaign.stopped(result, code);
                }
                break;
            }
            if (item != null) {
                made++;
                result.put("review", result.path("review").asInt(0) + 1).put("spontaneous", made);
            }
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

    static String line(String text, int max) {
        return OfferCv.cut((text == null ? "" : text).replaceAll("[\\p{Cntrl}\\s]+", " ").strip(), max).stripTrailing();
    }

    private static String text(String typed, int max) {
        return OfferCv.cut(typed.replace("\r\n", "\n").strip(), max);
    }
}
