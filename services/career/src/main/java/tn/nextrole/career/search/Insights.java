package tn.nextrole.career.search;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import tn.nextrole.career.clients.AccountClient;
import tn.nextrole.career.clients.AiClient;
import tn.nextrole.career.context.CandidateContext;
import tn.nextrole.career.cv.CvService;
import tn.nextrole.career.profile.ProfileService;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;
import tools.jackson.databind.JsonNode;

/**
 * The AI's reading of one offer (lot F): a short summary, the same for every member, and « pourquoi
 * elle vous va » for one member. Each is asked once and kept: the summary once per offer, the fit
 * once per offer and version of the member's profile and CV. A visit only reads what is kept.
 * The prompt holds the offer and the shared candidate context ({@link CandidateContext}), which has
 * no name, e-mail, phone, link or address; ai takes out the member's name words too.
 */
@Service
public class Insights {

    record Insight(String summary, String why, boolean needsProfile) {
    }

    static final String SYSTEM = """
            Tu lis une offre d'emploi pour un candidat en Tunisie. Réponds seulement en JSON :
            {"summary": "...", "why": "..."}
            summary : 2 phrases courtes en français simple : le poste et ses missions principales, puis ce qui est demandé
            (contrat, lieu, expérience, si l'offre le dit).
            why : 2 ou 3 phrases courtes, au candidat, avec « vous » : ce qui, dans son profil, correspond à l'offre, puis ce qui
            manque ou reste à vérifier. Seulement ce que disent l'offre et le profil : n'invente rien.
            Si aucun profil n'est donné, why vaut "".
            Jamais de nom de personne, d'e-mail, de téléphone ni de lien.""";

    private static final int MAX = 600;

    private final JobRepository jobs;
    private final ProfileService profiles;
    private final CvService cvs;
    private final AiClient ai;
    private final AccountClient account;
    private final RateLimiter limits;
    private final Rls rls;

    Insights(JobRepository jobs, ProfileService profiles, CvService cvs, AiClient ai, AccountClient account,
             RateLimiter limits, Rls rls) {
        this.jobs = jobs;
        this.profiles = profiles;
        this.cvs = cvs;
        this.ai = ai;
        this.account = account;
        this.limits = limits;
        this.rls = rls;
    }

    /** What the AI may read about the member: their goals and background, no applications, no identity. */
    static String profileText(JsonNode profile, JsonNode cv) {
        return CandidateContext.build(profile, cv, List.of(), "fr").text(CandidateContext.PROFILE);
    }

    /** The version of that text: a new profile or CV gives a new « pourquoi elle vous va ». */
    static String version(String profileText) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(profileText.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The kept summary and fit of an offer, asked to the AI only for what is missing. */
    Insight of(UUID userId, UUID jobId) {
        JobRepository.Job job = jobs.find(jobId).orElseThrow(ApiException::notFound);
        String text = profileText(profiles.doc(userId), cvs.find(userId).map(CvService.CvView::tree).orElse(null));
        String version = version(text);
        String summary = jobs.summaries(List.of(jobId)).get(jobId);
        String why = jobs.fits(userId, version, List.of(jobId)).get(jobId);
        boolean noProfile = text.isBlank();
        if (summary != null && (why != null || noProfile)) {
            return new Insight(summary, why, noProfile);
        }
        limits.check("search-insight:" + userId, 40, Duration.ofHours(1));
        AiClient.Result result = ai.chat("offer.match", List.of(new AiClient.Message("system", SYSTEM),
                new AiClient.Message("user", prompt(job, noProfile ? "" : text))), 500, 0.2, true, account.nameParts(userId));
        JsonNode data = result.data();
        String newSummary = clean(data == null ? "" : data.path("summary").asString(""));
        String newWhy = clean(data == null ? "" : data.path("why").asString(""));
        if (summary == null && !newSummary.isEmpty()) {
            summary = newSummary;
            String s = newSummary;
            rls.asSystem(() -> jobs.saveSummary(jobId, s));
        }
        if (why == null && !noProfile && !newWhy.isEmpty()) {
            why = newWhy;
            jobs.saveFit(userId, jobId, version, newWhy);
        }
        if (summary == null && why == null) {
            throw ApiException.unavailable("ai_empty", "L’IA n’a pas su lire cette offre. Réessayez plus tard.");
        }
        return new Insight(summary, why, noProfile);
    }

    static String prompt(JobRepository.Job job, String profileText) {
        List<String> head = new ArrayList<>();
        head.add("Poste : " + job.title());
        if (!nz(job.company()).isBlank()) {
            head.add("Entreprise : " + job.company());
        }
        if (!nz(job.location()).isBlank()) {
            head.add("Lieu : " + job.location() + (job.remote() ? " (à distance possible)" : ""));
        }
        if (!nz(job.employmentType()).isBlank()) {
            head.add("Contrat : " + job.employmentType());
        }
        String d = nz(job.description());
        StringBuilder out = new StringBuilder("Offre :\n").append(String.join("\n", head)).append("\n\n")
                .append(d.length() > 5000 ? d.substring(0, 5000) : d);
        if (!profileText.isBlank()) {
            out.append("\n\nProfil du candidat :\n").append(profileText.length() > 4000 ? profileText.substring(0, 4000) : profileText);
        }
        return out.toString();
    }

    static String clean(String s) {
        String t = s == null ? "" : s.replaceAll("\\s+", " ").strip();
        return t.length() > MAX ? t.substring(0, MAX - 1).strip() + "…" : t;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
