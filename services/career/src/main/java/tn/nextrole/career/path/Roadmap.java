package tn.nextrole.career.path;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tn.nextrole.career.apply.Facts;
import tn.nextrole.career.cv.target.ProfileQuestions;
import tn.nextrole.career.growth.Advice;
import tn.nextrole.career.growth.Catalog;
import tn.nextrole.career.growth.Resources;
import tools.jackson.databind.JsonNode;

/**
 * The way to one job, step by step (task {@code career.plan}): what to learn first with links that were opened, the
 * certifications of the catalogue that really serve this job, projects cut into small pieces, then the CV, the interview and
 * the offers. The AI orders and explains; the code decides what exists: no link, certification or finished work of its own.
 * Pure: tested with a stubbed answer.
 */
final class Roadmap {

    /** The stages of the page that hold steps; 1, 2, 6 and 7 are read from the profile and the progress. */
    static final int LEARN = 3;
    static final int CERTIFY = 4;
    static final int PROJECT = 5;
    static final int CV = 8;
    static final int INTERVIEW = 9;
    static final int APPLY = 10;

    static final int MAX_LEARN = 8;
    static final int MAX_CERTIFICATIONS = 3;

    record Step(int stage, String kind, String ref, String title, boolean essential, Map<String, Object> detail) {
    }

    record Made(List<Step> steps, List<ProfileQuestions.Ask> questions) {
    }

    /** A certification that could serve: the needs of the job it covers, and how many of the job's offers name it. */
    record Candidate(Catalog.Entry entry, List<String> covers, int offers) {
    }

    static final String SYSTEM = """
            Tu prépares la feuille de route d'un candidat en Tunisie vers un métier. Réponds seulement avec ce JSON :
            {"learn":[{"skill":"","goal":"","weeks":1}],
             "certifications":[{"id":"","essential":false,"why":""}],
             "projects":[{"title":"","why":"","skills":[""],"steps":[""],"result":"","weeks":2}],
             "questions":[{"key":"","question":"","why":"","kind":"entry|skill"}]}
            - learn : une ligne par compétence de CE QUI MANQUE, dans l'ordre où l'apprendre (les bases d'abord). skill : écrite
              exactement comme dans la liste. goal : ce qu'il doit savoir faire à la fin, concret et vérifiable, en une phrase.
              weeks : à 8 heures par semaine.
            - certifications : 0 à 3, SEULEMENT des id de la liste. Une certification doit vraiment servir pour ce métier : les
              gratuites et les reconnues d'abord. Aucune si aucune ne sert : ne remplis jamais pour remplir. essential = true
              seulement si les employeurs de ce métier la demandent. why : une phrase, pour ce métier.
            - projects : 2 projets faisables seul, qui montrent les compétences qui manquent en partant de ce qu'il sait déjà.
              steps : 4 ou 5 étapes dans l'ordre, une action claire en une ligne courte. result : ce qu'il pourra montrer à la fin.
              skills : les compétences du métier utilisées, écrites comme dans les listes.
            - questions : 2 ou 3 questions courtes pour savoir s'il a déjà fait quelque chose avec les compétences qui manquent.
              key : un mot simple en minuscules.
            - Écris seulement les listes demandées à la fin, les autres vides.
            - Rien n'est fait aujourd'hui : n'écris jamais qu'il a déjà obtenu, réussi ou construit quelque chose.
            - Français simple et court, en disant « vous ». Jamais de lien, de nom de personne ni d'e-mail.""";

    /** What each of the calls made together asks for: in two calls, one took 64 of the 75 seconds (2026-12-14). */
    static final List<String> PARTS = List.of("ÉCRIS learn. certifications, projects et questions : [].",
            "ÉCRIS certifications et questions. learn et projects : [].", "ÉCRIS projects. learn, certifications et questions : [].");

    private Roadmap() {
    }

    /** The answers of the calls made together, as one; null when none arrived. */
    static JsonNode joined(List<JsonNode> answers) {
        List<JsonNode> made = answers.stream().filter(a -> a != null && a.isObject()).toList();
        return made.isEmpty() ? null : Analysis.joined(made, List.of("learn", "certifications", "projects", "questions"));
    }

    /** What may be recommended: the catalogue's certifications that teach something this job asks for, the missing first. */
    static List<Candidate> candidates(Readiness.Result r, Catalog catalog, List<String> offerTexts) {
        Map<String, List<String>> covers = new LinkedHashMap<>();
        List<Readiness.Row> order = new ArrayList<>(r.needs());
        order.sort(Comparator.comparingInt((Readiness.Row n) -> (n.shown() ? 2 : 0) + (n.core() ? 0 : 1)));
        for (Readiness.Row n : order) {
            for (String name : Evidence.names(n.name())) {
                for (Catalog.Entry e : catalog.forSkill(name)) {
                    if (e.kind() != Catalog.Kind.certification || r.years() < 2 && Facts.norm(e.level()).startsWith("professionnel")) {
                        continue;
                    }
                    List<String> c = covers.computeIfAbsent(e.id(), k -> new ArrayList<>());
                    if (!c.contains(n.name())) {
                        c.add(n.name());
                    }
                }
            }
        }
        List<Candidate> out = new ArrayList<>();
        covers.forEach((id, needs) -> catalog.find(id).ifPresent(e -> out.add(new Candidate(e, needs, named(e, offerTexts)))));
        out.sort(Comparator.comparingInt((Candidate c) -> -c.offers())
                .thenComparingInt(c -> (int) -c.covers().stream().filter(n -> missingCore(r, n)).count())
                .thenComparing(c -> !c.entry().free()));
        return out.stream().limit(14).toList();
    }

    private static int named(Catalog.Entry e, List<String> offerTexts) {
        return (int) offerTexts.stream().filter(t -> e.names().stream().anyMatch(n -> Facts.hasIn(t, n))).count();
    }

    private static boolean missingCore(Readiness.Result r, String need) {
        return r.needs().stream().anyMatch(n -> n.core() && !n.shown() && n.name().equals(need));
    }

    /** @param ask what this call asks for ({@link #PARTS}) */
    static String prompt(String title, Readiness.Result r, String background, List<Candidate> candidates, int offers, String ask) {
        StringBuilder b = new StringBuilder("MÉTIER : ").append(title).append('\n');
        b.append("IL MONTRE DÉJÀ : ").append(join(r.needs().stream().filter(Readiness.Row::shown).map(Readiness.Row::name).toList()))
                .append('\n');
        b.append("CE QUI MANQUE, indispensable : ").append(join(r.missing().stream().filter(Readiness.Row::core)
                .map(Readiness.Row::name).toList())).append('\n');
        b.append("CE QUI MANQUE, utile : ").append(join(r.missing().stream().filter(n -> !n.core()).map(Readiness.Row::name).toList()))
                .append('\n');
        b.append("\nSON PARCOURS\n").append(background.length() > 2600 ? background.substring(0, 2600) : background).append('\n');
        b.append("\nCERTIFICATIONS POSSIBLES (id | nom | compétences | niveau | prix | offres de ce métier qui la nomment, sur ")
                .append(offers).append(")\n");
        if (candidates.isEmpty()) {
            b.append("(aucune : renvoie certifications vide)\n");
        }
        for (Candidate c : candidates) {
            b.append("- ").append(c.entry().id()).append(" | ").append(c.entry().name()).append(" | ")
                    .append(String.join(", ", c.covers())).append(" | ").append(c.entry().level()).append(" | ")
                    .append(c.entry().price()).append(" | ").append(c.offers()).append('\n');
        }
        b.append('\n').append(ask).append('\n');
        return b.toString();
    }

    private static String join(List<String> names) {
        return names.isEmpty() ? "rien" : String.join(", ", names);
    }

    /** The steps: the AI's when they hold ({@code data} may be null: the code's own, without projects). */
    static Made read(JsonNode data, Readiness.Result r, List<Candidate> candidates, Resources resources, int offers) {
        List<Step> out = new ArrayList<>();
        out.addAll(learn(data, r, resources));
        out.addAll(certifications(data, r, candidates, offers));
        out.addAll(projects(data, r));
        out.add(new Step(CV, "cv", null, "Adapter votre CV à ce métier", true, Map.of()));
        out.add(new Step(INTERVIEW, "interview", null, "Préparer l’entretien", true, Map.of()));
        out.add(new Step(APPLY, "apply", null, "Postuler aux offres de ce métier", true, Map.of()));
        return new Made(List.copyOf(out), ProfileQuestions.read(data == null ? null : data.path("questions")));
    }

    /** One step per missing skill: the indispensable ones all, then the useful ones; in the AI's order. */
    private static List<Step> learn(JsonNode data, Readiness.Result r, Resources resources) {
        Map<String, JsonNode> said = new LinkedHashMap<>();
        for (JsonNode l : data == null ? List.<JsonNode>of() : data.path("learn").valueStream().toList()) {
            r.missing().stream().filter(n -> Evidence.same(n.name(), l.path("skill").asString(""))).findFirst()
                    .ifPresent(n -> said.putIfAbsent(n.name(), l));
        }
        List<String> order = new ArrayList<>(said.keySet());
        List<Readiness.Row> missing = new ArrayList<>(r.missing());
        missing.sort(Comparator.comparingInt((Readiness.Row n) -> n.core() ? 0 : 1)
                .thenComparingInt(n -> order.contains(n.name()) ? order.indexOf(n.name()) : 99));
        List<Step> out = new ArrayList<>();
        for (Readiness.Row n : missing.stream().limit(MAX_LEARN).toList()) {
            JsonNode l = said.get(n.name());
            String goal = l == null ? "" : Analysis.line(l.path("goal").asString(""), 240);
            if (goal.length() < 12 || Advice.saysDone(goal)) {
                goal = "Comprendre " + n.name() + " et l’utiliser dans un petit projet.";
            }
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("goal", goal);
            detail.put("weeks", weeks(l, 2));
            detail.put("skills", List.of(n.name()));
            detail.put("resources", resources.forSkill(Evidence.names(n.name())).stream().limit(3).map(Resources.Entry::id).toList());
            detail.put("offers", n.offers());
            out.add(new Step(LEARN, "learn", Analysis.key(n.name()), n.name(), n.core(), detail));
        }
        return out;
    }

    /**
     * The certifications of the catalogue the AI chose, the free ones first. « Essentielle » is said when real offers of this
     * job ask for it; with too few offers to count, the AI's word is kept only if it covers an indispensable skill.
     */
    private static List<Step> certifications(JsonNode data, Readiness.Result r, List<Candidate> candidates, int offers) {
        List<Step> out = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        Map<String, JsonNode> said = new LinkedHashMap<>();
        for (JsonNode c : data == null ? List.<JsonNode>of() : data.path("certifications").valueStream().toList()) {
            said.putIfAbsent(c.path("id").asString(""), c);
        }
        if (data == null) {
            // Without the AI: only what is free and covers something indispensable that is missing
            candidates.stream().filter(c -> c.entry().free() && c.covers().stream().anyMatch(n -> missingCore(r, n))).limit(2)
                    .forEach(c -> ids.add(c.entry().id()));
        } else {
            candidates.stream().filter(c -> said.containsKey(c.entry().id())).forEach(c -> ids.add(c.entry().id()));
        }
        for (Candidate c : candidates.stream().filter(x -> ids.contains(x.entry().id()))
                .sorted(Comparator.comparing((Candidate x) -> !x.entry().free())).limit(MAX_CERTIFICATIONS).toList()) {
            JsonNode s = said.get(c.entry().id());
            boolean asked = offers >= 10 && c.offers() * 100 >= 15 * offers;
            boolean trusted = offers < 10 && s != null && s.path("essential").asBoolean(false)
                    && c.covers().stream().anyMatch(n -> r.needs().stream().anyMatch(x -> x.core() && x.name().equals(n)));
            String why = s == null ? "" : Analysis.line(s.path("why").asString(""), 300);
            if (why.length() < 12 || Advice.saysDone(why)) {
                why = "Elle couvre : " + String.join(", ", c.covers()) + ", demandés pour ce métier.";
            }
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("why", why);
            detail.put("skills", c.covers());
            detail.put("offers", c.offers());
            detail.put("offersOf", offers);
            out.add(new Step(CERTIFY, "certification", c.entry().id(), c.entry().name(), asked || trusted, detail));
        }
        return out;
    }

    private static List<Step> projects(JsonNode data, Readiness.Result r) {
        List<Step> out = new ArrayList<>();
        for (JsonNode p : data == null ? List.<JsonNode>of() : data.path("projects").valueStream().toList()) {
            String title = Analysis.line(p.path("title").asString(""), 120);
            List<String> skills = r.needs().stream().map(Readiness.Row::name)
                    .filter(n -> p.path("skills").valueStream().anyMatch(s -> Evidence.same(n, s.asString("")))).limit(8).toList();
            List<Map<String, Object>> build = new ArrayList<>();
            for (JsonNode s : p.path("steps")) {
                String text = Analysis.line(s.asString(""), 200);
                if (text.length() >= 8 && !Advice.saysDone(text) && build.size() < 7) {
                    build.add(Map.of("text", text, "done", false));
                }
            }
            if (title.length() < 5 || Advice.saysDone(title) || skills.isEmpty() || build.size() < 3 || out.size() >= 3
                    || out.stream().anyMatch(x -> Facts.norm(x.title()).equals(Facts.norm(title)))) {
                continue;
            }
            String why = Analysis.line(p.path("why").asString(""), 300);
            String result = Analysis.line(p.path("result").asString(""), 240);
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("why", Advice.saysDone(why) ? "" : why);
            detail.put("skills", skills);
            detail.put("build", build);
            detail.put("result", Advice.saysDone(result) ? "" : result);
            detail.put("weeks", weeks(p, 3));
            out.add(new Step(PROJECT, "project", null, title, true, detail));
        }
        return out;
    }

    private static int weeks(JsonNode item, int fallback) {
        int w = item == null ? 0 : item.path("weeks").asInt(0);
        return w < 1 || w > 16 ? fallback : w;
    }
}
