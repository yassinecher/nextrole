package tn.nextrole.career.apply;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tn.nextrole.career.apply.AutoApplyRepository.Item;
import tn.nextrole.career.apply.AutoApplyRepository.NewItem;
import tn.nextrole.career.apply.AutoApplyRepository.Settings;
import tn.nextrole.career.cv.CvService;
import tn.nextrole.career.path.Evidence;
import tn.nextrole.career.path.PathService;
import tn.nextrole.career.search.Companies;
import tn.nextrole.career.search.CompanyContacts;
import tn.nextrole.career.search.CompanyOffers;
import tn.nextrole.career.search.CompanyReader;
import tn.nextrole.career.search.JobRepository;
import tn.nextrole.career.search.SearchService;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The file of one company as one person sees it: what it does, where it takes applications, what it publishes, and what this
 * person already sent there. From it, « Candidature spontanée »: only to a company whose work fits their CV, that publishes
 * no suitable offer, and that they have not written to for six months.
 */
@Service
class CompanyFiles {

    /** One application of this person to the company. type: offer or spontaneous. */
    record Past(UUID id, String title, String type, String stage, LocalDate sentAt, OffsetDateTime createdAt) {
    }

    /**
     * « Candidature spontanée », possible or why not.
     *
     * @param reason ok, vacancy (a suitable offer is open: answer it), contacted, no_match, no_address, no_cv, no_job
     * @param title  the job proposed, or null
     * @param titles the person's jobs, to choose another one
     * @param jobId  the open offer to answer instead
     */
    record Proposal(boolean possible, String reason, String text, String title, List<String> titles, UUID jobId) {
    }

    /**
     * @param shown       the technologies of the company that this person's CV shows
     * @param readAt      when its site was read, null: nobody has yet
     * @param lastContact the last day this person wrote to it
     */
    record CompanyFile(String slug, String name, String site, String siteSource, String status, OffsetDateTime checkedAt, String industry,
                       String about, List<String> technologies, List<String> shown, List<String> roles, OffsetDateTime readAt,
                       List<CompanyContacts.Contact> contacts, List<Past> history, LocalDate lastContact, Proposal spontaneous, int offers,
                       CompanyOffers.Result looked) {
    }

    /** Between two applications of the same person to a company that has published nothing new. */
    static final int AGAIN_DAYS = 180;
    private static final int OFFERS_DAYS = 180;
    /** The offers still shown in « Offres ». */
    private static final int OFFERS_OPEN_DAYS = 60;
    /** The daily search reads at most these many companies' sites before it keeps one. */
    private static final int TRIED = 2;
    private static final Logger log = LoggerFactory.getLogger(CompanyFiles.class);
    private static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");

    private final AutoApplyRepository repo;
    private final ApplicationService applications;
    private final ApplicationRepository applicationRows;
    private final Campaign campaign;
    private final CompanyContacts contacts;
    private final CompanyReader reader;
    private final CompanyOffers offers;
    private final JobRepository jobs;
    private final PathService paths;
    private final CvService cvs;
    private final RateLimiter limits;
    private final AsPerson person;
    private final Rls rls;
    private final JsonMapper json;

    CompanyFiles(AutoApplyRepository repo, ApplicationService applications, ApplicationRepository applicationRows, Campaign campaign,
                 CompanyContacts contacts, CompanyReader reader, CompanyOffers offers, JobRepository jobs, PathService paths, CvService cvs, RateLimiter limits,
                 AsPerson person, Rls rls, JsonMapper json) {
        this.repo = repo;
        this.applications = applications;
        this.applicationRows = applicationRows;
        this.campaign = campaign;
        this.contacts = contacts;
        this.reader = reader;
        this.offers = offers;
        this.jobs = jobs;
        this.paths = paths;
        this.cvs = cvs;
        this.limits = limits;
        this.person = person;
        this.rls = rls;
        this.json = json;
    }

    /** Everything read for one company and one person. */
    private record Read(CompanyContacts.Company company, CompanyReader.Profile profile, List<String> technologies, Evidence evidence,
                        List<PathService.Wanted> jobs, List<Past> history, Settings settings) {
    }

    // ---------------------------------------------------------------- the file

    /** What is known now, without reading any site. Nothing known of this company: not found. */
    CompanyFile file(UUID userId, String slug) {
        Read r = read(userId, name(userId, slug), false);
        if (r.company().checkedAt() == null && r.history().isEmpty() && jobs.of(Set.of(r.company().key()), OFFERS_DAYS, 1).isEmpty()) {
            throw ApiException.notFound();
        }
        return file(userId, r);
    }

    /** « Chercher cette entreprise »: its site is found and read, and the address that takes applications. Some seconds. */
    CompanyFile look(UUID userId, String name) {
        limits.check("company-look:" + userId, 12, Duration.ofHours(1));
        String typed = AutoApplyService.line(name, 120);
        if (!Companies.named(Companies.key(typed))) {
            throw ApiException.badRequest("bad_company", "Écrivez le nom d’une entreprise, par exemple « Vermeg ».");
        }
        Read r = read(userId, typed, true);
        // No offer of it on the job sites: the ones it publishes itself are looked for (the user, 2026-12-16)
        CompanyOffers.Result looked = jobs.of(Set.of(r.company().key()), OFFERS_OPEN_DAYS, 1).isEmpty() ? offers.find(r.company()) : null;
        return file(userId, looked == null || looked.added() == 0 ? r : read(userId, typed, false), looked);
    }

    CompanyFile lookAgain(UUID userId, String slug) {
        return look(userId, name(userId, slug));
    }

    /** The company's name as the offers, the search or this person's applications write it. */
    private String name(UUID userId, String slug) {
        String key = slug == null ? "" : slug.replace('-', ' ').strip();
        if (!Companies.named(key) || key.length() > 160) {
            throw ApiException.notFound();
        }
        CompanyContacts.Company known = contacts.of(key);
        if (known.checkedAt() != null && !known.name().isBlank()) {
            return known.name();
        }
        return jobs.of(Set.of(key), 400, 1).stream().map(JobRepository.Job::company).findFirst()
                .orElseGet(() -> applicationRows.list(userId).stream().map(ApplicationRepository.Row::company)
                        .filter(c -> key.equals(Companies.key(c))).findFirst().orElse(key));
    }

    private Read read(UUID userId, String name, boolean look) {
        CompanyContacts.Company company = (look ? contacts.search(name) : contacts.of(name)).without(repo.refusedFor(userId));
        CompanyReader.Profile profile = look ? reader.read(company) : reader.known(company.key());
        Settings s = repo.find(userId).map(AutoApplyRepository.Row::settings).orElse(Settings.DEFAULT);
        List<String> typed = new ArrayList<>(s.keywords());
        typed.addAll(applications.targets(userId));
        return new Read(company, profile, Spontaneous.technologies(profile, asked(jobs.of(Set.of(company.key()), OFFERS_DAYS, 15))),
                applications.evidence(userId), Spontaneous.jobs(paths.wanted(userId), typed), history(userId, company.key()), s);
    }

    /** The technologies a company's offers name. */
    private static List<String> asked(List<JobRepository.Job> offers) {
        List<String> vocabulary = Facts.vocabulary(List.of());
        Map<String, Integer> n = new LinkedHashMap<>();
        offers.forEach(j -> Facts.termsIn(j.title() + "\n" + (j.description() == null ? "" : j.description()), vocabulary).forEach(t -> n.merge(t, 1, Integer::sum)));
        return n.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(15).map(Map.Entry::getKey).toList();
    }

    private List<Past> history(UUID userId, String key) {
        return applicationRows.list(userId).stream().filter(a -> key.equals(Companies.key(a.company())))
                .map(a -> new Past(a.id(), a.title(), "spontaneous".equals(a.source()) ? "spontaneous" : "offer", a.stage(), a.sentAt(), a.createdAt()))
                .sorted(Comparator.comparing(Past::createdAt).reversed()).limit(30).toList();
    }

    private static LocalDate lastContact(List<Past> history) {
        return history.stream().map(Past::sentAt).filter(d -> d != null).max(Comparator.naturalOrder()).orElse(null);
    }

    private CompanyFile file(UUID userId, Read r) {
        return file(userId, r, null);
    }

    private CompanyFile file(UUID userId, Read r, CompanyOffers.Result looked) {
        CompanyContacts.Company c = r.company();
        CompanyReader.Profile p = r.profile();
        return new CompanyFile(c.key().replace(' ', '-'), c.name(), c.site(), c.siteSource(), c.status(), c.checkedAt(), p.industry(), p.about(),
                r.technologies(), r.technologies().stream().filter(r.evidence()::shows).toList(), p.roles(), p.at(), c.contacts(), r.history(),
                lastContact(r.history()), proposal(userId, r), jobs.of(Set.of(c.key()), OFFERS_OPEN_DAYS, 100).size(), looked);
    }

    // ---------------------------------------------------------------- « Candidature spontanée »

    private Proposal proposal(UUID userId, Read r) {
        List<String> titles = r.jobs().stream().map(PathService.Wanted::title).distinct().limit(8).toList();
        Spontaneous.Aim aim = Spontaneous.choose(r.jobs(), r.technologies(), r.profile().roles(), r.evidence());
        String title = aim == null ? null : aim.title();
        if (cvs.find(userId).isEmpty()) {
            return new Proposal(false, "no_cv", "Créez d’abord votre CV dans Profil et CV.", title, titles, null);
        }
        if (titles.isEmpty()) {
            return new Proposal(false, "no_job", "Choisissez d’abord un métier dans « Mes métiers ».", null, titles, null);
        }
        SearchService.Judged open = campaign.vacancy(userId, r.settings(), r.company().key());
        if (open != null) {
            return new Proposal(false, "vacancy", "Cette entreprise a publié un poste qui vous correspond : « " + open.title()
                    + " ». Répondez plutôt à cette offre.", title, titles, open.id());
        }
        LocalDate written = recent(r.history());
        if (written != null) {
            return new Proposal(false, "contacted", "Vous avez déjà écrit à cette entreprise le " + day(written)
                    + ". Une nouvelle offre qui vous va reste possible ; un autre mail spontané, non, pendant six mois.", title, titles, null);
        }
        if (r.company().best() == null && r.company().careers() == null) {
            return new Proposal(false, "no_address", r.company().checkedAt() == null
                    ? "Cherchez d’abord l’adresse qui reçoit les candidatures." : "Cette entreprise ne publie aucune adresse pour les candidatures.", title, titles, null);
        }
        if (aim == null) {
            return new Proposal(false, "no_match", r.technologies().isEmpty() && told(r)
                    ? "Son site ne dit pas avec quels outils elle travaille. Si un de vos métiers lui va, choisissez-le." : r.technologies().isEmpty()
                    ? "Nous ne savons pas encore avec quoi cette entreprise travaille : impossible de dire si vos compétences lui vont."
                    : "Son activité est loin de votre CV. Un mail qui pourrait aller à tout le monde ne sert à rien.", null, titles, null);
        }
        return new Proposal(true, "ok", Spontaneous.why(aim), title, titles, null);
    }

    /** Something is known of its work: without it a mail could go to anyone. */
    private static boolean told(Read r) {
        return !r.technologies().isEmpty() || !r.profile().industry().isBlank() || !r.profile().about().isBlank();
    }

    /** The last day they wrote to it, or have a spontaneous mail ready, within six months; null otherwise. */
    private static LocalDate recent(List<Past> history) {
        LocalDate from = LocalDate.now(TUNIS).minusDays(AGAIN_DAYS);
        return history.stream().filter(p -> !"dropped".equals(p.stage()))
                .map(p -> p.sentAt() != null ? p.sentAt() : "spontaneous".equals(p.type()) ? p.createdAt().atZoneSameInstant(TUNIS).toLocalDate() : null)
                .filter(d -> d != null && !d.isBefore(from)).max(Comparator.naturalOrder()).orElse(null);
    }

    private static String day(LocalDate d) {
        return d.format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", java.util.Locale.FRENCH));
    }

    /**
     * « Préparer une candidature spontanée »: the CV for the job, the letter and the mail, which wait for the person.
     *
     * @param title one of their jobs, or null: the one that fits best
     * @param email an address they found themself, or null: the one the company publishes
     */
    Item write(UUID userId, String slug, String title, String email) {
        limits.check("auto-apply-one:" + userId, 15, Duration.ofHours(1));
        String to = AutoApplyService.address(repo, userId, email);
        Read r = read(userId, name(userId, slug), true);
        r = new Read(r.company().at(to), r.profile(), r.technologies(), r.evidence(), r.jobs(), r.history(), r.settings());
        Proposal p = proposal(userId, r);
        // With another of their jobs, the person says themself that it fits: the other reasons still hold
        if (!p.possible() && !("no_match".equals(p.reason()) && title != null && told(r))) {
            throw ApiException.conflict("spontaneous_" + p.reason(), p.text());
        }
        Spontaneous.Aim aim = Spontaneous.choose(r.jobs(), r.technologies(), r.profile().roles(), r.evidence());
        if (title != null && (aim == null || !Facts.norm(title).equals(Facts.norm(aim.title())))) {
            PathService.Wanted job = r.jobs().stream().filter(w -> Facts.norm(w.title()).equals(Facts.norm(title))).findFirst()
                    .orElseThrow(() -> ApiException.badRequest("unknown_title", "Choisissez un de vos métiers."));
            aim = new Spontaneous.Aim(job.title(), r.technologies().stream().filter(r.evidence()::shows).limit(10).toList(), null, 0);
        }
        return prepare(userId, null, r, aim);
    }

    private Item prepare(UUID userId, UUID runId, Read r, Spontaneous.Aim aim) {
        CompanyContacts.Company c = r.company();
        CompanyContacts.Contact to = c.best();
        Settings s = r.settings();
        String lang = "en".equals(s.lang()) ? "en" : "fr";
        // A company with its own careers site takes its applications there (the user, 2026-12-21): CV and letter, no mail
        boolean site = to == null;
        String where = site ? c.careers() : c.site();
        UUID applicationId = applications.createSpontaneous(userId, aim.title(), c.name(), where,
                Spontaneous.text(aim.title(), c.name(), c.site(), r.profile(), r.technologies()), aim.shown(), site ? null : to.email(), lang);
        try {
            if (!s.ownFile()) {
                applications.makeCv(userId, applicationId, lang);
            }
            ApplicationService.Written w = applications.makeMail(userId, applicationId, lang);
            ObjectNode fit = json.createObjectNode().put("why", Spontaneous.why(aim));
            ArrayNode matched = fit.putArray("matched");
            aim.shown().forEach(matched::add);
            fit.putArray("missing");
            boolean sure = site || "recruitment".equals(to.kind()) && "published".equals(to.status());
            UUID id = repo.add(userId, new NewItem(runId, null, applicationId, site ? "site" : "mail", AutoApplyService.line(aim.title(), 200),
                    AutoApplyService.line(c.name(), 160), c.key(), OfferCv.cut(where, 800), site ? null : to.email(),
                    site ? null : AutoApplyService.line(w.subject(), 200), OfferCv.cut(site ? w.letter() : w.mail(), 8000), w.letter(), w.check(), null,
                    fit, Campaign.contact(c, json), sure ? null : "check_address", "spontaneous"));
            return campaign.polish(userId, s, repo.item(id).orElseThrow(), Campaign.POLISH_ROUNDS);
        } catch (RuntimeException e) {
            applications.delete(applicationId);
            throw e;
        }
    }

    /**
     * The day's search, once the published offers are answered: one company at most, the one whose work fits the person best.
     * It always waits for their yes, « Envoi automatique » included. Null: no company fits today.
     */
    Item daily(UUID userId, UUID runId) {
        Set<String> written = new HashSet<>();
        for (String key : rls.asSystem(contacts::withRecruitment)) {
            written.add(key);
        }
        if (written.isEmpty()) {
            return null;
        }
        record Near(String key, String name, int score) {
        }
        List<Near> near = person.run(userId, () -> {
            Evidence evidence = applications.evidence(userId);
            Settings s = repo.find(userId).map(AutoApplyRepository.Row::settings).orElse(Settings.DEFAULT);
            List<PathService.Wanted> aims = Spontaneous.jobs(paths.wanted(userId), s.keywords());
            Map<String, List<Past>> past = new HashMap<>();
            applicationRows.list(userId).forEach(a -> past.computeIfAbsent(Companies.key(a.company()), k -> new ArrayList<>())
                    .add(new Past(a.id(), a.title(), "spontaneous".equals(a.source()) ? "spontaneous" : "offer", a.stage(), a.sentAt(), a.createdAt())));
            Map<String, List<JobRepository.Job>> offers = new LinkedHashMap<>();
            jobs.of(written, OFFERS_DAYS, 600).stream().filter(j -> "all".equals(s.zone()) || s.zone().equals(j.zone()))
                    .forEach(j -> offers.computeIfAbsent(Companies.key(j.company()), k -> new ArrayList<>()).add(j));
            List<Near> out = new ArrayList<>();
            offers.forEach((key, list) -> {
                Spontaneous.Aim aim = recent(past.getOrDefault(key, List.of())) != null ? null
                        : Spontaneous.choose(aims, asked(list), list.stream().map(JobRepository.Job::title).distinct().limit(10).toList(), evidence);
                if (aim != null) {
                    out.add(new Near(key, list.getFirst().company(), aim.score()));
                }
            });
            out.sort(Comparator.comparingInt(Near::score).reversed());
            return out;
        });
        return firstOf(userId, runId, near.stream().map(Near::name).limit(TRIED).toList());
    }

    /**
     * The companies whose offers ask for more years than the person has (the user, 2026-12-16: « a junior applying to a lead post
     * wastes their time: write to the company instead, about what they bring to its team »). The first that fits gets a
     * spontaneous application, which waits for the person. Null: none fits.
     */
    Item instead(UUID userId, UUID runId, List<String> companies) {
        Map<String, List<Past>> past = new HashMap<>();
        person.run(userId, () -> {
            applicationRows.list(userId).forEach(a -> past.computeIfAbsent(Companies.key(a.company()), k -> new ArrayList<>())
                    .add(new Past(a.id(), a.title(), "spontaneous".equals(a.source()) ? "spontaneous" : "offer", a.stage(), a.sentAt(), a.createdAt())));
            return null;
        });
        return firstOf(userId, runId, companies.stream().filter(c -> recent(past.getOrDefault(Companies.key(c), List.of())) == null)
                .limit(TRIED).toList());
    }

    private Item firstOf(UUID userId, UUID runId, List<String> names) {
        for (String name : names) {
            try {
                Item item = person.run(userId, () -> {
                    Read r = read(userId, name, true);
                    return proposal(userId, r).possible()
                            ? prepare(userId, runId, r, Spontaneous.choose(r.jobs(), r.technologies(), r.profile().roles(), r.evidence())) : null;
                });
                if (item != null) {
                    return item;
                }
            } catch (ApiException e) {
                if (Campaign.STOPS.contains(e.code())) {
                    throw e;
                }
                log.warn("One company left out of the spontaneous applications: {}", e.code());
            }
        }
        return null;
    }
}
