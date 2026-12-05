package tn.nextrole.career.interview;

import java.util.List;
import tn.nextrole.career.context.CandidateContext.Known;

/**
 * The six themes of the onboarding interview (S23), each with its first question in French and in
 * English, how many follow-ups the AI may add, and what the theme fills in the profile.
 */
final class Themes {

    record Theme(int n, String label, String questionFr, String questionEn, int followUps, String fills) {

        String question(String language) {
            return switch (language == null ? "fr" : language) {
                case "en" -> questionEn;
                case "ar" -> ARABIC_QUESTIONS.get(n);
                default -> questionFr;
            };
        }
    }

    static final List<Theme> ALL = List.of(
            new Theme(0, "Votre objectif",
                    "Quel poste cherchez-vous en ce moment, et dans quelle ville aimeriez-vous travailler ?",
                    "What job are you looking for right now, and in which city would you like to work?", 2,
                    "profile.target (le poste visé), profile.alsoOpen (d’autres postes possibles), profile.city"),
            new Theme(1, "Formation",
                    "Parlez-moi de vos études : le diplôme, l’école et les années.",
                    "Tell me about your studies: the degree, the school and the years.", 2,
                    "entries de kind education : le diplôme (title), l’école (org), la ville (place), les années (dates)"),
            new Theme(2, "Expériences",
                    "Parlez-moi de votre dernière expérience : un stage, un emploi ou une mission. Qu’avez-vous fait, concrètement ?",
                    "Tell me about your last experience: an internship, a job or an assignment. What did you actually do?", 3,
                    "entries de kind job : le poste (title), l’entreprise (org), la ville (place), les dates, ce qui a été fait (bullets), les outils (tools)"),
            new Theme(3, "Projets",
                    "Racontez un projet qui compte pour vous : le but, votre rôle, les outils et le résultat.",
                    "Tell me about a project that matters to you: the goal, your role, the tools and the result.", 3,
                    "entries de kind project : le nom (title), le cadre (org), les dates, ce qui a été fait (bullets), les outils (tools)"),
            new Theme(4, "Compétences et langues",
                    "Quels outils et quelles compétences maîtrisez-vous le mieux ? Et quelles langues parlez-vous ?",
                    "Which tools and skills do you know best? And which languages do you speak?", 2,
                    "skills (name, group, evidence : où le candidat l’a utilisé), languages (name, level)"),
            new Theme(5, "Préférences",
                    "Pour finir : quel contrat cherchez-vous, sur site ou à distance, et quand pouvez-vous commencer ?",
                    "To finish: which contract are you looking for, on site or remote, and when can you start?", 2,
                    "profile.contracts, profile.workModes, profile.available, profile.priorities"));

    /** The same six first questions in simple standard Arabic (fusha): the voices read it well. */
    static final List<String> ARABIC_QUESTIONS = List.of(
            "ما هو العمل الذي تبحث عنه حاليًا؟ وفي أيّ مدينة تودّ أن تعمل؟",
            "حدّثني عن دراستك: الشهادة، والمدرسة أو الجامعة، والسنوات.",
            "حدّثني عن آخر تجربة مهنية لك: تربّص، أو عمل، أو مهمّة. ماذا فعلت بالضبط؟",
            "حدّثني عن مشروع يهمّك: هدفه، ودورك فيه، والأدوات التي استعملتها، والنتيجة.",
            "ما هي الأدوات والمهارات التي تتقنها أكثر؟ وما هي اللغات التي تتحدّثها؟",
            "لنُكمل: ما نوع العقد الذي تفضّله، العمل في المكتب أم عن بُعد، ومتى يمكنك أن تبدأ؟");

    static final int LAST = ALL.size() - 1;

    /** Shorter first questions, when the profile or the CV already gives half of the theme: {fr, en, ar}. */
    private static final String[] CITY_ONLY = {"Dans quelle ville aimeriez-vous travailler ?",
            "In which city would you like to work?", "في أيّ مدينة تودّ أن تعمل؟"};
    private static final String[] TARGET_ONLY = {"Quel poste cherchez-vous en ce moment ?",
            "What job are you looking for right now?", "ما هو العمل الذي تبحث عنه حاليًا؟"};
    private static final String[] LANGUAGES_ONLY = {"Quelles langues parlez-vous, et à quel niveau ?",
            "Which languages do you speak, and how well?", "ما هي اللغات التي تتحدّثها، وما هو مستواك فيها؟"};
    private static final String[] SKILLS_ONLY = {"Quels outils et quelles compétences maîtrisez-vous le mieux ?",
            "Which tools and skills do you know best?", "ما هي الأدوات والمهارات التي تتقنها أكثر؟"};
    private static final String[] START_ONLY = {"Quand pouvez-vous commencer ?", "When can you start?", "متى يمكنك أن تبدأ؟"};

    private Themes() {
    }

    /** The profile or the CV already answers the whole theme: it is not asked. */
    static boolean known(int theme, Known k) {
        return switch (theme) {
            case 0 -> k.target() && k.city();
            case 1 -> k.education();
            case 2 -> k.jobs();
            case 3 -> k.projects();
            case 4 -> k.skills() && k.languages();
            default -> k.contracts() && k.workModes() && k.available();
        };
    }

    /** The first question of a theme, asking only for what is not known yet. */
    static String firstQuestion(int theme, Known k, String language) {
        int l = "en".equals(language) ? 1 : "ar".equals(language) ? 2 : 0;
        if (theme == 0 && k.target() != k.city()) {
            return (k.target() ? CITY_ONLY : TARGET_ONLY)[l];
        }
        if (theme == 4 && k.skills() != k.languages()) {
            return (k.skills() ? LANGUAGES_ONLY : SKILLS_ONLY)[l];
        }
        if (theme == 5 && k.contracts() && k.workModes()) {
            return START_ONLY[l];
        }
        return ALL.get(theme).question(language);
    }

    /** The next theme after {@code theme} that is not known yet; -1 when none is left. */
    static int next(int theme, Known k) {
        for (int n = theme + 1; n <= LAST; n++) {
            if (!known(n, k)) {
                return n;
            }
        }
        return -1;
    }

    static String system(String language) {
        String lang = switch (language == null ? "fr" : language) {
            case "en" -> "Write followUp and every text of the proposal in simple English.";
            case "ar" -> "L’entretien est en arabe. Écris followUp en arabe standard moderne (الفصحى), simple, clair et poli,"
                    + " en phrases courtes faciles à lire à voix haute. Le candidat peut répondre en derja tunisienne ou en français :"
                    + " c’est normal."
                    + " Mais écris tous les textes de la proposition (y compris quote) en français simple : c’est le CV."
                    + " Traduis fidèlement ce que le candidat a dit, sans rien ajouter.";
            default -> "Écris followUp et les textes de la proposition en français simple, au « vous ».";
        };
        return """
                Tu mènes l’« entretien de départ » d’un candidat en Tunisie. Le but : remplir son profil avec ses propres mots, pour faire son CV.
                Tu reçois le thème, ce qu’on sait déjà du candidat (son profil et son CV), l’échange de ce thème et la dernière réponse.
                1. « proposal » : ce que la dernière réponse apprend pour le profil. Seulement ce que le candidat a dit :
                   rien d’inventé, aucun chiffre, outil, diplôme ou entreprise qu’il n’a pas cités. Si la réponse n’apprend rien, mets null.
                   Format, avec seulement les champs utiles :
                   {"profile":{"target":"","alsoOpen":"","city":"","available":"","priorities":"","workModes":["onsite|hybrid|remote"],"contracts":["cdi|cdd|sivp|stage|alternance|freelance"]},
                    "entries":[{"kind":"education|job|project","title":"","org":"","place":"","dates":"","text":"","bullets":[""],"tools":[""]}],
                    "skills":[{"name":"","group":"","evidence":""}],
                    "languages":[{"name":"","level":"native|fluent|professional|intermediate|basic"}],
                    "toCheck":["ce qui reste flou et que le candidat doit vérifier"],
                    "quote":"une phrase forte du candidat, mot pour mot"}
                   Les bullets commencent par un verbe d’action, une idée chacun. Une entrée déjà dans le profil n’est pas proposée à nouveau.
                2. « followUp » : une seule question de relance, courte, si une information importante manque pour ce thème
                   (les dates, le résultat, les outils, le rôle exact du candidat). Sinon null.
                   Ne redemande jamais ce qui a déjà été dit, ni ce qu’on sait déjà du candidat. Jamais de question sur l’âge, la famille, la religion, la santé ou l’origine.
                %s
                Réponds seulement avec ce JSON : {"proposal":{…} ou null,"followUp":"…" ou null}
                """.formatted(lang);
    }

    /** @param context what is already known about the candidate (the shared context, without the applications) */
    static String user(Theme theme, String context, List<String[]> exchange, int followUpsLeft) {
        StringBuilder b = new StringBuilder();
        b.append("Thème : ").append(theme.label()).append(" (à remplir : ").append(theme.fills()).append(")\n");
        b.append("Ce qu’on sait déjà du candidat :\n").append(context.isBlank() ? "rien pour l’instant" : context).append('\n');
        b.append("Échange de ce thème :\n");
        for (String[] qa : exchange) {
            b.append("Question : ").append(qa[0]).append('\n');
            b.append("Réponse : ").append(qa[1] == null ? "(pas de réponse)" : qa[1]).append('\n');
        }
        b.append(followUpsLeft > 0 ? "Relances encore possibles : " + followUpsLeft : "Plus de relance possible : followUp doit être null.");
        return b.toString();
    }
}
