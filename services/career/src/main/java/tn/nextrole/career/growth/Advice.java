package tn.nextrole.career.growth;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tn.nextrole.career.apply.Facts;
import tools.jackson.databind.JsonNode;

/**
 * The AI's recommendations (task {@code career.growth}), checked by the code before anything is kept:
 * certifications only from the catalogue entries it was shown, every item tied to real gaps of the
 * market, nothing said to be done already, and phases rebuilt when the AI's do not hold. Pure: tested
 * with a stubbed AI answer.
 */
public final class Advice {

    public static final int MAX_CERTIFICATIONS = 5;
    public static final int MAX_PROJECTS = 4;
    public static final int MAX_PHASES = 3;

    /**
     * One recommendation. {@code kind}: certification or project; {@code ref}: the catalogue id of a
     * certification; {@code resources}: catalogue ids; {@code cvAfter}: what to add to the CV once it is done.
     */
    public record Rec(String kind, String ref, String title, String why, List<String> answers, String practice,
                      String cvAfter, List<String> resources, String priority, int weeks, List<Market.OfferRef> offers) {
    }

    public record Phase(String title, List<Rec> items) {
    }

    /** @param dropped how many of the AI's items were left out (unknown certification, no gap, a claim) */
    public record Plan(List<Rec> certifications, List<Rec> projects, List<Phase> phases, int dropped) {
        public boolean empty() {
            return certifications.isEmpty() && projects.isEmpty();
        }
    }

    static final Map<String, String> PRIORITIES = Map.of("haute", "high", "high", "high", "moyenne", "medium",
            "medium", "medium", "basse", "low", "low", "low");

    /** Words that say the work is already done: the plan is for what is still to do. */
    static final Pattern CLAIM = Pattern.compile("(?iu)\\b(vous\\s+avez\\s+(d[ée]j[àa]\\s+)?(obtenu|r[ée]ussi|termin[ée]|fini|valid[ée]"
            + "|construit|r[ée]alis[ée]|d[ée]velopp[ée]|pass[ée]|d[ée]croch[ée])|d[ée]j[àa]\\s+(obtenu|fait|r[ée]alis[ée]|certifi[ée]|valid[ée]"
            + "|termin[ée])|you\\s+(have|'ve)\\s+(already\\s+)?(completed|earned|passed|built|obtained))");

    private Advice() {
    }

    /** True when the text says the person already did the work: a plan is for what is still to do. */
    public static boolean saysDone(String text) {
        return CLAIM.matcher(text == null ? "" : text).find();
    }

    /**
     * @param data     the AI's JSON
     * @param allowed  the catalogue entries the prompt showed, by id
     * @param gaps     the market's gaps the prompt showed
     */
    public static Plan check(JsonNode data, Map<String, Catalog.Entry> allowed, List<Market.Gap> gaps) {
        Map<String, Market.Gap> gapByNorm = new LinkedHashMap<>();
        gaps.forEach(g -> gapByNorm.put(Facts.norm(g.skill()), g));
        int dropped = 0;
        List<Rec> certs = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonNode c : list(data == null ? null : data.get("certifications"))) {
            String id = text(c, "id", 80);
            Catalog.Entry e = allowed.get(id);
            List<String> answers = answers(c, gapByNorm);
            if (e == null || !seen.add(id) || answers.isEmpty() || claims(c) || certs.size() >= MAX_CERTIFICATIONS) {
                dropped++;
                continue;
            }
            certs.add(new Rec("certification", id, e.name(), text(c, "why", 400), answers, text(c, "practice", 400),
                    text(c, "cvAfter", 300), List.of(id), priority(c), weeks(c), offers(answers, gapByNorm)));
        }
        List<Rec> projects = new ArrayList<>();
        Set<String> titles = new HashSet<>();
        for (JsonNode p : list(data == null ? null : data.get("projects"))) {
            String title = text(p, "title", 120);
            List<String> answers = answers(p, gapByNorm);
            String build = text(p, "build", 600);
            if (title.isEmpty() || build.isEmpty() || answers.isEmpty() || claims(p) || !titles.add(Facts.norm(title))
                    || projects.size() >= MAX_PROJECTS) {
                dropped++;
                continue;
            }
            List<String> resources = new ArrayList<>();
            for (JsonNode r : list(p.get("resources"))) {
                String id = r.asString("");
                if (allowed.containsKey(id) && !resources.contains(id) && resources.size() < 3) {
                    resources.add(id);
                }
            }
            projects.add(new Rec("project", null, title, text(p, "why", 400), answers, build, text(p, "cvAfter", 300),
                    List.copyOf(resources), priority(p), weeks(p), offers(answers, gapByNorm)));
        }
        return new Plan(List.copyOf(certs), List.copyOf(projects), phases(data, certs, projects), dropped);
    }

    /**
     * The AI's phases, each item named « cert:<id> » or « project:<n> » (1 = first project). An item no
     * phase names goes to the last one; with no usable phase, two are made: the high priority first.
     */
    static List<Phase> phases(JsonNode data, List<Rec> certs, List<Rec> projects) {
        Map<String, Rec> byRef = new LinkedHashMap<>();
        certs.forEach(c -> byRef.put("cert:" + c.ref(), c));
        for (int i = 0; i < projects.size(); i++) {
            byRef.put("project:" + (i + 1), projects.get(i));
        }
        List<Phase> out = new ArrayList<>();
        Set<String> placed = new LinkedHashSet<>();
        for (JsonNode ph : list(data == null ? null : data.get("phases"))) {
            if (out.size() >= MAX_PHASES) {
                break;
            }
            String title = text(ph, "title", 80);
            List<Rec> items = new ArrayList<>();
            for (JsonNode ref : list(ph.get("items"))) {
                String r = ref.asString("").strip();
                if (byRef.containsKey(r) && placed.add(r)) {
                    items.add(byRef.get(r));
                }
            }
            if (!items.isEmpty() && !title.isEmpty() && !CLAIM.matcher(title).find()) {
                out.add(new Phase(title, items));
            } else {
                items.forEach(i -> placed.remove(refOf(i, byRef)));
            }
        }
        List<Rec> rest = byRef.entrySet().stream().filter(e -> !placed.contains(e.getKey())).map(Map.Entry::getValue).toList();
        if (out.isEmpty()) {
            List<Rec> first = rest.stream().filter(r -> "high".equals(r.priority())).toList();
            List<Rec> then = rest.stream().filter(r -> !"high".equals(r.priority())).toList();
            if (!first.isEmpty()) {
                out.add(new Phase("Commencer", first));
            }
            if (!then.isEmpty()) {
                out.add(new Phase(first.isEmpty() ? "Commencer" : "Approfondir", then));
            }
        } else if (!rest.isEmpty()) {
            Phase last = out.removeLast();
            List<Rec> items = new ArrayList<>(last.items());
            items.addAll(rest);
            out.add(new Phase(last.title(), items));
        }
        return out.stream().map(p -> new Phase(p.title(), List.copyOf(p.items()))).toList();
    }

    private static String refOf(Rec rec, Map<String, Rec> byRef) {
        return byRef.entrySet().stream().filter(e -> e.getValue() == rec).map(Map.Entry::getKey).findFirst().orElse("");
    }

    /** The gaps the item says it answers, as the market names them; an invented skill is left out. */
    private static List<String> answers(JsonNode item, Map<String, Market.Gap> gaps) {
        List<String> out = new ArrayList<>();
        for (JsonNode a : list(item.get("answers"))) {
            Market.Gap g = gaps.get(Facts.norm(a.asString("")));
            if (g != null && !out.contains(g.skill()) && out.size() < 5) {
                out.add(g.skill());
            }
        }
        return out;
    }

    /** A few offers that ask for what the item answers. */
    private static List<Market.OfferRef> offers(List<String> answers, Map<String, Market.Gap> gaps) {
        Map<String, Market.OfferRef> out = new LinkedHashMap<>();
        for (String a : answers) {
            for (Market.OfferRef o : gaps.get(Facts.norm(a)).examples()) {
                if (out.size() < 3) {
                    out.putIfAbsent(o.id(), o);
                }
            }
        }
        return List.copyOf(out.values());
    }

    private static boolean claims(JsonNode item) {
        for (String f : List.of("why", "practice", "build", "cvAfter", "title")) {
            if (CLAIM.matcher(item.path(f).asString("")).find()) {
                return true;
            }
        }
        return false;
    }

    private static String priority(JsonNode item) {
        return PRIORITIES.getOrDefault(item.path("priority").asString("").strip().toLowerCase(java.util.Locale.ROOT), "medium");
    }

    private static int weeks(JsonNode item) {
        int w = item.path("weeks").asInt(0);
        return w < 1 || w > 26 ? 4 : w;
    }

    private static List<JsonNode> list(JsonNode node) {
        List<JsonNode> out = new ArrayList<>();
        if (node != null && node.isArray()) {
            node.forEach(out::add);
        }
        return out;
    }

    static String text(JsonNode node, String field, int max) {
        String v = node == null ? "" : node.path(field).asString("").replaceAll("\\s+", " ").strip();
        return v.length() <= max ? v : v.substring(0, max - 1).strip() + "…";
    }
}
