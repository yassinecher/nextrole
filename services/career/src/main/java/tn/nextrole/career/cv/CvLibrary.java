package tn.nextrole.career.cv;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;
import tn.nextrole.career.clients.AccountClient;
import tn.nextrole.platform.web.ApiException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * « Mes CV » for the other modules of career (lot CV-5, « CV par objectif »): read one of the
 * candidate's CVs, make a CV tree from the profile without the AI, add a CV to the library and save a
 * new version of it. Every call names the candidate: someone else's CV is not found.
 */
@Component
public class CvLibrary {

    /** One CV of the candidate, as the other modules read it. */
    public record Cv(UUID id, String name, String targetRole, String sector, boolean primary, JsonNode tree, int version,
                     OffsetDateTime updatedAt) {
    }

    private static final Logger log = LoggerFactory.getLogger(CvLibrary.class);

    private final CvRepository repo;
    private final AccountClient account;
    private final TransactionTemplate tx;

    CvLibrary(CvRepository repo, AccountClient account, TransactionTemplate tx) {
        this.repo = repo;
        this.account = account;
        this.tx = tx;
    }

    public Optional<Cv> find(UUID userId, UUID cvId) {
        return repo.find(userId, cvId).map(CvLibrary::cv);
    }

    public Optional<Cv> primary(UUID userId) {
        return repo.primary(userId).map(CvLibrary::cv);
    }

    /**
     * The CV tree of the profile in the profile's own words (no AI): the candidate's name from account,
     * the e-mail and phone of their primary CV.
     */
    public ObjectNode fromProfile(UUID userId, JsonNode profile, String lang) {
        JsonNode header = repo.primary(userId).map(r -> r.tree().path("header")).orElse(null);
        String email = header == null ? null : blankToNull(CvTree.pick(header.get("email"), lang));
        String phone = header == null ? null : blankToNull(CvTree.pick(header.get("phone"), lang));
        return CvTree.fromProfile(profile, null, new CvTree.Contact(name(userId), email, phone), lang);
    }

    /** Only the sections of {@code profile} (no header): to add a few accepted entries to another CV. */
    public static ObjectNode sectionsOf(JsonNode profile, String lang) {
        return CvTree.fromProfile(profile, null, new CvTree.Contact("", null, null), lang);
    }

    /** A few entries and skills of the profile ({@code few}: its « entries » and « skills ») put into a CV. Nothing the CV says is replaced. */
    public static void add(ObjectNode tree, JsonNode few, String lang) {
        CvTree.add(tree, sectionsOf(few, lang).path("sections"), lang);
    }

    public static ObjectNode clean(JsonNode tree) {
        return CvTree.clean(tree);
    }

    /** A new CV of « Mes CV » with its first version; at most {@link CvService#MAX_CVS} per candidate. */
    public UUID create(UUID userId, String name, String targetRole, String sector, UUID jobId, JsonNode tree, String note) {
        ObjectNode clean = CvTree.clean(tree);
        UUID job = jobId != null && repo.jobExists(jobId) ? jobId : null;
        return tx.execute(s -> {
            if (repo.lockAll(userId).size() >= CvService.MAX_CVS) {
                throw ApiException.conflict("too_many_cvs", "Vous avez déjà " + CvService.MAX_CVS + " CV. Supprimez-en un d’abord.");
            }
            UUID id = repo.insert(userId, new CvRepository.Meta(null, cut(name, 80), cut(targetRole, 120), cut(sector, 80), null,
                    job, false), clean);
            repo.snapshot(userId, id, clean, cut(note, 120));
            return id;
        });
    }

    /** A new version of one of the candidate's CVs (made again): false when it is not theirs. */
    public boolean replace(UUID userId, UUID cvId, JsonNode tree, String note) {
        ObjectNode clean = CvTree.clean(tree);
        return Boolean.TRUE.equals(tx.execute(s -> {
            if (repo.find(userId, cvId).isEmpty()) {
                return false;
            }
            repo.replace(userId, cvId, clean);
            repo.snapshot(userId, cvId, clean, cut(note, 120));
            return true;
        }));
    }

    private static Cv cv(CvRepository.CvRow r) {
        CvRepository.Meta m = r.meta();
        return new Cv(m.id(), m.name(), m.targetRole(), m.sector(), m.primary(), r.tree(), r.version(), r.updatedAt());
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

    private static String cut(String s, int max) {
        if (s == null || s.isBlank()) {
            return null;
        }
        String v = s.strip();
        return v.length() <= max ? v : v.substring(0, max - 1) + "…";
    }
}
