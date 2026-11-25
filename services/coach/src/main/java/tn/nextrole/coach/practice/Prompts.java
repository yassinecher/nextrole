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

    /** fr, en or tn (Tunisian Derja in Arabic letters); anything else is fr. */
    public static String language(String requested) {
        return "en".equals(requested) || "tn".equals(requested) ? requested : "fr";
    }

    /** How to write Derja: the way people speak in Tunis, in Arabic letters. */
    public static final String DERJA = "en derja tunisienne (le dialecte parlé à Tunis), écrite en lettres arabes, naturelle et polie,"
            + " comme un recruteur tunisien qui parle à un candidat ; les mots techniques restent en français ou en anglais"
            + " comme on les dit en Tunisie (par exemple « API », « base de données »)";

    static String questionsSystem(int count, String language) {
        String lang = switch (language(language)) {
            case "en" -> "Write the questions in English. Write \"expects\" in simple French.";
            case "tn" -> "Écris les questions " + DERJA + ". Écris « expects » en français simple.";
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
        return "tn".equals(language)
                ? FEEDBACK_SYSTEM.replace("Écris en français simple, au « vous », sans formule de politesse.",
                        "Écris les commentaires, les points forts et les conseils " + DERJA + ", sans formule de politesse."
                                + " La réponse du candidat est en derja : c’est normal, ne le reprochez pas.")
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
