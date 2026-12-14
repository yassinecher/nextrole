package tn.nextrole.career.context;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tn.nextrole.career.cv.CvService;
import tn.nextrole.career.cv.CvTree;
import tn.nextrole.career.path.Experience;
import tn.nextrole.career.profile.ProfileService;
import tn.nextrole.career.profile.Work;
import tools.jackson.databind.JsonNode;

/**
 * The one context every AI feature of career reads about the candidate: what they look for (the
 * profile), what they did (the CV and the profile together), and their recent applications. It is a
 * compact text block for prompts, with no name, e-mail, phone, link or address: the CV header is
 * never read, and what could still look like a contact is taken out. {@link Known} says which parts
 * are already known, so that the onboarding interview does not ask for them again.
 */
@Service
public class CandidateContext {

    public enum Part { GOALS, BACKGROUND, APPLICATIONS }

    /** What the candidate is and did, without the applications: the letter, the prep, the interview. */
    public static final Set<Part> PROFILE = EnumSet.of(Part.GOALS, Part.BACKGROUND);

    /** What the profile and the CV already say, theme by theme of the onboarding interview. */
    public record Known(boolean target, boolean city, boolean education, boolean jobs, boolean projects, boolean skills,
                        boolean languages, boolean contracts, boolean workModes, boolean available) {
    }

    /** words: the names a speech recognition cannot guess (tools, skills, companies, schools). */
    public record Context(String goals, String background, String applications, Known known, List<String> words) {

        /** Every part. */
        public String text() {
            return text(EnumSet.allOf(Part.class));
        }

        public String text(Set<Part> parts) {
            List<String> out = new ArrayList<>();
            if (parts.contains(Part.GOALS) && !goals.isBlank()) {
                out.add(goals);
            }
            if (parts.contains(Part.BACKGROUND) && !background.isBlank()) {
                out.add(background);
            }
            if (parts.contains(Part.APPLICATIONS) && !applications.isBlank()) {
                out.add(applications);
            }
            return String.join("\n", out);
        }
    }

    /** One recent application, as the context shows it. */
    public record Application(String title, String company, String stage) {
    }

    static final int MAX_GOALS = 900;
    static final int MAX_BACKGROUND = 5500;
    static final int MAX_APPLICATIONS = 700;
    static final int RECENT = 5;

    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+");
    private static final Pattern LINK = Pattern.compile("(?i)\\b(?:https?://|www\\.)\\S+|\\b[\\w-]+\\.(?:com|net|org|io|dev|tn|fr)/\\S*");
    private static final Pattern PHONE = Pattern.compile("(?:\\+|00)\\d{1,3}[ .-]?(?:\\(?\\d\\)?[ .-]?){7,11}\\d|\\b\\d{2}[ .]?\\d{3}[ .]?\\d{3}\\b");
    private static final Map<String, String> CONTRACTS = Map.of("cdi", "CDI", "cdd", "CDD", "sivp", "SIVP", "stage", "Stage",
            "alternance", "Alternance", "freelance", "Freelance");
    private static final Map<String, String[]> MODES = Map.of("onsite", new String[] {"sur site", "on site"},
            "hybrid", new String[] {"hybride", "hybrid"}, "remote", new String[] {"à distance", "remote"});
    private static final Map<String, String[]> LEVELS = Map.of("native", new String[] {"langue maternelle", "native"},
            "fluent", new String[] {"courant", "fluent"}, "professional", new String[] {"professionnel", "professional"},
            "intermediate", new String[] {"intermédiaire", "intermediate"}, "basic", new String[] {"notions", "basic"});
    private static final Map<String, String[]> STAGES = Map.of("to_send", new String[] {"à envoyer", "to send"},
            "sent", new String[] {"envoyée", "sent"}, "interview", new String[] {"entretien", "interview"},
            "offer", new String[] {"proposition reçue", "offer received"}, "rejected", new String[] {"refusée", "rejected"},
            "dropped", new String[] {"abandonnée", "dropped"});
    private record Group(String label, Predicate<Entry> which) {
    }

    /** What was done inside a company, for clients, as a student and alone: never in one list. */
    private static final List<Group> GROUPS = List.of(new Group("company", e -> Work.EMPLOYMENT.equals(e.type())),
            new Group("freelance", e -> Work.freelance(e.type())), new Group("jobs", e -> "job".equals(e.kind()) && e.type().isEmpty()),
            new Group("internships", e -> Work.INTERNSHIP.equals(e.type())), new Group("education", e -> "education".equals(e.kind())),
            new Group("personal", e -> Work.PERSONAL.equals(e.type())), new Group("academic", e -> Work.ACADEMIC.equals(e.type())),
            new Group("projects", e -> "project".equals(e.kind()) && e.type().isEmpty()));
    /** Labels: French, English. */
    private static final Map<String, String[]> L = Map.ofEntries(
            Map.entry("goals", new String[] {"Ce que le candidat cherche :", "What the candidate looks for:"}),
            Map.entry("target", new String[] {"Poste visé", "Target role"}),
            Map.entry("alsoOpen", new String[] {"Aussi ouvert à", "Also open to"}),
            Map.entry("contracts", new String[] {"Contrats voulus", "Wanted contracts"}),
            Map.entry("modes", new String[] {"Mode de travail", "Work mode"}),
            Map.entry("city", new String[] {"Ville souhaitée", "Wanted city"}),
            Map.entry("available", new String[] {"Disponible", "Available"}),
            Map.entry("priorities", new String[] {"Priorités", "Priorities"}),
            Map.entry("background", new String[] {"Parcours du candidat :", "Candidate background:"}),
            Map.entry("headline", new String[] {"Titre du CV", "CV headline"}),
            Map.entry("summary", new String[] {"Résumé", "Summary"}),
            Map.entry("experience", new String[] {"Expérience datée", "Dated experience"}),
            Map.entry("company", new String[] {"Emplois en entreprise", "Jobs inside a company"}),
            Map.entry("freelance", new String[] {"Missions freelance, pour des clients (pas un emploi en entreprise)",
                    "Freelance work, for clients (not a job inside a company)"}),
            Map.entry("internships", new String[] {"Stages", "Internships"}),
            Map.entry("personal", new String[] {"Projets personnels", "Personal projects"}),
            Map.entry("academic", new String[] {"Projets d’études", "Academic projects"}),
            Map.entry("jobs", new String[] {"Expériences", "Experience"}),
            Map.entry("education", new String[] {"Formation", "Education"}),
            Map.entry("projects", new String[] {"Projets", "Projects"}),
            Map.entry("tools", new String[] {"Outils", "Tools"}),
            Map.entry("skills", new String[] {"Compétences", "Skills"}),
            Map.entry("languages", new String[] {"Langues", "Languages"}),
            Map.entry("applications", new String[] {"Candidatures récentes :", "Recent applications:"}));

    private final ProfileService profiles;
    private final CvService cvs;
    private final JdbcClient jdbc;

    CandidateContext(ProfileService profiles, CvService cvs, JdbcClient jdbc) {
        this.profiles = profiles;
        this.cvs = cvs;
        this.jdbc = jdbc;
    }

    /** The whole context, with the CV's texts and the labels in {@code lang} ("en", else French). */
    public Context of(UUID userId, String lang) {
        JsonNode cv = cvs.find(userId).map(CvService.CvView::tree).orElse(null);
        return of(userId, lang, cv);
    }

    /** The same, read from another CV tree (the CV made for one offer). */
    public Context of(UUID userId, String lang, JsonNode cv) {
        return build(profiles.doc(userId), cv, recent(userId), lang);
    }

    /** Only what the profile and the CV already say (no application read). */
    public Known known(UUID userId) {
        JsonNode cv = cvs.find(userId).map(CvService.CvView::tree).orElse(null);
        return build(profiles.doc(userId), cv, List.of(), "fr").known();
    }

    private List<Application> recent(UUID userId) {
        return jdbc.sql("select title, company, stage from career.applications where user_id = ? order by updated_at desc limit ?")
                .params(userId, RECENT)
                .query((rs, n) -> new Application(rs.getString("title"), rs.getString("company"), rs.getString("stage")))
                .list();
    }

    // ---------------------------------------------------------------- building (no I/O: tested alone)

    private record Entry(String id, String kind, String type, String title, String org, String place, String dates, List<String> bullets,
                         List<String> tools) {
        boolean detailed() {
            return !bullets.isEmpty();
        }
    }

    public static Context build(JsonNode profile, JsonNode cv, List<Application> applications, String language) {
        int l = "en".equals(language) ? 1 : 0;
        String lang = l == 1 ? "en" : "fr";
        JsonNode p = profile == null ? null : profile;
        Set<String> secrets = secrets(cv);

        // What the candidate looks for
        List<String> goals = new ArrayList<>();
        String target = text(p, "target");
        line(goals, label("target", l), target);
        line(goals, label("alsoOpen", l), text(p, "alsoOpen"));
        line(goals, label("contracts", l), String.join(", ", codes(p, "contracts", c -> CONTRACTS.get(c))));
        line(goals, label("modes", l), String.join(", ", codes(p, "workModes", m -> MODES.containsKey(m) ? MODES.get(m)[l] : null)));
        line(goals, label("city", l), text(p, "city"));
        line(goals, label("available", l), text(p, "available"));
        line(goals, label("priorities", l), text(p, "priorities"));

        // What the candidate did: the CV first, then what only the profile has
        List<String> background = new ArrayList<>();
        String headline = cv == null ? "" : CvTree.pick(cv.path("header").get("title"), lang);
        line(background, label("headline", l), headline);
        Experience.Total worked = Experience.total(cv, p, YearMonth.now());
        line(background, label("experience", l), worked.development() > 0 ? worked.line(lang) : "");
        line(background, label("summary", l), cv == null ? "" : cut(CvTree.pick(cv.get("summary"), lang), 600));
        Map<String, List<Entry>> entries = new LinkedHashMap<>();
        for (String kind : List.of("job", "education", "project")) {
            entries.put(kind, new ArrayList<>());
        }
        Set<String> skills = new LinkedHashSet<>();
        Set<String> languages = new LinkedHashSet<>();
        List<String> others = new ArrayList<>();
        if (cv != null) {
            fromCv(cv, p, lang, entries, skills, languages, others);
        }
        if (p != null) {
            fromProfile(p, l, entries, skills, languages);
        }
        for (Group g : GROUPS) {
            List<Entry> list = entries.values().stream().flatMap(List::stream).filter(g.which()).toList();
            if (list.isEmpty()) {
                continue;
            }
            background.add(label(g.label(), l) + " :");
            for (Entry e : list) {
                background.add("- " + String.join(" · ", nonBlank(e.title(), e.org(), e.place(), e.dates())));
                for (String b : e.bullets().stream().limit(4).toList()) {
                    background.add("  • " + cut(b, 220));
                }
                if (!e.tools().isEmpty()) {
                    background.add("  " + label("tools", l) + " : " + String.join(", ", e.tools().stream().limit(10).toList()));
                }
            }
        }
        line(background, label("skills", l), String.join(", ", skills.stream().limit(40).toList()));
        line(background, label("languages", l), String.join(", ", languages));
        background.addAll(others);

        // Recent applications
        List<String> apps = new ArrayList<>();
        for (Application a : applications == null ? List.<Application>of() : applications) {
            if (a.title() == null || a.title().isBlank()) {
                continue;
            }
            String stage = STAGES.containsKey(a.stage()) ? STAGES.get(a.stage())[l] : "";
            apps.add("- " + String.join(" · ", nonBlank(cut(a.title(), 120), cut(a.company(), 80), stage)));
        }

        Known known = new Known(
                !target.isBlank() || !headline.isBlank(),
                !text(p, "city").isBlank(),
                !entries.get("education").isEmpty(),
                entries.get("job").stream().anyMatch(Entry::detailed),
                entries.get("project").stream().anyMatch(Entry::detailed),
                skills.size() >= 3,
                !languages.isEmpty(),
                p != null && !p.path("contracts").isEmpty(),
                p != null && !p.path("workModes").isEmpty(),
                !text(p, "available").isBlank());
        return new Context(
                block(label("goals", l), goals, secrets, MAX_GOALS),
                block(label("background", l), background, secrets, MAX_BACKGROUND),
                block(label("applications", l), apps, secrets, MAX_APPLICATIONS),
                known, words(entries, skills, secrets));
    }

    /** « Spring Boot », « Vermeg »: the tools first. An ordinary phrase (« gestion de projet ») needs no help. */
    private static List<String> words(Map<String, List<Entry>> entries, Set<String> skills, Set<String> secrets) {
        Set<String> all = new LinkedHashSet<>();
        entries.values().forEach(list -> list.forEach(e -> all.addAll(e.tools())));
        all.addAll(skills);
        entries.values().forEach(list -> list.forEach(e -> all.add(e.org().split(" · ")[0])));
        return all.stream().map(String::strip)
                .filter(w -> w.length() >= 2 && w.length() <= 30 && scrub(w, secrets).equals(w))
                .filter(w -> w.indexOf(' ') < 0 || !w.substring(1).equals(w.substring(1).toLowerCase(Locale.ROOT)))
                .limit(40).toList();
    }

    /** What the profile says an entry of the CV is, else what its own words say. */
    private static String type(JsonNode profile, JsonNode section, String kind, String id, String title, String org) {
        for (JsonNode e : profile == null ? List.<JsonNode>of() : profile.path("entries").valueStream().toList()) {
            if (id.equals(e.path("id").asString("-")) || norm(e.path("title").asString("")).equals(norm(title))
                    && kind.equals(e.path("kind").asString(""))) {
                return type(e);
            }
        }
        Work.Guess g = Work.guess(kind, title, org, "");
        return "job".equals(kind) && !g.sure() && CvTree.freelance(section) ? Work.FREELANCE : g.type();
    }

    private static String type(JsonNode e) {
        return Work.settle(e.path("kind").asString(""), e.path("type").asString(""), e.path("typeSure").asBoolean(false), e.path("title").asString(""),
                e.path("org").asString(""), e.path("text").asString("")).type();
    }

    private static void fromCv(JsonNode cv, JsonNode profile, String lang, Map<String, List<Entry>> entries, Set<String> skills,
                               Set<String> languages, List<String> others) {
        JsonNode hidden = cv.path("hidden");
        for (JsonNode s : cv.path("sections")) {
            String type = s.path("type").asString("");
            String sectionTitle = CvTree.pick(s.get("title"), lang);
            List<JsonNode> items = new ArrayList<>();
            for (JsonNode i : s.path("items")) {
                if (!hidden.path(i.path("id").asString("")).asBoolean(false)) {
                    items.add(i);
                }
            }
            switch (type) {
                case "jobs", "projects", "education" -> {
                    String kind = "jobs".equals(type) ? "job" : "projects".equals(type) ? "project" : "education";
                    for (JsonNode i : items) {
                        String title = first(CvTree.pick(i.get("title"), lang), CvTree.pick(i.get("name"), lang),
                                CvTree.pick(i.get("degree"), lang));
                        if (title.isBlank()) {
                            continue;
                        }
                        List<String> bullets = new ArrayList<>();
                        i.path("bullets").forEach(b -> add(bullets, CvTree.pick(b.get("text"), lang)));
                        add(bullets, CvTree.pick(i.get("text"), lang));
                        List<String> tools = new ArrayList<>();
                        i.path("terms").forEach(t -> add(tools, CvTree.pick(t, lang)));
                        String org = first(CvTree.pick(i.get("where"), lang), CvTree.pick(i.get("school"), lang));
                        String id = i.path("id").asString("");
                        entries.get(kind).add(new Entry(id, kind, type(profile, s, kind, id, title, org), title, org, CvTree.pick(i.get("place"), lang), CvTree.pick(i.get("date"), lang), bullets, tools));
                    }
                }
                case "skills" -> items.forEach(i -> i.path("terms").forEach(t -> addSkill(skills, CvTree.pick(t, lang))));
                default -> {
                    List<String> lines = new ArrayList<>();
                    for (JsonNode i : items) {
                        add(lines, first(CvTree.pick(i.get("text"), lang), CvTree.pick(i.get("label"), lang),
                                CvTree.pick(i.get("title"), lang)));
                        i.path("bullets").forEach(b -> add(lines, CvTree.pick(b.get("text"), lang)));
                    }
                    if (isLanguages(s)) {
                        lines.forEach(x -> languages.add(cut(x, 60)));
                    } else if (!lines.isEmpty() && !sectionTitle.isBlank()) {
                        others.add(sectionTitle + " : " + cut(String.join(" ; ", lines), 400));
                    }
                }
            }
        }
    }

    private static void fromProfile(JsonNode p, int l, Map<String, List<Entry>> entries, Set<String> skills,
                                    Set<String> languages) {
        for (JsonNode e : p.path("entries")) {
            String kind = e.path("kind").asString("");
            String title = e.path("title").asString("").strip();
            List<Entry> list = entries.get(kind);
            if (list == null || title.isBlank()) {
                continue;
            }
            String id = e.path("id").asString("");
            boolean onCv = entries.values().stream().flatMap(List::stream).anyMatch(x -> (!id.isBlank() && id.equals(x.id())) || norm(x.title()).equals(norm(title)));
            if (onCv) {
                continue;
            }
            List<String> bullets = new ArrayList<>();
            e.path("bullets").forEach(b -> add(bullets, b.asString("")));
            if (bullets.isEmpty()) {
                add(bullets, e.path("text").asString(""));
            }
            List<String> tools = new ArrayList<>();
            e.path("tools").forEach(t -> add(tools, t.asString("")));
            list.add(new Entry(id, kind, type(e), title, e.path("org").asString(""), e.path("place").asString(""),
                    e.path("dates").asString(""), bullets, tools));
        }
        p.path("skills").forEach(s -> addSkill(skills, s.path("name").asString("")));
        Set<String> seen = new HashSet<>();
        languages.forEach(x -> seen.add(norm(x.split("[:(]")[0])));
        for (JsonNode lang : p.path("languages")) {
            String name = lang.path("name").asString("").strip();
            String level = lang.path("level").asString("");
            if (!name.isBlank() && seen.add(norm(name))) {
                languages.add(name + (LEVELS.containsKey(level) ? " (" + LEVELS.get(level)[l] + ")" : ""));
            }
        }
    }

    private static boolean isLanguages(JsonNode section) {
        String id = section.path("id").asString("").toLowerCase(Locale.ROOT);
        String fr = CvTree.pick(section.get("title"), "fr").toLowerCase(Locale.ROOT);
        String en = CvTree.pick(section.get("title"), "en").toLowerCase(Locale.ROOT);
        return id.startsWith("lang") || fr.startsWith("langue") || en.startsWith("language");
    }

    /** The header's name, e-mail and phone: none of them may reach the block, even written elsewhere. */
    private static Set<String> secrets(JsonNode cv) {
        Set<String> out = new HashSet<>();
        if (cv == null) {
            return out;
        }
        JsonNode h = cv.path("header");
        for (String lang : List.of("fr", "en")) {
            for (String word : CvTree.pick(h.get("name"), lang).split("[\\s,]+")) {
                if (word.strip().length() >= 3) {
                    out.add(word.strip());
                }
            }
        }
        // The header's location is never read: a wanted city written elsewhere stays
        for (String f : List.of("email", "phone")) {
            String v = CvTree.pick(h.get(f), "fr").strip();
            if (v.length() >= 4) {
                out.add(v);
            }
        }
        return out;
    }

    private static String block(String title, List<String> lines, Set<String> secrets, int max) {
        if (lines.isEmpty()) {
            return "";
        }
        String body = scrub(String.join("\n", lines), secrets);
        if (body.length() > max) {
            int cut = body.lastIndexOf('\n', max);
            body = body.substring(0, cut > max / 2 ? cut : max) + "\n…";
        }
        return title + "\n" + body;
    }

    /** E-mails, links and phone numbers out, and the words of the name. */
    static String scrub(String text, Set<String> secrets) {
        String out = PHONE.matcher(LINK.matcher(EMAIL.matcher(text).replaceAll("")).replaceAll("")).replaceAll("");
        for (String s : secrets) {
            out = Pattern.compile("(?iu)(?<![\\p{L}\\d])" + Pattern.quote(s) + "(?![\\p{L}\\d])").matcher(out).replaceAll("");
        }
        return out.replaceAll("(?<=\\S)[ \\t]{2,}", " ").replaceAll("(?m)( · )+$", "").replaceAll("(?m)^- ( · )+", "- ")
                .replaceAll("( · ){2,}", " · ").replaceAll("(?m)[ \\t]+$", "");
    }

    // ---------------------------------------------------------------- small helpers

    private interface Label {
        String of(String code);
    }

    private static List<String> codes(JsonNode p, String field, Label label) {
        List<String> out = new ArrayList<>();
        if (p != null) {
            for (JsonNode c : p.path(field)) {
                String v = label.of(c.asString(""));
                if (v != null) {
                    out.add(v);
                }
            }
        }
        return out;
    }

    private static String label(String key, int l) {
        return L.get(key)[l];
    }

    private static String text(JsonNode node, String field) {
        return node == null ? "" : node.path(field).asString("").strip();
    }

    private static void line(List<String> lines, String label, String value) {
        if (value != null && !value.isBlank()) {
            lines.add(label + " : " + value.strip());
        }
    }

    private static void add(List<String> list, String value) {
        if (value != null && !value.isBlank()) {
            list.add(value.strip().replaceAll("\\*\\*", ""));
        }
    }

    private static void addSkill(Set<String> skills, String name) {
        String n = name == null ? "" : name.strip();
        if (!n.isBlank() && skills.stream().noneMatch(s -> s.equalsIgnoreCase(n))) {
            skills.add(n);
        }
    }

    private static List<String> nonBlank(String... values) {
        List<String> out = new ArrayList<>();
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                out.add(v.strip());
            }
        }
        return out;
    }

    private static String first(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.strip();
            }
        }
        return "";
    }

    private static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\d]+", " ").strip();
    }

    private static String cut(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
