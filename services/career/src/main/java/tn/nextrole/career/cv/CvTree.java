package tn.nextrole.career.cv;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import tn.nextrole.career.apply.Facts;
import tn.nextrole.career.profile.ProfileDoc;
import tn.nextrole.career.profile.Work;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

/**
 * The CV tree, the same shape as career-platform's cv-engine: a design, a header, a summary and
 * sections of items. Every text is one string for both languages or {@code {"fr", "en"}}; a side
 * left empty is a text still to translate. {@code **mot**} prints in bold.
 */
public final class CvTree {

    public static final List<String> TEMPLATES = CvDesign.TEMPLATES.stream().map(CvDesign.Template::id).toList();
    public static final List<String> TYPES = List.of("jobs", "projects", "skills", "education", "bullets", "lines", "paragraph");
    static final List<String> ITEM_TEXTS = List.of("title", "date", "where", "text", "name", "label", "school", "degree", "place", "url");
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,80}");
    private static final Pattern URL = Pattern.compile("https?://[^\\s<>\"]{3,200}");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final Map<String, String[]> LANGUAGE_NAMES = new HashMap<>();
    private static final Map<String, String[]> LEVEL_NAMES = Map.of(
            "native", new String[] {"langue maternelle", "native"},
            "fluent", new String[] {"courant", "fluent"},
            "professional", new String[] {"professionnel", "professional"},
            "intermediate", new String[] {"intermédiaire", "intermediate"},
            "basic", new String[] {"notions", "basic"});

    static {
        String[][] names = {
                {"Arabe", "Arabic"}, {"Français", "French"}, {"Anglais", "English"}, {"Allemand", "German"},
                {"Espagnol", "Spanish"}, {"Italien", "Italian"}, {"Turc", "Turkish"}, {"Chinois", "Chinese"},
                {"Russe", "Russian"}, {"Portugais", "Portuguese"}, {"Japonais", "Japanese"}, {"Coréen", "Korean"},
                {"Néerlandais", "Dutch"}};
        for (String[] n : names) {
            LANGUAGE_NAMES.put(n[0].toLowerCase(Locale.ROOT), n);
            LANGUAGE_NAMES.put(n[1].toLowerCase(Locale.ROOT), n);
        }
        LANGUAGE_NAMES.put("francais", names[1]);
    }

    /** A text of the tree still to translate: where it is and the text in the other language. */
    record Missing(String path, String source) {
    }

    private CvTree() {
    }

    // ---------------------------------------------------------------- cleaning

    /** Keeps the known fields only, cut to size; ids are made unique. */
    public static ObjectNode clean(JsonNode in) {
        JsonNode src = in != null && in.isObject() ? in : JSON.createObjectNode();
        Set<String> ids = new HashSet<>();
        ObjectNode out = JSON.createObjectNode();
        out.set("design", CvDesign.clean(src.path("design")));
        JsonNode h = src.path("header");
        ObjectNode header = out.putObject("header");
        header.set("name", text(h.get("name"), 80));
        header.set("title", text(h.get("title"), 120));
        header.set("email", text(h.get("email"), 120));
        header.set("phone", text(h.get("phone"), 40));
        header.set("location", text(h.get("location"), 80));
        ArrayNode links = header.putArray("links");
        for (JsonNode l : list(h.get("links"), 6)) {
            String url = l.path("url").isString() ? l.get("url").asString().strip() : "";
            if (URL.matcher(url).matches()) {
                ObjectNode link = links.addObject();
                link.put("id", id(l, ids));
                link.set("label", text(l.get("label"), 40));
                link.put("url", url);
            }
        }
        out.set("summary", text(src.get("summary"), 1500));
        out.set("footnote", text(src.get("footnote"), 300));
        ArrayNode sections = out.putArray("sections");
        for (JsonNode s : list(src.get("sections"), 12)) {
            String type = s.path("type").asString("");
            if (!TYPES.contains(type)) {
                continue;
            }
            ObjectNode section = sections.addObject();
            section.put("id", id(s, ids));
            section.put("type", type);
            section.set("title", text(s.get("title"), 60));
            ArrayNode items = section.putArray("items");
            for (JsonNode i : list(s.get("items"), 40)) {
                if (!i.isObject()) {
                    continue;
                }
                ObjectNode item = items.addObject();
                item.put("id", id(i, ids));
                for (String f : ITEM_TEXTS) {
                    if (i.has(f)) {
                        item.set(f, text(i.get(f), "text".equals(f) ? 800 : 200));
                    }
                }
                if (i.has("bullets")) {
                    ArrayNode bullets = item.putArray("bullets");
                    for (JsonNode b : list(i.get("bullets"), 12)) {
                        JsonNode t = text(b.get("text"), 400);
                        if (!blank(t)) {
                            ObjectNode bullet = bullets.addObject();
                            bullet.put("id", id(b, ids));
                            bullet.set("text", t);
                            // The person's own pin: this line goes into every CV made for an offer
                            if (b.path("keep").asBoolean(false)) {
                                bullet.put("keep", true);
                            }
                        }
                    }
                }
                if (i.has("terms")) {
                    ArrayNode terms = item.putArray("terms");
                    for (JsonNode t : list(i.get("terms"), 40)) {
                        JsonNode v = text(t, 60);
                        if (!blank(v)) {
                            terms.add(v);
                        }
                    }
                }
            }
        }
        ObjectNode hidden = out.putObject("hidden");
        JsonNode hd = src.path("hidden");
        if (hd.isObject()) {
            for (Map.Entry<String, JsonNode> e : hd.properties()) {
                if (hidden.size() < 300 && e.getKey().length() <= 120 && e.getValue().asBoolean(false)) {
                    hidden.put(e.getKey(), true);
                }
            }
        }
        return out;
    }

    /** A text: a string for both languages, or {fr, en} with the sides that are strings. */
    static JsonNode text(JsonNode node, int max) {
        if (node != null && node.isString()) {
            return StringNode.valueOf(cut(node.asString(), max));
        }
        if (node != null && node.isObject()) {
            ObjectNode o = JSON.createObjectNode();
            for (String lang : List.of("fr", "en")) {
                if (node.path(lang).isString()) {
                    o.put(lang, cut(node.get(lang).asString(), max));
                }
            }
            return o;
        }
        return StringNode.valueOf("");
    }

    static boolean blank(JsonNode text) {
        if (text == null) {
            return true;
        }
        if (text.isString()) {
            return text.asString().isBlank();
        }
        return text.path("fr").asString("").isBlank() && text.path("en").asString("").isBlank();
    }

    /** The text in {@code lang}, or the other side when it is empty. */
    public static String pick(JsonNode text, String lang) {
        if (text == null) {
            return "";
        }
        if (text.isString()) {
            return text.asString();
        }
        String v = text.path(lang).asString("");
        return v.isBlank() ? text.path("fr".equals(lang) ? "en" : "fr").asString("") : v;
    }

    // ---------------------------------------------------------------- translation

    /** The texts with {@code to} empty and the other side written; never the name or the contact details. */
    static List<Missing> missing(JsonNode tree, String to) {
        String from = "en".equals(to) ? "fr" : "en";
        List<Missing> out = new ArrayList<>();
        add(out, tree.path("header").get("title"), "header.title", from, to);
        add(out, tree.get("summary"), "summary", from, to);
        add(out, tree.get("footnote"), "footnote", from, to);
        JsonNode sections = tree.path("sections");
        for (int s = 0; s < sections.size(); s++) {
            JsonNode section = sections.get(s);
            add(out, section.get("title"), "sections." + s + ".title", from, to);
            JsonNode items = section.path("items");
            for (int i = 0; i < items.size(); i++) {
                JsonNode item = items.get(i);
                String base = "sections." + s + ".items." + i;
                for (String f : ITEM_TEXTS) {
                    if (!"url".equals(f)) {
                        add(out, item.get(f), base + "." + f, from, to);
                    }
                }
                JsonNode bullets = item.path("bullets");
                for (int b = 0; b < bullets.size(); b++) {
                    add(out, bullets.get(b).get("text"), base + ".bullets." + b + ".text", from, to);
                }
                JsonNode terms = item.path("terms");
                for (int t = 0; t < terms.size(); t++) {
                    add(out, terms.get(t), base + ".terms." + t, from, to);
                }
            }
        }
        return out;
    }

    private static void add(List<Missing> out, JsonNode text, String path, String from, String to) {
        if (text != null && text.isObject() && text.path(to).asString("").isBlank() && !text.path(from).asString("").isBlank()) {
            out.add(new Missing(path, text.get(from).asString()));
        }
    }

    /** Writes one side of the text at {@code path} (a path from {@link #missing}). */
    static void set(ObjectNode tree, String path, String lang, String value) {
        JsonNode node = tree;
        for (String part : path.split("\\.")) {
            node = part.chars().allMatch(Character::isDigit) ? node.path(Integer.parseInt(part)) : node.path(part);
        }
        if (node instanceof ObjectNode text) {
            text.put(lang, value);
        }
    }

    // ---------------------------------------------------------------- from the profile

    record Contact(String name, String email, String phone) {
    }

    /** What the AI reads to write the CV: facts of the profile, no contact, no link, no city. */
    static String facts(JsonNode profile) {
        JsonNode p = ProfileDoc.clean(profile);
        ObjectNode f = JSON.createObjectNode();
        f.put("target", p.path("target").asString(""));
        f.put("alsoOpen", p.path("alsoOpen").asString(""));
        ArrayNode entries = f.putArray("entries");
        for (JsonNode e : p.path("entries")) {
            ObjectNode o = entries.addObject();
            for (String k : List.of("id", "kind", "title", "org", "dates", "text")) {
                o.put(k, e.path(k).asString(""));
            }
            o.put("type", Work.LABELS.getOrDefault(e.path("type").asString(""), ""));
            o.set("bullets", e.path("bullets").deepCopy());
            o.set("tools", e.path("tools").deepCopy());
        }
        ArrayNode skills = f.putArray("skills");
        for (JsonNode s : p.path("skills")) {
            if (s.path("onCv").asBoolean(true)) {
                skills.addObject().put("name", s.path("name").asString("")).put("group", s.path("group").asString(""))
                        .put("evidence", s.path("evidence").asString(""));
            }
        }
        ArrayNode quotes = f.putArray("quotes");
        for (JsonNode q : list(p.get("quotes"), 3)) {
            quotes.add(q.path("text").asString(""));
        }
        return JSON.writeValueAsString(f);
    }

    /**
     * The CV from the profile and what the AI wrote ({@code written}, may be null). The facts
     * (organisations, places, dates, tools, skills) always come from the profile; the AI only writes
     * the wording, and a text it did not give stays in the profile's words.
     */
    static ObjectNode fromProfile(JsonNode profile, JsonNode written, Contact contact, String lang) {
        JsonNode p = ProfileDoc.clean(profile);
        JsonNode w = written != null && written.isObject() ? written : JSON.createObjectNode();
        Map<String, JsonNode> byId = new HashMap<>();
        for (JsonNode e : w.path("entries")) {
            if (e.path("id").isString()) {
                byId.put(e.get("id").asString(), e);
            }
        }
        ObjectNode tree = JSON.createObjectNode();
        tree.putObject("design").put("template", "original").put("pages", 1);
        ObjectNode header = tree.putObject("header");
        header.put("name", nullToEmpty(contact.name()));
        header.set("title", bilingual(w.get("title"), p.path("target").asString(""), lang));
        header.put("email", nullToEmpty(contact.email()));
        header.put("phone", nullToEmpty(contact.phone()));
        header.put("location", p.path("city").asString(""));
        ArrayNode links = header.putArray("links");
        for (JsonNode l : p.path("links")) {
            if (l.path("onCv").asBoolean(false)) {
                links.addObject().put("id", rid()).put("label", l.path("label").asString("")).put("url", l.path("url").asString(""));
            }
        }
        tree.set("summary", bilingual(w.get("summary"), "", lang));
        ArrayNode sections = tree.putArray("sections");
        // Freelance work has its own title, first when the person has never been employed: the CV never mixes the two
        boolean employed = p.path("entries").valueStream().anyMatch(e -> Work.EMPLOYMENT.equals(e.path("type").asString("")));
        Predicate<JsonNode> forClients = e -> Work.freelance(e.path("type").asString(""));
        if (!employed) {
            entries(sections, p, byId, forClients, FREELANCE, "jobs", "Missions freelance", "Freelance work", lang);
        }
        entries(sections, p, byId, e -> "job".equals(e.path("kind").asString("")) && !forClients.test(e), "experience", "jobs", "Expériences",
                "Experience", lang);
        if (employed) {
            entries(sections, p, byId, forClients, FREELANCE, "jobs", "Missions freelance", "Freelance work", lang);
        }
        entries(sections, p, byId, e -> "project".equals(e.path("kind").asString("")) && !forClients.test(e), "projects", "projects", "Projets",
                "Projects", lang);
        entries(sections, p, byId, e -> "education".equals(e.path("kind").asString("")), "education", "education", "Formation", "Education", lang);
        skills(sections, p, w.path("skillGroups"), lang);
        languages(sections, p);
        tree.putObject("hidden");
        return clean(tree);
    }

    /** True for the section of freelance work, whatever its id. */
    public static boolean freelance(JsonNode section) {
        return "jobs".equals(section.path("type").asString("")) && Work.FREELANCE.equals(Work.guess("job", section.path("id").asString("") + " "
                + pick(section.get("title"), "fr") + " " + pick(section.get("title"), "en"), "", "").type());
    }

    /**
     * Puts the sections of a few accepted entries (made by {@link #fromProfile}) into another CV. An item the CV already has
     * gets the bullets and the tools it misses, nothing it says is replaced; a skill written somewhere is not repeated.
     */
    static void add(ObjectNode tree, JsonNode sections, String lang) {
        ArrayNode all = tree.withArray("sections");
        for (JsonNode more : sections) {
            String type = more.path("type").asString("");
            ObjectNode into = null;
            int after = -1;
            for (int n = 0; n < all.size(); n++) {
                JsonNode s = all.get(n);
                if (type.equals(s.path("type").asString("")) && !"key-skills".equals(s.path("id").asString(""))) {
                    after = n;
                    if (into == null && freelance(s) == freelance(more)) {
                        into = (ObjectNode) s;
                    }
                }
            }
            if ("skills".equals(type)) {
                skills(tree, all, into, more, lang);
                continue;
            }
            List<JsonNode> fresh = new ArrayList<>();
            for (JsonNode i : more.path("items")) {
                ObjectNode same = same(all, i, lang);
                if (same == null) {
                    fresh.add(i);
                } else {
                    complete(same, i, lang);
                }
            }
            if (fresh.isEmpty()) {
                continue;
            }
            if (into == null) {
                into = (ObjectNode) more.deepCopy();
                into.putArray("items");
                all.insert(after < 0 ? Math.min(1, all.size()) : after + 1, into);
            }
            ArrayNode items = into.withArray("items");
            for (int n = fresh.size() - 1; n >= 0; n--) {
                items.insert(0, fresh.get(n).deepCopy());
            }
        }
    }

    private static void skills(ObjectNode tree, ArrayNode all, ObjectNode into, JsonNode more, String lang) {
        String known = Facts.norm(JSON.writeValueAsString(tree.path("sections")));
        ArrayNode items = JSON.createArrayNode();
        for (JsonNode i : more.path("items")) {
            List<JsonNode> fresh = i.path("terms").valueStream().filter(t -> !Facts.hasIn(known, pick(t, lang))).toList();
            if (!fresh.isEmpty()) {
                ObjectNode line = (ObjectNode) i.deepCopy();
                ArrayNode terms = line.putArray("terms");
                fresh.forEach(terms::add);
                items.add(line);
            }
        }
        if (items.isEmpty()) {
            return;
        }
        if (into == null) {
            into = (ObjectNode) more.deepCopy();
            into.putArray("items");
            all.add(into);
        }
        items.forEach(into.withArray("items")::add);
    }

    private static ObjectNode same(ArrayNode sections, JsonNode item, String lang) {
        for (JsonNode s : sections) {
            for (JsonNode i : s.path("items")) {
                String name = Facts.norm(name(i, lang));
                if (i.path("id").asString("-").equals(item.path("id").asString("")) || !name.isBlank() && name.equals(Facts.norm(name(item, lang)))) {
                    return (ObjectNode) i;
                }
            }
        }
        return null;
    }

    private static String name(JsonNode item, String lang) {
        for (String f : List.of("title", "name", "degree")) {
            if (!pick(item.get(f), lang).isBlank()) {
                return pick(item.get(f), lang);
            }
        }
        return "";
    }

    private static void complete(ObjectNode item, JsonNode more, String lang) {
        String said = Facts.norm(JSON.writeValueAsString(item)).replace("**", "");
        ArrayNode bullets = item.withArray("bullets");
        more.path("bullets").valueStream().filter(b -> !said.contains(Facts.norm(pick(b.get("text"), lang)).replace("**", ""))).limit(4)
                .forEach(b -> bullets.add(b.deepCopy()));
        ArrayNode terms = item.withArray("terms");
        more.path("terms").valueStream().filter(t -> !Facts.hasIn(said, pick(t, lang))).forEach(terms::add);
        if (item.path("url").asString("").isBlank() && !more.path("url").asString("").isBlank()) {
            item.set("url", more.get("url"));
        }
    }

    /** A blank CV: the header and the usual sections, without items. */
    static ObjectNode empty(Contact contact) {
        ObjectNode tree = JSON.createObjectNode();
        tree.putObject("design").put("template", "original").put("pages", 1);
        ObjectNode header = tree.putObject("header");
        header.put("name", nullToEmpty(contact.name()));
        header.putObject("title").put("fr", "").put("en", "");
        header.put("email", nullToEmpty(contact.email()));
        header.put("phone", nullToEmpty(contact.phone()));
        header.put("location", "");
        header.putArray("links");
        tree.putObject("summary").put("fr", "").put("en", "");
        ArrayNode sections = tree.putArray("sections");
        String[][] all = {{"experience", "jobs", "Expériences", "Experience"}, {"projects", "projects", "Projets", "Projects"},
                {"education", "education", "Formation", "Education"}, {"skills", "skills", "Compétences", "Skills"},
                {"languages", "lines", "Langues", "Languages"}};
        for (String[] s : all) {
            ObjectNode section = sections.addObject();
            section.put("id", s[0]);
            section.put("type", s[1]);
            section.putObject("title").put("fr", s[2]).put("en", s[3]);
            section.putArray("items");
        }
        tree.putObject("hidden");
        return clean(tree);
    }

    /** The id of the section of freelance work. */
    public static final String FREELANCE = "freelance";

    private static void entries(ArrayNode sections, JsonNode p, Map<String, JsonNode> byId, Predicate<JsonNode> which, String id,
                                String type, String fr, String en, String lang) {
        ArrayNode items = JSON.createArrayNode();
        for (JsonNode e : p.path("entries")) {
            if (!which.test(e)) {
                continue;
            }
            JsonNode w = byId.getOrDefault(e.path("id").asString(), JSON.createObjectNode());
            ObjectNode item = items.addObject();
            item.put("id", e.path("id").asString());
            if (!e.path("repo").asString("").isBlank()) {
                item.put("url", e.path("repo").asString(""));
            }
            String org = e.path("org").asString("");
            String place = e.path("place").asString("");
            JsonNode title = bilingual(w.get("title"), e.path("title").asString(""), lang);
            switch (type) {
                case "education" -> {
                    item.set("degree", title);
                    item.put("school", org);
                    item.put("place", place);
                    item.put("date", e.path("dates").asString(""));
                    if (!e.path("text").asString("").isBlank()) {
                        item.set("text", bilingual(null, e.path("text").asString(""), lang));
                    }
                }
                case "projects" -> {
                    item.set("name", title);
                    item.put("where", org);
                    item.put("date", e.path("dates").asString(""));
                    item.set("bullets", bullets(w, e, lang));
                    item.set("terms", e.path("tools").deepCopy());
                }
                default -> {
                    item.set("title", title);
                    String where = org.isBlank() || place.isBlank() ? org + place : org + " · " + place;
                    // An internship says it is one, even when its title does not
                    if (Work.INTERNSHIP.equals(e.path("type").asString("")) && !Work.guess("job", pick(title, lang), org, "").sure()) {
                        item.putObject("where").put("fr", where.isBlank() ? "Stage" : where + " · Stage")
                                .put("en", where.isBlank() ? "Internship" : where + " · Internship");
                    } else {
                        item.put("where", where);
                    }
                    item.put("date", e.path("dates").asString(""));
                    item.set("bullets", bullets(w, e, lang));
                    item.set("terms", e.path("tools").deepCopy());
                }
            }
        }
        if (!items.isEmpty()) {
            ObjectNode section = sections.addObject();
            section.put("id", id);
            section.put("type", type);
            section.putObject("title").put("fr", fr).put("en", en);
            section.set("items", items);
        }
    }

    /** The AI's bullets when it gave some, else the profile's, else the entry's text as one bullet. */
    private static ArrayNode bullets(JsonNode written, JsonNode entry, String lang) {
        ArrayNode out = JSON.createArrayNode();
        for (JsonNode b : list(written.get("bullets"), 5)) {
            JsonNode t = bilingual(b, "", lang);
            if (!blank(t)) {
                ObjectNode bullet = out.addObject();
                bullet.put("id", rid());
                bullet.set("text", t);
            }
        }
        if (out.isEmpty()) {
            List<JsonNode> own = list(entry.get("bullets"), 8);
            if (own.isEmpty() && !entry.path("text").asString("").isBlank()) {
                own = List.of(entry.get("text"));
            }
            for (JsonNode b : own) {
                ObjectNode bullet = out.addObject();
                bullet.put("id", rid());
                bullet.putObject("text").put(lang, b.asString(""));
            }
        }
        return out;
    }

    private static void skills(ArrayNode sections, JsonNode p, JsonNode groups, String lang) {
        Map<String, String> onCv = new LinkedHashMap<>();
        Map<String, String> groupOf = new HashMap<>();
        for (JsonNode s : p.path("skills")) {
            if (s.path("onCv").asBoolean(true)) {
                String name = s.path("name").asString("");
                onCv.put(lower(name), name);
                groupOf.put(lower(name), s.path("group").asString(""));
            }
        }
        if (onCv.isEmpty()) {
            return;
        }
        ArrayNode items = JSON.createArrayNode();
        Set<String> used = new HashSet<>();
        for (JsonNode g : list(groups, 6)) {
            ArrayNode terms = JSON.createArrayNode();
            for (JsonNode s : g.path("skills")) {
                String key = lower(s.asString(""));
                if (onCv.containsKey(key) && used.add(key)) {
                    terms.add(onCv.get(key));
                }
            }
            JsonNode label = bilingual(g.get("label"), "", lang);
            if (!terms.isEmpty() && !blank(label)) {
                ObjectNode item = items.addObject();
                item.put("id", rid());
                item.set("label", label);
                item.set("terms", terms);
            }
        }
        Map<String, ArrayNode> rest = new LinkedHashMap<>();
        onCv.forEach((key, name) -> {
            if (used.add(key)) {
                rest.computeIfAbsent(groupOf.get(key), k -> JSON.createArrayNode()).add(name);
            }
        });
        boolean alone = items.isEmpty() && rest.size() == 1;
        rest.forEach((group, terms) -> {
            ObjectNode item = items.addObject();
            item.put("id", rid());
            if (!group.isBlank()) {
                item.putObject("label").put(lang, group);
            } else if (alone) {
                item.putObject("label").put("fr", "Compétences").put("en", "Skills");
            } else {
                item.putObject("label").put("fr", "Autres").put("en", "Other");
            }
            item.set("terms", terms);
        });
        ObjectNode section = sections.addObject();
        section.put("id", "skills");
        section.put("type", "skills");
        section.putObject("title").put("fr", "Compétences").put("en", "Skills");
        section.set("items", items);
    }

    private static void languages(ArrayNode sections, JsonNode p) {
        ArrayNode items = JSON.createArrayNode();
        for (JsonNode l : p.path("languages")) {
            String name = l.path("name").asString("");
            String[] names = LANGUAGE_NAMES.getOrDefault(lower(name), new String[] {name, name});
            String[] level = LEVEL_NAMES.get(l.path("level").asString(""));
            ObjectNode item = items.addObject();
            item.put("id", rid());
            item.putObject("text")
                    .put("fr", names[0] + (level == null ? "" : " : " + level[0]))
                    .put("en", names[1] + (level == null ? "" : ": " + level[1]));
        }
        if (!items.isEmpty()) {
            ObjectNode section = sections.addObject();
            section.put("id", "languages");
            section.put("type", "lines");
            section.putObject("title").put("fr", "Langues").put("en", "Languages");
            section.set("items", items);
        }
    }

    /** {fr, en} from the AI when both sides are there, else the fallback in the profile's language. */
    private static JsonNode bilingual(JsonNode written, String fallback, String lang) {
        if (written != null && written.isObject()) {
            String fr = written.path("fr").asString("").strip();
            String en = written.path("en").asString("").strip();
            if (!fr.isEmpty() || !en.isEmpty()) {
                ObjectNode o = JSON.createObjectNode();
                if (!fr.isEmpty()) {
                    o.put("fr", fr);
                }
                if (!en.isEmpty()) {
                    o.put("en", en);
                }
                return o;
            }
        }
        if (written != null && written.isString() && !written.asString().isBlank()) {
            return JSON.createObjectNode().put(lang, written.asString().strip());
        }
        return fallback == null || fallback.isBlank() ? StringNode.valueOf("") : JSON.createObjectNode().put(lang, fallback);
    }

    // ---------------------------------------------------------------- small helpers

    private static String id(JsonNode node, Set<String> ids) {
        String v = node == null ? "" : node.path("id").asString("");
        if (!ID.matcher(v).matches() || !ids.add(v)) {
            do {
                v = rid();
            } while (!ids.add(v));
        }
        return v;
    }

    static String rid() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }

    private static List<JsonNode> list(JsonNode node, int max) {
        List<JsonNode> out = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (JsonNode n : node) {
                if (out.size() >= max) {
                    break;
                }
                out.add(n);
            }
        }
        return out;
    }

    private static String cut(String value, int max) {
        String v = value.strip().replaceAll("[\\p{Cntrl}&&[^\\n]]", "");
        return v.length() <= max ? v : v.substring(0, max);
    }

    private static String lower(String s) {
        return s.strip().toLowerCase(Locale.ROOT);
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s.strip();
    }
}
