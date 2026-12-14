package tn.nextrole.career.apply;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tn.nextrole.career.apply.AutoApplyRepository.Item;
import tn.nextrole.career.apply.AutoApplyRepository.Pdf;
import tn.nextrole.career.apply.AutoApplyRepository.Row;
import tn.nextrole.career.apply.AutoApplyRepository.Settings;
import tn.nextrole.career.clients.AccountClient;
import tn.nextrole.career.cv.CvTree;
import tn.nextrole.career.pdf.CvPdf;
import tn.nextrole.career.pdf.LetterPdf;
import tn.nextrole.career.search.CompanyContacts;
import tn.nextrole.career.search.JobRepository;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.Outbox;
import tn.nextrole.platform.web.ApiException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What leaves, when, and with which files. An approved mail gets a moment ({@link SendPlan}); when it comes, the CV and the
 * letter are made as PDFs and the mail leaves from the person's own Gmail. What really left is kept with the application, and
 * once the day's sendings are over the person gets their report.
 */
@Component
class Sendings {

    /** The CV and the letter of one application, as they leave; letter: null when none goes with the mail. */
    record Files(Pdf cv, Pdf letter, ObjectNode kept) {
    }

    private static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");
    /** A mail this late (the service was down) gets a new moment: ten mails never leave at the same minute. */
    private static final int LATE_MINUTES = 20;
    /** The report comes when nothing has left for this long and nothing more is planned that day. */
    private static final int QUIET_MINUTES = 45;
    private static final int REPORT_ROWS = 30;
    /** Gmail's day is full: the mail leaves another day, the person has nothing to do. */
    private static final Set<String> ANOTHER_DAY = Set.of("gmail_daily_limit", "gmail_google_limit");
    private static final Logger log = LoggerFactory.getLogger(Sendings.class);

    private final AutoApplyRepository repo;
    private final ApplicationService applications;
    private final CompanyContacts contacts;
    private final JobRepository jobs;
    private final AccountClient account;
    private final Outbox outbox;
    private final Rls rls;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final boolean scheduled;

    Sendings(AutoApplyRepository repo, ApplicationService applications, CompanyContacts contacts, JobRepository jobs, AccountClient account, Outbox outbox,
             Rls rls, TransactionTemplate tx, JsonMapper json, @Value("${career.auto-apply.scheduled:true}") boolean scheduled) {
        this.repo = repo;
        this.applications = applications;
        this.contacts = contacts;
        this.jobs = jobs;
        this.account = account;
        this.outbox = outbox;
        this.rls = rls;
        this.tx = tx;
        this.json = json;
        this.scheduled = scheduled;
    }

    // ---------------------------------------------------------------- when

    static SendPlan.Window window(Settings s) {
        ZoneId zone;
        try {
            zone = ZoneId.of(s.timezone());
        } catch (DateTimeException e) {
            zone = TUNIS;
        }
        return new SendPlan.Window(zone, s.days(), s.fromHour(), s.toHour(), s.perDay());
    }

    /** Gives a mail its moment. byPerson: their yes to this very mail. False when it already left or was set aside. */
    boolean plan(Item i, Settings s, boolean byPerson) {
        OffsetDateTime at = moment(i, s, ZonedDateTime.now());
        return rls.asSystem(() -> repo.plan(i.id(), at, byPerson));
    }

    private OffsetDateTime moment(Item i, Settings s, ZonedDateTime from) {
        boolean tunisia = tunisia(i);
        SendPlan.Hours hours = tunisia ? SendPlan.hours(contacts.hours(i.companyKey())) : null;
        // The mail itself, when it is moved, must not keep its own place
        List<SendPlan.Taken> taken = rls.asSystem(() -> repo.taken(i.userId(), i.id(), 3));
        return SendPlan.next(from, window(s), hours, i.companyKey(), tunisia, taken, ThreadLocalRandom.current()).toOffsetDateTime();
    }

    /** Tunisia's holidays count for its companies; an offer that is gone is taken for one of them. */
    private boolean tunisia(Item i) {
        return i.jobId() == null || jobs.find(i.jobId()).map(j -> "tunisia".equals(j.zone())).orElse(true);
    }

    // ---------------------------------------------------------------- leaving

    /** Every replica asks; the table says who takes each mail. */
    @Scheduled(initialDelayString = "${career.auto-apply.first-sending:PT1M}", fixedDelayString = "${career.auto-apply.sending-every:PT2M}")
    void leaveDue() {
        if (!scheduled) {
            return;
        }
        for (Item i : rls.asSystem(() -> repo.dueMails(30))) {
            try {
                leave(i, ZonedDateTime.now());
            } catch (RuntimeException e) {
                log.warn("A planned application did not leave ({})", e instanceof ApiException refusal ? refusal.code() : e.toString());
            }
        }
    }

    void leave(Item i, ZonedDateTime now) {
        Settings s = settings(i.userId());
        boolean late = Duration.between(i.sendAt().toInstant(), now.toInstant()).toMinutes() > LATE_MINUTES;
        if (late || !SendPlan.open(now, window(s), tunisia(i))) {
            OffsetDateTime at = moment(i, s, now);
            rls.asSystem(() -> repo.plan(i.id(), at, false));
            return;
        }
        if (rls.asSystem(() -> repo.takeForSending(i.id(), true))) {
            try {
                deliver(i, s);
            } catch (ApiException e) {
                if (ANOTHER_DAY.contains(e.code())) {
                    OffsetDateTime at = moment(i, s, now.withZoneSameInstant(window(s).zone()).toLocalDate().plusDays(1).atStartOfDay(window(s).zone()));
                    rls.asSystem(() -> repo.later(i.id(), at));
                } else if (!e.code().startsWith("gmail_reconnect") && !"gmail_unavailable".equals(e.code())) {
                    // Account already says that Gmail must be reconnected; the report says what may not have left
                    tell(i.userId(), "auto_apply_review", 1, null);
                }
            }
        }
    }

    /** « Envoyer maintenant »: the person's click, whatever the hour. */
    void now(Item i) {
        if (!repo.takeForSending(i.id(), false)) {
            throw ApiException.conflict("already_decided", "Cette candidature est déjà partie ou écartée.");
        }
        deliver(repo.item(i.id()).orElseThrow(), settings(i.userId()));
    }

    private void deliver(Item i, Settings s) {
        Files files;
        String messageId;
        try {
            files = files(i, s);
            List<AccountClient.Attachment> attached = new ArrayList<>();
            attached.add(new AccountClient.Attachment(files.cv().name(), Base64.getEncoder().encodeToString(files.cv().bytes())));
            if (files.letter() != null) {
                attached.add(new AccountClient.Attachment(files.letter().name(), Base64.getEncoder().encodeToString(files.letter().bytes())));
            }
            messageId = account.gmailSend(new AccountClient.Mail(i.userId(), "application", i.to(), i.subject(), i.body(), attached));
        } catch (ApiException e) {
            if (!ANOTHER_DAY.contains(e.code())) {
                // Gmail silent: the mail may have left all the same, so it is never sent again by itself.
                rls.asSystem(() -> repo.notSent(i.id(), "gmail_unavailable".equals(e.code()) ? "failed" : "review", e.code()));
            }
            throw e;
        } catch (RuntimeException e) {
            log.warn("The files of an application were not made", e);
            rls.asSystem(() -> repo.notSent(i.id(), "review", "files"));
            throw ApiException.unavailable("files", "Le CV ou la lettre n’a pas pu être préparé. Rien n’est parti.");
        }
        rls.asSystem(() -> repo.sent(i.id(), messageId, files.kept()));
        if (i.applicationId() != null) {
            try {
                rls.asSystem(() -> applications.sentByMail(i.userId(), i.applicationId(), i.to()));
            } catch (ApiException e) {
                log.info("The application of a sent mail is no longer there: {}", e.code());
            }
        }
    }

    private Settings settings(UUID userId) {
        return rls.asSystem(() -> repo.find(userId)).map(Row::settings).orElse(Settings.DEFAULT);
    }

    // ---------------------------------------------------------------- the files

    /** The CV and the letter of a mail that has not left yet, made now. */
    Files files(Item i, Settings s) {
        ApplicationService.Papers p = rls.asSystem(() -> applications.papers(i.userId(), i.applicationId()));
        String name = CvTree.pick(p.cv().path("header").get("name"), p.lang()).strip();
        boolean en = "en".equals(p.lang());
        ObjectNode kept = json.createObjectNode();
        Pdf cv;
        ObjectNode about = kept.putObject("cv").put("lang", p.lang());
        if (s.ownFile()) {
            cv = rls.asSystem(() -> repo.pdf(i.userId())).orElseThrow(() -> ApiException.conflict("cv_pdf_missing",
                    "Ajoutez d’abord votre CV en PDF, ou choisissez le CV adapté à chaque offre."));
            about.put("mode", "file");
        } else {
            cv = new Pdf(AutoApplyController.fileName("CV - " + name), CvPdf.of(p.cv(), p.lang()).bytes());
            about.put("mode", p.tailored() ? "tailored" : "main").put("version", p.version()).set("tree", p.cv());
        }
        about.put("name", cv.name());
        Pdf letter = null;
        if (i.letter() != null && !i.letter().isBlank()) {
            LocalDate day = LocalDate.now(TUNIS);
            letter = new Pdf(AutoApplyController.fileName((en ? "Cover letter - " : "Lettre - ") + name),
                    LetterPdf.of(p.cv(), p.lang(), i.title(), i.company(), i.letter(), day));
            kept.putObject("letter").put("name", letter.name()).put("text", i.letter()).put("day", day.toString());
        }
        return new Files(cv, letter, kept);
    }

    /** What one application sent, or would send now. */
    Files filesOf(Item i) {
        JsonNode sent = "sent".equals(i.status()) ? repo.sentFiles(i.id()).orElse(null) : null;
        if (sent == null || !sent.path("cv").has("tree")) {
            return files(i, settings(i.userId()));
        }
        JsonNode tree = sent.path("cv").path("tree");
        String lang = sent.path("cv").path("lang").asString("fr");
        JsonNode l = sent.path("letter");
        Pdf letter = l.path("text").asString("").isBlank() ? null : new Pdf(l.path("name").asString("Lettre.pdf"),
                LetterPdf.of(tree, lang, i.title(), i.company(), l.path("text").asString(), LocalDate.parse(l.path("day").asString())));
        return new Files(new Pdf(sent.path("cv").path("name").asString("CV.pdf"), CvPdf.of(tree, lang).bytes()), letter, null);
    }

    // ---------------------------------------------------------------- the report

    @Scheduled(initialDelayString = "${career.auto-apply.first-report:PT4M}", fixedDelayString = "${career.auto-apply.report-every:PT10M}")
    void reports() {
        if (!scheduled) {
            return;
        }
        for (UUID userId : rls.asSystem(() -> repo.toReport(QUIET_MINUTES))) {
            try {
                rls.asSystem(() -> tx.executeWithoutResult(x -> report(userId)));
            } catch (RuntimeException e) {
                log.warn("A report of applications was not made: {}", e.toString());
            }
        }
    }

    /** What left since the last report, what failed, and what still waits. */
    private void report(UUID userId) {
        List<Item> done = repo.takeForReport(userId);
        if (done.isEmpty()) {
            return;
        }
        int sent = (int) done.stream().filter(i -> "sent".equals(i.status())).count();
        List<Map<String, Object>> rows = new ArrayList<>();
        if (settings(userId).report()) {
            done.stream().limit(REPORT_ROWS).forEach(i -> rows.add(reportRow(i)));
            repo.items(userId, 60).stream().filter(i -> "review".equals(i.status()) || "planned".equals(i.status()))
                    .limit(Math.max(0, REPORT_ROWS - rows.size())).forEach(i -> rows.add(reportRow(i)));
        }
        tell(userId, sent > 0 ? "auto_apply_sent" : "auto_apply_review", sent > 0 ? sent : done.size(), rows);
    }

    private Map<String, Object> reportRow(Item i) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("title", i.title());
        row.put("company", i.company());
        row.put("status", "site".equals(i.channel()) && "sent".equals(i.status()) ? "site" : i.status());
        OffsetDateTime at = "planned".equals(i.status()) ? i.sendAt() : i.sentAt();
        row.put("at", at == null ? null : at.toString());
        row.put("to", i.to());
        row.put("url", i.url());
        JsonNode files = "sent".equals(i.status()) ? repo.sentFiles(i.id()).orElse(null) : null;
        row.put("cv", files == null ? null : files.path("cv").path("mode").asString(null));
        row.put("version", files == null || !files.path("cv").hasNonNull("version") ? null : files.path("cv").path("version").asInt());
        row.put("letter", files != null ? files.has("letter") : i.letter() != null);
        return row;
    }

    /** rows: the details for the e-mail, or nothing. */
    void tell(UUID userId, String kind, int count, List<Map<String, Object>> rows) {
        if (count <= 0) {
            return;
        }
        Map<String, Object> event = new LinkedHashMap<>(Map.of("userId", userId, "kind", kind, "link", "/app/candidatures/auto",
                "params", Map.of("count", String.valueOf(count))));
        if (rows != null && !rows.isEmpty()) {
            event.put("applications", rows);
        }
        rls.asSystem(() -> outbox.add(Event.Types.NOTIFY, event));
    }
}
