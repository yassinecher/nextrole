package tn.nextrole.ai.model;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/** The tasks coach and career ask for, with what the admin reads about each one (S18). */
public final class Tasks {

    public record Task(String id, String label, String hint) {
    }

    /** The chain of every task that has none of its own. */
    public static final String DEFAULT = "*";

    /** A few words at each pause of a voice call: not counted in the daily allowance, and useless after a few seconds. */
    public static final String LISTEN = "practice.listen";

    public static final List<Task> ALL = List.of(
            new Task("onboarding.interview", "Entretien de départ : questions de relance", "Court, fréquent. Sans chaîne propre, le modèle le plus rapide passe en premier."),
            new Task("cv.write", "Rédaction du CV", "Une longue réponse JSON en français : un modèle solide."),
            new Task("cv.translate", "Traduction du CV", "Des textes du CV traduits, en JSON. Sans chaîne propre : celle de la rédaction du CV."),
            new Task("cv.import", "Import d’un CV (PDF ou Word)", "Un JSON du parcours, fidèle au texte du CV."),
            new Task("offer.read", "Lecture d’une offre collée", "Un petit JSON : poste, entreprise, ville, compétences."),
            new Task("cv.offer", "CV pour une offre", "Un plan JSON court, vérifié contre le CV."),
            new Task("letter.write", "Lettre de motivation", "Un texte de 150 à 200 mots, bien écrit."),
            new Task("offer.match", "Offres : correspondance avec le CV", "Un score et trois raisons, en JSON."),
            new Task("followup.write", "Relance d’une candidature", "Un message court et poli."),
            new Task("interview.prep", "Préparer l’entretien", "Questions probables et points à préparer, en JSON."),
            new Task("practice.questions", "Salle d’entraînement : questions", "Des questions d’entretien réelles pour une offre. Sans chaîne propre, le modèle le plus rapide passe en premier."),
            new Task("practice.feedback", "Salle d’entraînement : avis sur une réponse", "Un avis court sur le fond de la réponse. Sans chaîne propre, le modèle le plus rapide passe en premier."),
            new Task(LISTEN, "Salle d’entraînement : écoute en direct", "Très court, à chaque pause du candidat. Sans chaîne propre, le modèle le plus rapide passe en premier."),
            new Task("exercise.questions", "Exercice d’un coach : questions", "Questions à partir de l’offre et des notes du coach."),
            new Task("report.write", "Compte rendu d’une séance de coaching", "Un résumé JSON court, à partir de la grille du coach."),
            new Task("career.growth", "Progresser : certifications, projets et feuille de route",
                    "Un JSON moyen : choisit seulement dans le catalogue, vérifié par le code."),
            new Task("github.review", "Revue d’un projet GitHub du candidat",
                    "Un JSON court : avis d’une recruteuse sur le README et les fichiers, vérifié par le code."),
            new Task("cv.review", "Revue d’un CV et corrections",
                    "Un JSON moyen : avis et corrections du texte, sans fait nouveau, vérifiés par le code."),
            new Task("cv.chat", "Chat RH : corriger le CV en discutant",
                    "Un JSON moyen, vérifié par le code. Sans chaîne propre, le modèle le plus rapide passe en premier."),
            new Task("cv.target", "CV par objectif : choix, ordre, questions",
                    "Un JSON moyen : choisit et reformule seulement les faits du CV, vérifié par le code."),
            new Task("career.paths", "Mes métiers : les métiers possibles",
                    "Un long JSON : métiers, compétences demandées, questions. Le niveau est calculé par le code. Un modèle solide."),
            new Task("career.plan", "Mes métiers : projets et certifications d’un métier",
                    "Un JSON moyen : choisit les certifications seulement dans le catalogue, vérifié par le code."),
            new Task("career.interview", "Mes métiers : questions d’entretien et réponses",
                    "Un long JSON : questions techniques, cas, code, architecture, comportement."),
            new Task("career.answer", "Mes métiers : mettre au propre une réponse",
                    "Court : réécrit la réponse du candidat sans rien ajouter, vérifié par le code."),
            new Task("apply.select", "Candidatures automatiques : choix des offres",
                    "Un JSON court : lit les exigences de plusieurs offres et dit lesquelles vont au candidat."),
            new Task("apply.package", "Candidatures automatiques : lettre et e-mail",
                    "Un JSON court : la lettre et l’e-mail d’une offre, vérifiés contre le CV."),
            new Task("company.read", "Entreprise : ce qu’elle fait, d’après son site",
                    "Un petit JSON : activité, technologies, métiers cités. Vérifié contre les pages, gardé 90 jours pour tous."),
            new Task("company.jobs", "Entreprise : ses offres, d’après sa page carrières",
                    "Un JSON moyen : les offres que la page publie, avec leurs mots. Un titre absent de la page est écarté par le code."),
            new Task("apply.questions", "Candidature : questions tirées d’une offre",
                    "Un JSON court : au plus 4 questions sur ce que l’offre demande et que le CV ne montre pas assez."),
            new Task("github.project", "Profil : un dépôt GitHub décrit pour le CV",
                    "Un JSON moyen : ce qui est vraiment fait dans le dépôt, avec le fichier qui le prouve. Vérifié par le code."),
            new Task("profile.document", "Profil : un rapport de projet lu pour le CV",
                    "Un JSON moyen : ce que le rapport dit que la personne a fait, avec la phrase qui le prouve. Vérifié par le code."),
            new Task("assistant.plan", "Assistant carrière : quoi lire pour répondre",
                    "Très court, en JSON. Sans chaîne propre, le modèle le plus rapide passe en premier."),
            new Task("assistant.answer", "Assistant carrière : réponse",
                    "Une réponse courte, tirée des données du candidat. Sans chaîne propre, le modèle le plus rapide passe en premier."));

    /** Somebody waits for the answer in front of the screen, as in a conversation. */
    private static final Set<String> LIVE = Set.of("onboarding.interview", "practice.questions", "practice.feedback", LISTEN, "cv.chat",
            "assistant.plan", "assistant.answer", "career.answer", "apply.questions", "github.project", "profile.document");

    private Tasks() {
    }

    /** A task without a chain of its own uses this one's before the default chain. */
    public static final java.util.Map<String, String> SAME_CHAIN_AS = java.util.Map.of("cv.translate", "cv.write");

    public static boolean live(String id) {
        return LIVE.contains(id);
    }

    public static Optional<Task> find(String id) {
        return ALL.stream().filter(t -> t.id().equals(id)).findFirst();
    }

    public static boolean known(String id) {
        return DEFAULT.equals(id) || find(id).isPresent();
    }
}
