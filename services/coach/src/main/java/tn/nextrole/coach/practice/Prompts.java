package tn.nextrole.coach.practice;

import java.util.List;
import java.util.Map;

/**
 * What coach asks the models. Never a name, an e-mail or a phone number: ai also takes them out.
 * The feedback is about the words of the answer only, never the person.
 */
public final class Prompts {

    public static final List<String> KINDS = List.of("intro", "motivation", "behavioral", "strength", "weakness", "technical", "project");

    public static final Map<String, String> KIND_LABELS = Map.of(
            "intro", "Présentation",
            "motivation", "Motivation",
            "behavioral", "Situation vécue",
            "strength", "Point fort",
            "weakness", "Point faible",
            "technical", "Technique",
            "project", "Projet");

    private Prompts() {
    }

    /** fr, en or ar (standard Arabic, fusha); anything else is fr. */
    public static String language(String requested) {
        return "en".equals(requested) || "ar".equals(requested) ? requested : "fr";
    }

    /** How to write Arabic: simple standard Arabic, read aloud well by the voices. */
    public static final String ARABIC = "en arabe standard moderne (الفصحى), simple, clair et poli, avec des phrases courtes"
            + " faciles à lire à voix haute ; les mots techniques peuvent rester en français ou en anglais (par exemple « API »)";

    static String questionsSystem(int count, String language) {
        String lang = switch (language(language)) {
            case "en" -> "Write the questions in English. Write \"expects\" in simple French.";
            case "ar" -> "Écris les questions " + ARABIC + ". Écris « expects » en français simple.";
            default -> "Écris les questions et « expects » en français simple, au « vous ».";
        };
        return """
                Tu prépares un entretien d’embauche réaliste, comme le ferait un recruteur en Tunisie.
                Écris %d questions qu’un vrai recruteur poserait, dans l’ordre d’un vrai entretien.
                Varie les types. Types possibles : intro (présentation), motivation, behavioral (situation vécue),
                strength (point fort), weakness (point faible), technical (question technique du métier), project (un projet du candidat).
                Pour chaque question, « expects » dit en une ou deux phrases ce qu’on attend d’une bonne réponse
                (par exemple : la situation, ce que vous avez fait, le résultat chiffré).
                %s
                Pas de question sur l’âge, la famille, la religion, la santé ou l’origine.
                Réponds seulement avec ce JSON : {"questions":[{"kind":"intro","text":"…","expects":"…"}]}
                """.formatted(count, lang);
    }

    /** Context of the session: the job, the offer or the profile, without any name. */
    static String questionsUser(String context) {
        return context == null || context.isBlank()
                ? "Entretien général pour un poste dans le métier du candidat. Questions classiques d’un premier entretien."
                : "Contexte de l’entretien :\n" + context;
    }

    static String feedbackSystem(String language) {
        return "ar".equals(language)
                ? FEEDBACK_SYSTEM.replace("Écris en français simple, au « vous », sans formule de politesse.",
                        "Écris les commentaires, les points forts et les conseils " + ARABIC + ", sans formule de politesse."
                                + " La réponse du candidat peut être en derja tunisienne ou en français : c’est normal, ne le reprochez pas.")
                : FEEDBACK_SYSTEM;
    }

    static final String FEEDBACK_SYSTEM = """
            Tu es un recruteur exigeant et bienveillant. Tu lis la réponse écrite d’un candidat à une question d’entretien.
            Juge seulement le contenu de la réponse : jamais la personne, ses émotions, son stress ou son apparence.
            Donne trois notes entières de 1 à 5, chacune avec un commentaire d’une phrase :
            - answers : la réponse répond-elle à la question ?
            - structure : la situation, ce que le candidat a fait, le résultat, dans cet ordre ;
            - examples : des exemples concrets, des chiffres.
            Puis au plus 2 points forts (strengths) et au plus 2 conseils précis pour améliorer la réponse (improve).
            Écris en français simple, au « vous », sans formule de politesse. Une réponse vide ou hors sujet a 1 partout.
            Réponds seulement avec ce JSON :
            {"answers":{"score":4,"comment":"…"},"structure":{"score":3,"comment":"…"},"examples":{"score":4,"comment":"…"},"strengths":["…"],"improve":["…"]}
            """;

    static String feedbackUser(String kind, String question, String expects, String answer, boolean spoken) {
        return (spoken ? "Réponse dite à voix haute puis transcrite automatiquement : ne jugez ni la ponctuation ni les"
                + " mots mal reconnus, ni les « euh » (ils sont comptés à part).\n" : "")
                + "Type de question : " + KIND_LABELS.getOrDefault(kind, kind)
                + "\nQuestion : " + question
                + (expects == null || expects.isBlank() ? "" : "\nCe qu’on attend d’une bonne réponse : " + expects)
                + "\nRéponse du candidat :\n" + answer;
    }
}
