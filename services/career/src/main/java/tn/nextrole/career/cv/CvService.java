package tn.nextrole.career.cv;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;
import tn.nextrole.career.clients.AccountClient;
import tn.nextrole.career.clients.AiClient;
import tn.nextrole.career.cv.CvRepository.CvRow;
import tn.nextrole.career.profile.ProfileService;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The CV in French and English (S24, S05, S28): made from the profile with the AI, edited by the
 * candidate, kept in versions, translated by the AI where a side is missing. The AI never reads the
 * name or the contact details; the AI calls run outside any transaction.
 */
@Service
public class CvService {

    public record CvView(JsonNode tree, int version, OffsetDateTime updatedAt, String aiError) {
    }

    record CreateRequest(String language, String email, String phone, boolean empty) {
    }

    static final String WRITE_FALLBACK = "L’IA ne répond pas : votre CV reprend les mots de votre profil. "
            + "Vous pourrez le refaire avec l’IA plus tard.";

    private static final String WRITE_SYSTEM = """
            Tu écris le CV d’un candidat en Tunisie, en français et en anglais, à partir de son profil (en JSON).
            Règle d’or : rien d’inventé. Utilise seulement les faits du profil : aucun chiffre, outil, diplôme, entreprise,
            date ou résultat en plus. Tu peux reformuler, raccourcir et corriger les fautes.
            - title : le titre du CV, d’après le poste visé, en 6 mots au plus.
            - summary : 2 ou 3 phrases courtes, sans « je », qui disent le métier, les points forts prouvés par le profil
              et ce que le candidat cherche.
            - entries : pour chaque entrée du profil, avec le même id : le titre, et de 2 à 4 bullets qui commencent par
              un verbe d’action, une idée chacun. Mets en gras avec **…** au plus un outil ou un résultat clé par entrée.
              Pour une formation (kind education), le titre seulement, sans bullets.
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

    CvService(CvRepository repo, ProfileService profiles, AiClient ai, AccountClient account, TransactionTemplate tx,
              RateLimiter limits, JsonMapper json, Rls rls) {
        this.repo = repo;
        this.profiles = profiles;
        this.ai = ai;
        this.account = account;
        this.tx = tx;
        this.limits = limits;
        this.json = json;
        this.rls = rls;
    }

    /** The CV of a candidate for another service (a coach the candidate shares it with). */
    public Optional<CvView> shared(UUID userId) {
        return rls.asSystem(() -> repo.find(userId)).map(r -> new CvView(r.tree(), r.version(), r.updatedAt(), null));
    }

    /** The candidate's own CV (the CV of an offer, the letter). */
    public Optional<CvView> find(UUID userId) {
        return repo.find(userId).map(r -> new CvView(r.tree(), r.version(), r.updatedAt(), null));
    }

    CvView get(UUID userId) {
        return repo.find(userId).map(r -> new CvView(r.tree(), r.version(), r.updatedAt(), null))
                .orElseThrow(CvService::noCv);
    }

    /** The CV from the profile; made again, it keeps the template and the contact details already typed. */
    CvView create(UUID userId, CreateRequest request) {
        limits.check("cv-create:" + userId, 6, Duration.ofHours(1));
        if (request.empty()) {
            return createEmpty(userId, request);
        }
        JsonNode profile = profiles.doc(userId);
        if (profile.path("entries").isEmpty() && profile.path("target").asString("").isBlank()) {
            throw ApiException.conflict("profile_empty",
                    "Votre profil est vide : faites d’abord l’entretien de départ, ou remplissez votre profil.");
        }
        String lang = "en".equals(request.language()) ? "en" : "fr";
        JsonNode written = null;
        String aiError = null;
        try {
            AiClient.Result result = ai.chat("cv.write", List.of(
                            new AiClient.Message("system", WRITE_SYSTEM),
                            new AiClient.Message("user", "Profil du candidat :\n" + CvTree.facts(profile))),
                    4000, 0.3, true, account.nameParts(userId));
            written = result.data();
            if (written == null || !written.isObject()) {
                log.warn("Unusable CV from the AI");
                aiError = WRITE_FALLBACK;
                written = null;
            }
        } catch (ApiException e) {
            log.warn("No CV from the AI: {} {}", e.status(), e.code());
            aiError = WRITE_FALLBACK;
        }
        Optional<CvRow> before = repo.find(userId);
        String email = blankToNull(request.email());
        String phone = blankToNull(request.phone());
        if (before.isPresent()) {
            JsonNode header = before.get().tree().path("header");
            email = email != null ? email : blankToNull(CvTree.pick(header.get("email"), lang));
            phone = phone != null ? phone : blankToNull(CvTree.pick(header.get("phone"), lang));
        }
        ObjectNode tree = CvTree.fromProfile(profile, written, new CvTree.Contact(name(userId), email, phone), lang);
        before.ifPresent(b -> tree.set("design", CvTree.clean(b.tree()).get("design")));
        tx.executeWithoutResult(s -> {
            repo.put(userId, tree);
            repo.snapshot(userId, tree, before.isPresent() ? "Refait depuis votre profil" : "Créé depuis votre profil");
        });
        CvRow row = repo.find(userId).orElseThrow();
        return new CvView(row.tree(), row.version(), row.updatedAt(), aiError);
    }

    /** « Partir d’un CV vide » (S22): the header and empty sections, for a CV the candidate writes; never over an existing CV. */
    private CvView createEmpty(UUID userId, CreateRequest request) {
        if (repo.find(userId).isPresent()) {
            throw ApiException.conflict("cv_exists", "Vous avez déjà un CV.");
        }
        ObjectNode tree = CvTree.empty(new CvTree.Contact(name(userId), blankToNull(request.email()), blankToNull(request.phone())));
        tx.executeWithoutResult(s -> {
            repo.put(userId, tree);
            repo.snapshot(userId, tree, "CV vide");
        });
        return get(userId);
    }

    CvView save(UUID userId, JsonNode tree, int version, String note) {
        ObjectNode clean = CvTree.clean(tree);
        tx.executeWithoutResult(s -> {
            if (!repo.update(userId, clean, version)) {
                throw repo.find(userId).isEmpty() ? noCv() : changed();
            }
            repo.snapshot(userId, clean, blankToNull(note));
        });
        return get(userId);
    }

    List<CvRepository.VersionRow> versions(UUID userId) {
        return repo.versions(userId);
    }

    JsonNode version(UUID versionId) {
        return repo.version(versionId).orElseThrow(ApiException::notFound);
    }

    CvView restore(UUID userId, UUID versionId) {
        JsonNode tree = repo.version(versionId).orElseThrow(ApiException::notFound);
        int n = repo.versionNumber(versionId).orElseThrow(ApiException::notFound);
        ObjectNode clean = CvTree.clean(tree);
        tx.executeWithoutResult(s -> {
            repo.put(userId, clean);
            repo.snapshot(userId, clean, "Version " + n + " reprise");
        });
        return get(userId);
    }

    /** Fills, with the AI, the texts written in one language only. */
    CvView translate(UUID userId, String to, int version) {
        limits.check("cv-translate:" + userId, 10, Duration.ofHours(1));
        CvRow row = repo.find(userId).orElseThrow(CvService::noCv);
        if (row.version() != version) {
            throw changed();
        }
        ObjectNode tree = CvTree.clean(row.tree());
        List<CvTree.Missing> missing = CvTree.missing(tree, to);
        if (missing.isEmpty()) {
            return new CvView(row.tree(), row.version(), row.updatedAt(), null);
        }
        List<CvTree.Missing> batch = missing.subList(0, Math.min(missing.size(), BATCH));
        ArrayNode items = json.createArrayNode();
        for (int i = 0; i < batch.size(); i++) {
            items.addObject().put("id", "t" + i).put("text", batch.get(i).source());
        }
        String direction = "en".equals(to) ? "du français vers l’anglais" : "de l’anglais vers le français";
        AiClient.Result result = ai.chat("cv.write", List.of(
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
            if (!repo.update(userId, clean, row.version())) {
                throw changed();
            }
            repo.snapshot(userId, clean, "en".equals(to) ? "Traduit en anglais par l’IA" : "Traduit en français par l’IA");
        });
        CvView saved = get(userId);
        String rest = missing.size() > batch.size() || done < batch.size()
                ? "Une partie reste à traduire : relancez la traduction." : null;
        return new CvView(saved.tree(), saved.version(), saved.updatedAt(), rest);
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
