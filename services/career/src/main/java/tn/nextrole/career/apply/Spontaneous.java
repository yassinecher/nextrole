package tn.nextrole.career.apply;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tn.nextrole.career.path.Evidence;
import tn.nextrole.career.path.PathService;
import tn.nextrole.career.search.CompanyReader;
import tn.nextrole.career.search.MarketOffers;

/**
 * « Candidature spontanée »: which job of this person fits what a company does, and the words nextrole writes about it. A
 * company with nothing in common with the CV is not proposed: no mail that could go to anyone. Pure.
 */
final class Spontaneous {

    /**
     * @param title  the job to aim at, one of the person's own
     * @param shown  the company's technologies that the CV shows
     * @param role   the job the company itself names, when it is the same one, or null
     */
    record Aim(String title, List<String> shown, String role, int score) {
    }

    /** Below these many shared technologies, only a job the company names itself makes a match. */
    private static final int SHARED = 2;
    private static final int TOLD = 10;

    private Spontaneous() {
    }

    /** What the company works with: what its site names, then what its offers in nextrole ask for. */
    static List<String> technologies(CompanyReader.Profile profile, Collection<String> offers) {
        Map<String, String> all = new LinkedHashMap<>();
        profile.technologies().forEach(t -> all.putIfAbsent(Facts.norm(t), t));
        offers.forEach(t -> all.putIfAbsent(Facts.norm(t), t));
        // A software company is known by its tools: « Qualité » or « Vente » in an offer says nothing more
        if (all.keySet().stream().filter(Facts::namesATool).count() >= 3) {
            all.keySet().removeIf(t -> !Facts.namesATool(t));
        }
        return all.values().stream().limit(25).toList();
    }

    /** The best of the person's jobs for this company, or null when nothing really fits. */
    static Aim choose(List<PathService.Wanted> jobs, List<String> technologies, List<String> roles, Evidence evidence) {
        List<String> shown = technologies.stream().filter(evidence::shows).toList();
        Aim best = null;
        for (PathService.Wanted job : jobs) {
            List<String> names = new ArrayList<>(job.keywords());
            names.add(job.title());
            String role = roles.stream().filter(r -> MarketOffers.names(r, names)).findFirst().orElse(null);
            // What the company works with and this very job needs: a Java developer is not proposed to a shop for its Excel
            List<String> own = job.needs().isEmpty() ? shown
                    : shown.stream().filter(t -> job.needs().stream().anyMatch(n -> Evidence.same(t, n) || Evidence.covers(t, n))
                            || names.stream().anyMatch(k -> Facts.has(k, t))).toList();
            if (role == null ? own.size() < SHARED : own.isEmpty()) {
                continue;
            }
            int score = (role == null ? 0 : 4) + own.size() * 2 + shown.size();
            if (best == null || score > best.score()) {
                List<String> told = new ArrayList<>(own);
                shown.stream().filter(t -> !own.contains(t)).forEach(told::add);
                best = new Aim(job.title(), told.stream().limit(TOLD).toList(), role, score);
            }
        }
        return best;
    }

    /** Why this company, for the person: only what its site or its offers say and the CV shows. */
    static String why(Aim aim) {
        StringBuilder b = new StringBuilder();
        if (aim.role() != null) {
            b.append("Elle cite le métier « ").append(aim.role()).append(" ». ");
        }
        if (!aim.shown().isEmpty()) {
            b.append("Elle travaille avec ").append(String.join(", ", aim.shown().stream().limit(5).toList())).append(", que votre CV montre.");
        }
        return b.isEmpty() ? "Vous avez choisi cette entreprise vous-même." : b.toString().strip();
    }

    /**
     * What stands for the offer's text when the CV, the letter and the mail are made: what the company says of itself. The
     * person sees it in the application.
     */
    static String text(String title, String company, String site, CompanyReader.Profile p, List<String> technologies) {
        StringBuilder b = new StringBuilder("Candidature spontanée : cette entreprise n’a pas publié d’offre pour ce métier.\n\nMétier visé : ").append(title)
                .append("\nEntreprise : ").append(company);
        if (site != null) {
            b.append("\nSite : ").append(site);
        }
        if (!p.industry().isEmpty()) {
            b.append("\nActivité : ").append(p.industry());
        }
        if (!p.about().isEmpty()) {
            b.append("\n\n").append(p.about());
        }
        if (!technologies.isEmpty()) {
            b.append("\n\nTechnologies citées par l’entreprise (son site ou ses offres) : ").append(String.join(", ", technologies)).append('.');
        }
        if (!p.roles().isEmpty()) {
            b.append("\nMétiers cités par l’entreprise : ").append(String.join(", ", p.roles())).append('.');
        }
        return b.toString();
    }

    /** The jobs a person can aim at: « Mes métiers » first, then the words of their search, then the target of the profile. */
    static List<PathService.Wanted> jobs(List<PathService.Wanted> chosen, Collection<String> typed) {
        List<PathService.Wanted> out = new ArrayList<>(chosen);
        Set<String> known = new java.util.HashSet<>(chosen.stream().map(w -> Facts.norm(w.title())).toList());
        typed.stream().filter(t -> t != null && !t.isBlank() && known.add(Facts.norm(t)))
                .forEach(t -> out.add(new PathService.Wanted(null, t.strip(), List.of(), List.of())));
        return out;
    }
}
