package tn.nextrole.career.cv.review;

import java.util.ArrayList;
import java.util.List;
import tn.nextrole.career.cv.CvTree;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The texts of a CV the review may correct, each with its place in the tree: the title, the summary,
 * the titles of jobs, the descriptions and the bullets. Never a fact field (dates, places, schools,
 * skills, contact). Hidden sections, items and bullets are left out, as the CV leaves them out.
 */
final class ReviewText {

    /** A text of the CV: its path in the tree, where it is for people, its kind and its words in the review's language. */
    record Text(String id, String path, String where, String kind, String text) {

        int max() {
            return switch (kind) {
                case "summary" -> 1500;
                case "title", "header" -> 120;
                case "text" -> 800;
                default -> 400;
            };
        }
    }

    /** At most this many texts go to the AI. */
    static final int MAX = 80;

    private ReviewText() {
    }

    static List<Text> texts(JsonNode tree, String lang) {
        List<Text> out = new ArrayList<>();
        add(out, "header.title", "Titre du CV", "header", tree.path("header").get("title"), lang);
        add(out, "summary", "Résumé", "summary", tree.get("summary"), lang);
        JsonNode sections = tree.path("sections");
        for (int s = 0; s < sections.size(); s++) {
            JsonNode section = sections.get(s);
            if (hidden(tree, section)) {
                continue;
            }
            String type = section.path("type").asString("");
            if ("skills".equals(type)) {
                continue;
            }
            String sectionTitle = CvTree.pick(section.get("title"), lang);
            JsonNode items = section.path("items");
            for (int i = 0; i < items.size(); i++) {
                JsonNode item = items.get(i);
                if (hidden(tree, item)) {
                    continue;
                }
                String base = "sections." + s + ".items." + i;
                String name = firstOf(item, lang, "title", "name", "degree", "label");
                String where = name.isBlank() ? sectionTitle : sectionTitle + " · " + name;
                if ("jobs".equals(type)) {
                    add(out, base + ".title", where, "title", item.get("title"), lang);
                }
                if (!"education".equals(type) || item.has("text")) {
                    add(out, base + ".text", where, "text", item.get("text"), lang);
                }
                JsonNode bullets = item.path("bullets");
                for (int b = 0; b < bullets.size(); b++) {
                    if (!hidden(tree, bullets.get(b))) {
                        add(out, base + ".bullets." + b + ".text", where, "bullet", bullets.get(b).get("text"), lang);
                    }
                }
            }
        }
        return out.size() > MAX ? out.subList(0, MAX) : out;
    }

    /** The text at {@code path} in {@code lang} (the other language when that side is empty). */
    static String at(JsonNode tree, String path, String lang) {
        JsonNode node = tree;
        for (String part : path.split("\\.")) {
            node = part.chars().allMatch(Character::isDigit) ? node.path(Integer.parseInt(part)) : node.path(part);
        }
        return node.isMissingNode() ? null : CvTree.pick(node, lang);
    }

    /**
     * Writes {@code value} at {@code path} for {@code lang}. The other language is emptied: it said the
     * old text, and the CV's translation fills it again.
     */
    static boolean set(ObjectNode tree, String path, String lang, String value) {
        String[] parts = path.split("\\.");
        JsonNode node = tree;
        for (int i = 0; i < parts.length - 1; i++) {
            String part = parts[i];
            node = part.chars().allMatch(Character::isDigit) ? node.path(Integer.parseInt(part)) : node.path(part);
        }
        if (!(node instanceof ObjectNode parent)) {
            return false;
        }
        ObjectNode text = parent.putObject(parts[parts.length - 1]);
        text.put(lang, value);
        return true;
    }

    static boolean hidden(JsonNode tree, JsonNode node) {
        return tree.path("hidden").path(node.path("id").asString("")).asBoolean(false);
    }

    private static void add(List<Text> out, String path, String where, String kind, JsonNode text, String lang) {
        String v = text == null ? "" : CvTree.pick(text, lang).strip();
        if (!v.isEmpty()) {
            out.add(new Text("t" + out.size(), path, where, kind, v));
        }
    }

    private static String firstOf(JsonNode item, String lang, String... fields) {
        for (String f : fields) {
            String v = CvTree.pick(item.get(f), lang).strip();
            if (!v.isEmpty()) {
                return v.length() > 60 ? v.substring(0, 59) + "…" : v;
            }
        }
        return "";
    }
}
