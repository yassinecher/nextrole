package tn.nextrole.career.cv;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;
import tn.nextrole.career.clients.AccountClient;
import tn.nextrole.career.clients.AiClient;
import tn.nextrole.career.cv.CvRepository.CvRow;
import tn.nextrole.career.cv.CvRepository.Meta;
import tn.nextrole.career.path.Experience;
import tn.nextrole.career.profile.ProfileService;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The CVs of a candidate in French and English (S24, S05, S28, lot CV-1): made from the profile with
 * the AI, blank or copied, edited by the candidate, each kept in its own versions, translated by the
 * AI where a side is missing. One of them is the primary CV: the one /api/career/cv, the CV of an
 * offer, the candidate context and coach read. The AI never reads the name or the contact details;
 * the AI calls run outside any transaction.
 */
@Service
public class CvService {

    public record CvView(UUID id, String name, String targetRole, String sector, UUID applicationId, UUID jobId,
                         boolean primary, JsonNode tree, int version, OffsetDateTime updatedAt, String aiError) {

        static CvView of(CvRow row, String aiError) {
            Meta m = row.meta();
            return new CvView(m.id(), m.name(), m.targetRole(), m.sector(), m.applicationId(), m.jobId(), m.primary(),
                    row.tree(), row.version(), row.updatedAt(), aiError);
        }
    }

    record CreateRequest(String language, String email, String phone, boolean empty) {
    }

    /** A new CV of « Mes CV »: {@code from} is empty, profile or copy (of {@code sourceId}). */
    record NewCv(String from, UUID sourceId, String name, String targetRole, String sector, UUID applicationId, UUID jobId,
                 String language, String email, String phone) {
    }

    record Details(String name, String targetRole, String sector, UUID applicationId, UUID jobId) {
    }

    static final String WRITE_FALLBACK = "L’IA ne répond pas : votre CV reprend les mots de votre profil. "
            + "Vous pourrez le refaire avec l’IA plus tard.";

    /** CVs per candidate. */
    static final int MAX_CVS = 20;

    private static final String WRITE_SYSTEM = """
            Tu écris le CV d’un candidat en Tunisie, en français et en anglais, à partir de son profil (en JSON).
            Règle d’or : rien d’inventé. Utilise seulement les faits du profil : aucun chiffre, outil, diplôme, entreprise,
            date ou résultat en plus. Tu peux reformuler, raccourcir et corriger les fautes.
            - title : le titre du CV, d’après le poste visé, en 6 mots au plus.
            - summary : 2 ou 3 phrases courtes, sans « je », qui disent le métier, les points forts prouvés par le profil
              et ce que le candidat cherche. Mets en gras avec **…** de 2 à 4 faits clés du profil : le métier, les années
              d’expérience, les technologies principales, un résultat chiffré réel. Chaque phrase commence par une majuscule.
            - entries : pour chaque entrée du profil, avec le même id : le titre, et de 2 à 4 bullets qui commencent par
              un verbe d’action, une idée chacun. Mets en gras avec **…** au plus un outil ou un résultat clé par entrée.
              Pour une formation (kind education), le titre seulement, sans bullets.
            - type : ce qu’est chaque entrée. « Mission freelance » et « Projet client » sont du travail d’indépendant : ne les présente
              jamais comme un emploi dans une entreprise, ni dans le titre, ni dans le résumé. Un stage reste un stage. Si tu écris des
              années d’expérience, prends celles de « experience », avec ses mots.
            - skillGroups : les compétences du profil, rangées en 2 à 5 groupes (par exemple Langages, Frameworks, Outils).
              N’en ajoute aucune.
            Chaque texte est {"fr":"…","en":"…"}, écrit comme dans un CV.
            Réponds seulement avec ce JSON :
            {"title":{"fr":"","en":""},"summary":{"fr":"","en":""},"entries":[{"id":"","title":{"fr":"","en":""},"bullets":[{"fr":"","en":""}]}],"skillGroups":[{"label":{"fr":"","en":""},"skills":[""]}]}
            """;

    private static final String TRANSLATE_SYSTEM = """
            Tu traduis des textes d’un CV %s.
            Garde le sens exact et le ton d’un CV. Garde les noms d’outils, d’entreprises et d’écoles, les chiffres et les dates.
            Les mots entre ** restent entre **. N’ajoute rien, n’enlève rien.
            Réponds seulement avec ce JSON : {"items":[{"id":"t0","text":"…"}]}, un item par texte reçu, avec le même id.
            """;

    /** Texts sent in one translation call; the rest waits for the next click. */
    private static final int BATCH = 120;
    private static final Logger log = LoggerFactory.getLogger(CvService.class);

    private final CvRepository repo;
    private final ProfileService profiles;
    private final AiClient ai;
    private final AccountClient account;
    private final TransactionTemplate tx;
    private final RateLimiter limits;
    private final JsonMapper json;
    private final Rls rls;
    private final ApplicationEventPublisher events;

    /** A CV of the person was saved: what depends on it (the CVs made for offers) follows. */
    public record Saved(UUID userId, UUID cvId, JsonNode tree) {
    }

    CvService(CvRepository repo, ProfileService profiles, AiClient ai, AccountClient account, TransactionTemplate tx,
              RateLimiter limits, JsonMapper json, Rls rls, ApplicationEventPublisher events) {
        this.repo = repo;
        this.profiles = profiles;
        this.ai = ai;
        this.account = account;
        this.tx = tx;
        this.limits = limits;
        this.json = json;
        this.rls = rls;
        this.events = events;
    }

    // ---------------------------------------------------------------- the primary CV (other modules, /api/career/cv)

    /** The primary CV of a candidate for another service (a coach the candidate shares it with). */
    public Optional<CvView> shared(UUID userId) {
        return rls.asSystem(() -> repo.primary(userId)).map(r -> CvView.of(r, null));
    }

    /** The candidate's own primary CV (the CV of an offer, the letter, the context). */
    public Optional<CvView> find(UUID userId) {
        return repo.primary(userId).map(r -> CvView.of(r, null));
    }

    CvView get(UUID userId) {
        return find(userId).orElseThrow(CvService::noCv);
    }

    private UUID primaryId(UUID userId) {
        return repo.primary(userId).map(CvRow::id).orElseThrow(CvService::noCv);
    }

    /**
     * The first CV from the profile (or blank); made again, the primary CV becomes a new version and
     * keeps its template and the contact details already typed.
     */
    CvView create(UUID userId, CreateRequest request) {
        Optional<CvRow> primary = repo.primary(userId);
        if (request.empty() && primary.isPresent()) {
            throw ApiException.conflict("cv_exists", "Vous avez déjà un CV.");
        }
        if (primary.isPresent()) {
            return remake(userId, primary.get().id(), request.language(), request.email(), request.phone());
        }
        return createCv(userId, new NewCv(request.empty() ? "empty" : "profile", null, null, null, null, null, null,
                request.language(), request.email(), request.phone()));
    }

    CvView save(UUID userId, JsonNode tree, int version, String note) {
        return save(userId, primaryId(userId), tree, version, note);
    }

    List<CvRepository.VersionRow> versions(UUID userId) {
        return repo.primary(userId).map(r -> repo.versions(userId, r.id())).orElse(List.of());
    }

    JsonNode version(UUID userId, UUID versionId) {
        UUID cvId = repo.primary(userId).map(CvRow::id).orElseThrow(ApiException::notFound);
        return version(userId, cvId, versionId).tree();
    }

    CvView restore(UUID userId, UUID versionId) {
        return restore(userId, primaryId(userId), versionId);
    }

    CvView translate(UUID userId, String to, int version) {
        return translate(userId, primaryId(userId), to, version);
    }

    // ---------------------------------------------------------------- « Mes CV »

    List<CvRepository.Summary> list(UUID userId) {
        return repo.list(userId);
    }

    public CvView get(UUID userId, UUID cvId) {
        return CvView.of(row(userId, cvId), null);
    }

    /** A new CV: blank, from the profile (with the AI) or a copy of one of the candidate's CVs. */
    CvView createCv(UUID userId, NewCv request) {
        limits.check("cv-create:" + userId, 12, Duration.ofHours(1));
        if (repo.list(userId).size() >= MAX_CVS) {
            throw ApiException.conflict("too_many_cvs", "Vous avez déjà " + MAX_CVS + " CV. Supprimez-en un d’abord.");
        }
        UUID applicationId = checkApplication(userId, request.applicationId());
        UUID jobId = checkJob(request.jobId());
        String targetRole = blankToNull(request.targetRole());
        String name = blankToNull(request.name());
        ObjectNode tree;
        String note;
        String aiError = null;
        switch (request.from() == null ? "profile" : request.from()) {
            case "empty" -> {
                tree = CvTree.empty(new CvTree.Contact(name(userId), blankToNull(request.email()), blankToNull(request.phone())));
                note = "CV vide";
            }
            case "copy" -> {
                CvRow source = repo.find(userId, request.sourceId() == null ? new UUID(0, 0) : request.sourceId())
                        .orElseThrow(ApiException::notFound);
                tree = CvTree.clean(source.tree());
                note = cut("Copié de « " + source.meta().name() + " »", 120);
                name = name != null ? name : cut("Copie de " + source.meta().name(), 80);
                targetRole = targetRole != null ? targetRole : source.meta().targetRole();
            }
            case "profile" -> {
                Written written = write(userId, request.language(), blankToNull(request.email()), blankToNull(request.phone()),
                        repo.primary(userId));
                tree = written.tree();
                aiError = written.aiError();
                note = "Créé depuis votre profil";
            }
            default -> throw ApiException.badRequest("bad_from", "Choix inconnu.");
        }
        Meta meta = new Meta(null, name != null ? name : targetRole != null ? cut(targetRole, 80) : "Mon CV", targetRole,
                blankToNull(request.sector()), applicationId, jobId, false);
        String finalNote = note;
        UUID id = tx.execute(s -> {
            UUID created = repo.insert(userId, meta, tree);
            repo.snapshot(userId, created, tree, finalNote);
            return created;
        });
        return CvView.of(row(userId, id), aiError);
    }

    /** The CV made again from the profile with the AI: a new version; the template and contact details stay. */
    CvView remake(UUID userId, UUID cvId, String language, String email, String phone) {
        limits.check("cv-create:" + userId, 12, Duration.ofHours(1));
        CvRow before = row(userId, cvId);
        Written written = write(userId, language, blankToNull(email), blankToNull(phone), Optional.of(before));
        ObjectNode tree = written.tree();
        tree.set("design", CvTree.clean(before.tree()).get("design"));
        tx.executeWithoutResult(s -> {
            repo.replace(userId, cvId, tree);
            repo.snapshot(userId, cvId, tree, "Refait depuis votre profil");
        });
        return CvView.of(row(userId, cvId), written.aiError());
    }

    CvView details(UUID userId, UUID cvId, Details d) {
        String name = blankToNull(d.name());
        if (name == null) {
            throw ApiException.badRequest("bad_name", "Donnez un nom au CV.");
        }
        UUID applicationId = checkApplication(userId, d.applicationId());
        UUID jobId = checkJob(d.jobId());
        if (!repo.details(userId, cvId, name, blankToNull(d.targetRole()), blankToNull(d.sector()), applicationId, jobId)) {
            throw ApiException.notFound();
        }
        return get(userId, cvId);
    }

    CvView makePrimary(UUID userId, UUID cvId) {
        tx.executeWithoutResult(s -> {
            if (!repo.lockAll(userId).contains(cvId)) {
                throw ApiException.notFound();
            }
            repo.setPrimary(userId, cvId);
        });
        return get(userId, cvId);
    }

    /** Deletes a CV and its versions; never the last one. The primary one gone, the CV changed last takes its place. */
    void delete(UUID userId, UUID cvId) {
        tx.executeWithoutResult(s -> {
            List<UUID> ids = repo.lockAll(userId);
            if (!ids.contains(cvId)) {
                throw ApiException.notFound();
            }
            if (ids.size() == 1) {
                throw ApiException.conflict("last_cv", "C’est votre seul CV : vous ne pouvez pas le supprimer.");
            }
            boolean wasPrimary = ids.getFirst().equals(cvId) && repo.primary(userId).map(r -> r.id().equals(cvId)).orElse(false);
            repo.delete(userId, cvId);
            if (wasPrimary) {
                repo.setPrimary(userId, ids.stream().filter(id -> !id.equals(cvId)).findFirst().orElseThrow());
            }
        });
    }

    public CvView save(UUID userId, UUID cvId, JsonNode tree, int version, String note) {
        ObjectNode clean = CvTree.clean(tree);
        tx.executeWithoutResult(s -> {
            if (!repo.update(userId, cvId, clean, version)) {
                throw repo.find(userId, cvId).isEmpty() ? ApiException.notFound() : changed();
            }
            repo.snapshot(userId, cvId, clean, blankToNull(note));
        });
        events.publishEvent(new Saved(userId, cvId, clean));
        return get(userId, cvId);
    }

    List<CvRepository.VersionRow> versions(UUID userId, UUID cvId) {
        row(userId, cvId);
        return repo.versions(userId, cvId);
    }

    CvRepository.VersionTree version(UUID userId, UUID cvId, UUID versionId) {
        return repo.version(userId, cvId, versionId).orElseThrow(ApiException::notFound);
    }

    CvView restore(UUID userId, UUID cvId, UUID versionId) {
        CvRepository.VersionTree v = version(userId, cvId, versionId);
        ObjectNode clean = CvTree.clean(v.tree());
        tx.executeWithoutResult(s -> {
            repo.replace(userId, cvId, clean);
            repo.snapshot(userId, cvId, clean, "Version " + v.n() + " reprise");
        });
        events.publishEvent(new Saved(userId, cvId, clean));
        return get(userId, cvId);
    }

    /** Two versions of one CV, section by section; without {@code to}, the CV as it is now. */
    ObjectNode compare(UUID userId, UUID cvId, UUID from, UUID to) {
        CvRepository.VersionTree a = version(userId, cvId, from);
        ObjectNode out = json.createObjectNode();
        out.set("from", side(a.id(), a.n(), a.note(), a.createdAt()));
        JsonNode after;
        if (to == null) {
            CvRow now = row(userId, cvId);
            out.set("to", side(null, null, "Version actuelle", now.updatedAt()));
            after = now.tree();
        } else {
            CvRepository.VersionTree b = version(userId, cvId, to);
            out.set("to", side(b.id(), b.n(), b.note(), b.createdAt()));
            after = b.tree();
        }
        ArrayNode parts = CvCompare.diff(CvTree.clean(a.tree()), CvTree.clean(after));
        out.put("changed", parts.valueStream().filter(p -> !"same".equals(p.path("status").asString())).count());
        out.set("parts", parts);
        return out;
    }

    /** Fills, with the AI, the texts written in one language only. */
    CvView translate(UUID userId, UUID cvId, String to, int version) {
        limits.check("cv-translate:" + userId, 10, Duration.ofHours(1));
        CvRow row = row(userId, cvId);
        if (row.version() != version) {
            throw changed();
        }
        ObjectNode tree = CvTree.clean(row.tree());
        List<CvTree.Missing> missing = CvTree.missing(tree, to);
        if (missing.isEmpty()) {
            return CvView.of(row, null);
        }
        List<CvTree.Missing> batch = missing.subList(0, Math.min(missing.size(), BATCH));
        ArrayNode items = json.createArrayNode();
        for (int i = 0; i < batch.size(); i++) {
            items.addObject().put("id", "t" + i).put("text", batch.get(i).source());
        }
        String direction = "en".equals(to) ? "du français vers l’anglais" : "de l’anglais vers le français";
        AiClient.Result result = ai.chat("cv.translate", List.of(
                        new AiClient.Message("system", TRANSLATE_SYSTEM.formatted(direction)),
                        new AiClient.Message("user", json.writeValueAsString(json.createObjectNode().set("items", items)))),
                4000, 0.2, true, account.nameParts(userId));
        int done = 0;
        JsonNode list = result.data() == null ? null : result.data().path("items");
        if (list != null && list.isArray()) {
            for (JsonNode item : list) {
                String id = item.path("id").asString("");
                String text = item.path("text").asString("").strip();
                if (id.matches("t\\d{1,3}") && !text.isEmpty()) {
                    int i = Integer.parseInt(id.substring(1));
                    if (i < batch.size()) {
                        CvTree.set(tree, batch.get(i).path(), to, text.length() > 1500 ? text.substring(0, 1500) : text);
                        done++;
                    }
                }
            }
        }
        if (done == 0) {
            throw ApiException.unavailable("ai_bad_reply", "L’IA n’a pas traduit le CV. Réessayez dans un instant.");
        }
        ObjectNode clean = CvTree.clean(tree);
        tx.executeWithoutResult(s -> {
            if (!repo.update(userId, cvId, clean, row.version())) {
                throw changed();
            }
            repo.snapshot(userId, cvId, clean, "en".equals(to) ? "Traduit en anglais par l’IA" : "Traduit en français par l’IA");
        });
        String rest = missing.size() > batch.size() || done < batch.size()
                ? "Une partie reste à traduire : relancez la traduction." : null;
        return CvView.of(row(userId, cvId), rest);
    }

    /**
     * The CV with every text in {@code lang}: what is written in the other language only is translated once and kept, the
     * other language as it was. As it is when the AI does not answer: {@link #language} then says which one to print.
     */
    public CvView inLanguage(UUID userId, CvView cv, String lang) {
        CvView now = cv;
        try {
            for (int i = 0; i < 2 && !CvTree.missing(CvTree.clean(now.tree()), lang).isEmpty(); i++) {
                now = translate(userId, cv.id(), lang, now.version());
            }
        } catch (ApiException e) {
            log.warn("The CV stays as it is, not translated: {} {}", e.status(), e.code());
        }
        return now;
    }

    /** {@code wanted}, or the other language when more of the CV is written in it: never a CV half in each. */
    public static String language(JsonNode tree, String wanted) {
        String other = "en".equals(wanted) ? "fr" : "en";
        ObjectNode clean = CvTree.clean(tree);
        return CvTree.missing(clean, wanted).size() > CvTree.missing(clean, other).size() ? other : wanted;
    }

    // ---------------------------------------------------------------- helpers

    private record Written(ObjectNode tree, String aiError) {
    }

    /** The CV written from the profile by the AI (the profile's words when the AI is down), outside any transaction. */
    private Written write(UUID userId, String language, String email, String phone, Optional<CvRow> before) {
        JsonNode profile = profiles.doc(userId);
        if (profile.path("entries").isEmpty() && profile.path("target").asString("").isBlank()) {
            throw ApiException.conflict("profile_empty",
                    "Votre profil est vide : faites d’abord l’entretien de départ, ou remplissez votre profil.");
        }
        String lang = "en".equals(language) ? "en" : "fr";
        JsonNode written = null;
        String aiError = null;
        try {
            AiClient.Result result = ai.chat("cv.write", List.of(
                            new AiClient.Message("system", WRITE_SYSTEM),
                            new AiClient.Message("user", "Profil du candidat :\n" + CvTree.facts(profile)
                                    + "\nexperience : " + Experience.total(null, profile, YearMonth.now()).line("fr"))),
                    4000, 0.3, true, account.nameParts(userId));
            written = result.data();
            if (written == null || !written.isObject()) {
                log.warn("Unusable CV from the AI");
                aiError = WRITE_FALLBACK;
                written = null;
            } else if (!Experience.overstated(CvTree.pick(written.get("summary"), "fr") + "\n" + CvTree.pick(written.get("summary"), "en"),
                    Experience.total(null, profile, YearMonth.now())).isEmpty()) {
                // Freelance years written as years inside a company: no summary rather than a false one
                ((ObjectNode) written).remove("summary");
            }
        } catch (ApiException e) {
            log.warn("No CV from the AI: {} {}", e.status(), e.code());
            aiError = WRITE_FALLBACK;
        }
        if (before.isPresent()) {
            JsonNode header = before.get().tree().path("header");
            email = email != null ? email : blankToNull(CvTree.pick(header.get("email"), lang));
            phone = phone != null ? phone : blankToNull(CvTree.pick(header.get("phone"), lang));
        }
        ObjectNode tree = CvTree.fromProfile(profile, written, new CvTree.Contact(name(userId), email, phone), lang);
        before.ifPresent(b -> tree.set("design", CvTree.clean(b.tree()).get("design")));
        return new Written(tree, aiError);
    }

    private CvRow row(UUID userId, UUID cvId) {
        return repo.find(userId, cvId).orElseThrow(ApiException::notFound);
    }

    private UUID checkApplication(UUID userId, UUID applicationId) {
        if (applicationId != null && !repo.ownsApplication(userId, applicationId)) {
            throw ApiException.notFound();
        }
        return applicationId;
    }

    private UUID checkJob(UUID jobId) {
        if (jobId != null && !repo.jobExists(jobId)) {
            throw ApiException.notFound();
        }
        return jobId;
    }

    private ObjectNode side(UUID id, Integer n, String note, OffsetDateTime at) {
        ObjectNode o = json.createObjectNode();
        o.put("id", id == null ? null : id.toString());
        if (n == null) {
            o.putNull("n");
        } else {
            o.put("n", n);
        }
        o.put("note", note);
        o.put("createdAt", at == null ? null : at.toString());
        return o;
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    private String name(UUID userId) {
        try {
            String name = account.names(List.of(userId)).get(userId);
            return name == null ? "" : name;
        } catch (RestClientException e) {
            log.warn("No display name from account: {}", e.getMessage());
            return "";
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static ApiException noCv() {
        return new ApiException(HttpStatus.NOT_FOUND, "no_cv", "Pas encore de CV.");
    }

    private static ApiException changed() {
        return ApiException.conflict("cv_changed", "Le CV a changé ailleurs, peut-être dans un autre onglet. Rechargez la page.");
    }
}
