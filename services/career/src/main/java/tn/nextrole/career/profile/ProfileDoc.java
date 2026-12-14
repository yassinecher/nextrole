package tn.nextrole.career.profile;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The profile document: what the candidate looks for, their entries (education, jobs, projects),
 * skills with an example, languages, links and their own words. {@link #clean} keeps only the known
 * fields, cut to size, whatever the browser or the AI sends. Contact details are never here.
 */
public final class ProfileDoc {

    public static final List<String> WORK_MODES = List.of("onsite", "hybrid", "remote");
    public static final List<String> CONTRACTS = List.of("cdi", "cdd", "sivp", "stage", "alternance", "freelance");
    /** The countries a candidate may prefer (ISO 3166-1 alpha-2), at most {@link #MAX_COUNTRIES}. */
    public static final List<String> COUNTRIES = List.of("TN", "FR", "DE", "BE", "CH", "LU", "NL", "IT", "ES", "PT", "GB", "IE",
            "MT", "PL", "SE", "CA", "US", "MA", "DZ", "LY", "EG", "AE", "SA", "QA", "KW", "OM", "BH");
    public static final int MAX_COUNTRIES = 5;
    public static final List<String> KINDS = List.of("education", "job", "project");
    public static final List<String> LEVELS = List.of("native", "fluent", "professional", "intermediate", "basic");
    private static final Pattern URL = Pattern.compile("https?://[^\\s<>\"]{3,200}");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private ProfileDoc() {
    }

    public static ObjectNode empty() {
        return clean(JSON.createObjectNode());
    }

    public static ObjectNode clean(JsonNode in) {
        JsonNode src = in == null || !in.isObject() ? JSON.createObjectNode() : in;
        ObjectNode out = JSON.createObjectNode();
        out.put("target", text(src, "target", 120));
        out.put("alsoOpen", text(src, "alsoOpen", 160));
        out.put("city", text(src, "city", 80));
        out.put("available", text(src, "available", 80));
        out.put("priorities", text(src, "priorities", 300));
        out.set("workModes", choices(src.get("workModes"), WORK_MODES));
        out.set("contracts", choices(src.get("contracts"), CONTRACTS));
        ArrayNode countries = choices(src.get("countries"), COUNTRIES);
        while (countries.size() > MAX_COUNTRIES) {
            countries.remove(countries.size() - 1);
        }
        out.set("countries", countries);
        out.set("keywords", strings(src.get("keywords"), 15, 40));
        ArrayNode entries = out.putArray("entries");
        for (JsonNode e : list(src.get("entries"), 30)) {
            String kind = text(e, "kind", 20);
            String title = text(e, "title", 160);
            if (!KINDS.contains(kind) || title.isEmpty()) {
                continue;
            }
            ObjectNode o = entries.addObject();
            o.put("id", id(e));
            o.put("kind", kind);
            o.put("title", title);
            o.put("org", text(e, "org", 120));
            o.put("place", text(e, "place", 80));
            o.put("dates", text(e, "dates", 60));
            o.put("text", text(e, "text", 600));
            o.set("bullets", strings(e.get("bullets"), 8, 240));
            o.set("tools", strings(e.get("tools"), 12, 40));
            Work.Guess type = Work.settle(kind, text(e, "type", 20), e.path("typeSure").asBoolean(false), title, text(e, "org", 120),
                    text(e, "text", 600));
            o.put("type", type.type());
            o.put("typeSure", type.sure());
            o.put("source", text(e, "source", 40));
            o.put("confirmed", e.path("confirmed").asBoolean(false));
            if (URL.matcher(text(e, "repo", 200)).matches()) {
                o.put("repo", text(e, "repo", 200));
            }
            ArrayNode earlier = earlier(e.get("earlier"));
            if (!earlier.isEmpty()) {
                o.set("earlier", earlier);
            }
        }
        ArrayNode skills = out.putArray("skills");
        Set<String> seen = new HashSet<>();
        for (JsonNode s : list(src.get("skills"), 60)) {
            String name = text(s, "name", 40);
            if (name.isEmpty() || !seen.add(name.toLowerCase(Locale.ROOT))) {
                continue;
            }
            ObjectNode o = skills.addObject();
            o.put("name", name);
            o.put("group", text(s, "group", 40));
            o.put("evidence", text(s, "evidence", 160));
            o.put("onCv", !s.has("onCv") || s.get("onCv").asBoolean(true));
            o.put("source", text(s, "source", 40));
            o.put("confirmed", s.path("confirmed").asBoolean(false));
        }
        ArrayNode languages = out.putArray("languages");
        Set<String> names = new HashSet<>();
        for (JsonNode l : list(src.get("languages"), 8)) {
            String name = text(l, "name", 40);
            String level = text(l, "level", 20);
            if (name.isEmpty() || !names.add(name.toLowerCase(Locale.ROOT))) {
                continue;
            }
            ObjectNode o = languages.addObject();
            o.put("name", name);
            o.put("level", LEVELS.contains(level) ? level : "");
        }
        ArrayNode links = out.putArray("links");
        for (JsonNode l : list(src.get("links"), 10)) {
            String url = text(l, "url", 200);
            if (!URL.matcher(url).matches()) {
                continue;
            }
            ObjectNode o = links.addObject();
            o.put("id", id(l));
            o.put("label", text(l, "label", 40));
            o.put("url", url);
            o.put("onCv", l.path("onCv").asBoolean(false));
        }
        ArrayNode quotes = out.putArray("quotes");
        for (JsonNode q : list(src.get("quotes"), 10)) {
            String t = text(q, "text", 300);
            if (!t.isEmpty()) {
                quotes.addObject().put("text", t).put("source", text(q, "source", 80));
            }
        }
        ArrayNode checks = out.putArray("checks");
        for (JsonNode c : list(src.get("checks"), 12)) {
            String t = text(c, "text", 300);
            if (!t.isEmpty()) {
                checks.addObject().put("id", id(c)).put("text", t).put("source", text(c, "source", 40));
            }
        }
        return out;
    }

    /**
     * Adds what the candidate accepted from an interview answer: fields set, entries and skills
     * added once, languages updated. Returns a new, clean document.
     */
    public static ObjectNode merge(JsonNode profile, JsonNode proposal, String source) {
        ObjectNode doc = clean(profile);
        JsonNode p = proposal == null ? JSON.createObjectNode() : proposal;
        JsonNode fields = p.path("profile");
        for (String f : List.of("target", "alsoOpen", "city", "available", "priorities")) {
            String v = text(fields, f, 300);
            if (!v.isEmpty()) {
                doc.put(f, v);
            }
        }
        for (String f : List.of("workModes", "contracts")) {
            ArrayNode merged = (ArrayNode) doc.get(f);
            for (JsonNode v : list(fields.get(f), 10)) {
                if (v.isString() && !contains(merged, v.asString())) {
                    merged.add(v.asString());
                }
            }
        }
        ArrayNode entries = (ArrayNode) doc.get("entries");
        // What was read in a file waits for the person's « c'est juste »; what they accepted one by one is theirs already
        boolean confirmed = !IMPORTED.equals(source);
        for (JsonNode e : list(p.get("entries"), 30)) {
            ObjectNode same = entry(entries, text(e, "into", 36));
            if (same != null) {
                enrich(same, e, source);
                continue;
            }
            String key = (text(e, "kind", 20) + "|" + text(e, "title", 160) + "|" + text(e, "org", 120)).toLowerCase(Locale.ROOT);
            boolean known = false;
            for (JsonNode x : entries) {
                known |= (text(x, "kind", 20) + "|" + text(x, "title", 160) + "|" + text(x, "org", 120)).toLowerCase(Locale.ROOT).equals(key);
            }
            if (!known) {
                ObjectNode copy = e.isObject() ? ((ObjectNode) e).deepCopy() : JSON.createObjectNode();
                copy.put("id", UUID.randomUUID().toString());
                copy.put("source", source);
                copy.put("confirmed", confirmed);
                entries.add(copy);
            }
        }
        ArrayNode skills = (ArrayNode) doc.get("skills");
        for (JsonNode s : list(p.get("skills"), 40)) {
            String name = text(s, "name", 40);
            ObjectNode existing = null;
            for (JsonNode x : skills) {
                if (text(x, "name", 40).equalsIgnoreCase(name)) {
                    existing = (ObjectNode) x;
                }
            }
            if (existing == null && !name.isEmpty()) {
                skills.addObject().put("name", name).put("group", text(s, "group", 40)).put("evidence", text(s, "evidence", 160))
                        .put("onCv", true).put("source", source).put("confirmed", confirmed);
            } else if (existing != null && text(existing, "evidence", 160).isEmpty()) {
                existing.put("evidence", text(s, "evidence", 160));
            }
        }
        ArrayNode languages = (ArrayNode) doc.get("languages");
        for (JsonNode l : list(p.get("languages"), 8)) {
            String name = text(l, "name", 40);
            ObjectNode existing = null;
            for (JsonNode x : languages) {
                if (text(x, "name", 40).equalsIgnoreCase(name)) {
                    existing = (ObjectNode) x;
                }
            }
            if (existing != null) {
                existing.put("level", text(l, "level", 20));
            } else if (!name.isEmpty()) {
                languages.addObject().put("name", name).put("level", text(l, "level", 20));
            }
        }
        ArrayNode links = (ArrayNode) doc.get("links");
        for (JsonNode l : list(p.get("links"), 8)) {
            String url = text(l, "url", 200);
            boolean known = false;
            for (JsonNode x : links) {
                known |= text(x, "url", 200).equalsIgnoreCase(url);
            }
            if (!known && URL.matcher(url).matches()) {
                links.addObject().put("id", UUID.randomUUID().toString()).put("label", text(l, "label", 40)).put("url", url)
                        .put("onCv", true);
            }
        }
        ArrayNode checks = (ArrayNode) doc.get("checks");
        for (JsonNode c : list(p.get("toCheck"), 4)) {
            String t = c.isString() ? c.asString() : text(c, "text", 300);
            if (!t.isBlank()) {
                checks.addObject().put("id", UUID.randomUUID().toString()).put("text", cut(t, 300)).put("source", source);
            }
        }
        String quote = text(p, "quote", 300);
        if (!quote.isEmpty()) {
            ((ArrayNode) doc.get("quotes")).addObject().put("text", quote).put("source", source);
        }
        return clean(doc);
    }

    /** The source of what was read in an imported CV. */
    public static final String IMPORTED = "cv";
    private static final int MAX_EARLIER = 3;

    /** The entry with this id, or null. */
    public static ObjectNode entry(JsonNode entries, String id) {
        for (JsonNode x : entries) {
            if (!id.isEmpty() && id.equals(text(x, "id", 36))) {
                return (ObjectNode) x;
            }
        }
        return null;
    }

    /** An entry the profile already has gets more detail: nothing it said is lost, and how it was before stays with it. */
    private static void enrich(ObjectNode entry, JsonNode more, String source) {
        ObjectNode before = entry.deepCopy();
        if (!text(more, "text", 600).isEmpty()) {
            entry.put("text", text(more, "text", 600));
        }
        for (String f : List.of("org", "place", "dates", "repo")) {
            if (text(entry, f, 200).isEmpty() && !text(more, f, 200).isEmpty()) {
                entry.put(f, text(more, f, 200));
            }
        }
        for (String f : List.of("bullets", "tools")) {
            ArrayNode all = JSON.createArrayNode();
            list(entry.get(f), 12).forEach(all::add);
            list(more.get(f), 12).forEach(all::add);
            entry.set(f, all);
        }
        if (more.path("typeSure").asBoolean(false)) {
            entry.put("type", text(more, "type", 20)).put("typeSure", true);
        }
        entry.put("confirmed", true);
        remember(entry, before, source);
    }

    /** Puts {@code before} with the entry's earlier versions, when its words really changed. */
    private static void remember(ObjectNode entry, JsonNode before, String by) {
        boolean same = List.of("title", "org", "dates", "text").stream().allMatch(f -> text(entry, f, 600).equals(text(before, f, 600)))
                && strings(entry.get("bullets"), 8, 240).equals(strings(before.get("bullets"), 8, 240))
                && strings(entry.get("tools"), 12, 40).equals(strings(before.get("tools"), 12, 40));
        if (same) {
            return;
        }
        ObjectNode old = JSON.createObjectNode();
        for (String f : List.of("title", "org", "dates", "text", "source")) {
            old.put(f, text(before, f, 600));
        }
        old.set("bullets", strings(before.get("bullets"), 8, 240));
        old.set("tools", strings(before.get("tools"), 12, 40));
        old.put("by", by).put("at", OffsetDateTime.now().toString());
        ArrayNode all = JSON.createArrayNode();
        all.add(old);
        list(before.get("earlier"), MAX_EARLIER - 1).forEach(all::add);
        entry.set("earlier", all);
    }

    /** What the person saves from the page: an entry they changed keeps how it was before; the history is the server's. */
    static ObjectNode saved(JsonNode before, JsonNode after) {
        ObjectNode doc = clean(after);
        JsonNode old = clean(before).get("entries");
        for (JsonNode e : doc.get("entries")) {
            ObjectNode now = (ObjectNode) e;
            ObjectNode was = entry(old, text(e, "id", 36));
            now.remove("earlier");
            if (was != null) {
                if (was.has("earlier")) {
                    now.set("earlier", was.get("earlier").deepCopy());
                }
                remember(now, was, "profile");
            }
        }
        return doc;
    }

    private static ArrayNode earlier(JsonNode node) {
        ArrayNode out = JSON.createArrayNode();
        for (JsonNode v : list(node, MAX_EARLIER)) {
            ObjectNode o = out.addObject();
            for (String f : List.of("title", "org", "dates", "text", "source", "by", "at")) {
                o.put(f, text(v, f, 600));
            }
            o.set("bullets", strings(v.get("bullets"), 8, 240));
            o.set("tools", strings(v.get("tools"), 12, 40));
        }
        return out;
    }

    /** What the AI proposes from one answer, kept to the known fields; null when nothing is left. */
    public static ObjectNode cleanProposal(JsonNode in) {
        if (in == null || !in.isObject()) {
            return null;
        }
        ObjectNode out = JSON.createObjectNode();
        ObjectNode profile = JSON.createObjectNode();
        JsonNode f = in.path("profile");
        String[][] fields = {{"target", "120"}, {"alsoOpen", "160"}, {"city", "80"}, {"available", "80"}, {"priorities", "300"}};
        for (String[] field : fields) {
            String v = text(f, field[0], Integer.parseInt(field[1]));
            if (!v.isEmpty()) {
                profile.put(field[0], v);
            }
        }
        ArrayNode modes = choices(f.get("workModes"), WORK_MODES);
        if (!modes.isEmpty()) {
            profile.set("workModes", modes);
        }
        ArrayNode contracts = choices(f.get("contracts"), CONTRACTS);
        if (!contracts.isEmpty()) {
            profile.set("contracts", contracts);
        }
        if (!profile.isEmpty()) {
            out.set("profile", profile);
        }
        ArrayNode entries = JSON.createArrayNode();
        for (JsonNode e : list(in.get("entries"), 4)) {
            String kind = text(e, "kind", 20);
            String title = text(e, "title", 160);
            if (!KINDS.contains(kind) || title.isEmpty()) {
                continue;
            }
            ObjectNode o = entries.addObject();
            o.put("kind", kind);
            o.put("title", title);
            o.put("org", text(e, "org", 120));
            o.put("place", text(e, "place", 80));
            o.put("dates", text(e, "dates", 60));
            o.put("text", text(e, "text", 600));
            o.set("bullets", strings(e.get("bullets"), 8, 240));
            o.set("tools", strings(e.get("tools"), 12, 40));
            if (Work.known(kind, text(e, "type", 20))) {
                o.put("type", text(e, "type", 20));
                o.put("typeSure", e.path("typeSure").asBoolean(false));
            }
            if (!text(e, "into", 36).isEmpty()) {
                o.put("into", text(e, "into", 36));
            }
            if (URL.matcher(text(e, "repo", 200)).matches()) {
                o.put("repo", text(e, "repo", 200));
            }
        }
        if (!entries.isEmpty()) {
            out.set("entries", entries);
        }
        ArrayNode skills = JSON.createArrayNode();
        Set<String> seen = new HashSet<>();
        for (JsonNode s : list(in.get("skills"), 15)) {
            String name = text(s, "name", 40);
            if (!name.isEmpty() && seen.add(name.toLowerCase(Locale.ROOT))) {
                skills.addObject().put("name", name).put("group", text(s, "group", 40)).put("evidence", text(s, "evidence", 160));
            }
        }
        if (!skills.isEmpty()) {
            out.set("skills", skills);
        }
        ArrayNode languages = JSON.createArrayNode();
        for (JsonNode l : list(in.get("languages"), 6)) {
            String name = text(l, "name", 40);
            String level = text(l, "level", 20);
            if (!name.isEmpty()) {
                languages.addObject().put("name", name).put("level", LEVELS.contains(level) ? level : "");
            }
        }
        if (!languages.isEmpty()) {
            out.set("languages", languages);
        }
        ArrayNode toCheck = JSON.createArrayNode();
        for (JsonNode c : list(in.get("toCheck"), 4)) {
            String t = c.isString() ? clip(c.asString(), 300) : "";
            if (!t.isEmpty()) {
                toCheck.add(t);
            }
        }
        if (!toCheck.isEmpty()) {
            out.set("toCheck", toCheck);
        }
        String quote = text(in, "quote", 300);
        if (!quote.isEmpty()) {
            out.put("quote", quote);
        }
        return out.isEmpty() ? null : out;
    }

    /** From 0 to 100: the parts S26 counts. */
    public static int completion(JsonNode profile) {
        JsonNode d = clean(profile);
        int score = 0;
        score += d.get("target").asString().isEmpty() ? 0 : 15;
        score += d.get("city").asString().isEmpty() ? 0 : 5;
        score += d.get("available").asString().isEmpty() ? 0 : 5;
        score += d.get("contracts").isEmpty() ? 0 : 5;
        score += d.get("workModes").isEmpty() ? 0 : 5;
        long education = count(d, "education");
        long jobs = count(d, "job");
        long projects = count(d, "project");
        score += education > 0 ? 15 : 0;
        score += jobs > 0 ? 15 : 0;
        score += projects > 0 ? 10 : 0;
        int skills = d.get("skills").size();
        score += Math.min(15, skills * 3);
        score += d.get("languages").isEmpty() ? 0 : 5;
        score += d.get("links").isEmpty() ? 0 : 5;
        return Math.min(100, score);
    }

    private static long count(JsonNode d, String kind) {
        long n = 0;
        for (JsonNode e : d.get("entries")) {
            n += kind.equals(e.get("kind").asString()) ? 1 : 0;
        }
        return n;
    }

    private static boolean contains(ArrayNode array, String value) {
        for (JsonNode v : array) {
            if (v.asString().equals(value)) {
                return true;
            }
        }
        return false;
    }

    static List<JsonNode> list(JsonNode node, int max) {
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

    private static ArrayNode strings(JsonNode node, int max, int length) {
        ArrayNode out = JSON.createArrayNode();
        Set<String> seen = new HashSet<>();
        for (JsonNode n : list(node, max * 2)) {
            String v = n.isString() ? clip(n.asString(), length) : "";
            if (!v.isEmpty() && seen.add(v.toLowerCase(Locale.ROOT)) && out.size() < max) {
                out.add(v);
            }
        }
        return out;
    }

    private static ArrayNode choices(JsonNode node, List<String> allowed) {
        ArrayNode out = JSON.createArrayNode();
        for (JsonNode n : list(node, 10)) {
            String v = n.isString() ? n.asString() : "";
            if (allowed.contains(v) && !contains(out, v)) {
                out.add(v);
            }
        }
        return out;
    }

    private static String id(JsonNode node) {
        String v = text(node, "id", 36);
        try {
            return UUID.fromString(v).toString();
        } catch (IllegalArgumentException e) {
            return UUID.randomUUID().toString();
        }
    }

    static String text(JsonNode node, String field, int max) {
        JsonNode v = node == null ? null : node.get(field);
        return v == null || !v.isString() ? "" : clip(v.asString(), max);
    }

    private static String clip(String value, int max) {
        String v = value.strip().replaceAll("[\\p{Cntrl}&&[^\\n]]", "");
        return cut(v, max);
    }

    private static String cut(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
