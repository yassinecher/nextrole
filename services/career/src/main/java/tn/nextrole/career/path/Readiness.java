package tn.nextrole.career.path;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * How far a person is from a job, computed by the code: the skills the job needs, those their CV, profile and finished
 * steps show, and the years they have worked. The AI never gives this figure. A low score never hides a job: it says what
 * is left to do.
 */
public final class Readiness {

    /** In the order of the page: « Prêt à postuler », « Presque prêt », « À préparer », « À plus long terme ». */
    public enum Level { ready, minor, prepare, long_term }

    /** One skill the job needs; core: nobody is hired without it. */
    public record Need(String name, boolean core) {
    }

    /** The need, the word of the CV that shows it (null: nothing does) and how many of the job's offers ask for it. */
    public record Row(String name, boolean core, String by, int offers) {
        public boolean shown() {
            return by != null;
        }
    }

    public record Result(int score, Level level, int coreShown, int core, int usefulShown, int useful, double years,
                         double yearsAsked, List<Row> needs) {

        public List<Row> missing() {
            return needs.stream().filter(n -> !n.shown()).toList();
        }
    }

    private Readiness() {
    }

    public static Result of(List<Need> needs, Evidence evidence, double years, double yearsAsked, Map<String, Integer> offers) {
        List<Row> rows = new ArrayList<>();
        int core = 0;
        int coreShown = 0;
        int useful = 0;
        int usefulShown = 0;
        for (Need n : needs) {
            Evidence.Shown s = evidence.find(n.name());
            rows.add(new Row(n.name(), n.core(), s.by(), offers.getOrDefault(n.name(), 0)));
            if (n.core()) {
                core++;
                coreShown += s.ok() ? 1 : 0;
            } else {
                useful++;
                usefulShown += s.ok() ? 1 : 0;
            }
        }
        double coreShare = core == 0 ? 0 : (double) coreShown / core;
        double usefulShare = useful == 0 ? coreShare : (double) usefulShown / useful;
        double experience = yearsAsked <= 0 ? 1 : Math.min(1, years / yearsAsked);
        int score = (int) Math.round(100 * (0.65 * coreShare + 0.15 * usefulShare + 0.20 * experience));
        return new Result(score, level(coreShare, Math.max(0, yearsAsked - years)), coreShown, core, usefulShown, useful, years,
                yearsAsked, List.copyOf(rows));
    }

    /** {@code shortYears}: the years still missing. Offers for « 1 an » are open to somebody who has some months. */
    static Level level(double coreShare, double shortYears) {
        if (coreShare < 0.25 || shortYears >= 3) {
            return Level.long_term;
        }
        if (coreShare < 0.5 || shortYears >= 2) {
            return Level.prepare;
        }
        return coreShare < 0.8 || shortYears >= 1 ? Level.minor : Level.ready;
    }
}
