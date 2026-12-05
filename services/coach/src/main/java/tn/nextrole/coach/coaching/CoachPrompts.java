package tn.nextrole.coach.coaching;

import java.util.List;
import java.util.stream.Collectors;
import tn.nextrole.coach.practice.Prompts;

/**
 * What a coach asks the models: questions for an exercise (S59) and a draft of a session report
 * (S55). Only the coach's notes and what the candidate shares, never a name. Nothing on emotions,
 * the voice or the face.
 */
final class CoachPrompts {

    private CoachPrompts() {
    }

    static String exerciseSystem(int count, String language, List<String> kinds) {
        String lang = switch (tn.nextrole.coach.practice.Prompts.language(language)) {
            case "en" -> "Write the questions in English. Write \"expects\" in simple French.";
            case "ar" -> "Écris les questions " + tn.nextrole.coach.practice.Prompts.ARABIC + ". Écris « expects » en français simple.";
            default -> "Écris les questions et « expects » en français simple, au « vous ».";
        };
        String types = kinds.stream().map(k -> k + " (" + Prompts.KIND_LABELS.getOrDefault(k, k) + ")")
                .collect(Collectors.joining(", "));
        return """
                Tu aides un coach en recrutement, en Tunisie, à préparer un exercice d’entretien pour un candidat.
                Écris %d questions réalistes, comme un vrai recruteur de cette entreprise les poserait.
                Types demandés : %s. Répartis les questions entre ces types.
                Pars seulement des sources données : les notes du coach sur l’entreprise et ses entretiens, la consigne
                du coach, les points faibles du candidat. N’invente ni entreprise, ni chiffre, ni outil absent des sources.
                Si les sources sont minces, pose des questions classiques du type demandé.
                Pour chaque question, « expects » dit en une phrase ce qu’on attend d’une bonne réponse, et « origin »
                dit d’où elle vient : "notes" (les notes du coach), "weakness" (les points faibles) ou "general".
                %s
                Pas de question sur l’âge, la famille, la religion, la santé ou l’origine.
                Réponds seulement avec ce JSON :
                {"questions":[{"kind":"technical","text":"%s","expects":"…","origin":"notes"}]}
                """.formatted(count, types, lang, Prompts.sample(language));
    }

    static String exerciseUser(String companyNotes, String instructions, String weaknesses, String language) {
        return "Notes du coach sur l’entreprise et ses entretiens :\n"
                + (companyNotes == null || companyNotes.isBlank() ? "aucune" : companyNotes)
                + "\n\nConsigne du coach pour le candidat :\n"
                + (instructions == null || instructions.isBlank() ? "aucune" : instructions)
                + "\n\nPoints faibles du candidat, d’après son entraînement :\n"
                + (weaknesses == null || weaknesses.isBlank() ? "non partagés" : weaknesses)
                + "\n" + Prompts.reminder(language);
    }

    static final String REPORT_SYSTEM = """
            Tu aides un coach à écrire le compte rendu d’une séance d’entraînement à l’entretien d’embauche.
            Pars seulement de la grille et des notes du coach. N’invente rien : ni chiffre, ni entreprise, ni outil.
            Ne parle jamais d’émotions, de stress, de voix, de visage ni d’apparence : seulement du contenu des réponses.
            Écris en français simple, au « vous » pour le message au candidat, sans son nom.
            Réponds seulement avec ce JSON :
            {"acquired":"…","toWork":"…","next":"…","message":"…"}
            acquired : ce qui est acquis, en une ou deux phrases ; toWork : ce qu’il faut travailler, en une ou deux phrases ;
            next : pour la prochaine fois, en une phrase ; message : un mot court et bienveillant au candidat, deux ou trois phrases.
            """;

    static String reportUser(String grid, String notes) {
        return "Grille de la séance (notes de 1 à 5) :\n" + grid
                + "\n\nNotes du coach :\n" + (notes == null || notes.isBlank() ? "aucune" : notes);
    }
}
