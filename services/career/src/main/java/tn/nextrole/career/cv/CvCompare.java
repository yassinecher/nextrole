package tn.nextrole.career.cv;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Two versions of a CV, part by part: the layout, the header, the summary, each section (by id, then
 * each item of a section by id) and the footnote. Each part says added, removed, changed, moved or
 * same, with its lines before and after, as the candidate reads them (French and English).
 */
final class CvCompare {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> ITEM_LABELS = List.of("title", "name", "degree", "label", "school", "text");

    private CvCompare() {
    }

    static ArrayNode diff(JsonNode before, JsonNode after) {
        ArrayNode parts = JSON.createArrayNode();
        parts.add(part("design", "Mise en page", before.get("design"), after.get("design"), design(before), design(after)));
        parts.add(part("header", "En-tête", before.get("header"), after.get("header"), header(before), header(after)));
        parts.add(part("summary", "Résumé", before.get("summary"), after.get("summary"),
                lines(before.get("summary")), lines(after.get("summary"))));

        Map<String, JsonNode> old = byId(before.path("sections"));
        Map<String, JsonNode> now = byId(after.path("sections"));
        List<String> oldOrder = new ArrayList<>(old.keySet());
        List<String> newOrder = new ArrayList<>(now.keySet());
        for (String id : newOrder) {
            JsonNode b = now.get(id);
            JsonNode a = old.get(id);
            ObjectNode p = part("section:" + id, label(b), a, b, a == null ? List.of() : section(a), section(b));
            if (a != null && a.equals(b) && oldOrder.indexOf(id) != newOrder.indexOf(id)) {
                p.put("status", "moved");
            }
            if (a != null && !a.equals(b)) {
                p.set("items", items(a.path("items"), b.path("items")));
            }
            parts.add(p);
        }
        for (String id : oldOrder) {
            if (!now.containsKey(id)) {
                JsonNode a = old.get(id);
                parts.add(part("section:" + id, label(a), a, null, section(a), List.of()));
            }
        }
        parts.add(part("hidden", "Éléments masqués", before.get("hidden"), after.get("hidden"),
                hidden(before), hidden(after)));
        parts.add(part("footnote", "Note de bas de page", before.get("footnote"), after.get("footnote"),
                lines(before.get("footnote")), lines(after.get("footnote"))));
        return parts;
    }

    private static ArrayNode items(JsonNode before, JsonNode after) {
        ArrayNode out = JSON.createArrayNode();
        Map<String, JsonNode> old = byId(before);
        Map<String, JsonNode> now = byId(after);
        for (Map.Entry<String, JsonNode> e : now.entrySet()) {
            JsonNode a = old.get(e.getKey());
            JsonNode b = e.getValue();
            if (a == null || !a.equals(b)) {
                out.add(part(e.getKey(), itemLabel(b), a, b, a == null ? List.of() : item(a), item(b)));
            }
        }
        for (Map.Entry<String, JsonNode> e : old.entrySet()) {
            if (!now.containsKey(e.getKey())) {
                out.add(part(e.getKey(), itemLabel(e.getValue()), e.getValue(), null, item(e.getValue()), List.of()));
            }
        }
        return out;
    }

    private static ObjectNode part(String key, String label, JsonNode a, JsonNode b, List<String> before, List<String> after) {
        boolean hadA = present(a);
        boolean hasB = present(b);
        String status = !hadA && !hasB ? "same" : !hadA ? "added" : !hasB ? "removed" : a.equals(b) ? "same" : "changed";
        ObjectNode p = JSON.createObjectNode();
        p.put("key", key);
        p.put("label", label);
        p.put("status", status);
        ArrayNode bl = p.putArray("before");
        before.forEach(bl::add);
        ArrayNode al = p.putArray("after");
        after.forEach(al::add);
        return p;
    }

    private static boolean present(JsonNode n) {
        if (n == null || n.isNull() || n.isMissingNode()) {
            return false;
        }
        if (n.isString() || (n.isObject() && (n.has("fr") || n.has("en")) && n.size() <= 2)) {
            return !CvTree.blank(n);
        }
        return !n.isEmpty() || n.isValueNode();
    }

    private static List<String> design(JsonNode tree) {
        List<String> out = new ArrayList<>();
        JsonNode d = tree.path("design");
        d.properties().forEach(e -> out.add(e.getKey() + " : " + (e.getValue().isValueNode() ? e.getValue().asString() : e.getValue().toString())));
        return out;
    }

    private static List<String> header(JsonNode tree) {
        JsonNode h = tree.path("header");
        List<String> out = new ArrayList<>();
        for (String f : List.of("name", "title", "email", "phone", "location")) {
            String t = text(h.get(f));
            if (!t.isBlank()) {
                out.add(t);
            }
        }
        for (JsonNode link : h.path("links")) {
            out.add(text(link.get("label")) + " : " + link.path("url").asString(""));
        }
        return out;
    }

    private static List<String> section(JsonNode section) {
        List<String> out = new ArrayList<>();
        for (JsonNode item : section.path("items")) {
            List<String> lines = item(item);
            if (!lines.isEmpty()) {
                out.add(String.join(" · ", lines));
            }
        }
        return out;
    }

    private static List<String> item(JsonNode item) {
        List<String> out = new ArrayList<>();
        for (String f : CvTree.ITEM_TEXTS) {
            String t = text(item.get(f));
            if (!t.isBlank()) {
                out.add(t);
            }
        }
        for (JsonNode b : item.path("bullets")) {
            String t = text(b.get("text"));
            if (!t.isBlank()) {
                out.add("• " + t);
            }
        }
        List<String> terms = new ArrayList<>();
        item.path("terms").forEach(t -> terms.add(text(t)));
        if (!terms.isEmpty()) {
            out.add(String.join(", ", terms));
        }
        return out;
    }

    private static List<String> hidden(JsonNode tree) {
        List<String> out = new ArrayList<>();
        tree.path("hidden").properties().forEach(e -> {
            if (e.getValue().asBoolean(false)) {
                out.add(e.getKey());
            }
        });
        return out;
    }

    private static List<String> lines(JsonNode text) {
        String t = text(text);
        return t.isBlank() ? List.of() : List.of(t);
    }

    /** « fr | en » when both sides are written and differ, else the side written. */
    static String text(JsonNode node) {
        if (node == null || node.isNull()) {
            return "";
        }
        if (node.isString()) {
            return node.asString().strip();
        }
        String fr = node.path("fr").asString("").strip();
        String en = node.path("en").asString("").strip();
        if (!fr.isEmpty() && !en.isEmpty() && !fr.equals(en)) {
            return fr + " | " + en;
        }
        return fr.isEmpty() ? en : fr;
    }

    private static String label(JsonNode section) {
        String t = CvTree.pick(section.get("title"), "fr").strip();
        return t.isEmpty() ? "Section" : t;
    }

    private static String itemLabel(JsonNode item) {
        for (String f : ITEM_LABELS) {
            String t = CvTree.pick(item.get(f), "fr").strip();
            if (!t.isEmpty()) {
                return t.length() > 80 ? t.substring(0, 79) + "…" : t;
            }
        }
        return "Élément";
    }

    private static Map<String, JsonNode> byId(JsonNode list) {
        Map<String, JsonNode> out = new LinkedHashMap<>();
        int i = 0;
        for (JsonNode n : list) {
            String id = n.path("id").asString("");
            out.put(id.isEmpty() ? "#" + i : id, n);
            i++;
        }
        return out;
    }
}
