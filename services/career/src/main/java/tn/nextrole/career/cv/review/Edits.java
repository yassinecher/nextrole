package tn.nextrole.career.cv.review;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tn.nextrole.career.cv.CvTree;
import tn.nextrole.platform.web.ApiException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * What the review and the « Chat RH » share: a proposed change of one text of the CV (where, original,
 * suggestion, reason), the outline of the CV the AI reads (never the name or the contact details), and
 * the candidate's choices applied to the tree. A change applies only where the CV still says the
 * original; two changes of the same text (two versions of the summary) cannot both be taken.
 */
final class Edits {

    /** A choice of the candidate on one change: accept, reject, or edit (with their own text). */
    record Decision(String id, String action, String text) {
    }

    /** What the choices did to the tree, and what to keep of them. */
    record Outcome(int applied, int rejected, ObjectNode recorded) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private Edits() {
    }

    /** A change of the text {@code t}, as the web shows it. */
    static ObjectNode of(String id, ReviewText.Text t, String suggestion, String reason, String priority) {
        return JSON.createObjectNode().put("id", id).put("path", t.path()).put("where", t.where()).put("kind", t.kind())
                .put("max", t.max()).put("original", t.text()).put("suggestion", suggestion).put("reason", reason)
                .put("priority", priority);
    }

    /** The CV as the AI reads it: the title, the sections and the texts it may change, by id. No contact, no name. */
    static ObjectNode outline(JsonNode tree, List<ReviewText.Text> texts, String lang) {
        ObjectNode in = JSON.createObjectNode();
        in.put("cvTitle", CvTree.pick(tree.path("header").get("title"), lang));
        ArrayNode sections = in.putArray("cv");
        for (JsonNode s : tree.path("sections")) {
            if (ReviewText.hidden(tree, s)) {
                continue;
            }
            ObjectNode o = sections.addObject();
            o.put("title", CvTree.pick(s.get("title"), lang));
            o.put("type", s.path("type").asString(""));
            ArrayNode items = o.putArray("items");
            for (JsonNode i : s.path("items")) {
                if (ReviewText.hidden(tree, i)) {
                    continue;
                }
                ObjectNode item = items.addObject();
                for (String f : List.of("title", "name", "degree", "school", "where", "date", "label", "text")) {
                    String v = CvTree.pick(i.get(f), lang);
                    if (!v.isBlank()) {
                        item.put(f, v);
                    }
                }
                if (i.path("terms").size() > 0) {
                    ArrayNode terms = item.putArray("terms");
                    i.path("terms").forEach(t -> terms.add(CvTree.pick(t, lang)));
                }
            }
        }
        ArrayNode list = in.putArray("texts");
        for (ReviewText.Text t : texts) {
            list.addObject().put("id", t.id()).put("where", t.where()).put("text", t.text());
        }
        return in;
    }

    /**
     * Applies the accepted and edited changes to {@code tree}. A change whose text moved in the CV since
     * it was proposed answers 409; an unknown id is skipped.
     */
    static Outcome apply(ObjectNode tree, String lang, JsonNode edits, List<Decision> decisions) {
        Map<String, JsonNode> byId = new HashMap<>();
        for (JsonNode c : edits) {
            byId.put(c.path("id").asString(""), c);
        }
        ObjectNode recorded = JSON.createObjectNode();
        Set<String> seen = new HashSet<>();
        Set<String> paths = new HashSet<>();
        int applied = 0;
        int rejected = 0;
        for (Decision d : decisions == null ? List.<Decision>of() : decisions) {
            JsonNode c = d == null ? null : byId.get(d.id());
            if (c == null || !seen.add(d.id())) {
                continue;
            }
            String action = d.action() == null ? "" : d.action();
            switch (action) {
                case "reject" -> {
                    recorded.putObject(d.id()).put("action", "reject");
                    rejected++;
                }
                case "accept", "edit" -> {
                    String text = "accept".equals(action) ? c.path("suggestion").asString("") : d.text();
                    if (text == null || text.isBlank()) {
                        throw ApiException.badRequest("empty_text", "Une modification est vide.");
                    }
                    text = text.strip();
                    int max = c.path("max").asInt(400);
                    text = text.length() <= max ? text : text.substring(0, max);
                    String path = c.path("path").asString("");
                    if (!paths.add(path)) {
                        throw ApiException.badRequest("same_text", "Choisissez une seule proposition pour « " + c.path("where").asString("") + " ».");
                    }
                    String now = ReviewText.at(tree, path, lang);
                    if (now == null || !now.strip().equals(c.path("original").asString("").strip())) {
                        throw ApiException.conflict("cv_changed", "Ce texte a changé dans le CV depuis la proposition. Demandez une nouvelle proposition.");
                    }
                    ReviewText.set(tree, path, lang, text);
                    ObjectNode r = recorded.putObject(d.id()).put("action", action);
                    if ("edit".equals(action)) {
                        r.put("text", text);
                    }
                    applied++;
                }
                default -> throw ApiException.badRequest("bad_action", "Choix inconnu.");
            }
        }
        return new Outcome(applied, rejected, recorded);
    }
}
