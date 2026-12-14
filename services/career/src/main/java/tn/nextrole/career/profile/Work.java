package tn.nextrole.career.profile;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import tn.nextrole.career.apply.Facts;

/**
 * What one entry of a profile really is. Freelance work and a job inside a company are two different things for a recruiter:
 * they are never added together under one name, and one is never written as the other. The type comes from the words of the
 * entry when they say it; otherwise it is a guess the person confirms. Pure.
 */
public final class Work {

    public static final String EMPLOYMENT = "employment";
    public static final String INTERNSHIP = "internship";
    public static final String FREELANCE = "freelance";
    public static final String CLIENT = "client";
    public static final String PERSONAL = "personal";
    public static final String ACADEMIC = "academic";
    public static final String DIPLOMA = "diploma";
    public static final String CERTIFICATION = "certification";

    /** The types each kind of entry can have. */
    public static final Map<String, List<String>> TYPES = Map.of("job", List.of(EMPLOYMENT, INTERNSHIP, FREELANCE),
            "project", List.of(CLIENT, PERSONAL, ACADEMIC), "education", List.of(DIPLOMA, CERTIFICATION));

    /** How prompts and pages name them. */
    public static final Map<String, String> LABELS = Map.of(EMPLOYMENT, "Emploi en entreprise", INTERNSHIP, "Stage", FREELANCE,
            "Mission freelance", CLIENT, "Projet client (freelance)", PERSONAL, "Projet personnel", ACADEMIC, "Projet d’études",
            DIPLOMA, "Diplôme", CERTIFICATION, "Certification");

    /** sure: the words of the entry say it; otherwise the person is asked to confirm. type: empty when nothing says it. */
    public record Guess(String type, boolean sure) {
    }

    private static final Pattern FREELANCE_WORDS = Pattern.compile("\\b(?:free-?lance\\w*|independante?s?|auto-?entrepreneure?|micro-?entrepreneure?"
            + "|self-?employed|a mon compte|portage salarial|upwork|fiverr|malt"
            + "|independent (?:software |web |full[- ]?stack )?(?:developer|contractor|consultant|engineer)|profession liberale|contractor"
            + "|clients? (?:divers|varies|multiples|internationaux)|(?:divers|differents|plusieurs|various|multiple|several) clients?)\\b");
    private static final Pattern INTERNSHIP_WORDS = Pattern.compile("\\b(?:stages?|stagiaires?|intern|internships?|pfe|alternance|alternante?"
            + "|trainee|apprentie?)\\b");
    private static final Pattern CLIENT_WORDS = Pattern.compile("\\b(?:free-?lance\\w*|clients?|customer|contrat|mission|commande|upwork|fiverr|malt)\\b");
    private static final Pattern ACADEMIC_WORDS = Pattern.compile("\\b(?:ecole|universit\\w+|faculte|institut|academi\\w+|school|university|college"
            + "|pfe|pfa|fin d'etudes?|etudes|(?<!en )cours|semestre|esprit|insat|enis|enit|ensi|iset|isi|isg|supcom|sup'com|tek-?up|issat|fst|isamm)\\b");
    private static final Pattern PERSONAL_WORDS = Pattern.compile("\\b(?:perso|personnels?|personal|open[- ]?source|side project|github|gitlab)\\b");
    private static final Pattern CERTIFICATION_WORDS = Pattern.compile("\\b(?:certif\\w*|attestation|badge)\\b");
    private static final Pattern FREELANCE_SAID = Pattern.compile("\\bfree-?lance\\b");

    private static final Map<String, Pattern> TOLD = Map.of(
            FREELANCE, Pattern.compile("\\bfree-?lance\\w*\\b|\\bpour (?:un|une|des|mon|mes|plusieurs|divers|differents) (?:[a-z-]+ )?clients?\\b|\\bmission pour\\b"
                    + "|\\ba mon compte\\b|auto-?entrepreneur|\\bupwork\\b|\\bfiverr\\b|\\bmalt\\b|\\bfor (?:a|my|several|an?) (?:[a-z-]+ )?clients?\\b"),
            PERSONAL, Pattern.compile("\\bprojets? perso\\w*|\\bpersonal projects?\\b|\\bside projects?\\b|\\bpour moi(?:-| )?meme\\b|\\bpour apprendre\\b|open[- ]source"),
            ACADEMIC, Pattern.compile("projets? (?:d'etudes?|scolaires?|universitaires?|academiques?|de fin d'etudes?|de classe|d'ecole)|\\bpf[ae]\\b|academic project"
                    + "|\\ba l'(?:ecole|universite|institut|esprit|insat)\\b|\\bpendant mes etudes\\b"),
            INTERNSHIP, Pattern.compile("\\b(?:en|mon|un|d'un|pendant (?:un|mon)|lors d'un) stage\\b|\\bstagiaire\\b|\\binternship\\b"),
            EMPLOYMENT, Pattern.compile("\\bsalariee?\\b|\\ben cd[id]\\b|\\bemployee? (?:chez|par|de)\\b|\\bmon (?:travail|emploi|poste)\\b|\\bje travaille (?:chez|pour)\\b"
                    + "|\\bemployed (?:at|by)\\b|\\bmy (?:job|employer)\\b"));

    private Work() {
    }

    /**
     * What the person says of their own work in an answer, by the words that leave no doubt (« pour un client », « en stage »).
     * Nothing said, or two things at once: not sure, they are asked.
     */
    public static Guess told(String kind, String answer) {
        String t = Facts.norm(answer == null ? "" : answer);
        List<String> found = TOLD.entrySet().stream().filter(e -> e.getValue().matcher(t).find()).map(Map.Entry::getKey).sorted().toList();
        if (found.size() != 1) {
            return new Guess("", false);
        }
        String type = FREELANCE.equals(found.getFirst()) && "project".equals(kind) ? CLIENT : found.getFirst();
        return known(kind, type) ? new Guess(type, true) : new Guess("", false);
    }

    public static boolean known(String kind, String type) {
        return TYPES.getOrDefault(kind == null ? "" : kind, List.of()).contains(type);
    }

    /** Work done for clients, outside any employment contract. */
    public static boolean freelance(String type) {
        return FREELANCE.equals(type) || CLIENT.equals(type);
    }

    public static Guess guess(String kind, String title, String org, String text) {
        String head = Facts.norm((title == null ? "" : title) + " \n " + (org == null ? "" : org));
        return switch (kind == null ? "" : kind) {
            case "job" -> {
                if (INTERNSHIP_WORDS.matcher(head).find()) {
                    yield new Guess(INTERNSHIP, true);
                }
                if (FREELANCE_WORDS.matcher(head).find() || FREELANCE_SAID.matcher(Facts.norm(text == null ? "" : text)).find()) {
                    yield new Guess(FREELANCE, true);
                }
                // A job that names no company is work, but nothing says it was inside one
                yield new Guess(org == null || org.isBlank() ? "" : EMPLOYMENT, false);
            }
            case "project" -> {
                if (ACADEMIC_WORDS.matcher(head).find()) {
                    yield new Guess(ACADEMIC, true);
                }
                if (CLIENT_WORDS.matcher(head).find()) {
                    yield new Guess(CLIENT, true);
                }
                yield PERSONAL_WORDS.matcher(head).find() ? new Guess(PERSONAL, true) : new Guess("", false);
            }
            case "education" -> new Guess(CERTIFICATION_WORDS.matcher(head).find() ? CERTIFICATION : DIPLOMA, true);
            default -> new Guess("", false);
        };
    }

    /** The type to keep: the person's own word, else what the entry says, else what was proposed, to confirm. */
    public static Guess settle(String kind, String type, boolean sure, String title, String org, String text) {
        boolean valid = known(kind, type);
        if (valid && sure) {
            return new Guess(type, true);
        }
        Guess g = guess(kind, title, org, text);
        return g.sure() || !valid ? g : new Guess(type, false);
    }
}
