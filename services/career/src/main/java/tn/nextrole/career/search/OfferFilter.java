package tn.nextrole.career.search;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tn.nextrole.career.apply.Facts;
import tn.nextrole.career.path.Experience;

/**
 * Why an offer fits or not what a person asked of « Candidatures automatiques »: the job, then what the offer really says
 * (contract, hours, work mode, place, years, language, skills), not its title alone. Each refusal has one plain reason that
 * the person reads in « Écartées ». Pure: no database, no AI.
 */
public final class OfferFilter {

    /**
     * What the person asks for.
     *
     * @param jobs      job titles and their other names: the settings' ones and the jobs chosen in « Mes métiers »
     * @param excluded  words they never want in a title
     * @param contracts cdi, cdd, sivp, stage, freelance; empty: any work contract, never a student's one
     * @param modes     onsite, hybrid, remote; empty: all. An offer that does not say is on site.
     * @param hours     any, full or part
     * @param years     their years of development without the freelance ones: what counts for an offer that is not a freelance mission
     * @param freelance all their years, freelance included: what counts for a freelance mission
     * @param languages the languages their CV and profile show, normalized (« allemand »)
     */
    public record Wants(String zone, List<String> jobs, List<String> excluded, List<String> cities, List<String> contracts,
                        List<String> modes, String hours, double years, double freelance, Set<String> languages) {

        boolean students() {
            return contracts.contains("stage");
        }
    }

    /** reason: null when the offer passes; byText: its title is not one of the jobs, its content is. */
    public record Verdict(String reason, String detail, boolean byText) {

        public boolean ok() {
            return reason == null;
        }
    }

    /** One offer as the filter reads it; text: normalized, the title and the whole description. */
    record Seen(String title, String type, String zone, List<String> contracts, boolean remote, OfferFacts.Facts facts, String text,
                String place, Facts.Match match) {
    }

    /** Below this match with the CV, an offer that names skills never gets an automatic application. */
    static final int MIN_SCORE = 40;
    /** An offer whose title says little (« Ingénieur informatique ») passes when its content is this close to the CV. */
    static final int TEXT_SCORE = 60;
    static final int TEXT_SKILLS = 4;

    private static final Pattern STUDENT_TITLE = Pattern.compile("\\b(?:stages?|stagiaires?|pfe\\d*|sfe\\d*|intern|interns|internships?|trainees?|"
            + "traineeships?|alternance|alternante?s?|apprentie?s?|apprentissage|etudiante?s?|students?|werkstudent|fin d'etudes?)\\b");
    private static final Pattern STUDENT_TYPE = Pattern.compile("\\b(?:stage|intern|internship|trainee|pfe\\d*|alternance|apprentissage)\\b");
    private static final Pattern STUDENT_TEXT = Pattern.compile("\\b(?:offres? de stage|sujets? de stage|sujets? (?:de )?pfe|offres? (?:de )?pfe|"
            + "stage d'ete|stage remunere|stage de pre-?embauche|duree du stage|internship (?:program|position|opportunity|offer)|"
            + "looking for an? intern|recherch\\w+ (?:une?|des|\\d+) stagiaires?|contrat de stage)\\b");
    /** « Expérience (stage de fin d'études inclus) » is not a student offer: these words count at the top of the text only. */
    private static final Pattern STUDENT_TOP = Pattern.compile("\\b(?:stage|projet) de fin d'etudes\\b|\\bstage pfe\\b");
    static final int LEAD_YEARS = 5;
    static final int SENIOR_YEARS = 3;
    private static final Pattern LEAD_TITLE = Pattern.compile("\\b(?:lead|leader|leads|head of|chef (?:de projet|d'equipe|de service|de pole)|"
            + "manager|managers|responsable (?:d'equipe|technique|du pole|de l'equipe|developpement|it|informatique)|directeur|directrice|director|"
            + "principal|architecte|architect|cto|vp)\\b");
    private static final Pattern SENIOR_TITLE = Pattern.compile("\\b(?:senior|seniors|sr|confirmee?s?|experimentee?s?|experte?s?|staff)\\b");
    private static final Pattern JUNIOR_TITLE = Pattern.compile("\\b(?:junior|juniors|jr|debutante?s?|medium|intermediaire|mid|entry)\\b");
    private static final Pattern PART = Pattern.compile("\\b(?:temps partiel|part[- _]time|mi[- ]temps|half[- ]time)\\b");
    private static final Pattern FULL = Pattern.compile("\\b(?:temps plein|plein temps|temps complet|full[- _]time)\\b");

    /** Languages few people here speak, and how offers ask for them. French, English and Arabic never leave an offer out. */
    private static final Map<String, String> LANGUAGES = Map.of("allemand", "allemande?|german|deutsch", "italien", "italienn?e?|italian",
            "espagnol", "espagnole?|spanish", "neerlandais", "neerlandaise?|dutch", "portugais", "portugaise?|portuguese",
            "turc", "turque?|turkish", "chinois", "chinoise?|chinese|mandarin", "russe", "russe|russian");
    private static final String ASKED = "courante?|couramment|fluent|fluently|maitrise\\w*|exigee?|obligatoire|required|mandatory|native|"
            + "natif|bilingue|bilingual|parfaite?(?:ment)?|parlant|speaking|speaker|niveau|b2|c1|c2|indispensable";
    private static final Pattern OPTIONAL = Pattern.compile("\\b(?:un plus|atout|plus apprecie|apprecie|souhaitee?|nice to have|a plus|is a plus|"
            + "optional|bonus|serait|facultati\\w+)\\b");

    private OfferFilter() {
    }

    static Verdict check(Wants w, Seen o) {
        String title = Facts.norm(o.title());
        Facts.Match m = o.match();
        int asked = m.matched().size() + m.missing().size();
        boolean byText = !Text.precise(o.title(), w.jobs());
        if (byText && (m.score() < TEXT_SCORE || m.matched().size() < TEXT_SKILLS)) {
            return no("title", "Ce n’est pas un de vos métiers.");
        }
        if (!w.students() && student(o)) {
            return no("student", "Stage, PFE ou alternance.");
        }
        String excluded = w.excluded().stream().filter(x -> names(title, x)).findFirst().orElse(null);
        if (excluded != null) {
            return no("title_excluded", "Le titre contient « " + excluded + " ».");
        }
        if (!w.contracts().isEmpty() && !o.contracts().isEmpty() && o.contracts().stream().noneMatch(w.contracts()::contains)) {
            return no("contract", "Contrat proposé : " + String.join(", ", o.contracts().stream()
                    .map(c -> SearchService.CONTRACT_LABELS.getOrDefault(c, c)).toList()) + ".");
        }
        boolean part = PART.matcher(o.text()).find() || PART.matcher(Facts.norm(o.type())).find();
        boolean full = FULL.matcher(o.text()).find() || FULL.matcher(Facts.norm(o.type())).find();
        if ("full".equals(w.hours()) && part && !full) {
            return no("hours", "Poste à temps partiel.");
        }
        if ("part".equals(w.hours()) && !part) {
            return no("hours", full ? "Poste à temps plein." : "L’offre ne parle pas de temps partiel.");
        }
        String mode = o.facts().mode() != null ? o.facts().mode() : o.remote() ? "remote" : "onsite";
        if (!w.modes().isEmpty() && !w.modes().contains(mode)) {
            return no("mode", switch (mode) {
                case "remote" -> "Poste à distance.";
                case "hybrid" -> "Poste hybride.";
                default -> o.facts().mode() == null ? "L’offre ne parle pas de télétravail." : "Poste sur place.";
            });
        }
        if (!placeOk(w, o, mode)) {
            return no("place", "Lieu : " + (o.place().isBlank() ? "non précisé" : cut(o.place().strip(), 80)) + ".");
        }
        Integer years = o.facts().minYears();
        boolean mission = o.contracts().contains("freelance") || Experience.freelanceOffer(o.title(), o.text());
        double counted = mission ? Math.max(w.years(), w.freelance()) : w.years();
        if (years != null && years - counted > 2) {
            return no("years", "L’offre demande " + years + " ans d’expérience, votre parcours en montre "
                    + (counted < 1 ? "moins d’un" : String.valueOf((int) Math.round(counted)))
                    + (!mission && w.freelance() > w.years() ? " hors freelance (il compte seulement pour une mission freelance)." : "."));
        }
        Integer level = level(title);
        if (level != null && level - counted > 0.5) {
            return no("level", "Poste de " + (level >= LEAD_YEARS ? "lead ou de chef d’équipe" : "profil senior") + " : il demande en général "
                    + level + " ans en entreprise, votre parcours en montre " + (counted < 1 ? "moins d’un" : String.valueOf((int) Math.round(counted)))
                    + (!mission && w.freelance() > w.years() ? " hors freelance" : "") + ". Une candidature spontanée chez cette entreprise a plus de chances.");
        }
        String language = language(o.text(), w.languages());
        if (language != null) {
            return no("language", "L’offre demande une langue que votre profil ne montre pas : " + language + ".");
        }
        if (asked > 0 && m.score() < MIN_SCORE) {
            return no("skills", "Vous montrez " + m.matched().size() + (m.matched().size() > 1 ? " compétences" : " compétence") + " sur "
                    + asked + " citées.");
        }
        return new Verdict(null, null, byText);
    }

    /** A stage, a PFE, an alternance: from the title, the contract or clear words of the text. */
    static boolean student(Seen o) {
        String title = Facts.norm(o.title());
        if (STUDENT_TITLE.matcher(title).find() || STUDENT_TYPE.matcher(Facts.norm(o.type())).find()) {
            return true;
        }
        String text = o.text();
        return STUDENT_TEXT.matcher(text.substring(0, Math.min(text.length(), 2500))).find()
                || STUDENT_TOP.matcher(text.substring(0, Math.min(text.length(), 400))).find();
    }

    /** An excluded word as a whole word, or the start of a longer one (« commercial » leaves « commerciale » out). */
    private static boolean names(String title, String word) {
        String w = Facts.norm(word);
        return w.length() >= 2 && (Facts.hasIn(title, w) || w.length() >= 5 && (" " + title.replaceAll("[^a-z0-9+#.]+", " ")).contains(" " + w));
    }

    /** One of the cities, the same urban area (Ariana is Tunis), a remote job, or an offer that names no city. */
    private static boolean placeOk(Wants w, Seen o, String mode) {
        if (w.cities().isEmpty() || "remote".equals(mode)) {
            return true;
        }
        String place = " " + Text.words(o.place()) + " ";
        String area = Duplicates.city(o.place());
        for (String c : w.cities()) {
            String city = Text.words(c);
            if (!city.isBlank() && place.contains(" " + city + " ") || !area.isEmpty() && area.equals(Duplicates.city(c))) {
                return true;
            }
        }
        // « Tunisie » alone: the offer does not say the city, the person reads it before sending
        return area.isEmpty() && "tunisia".equals(o.zone()) && place.strip().matches("|tunisie|tunisia|toute la tunisie|grand tunis");
    }

    /** A language the offer requires and the person does not show; null when there is none. */
    static String language(String text, Set<String> known) {
        for (Map.Entry<String, String> l : LANGUAGES.entrySet()) {
            if (known.contains(l.getKey())) {
                continue;
            }
            Matcher m = Pattern.compile("\\b(?:" + l.getValue() + ")\\b").matcher(text);
            while (m.find()) {
                String around = text.substring(Math.max(0, m.start() - 40), Math.min(text.length(), m.end() + 40));
                if (Pattern.compile("\\b(?:" + ASKED + ")\\b").matcher(around).find() && !OPTIONAL.matcher(around).find()) {
                    return l.getKey();
                }
            }
        }
        return null;
    }

    /** The years a title asks without saying it: a lead (or a manager) five, a senior three; a junior or medium post none. */
    static Integer level(String normalizedTitle) {
        if (JUNIOR_TITLE.matcher(normalizedTitle).find()) {
            return null;
        }
        if (LEAD_TITLE.matcher(normalizedTitle).find()) {
            return LEAD_YEARS;
        }
        return SENIOR_TITLE.matcher(normalizedTitle).find() ? Integer.valueOf(SENIOR_YEARS) : null;
    }

    private static Verdict no(String reason, String detail) {
        return new Verdict(reason, cut(detail, 300), false);
    }

    static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max).strip() + "…";
    }

    /** The languages of {@link #LANGUAGES} a person's CV and profile name, for {@link Wants#languages}. */
    public static Set<String> spoken(String facts) {
        String text = Facts.norm(facts);
        return LANGUAGES.entrySet().stream().filter(l -> Pattern.compile("\\b(?:" + l.getValue() + ")\\b").matcher(text).find())
                .map(Map.Entry::getKey).collect(Collectors.toUnmodifiableSet());
    }
}
