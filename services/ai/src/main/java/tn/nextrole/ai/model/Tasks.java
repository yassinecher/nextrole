package tn.nextrole.ai.model;

import java.util.List;
import java.util.Optional;

/** The tasks coach and career ask for, with what the admin reads about each one (S18). */
public final class Tasks {

    public record Task(String id, String label, String hint) {
    }

    /** The chain of every task that has none of its own. */
    public static final String DEFAULT = "*";

    public static final List<Task> ALL = List.of(
            new Task("onboarding.interview", "Entretien de départ : questions de relance", "Court, fréquent : un modèle rapide suffit."),
            new Task("cv.write", "Rédaction du CV", "Une longue réponse JSON en français : un modèle solide."),
            new Task("cv.import", "Import d’un CV (PDF ou Word)", "Un JSON du parcours, fidèle au texte du CV."),
            new Task("offer.read", "Lecture d’une offre collée", "Un petit JSON : poste, entreprise, ville, compétences."),
            new Task("cv.offer", "CV pour une offre", "Un plan JSON court, vérifié contre le CV."),
            new Task("letter.write", "Lettre de motivation", "Un texte de 150 à 200 mots, bien écrit."),
            new Task("offer.match", "Offres : correspondance avec le CV", "Un score et trois raisons, en JSON."),
            new Task("followup.write", "Relance d’une candidature", "Un message court et poli."),
            new Task("interview.prep", "Préparer l’entretien", "Questions probables et points à préparer, en JSON."),
            new Task("practice.questions", "Salle d’entraînement : questions", "Des questions d’entretien réelles pour une offre."),
            new Task("practice.feedback", "Salle d’entraînement : avis sur une réponse", "Un avis court sur le fond de la réponse."),
            new Task("exercise.questions", "Exercice d’un coach : questions", "Questions à partir de l’offre et des notes du coach."),
            new Task("report.write", "Compte rendu d’une séance de coaching", "Un résumé JSON court, à partir de la grille du coach."));

    private Tasks() {
    }

    public static Optional<Task> find(String id) {
        return ALL.stream().filter(t -> t.id().equals(id)).findFirst();
    }

    public static boolean known(String id) {
        return DEFAULT.equals(id) || find(id).isPresent();
    }
}
