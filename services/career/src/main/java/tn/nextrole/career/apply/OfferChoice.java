package tn.nextrole.career.apply;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Which offers a run answers, once each one is judged: never the same position twice, a few positions at most in one company
 * (the closest to the CV), and the best of each company before the second of any. Pure.
 */
final class OfferChoice {

    /**
     * @param company  its key, empty when the offer does not name it: such offers never belong together
     * @param position the title written one way
     */
    record Candidate(UUID jobId, String company, String position, int score) {

        String key() {
            return company.isEmpty() ? "" : company + "|" + position;
        }
    }

    /**
     * @param positions company and position of what was already applied to or prepared
     * @param companies how many positions each company already got
     */
    record History(Set<String> positions, Map<String, Integer> companies) {
    }

    /** reason: null when it is chosen, « later » when only the day's number leaves it for tomorrow. */
    record Decision(Candidate offer, String reason, String detail) {

        boolean chosen() {
            return reason == null;
        }
    }

    private OfferChoice() {
    }

    static List<Decision> choose(List<Candidate> offers, History history, int perCompany, int room) {
        List<Candidate> ranked = offers.stream().sorted(Comparator.comparingInt(Candidate::score).reversed()).toList();
        List<Decision> out = new ArrayList<>();
        Set<String> positions = new HashSet<>(history.positions());
        Map<String, Integer> rankInCompany = new HashMap<>(history.companies());
        Map<Candidate, Integer> turn = new LinkedHashMap<>();
        for (Candidate c : ranked) {
            if (!c.key().isEmpty() && !positions.add(c.key())) {
                out.add(new Decision(c, "duplicate", "Vous avez déjà une candidature pour ce poste dans cette entreprise."));
                continue;
            }
            int rank = c.company().isEmpty() ? 0 : rankInCompany.merge(c.company(), 1, Integer::sum) - 1;
            if (rank >= perCompany) {
                int already = history.companies().getOrDefault(c.company(), 0);
                out.add(new Decision(c, "company", already >= perCompany
                        ? "Cette entreprise a déjà reçu " + (already > 1 ? already + " candidatures" : "une candidature") + " de vous."
                        : perCompany == 1 ? "Un autre poste de cette entreprise vous va mieux."
                        : perCompany + " autres postes de cette entreprise vous vont mieux."));
                continue;
            }
            turn.put(c, rank);
        }
        List<Candidate> order = turn.entrySet().stream()
                .sorted(Map.Entry.<Candidate, Integer>comparingByValue().thenComparing(e -> -e.getKey().score())).map(Map.Entry::getKey).toList();
        for (int i = 0; i < order.size(); i++) {
            out.add(new Decision(order.get(i), i < room ? null : "later", null));
        }
        return out;
    }
}
