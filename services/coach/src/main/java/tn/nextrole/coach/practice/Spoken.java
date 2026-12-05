package tn.nextrole.coach.practice;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The figures of a spoken answer (S03, S15, S36): length, words per minute, filler words, long
 * silences, in a call the time of the AI, and in video the light. They count words, seconds and silences
 * only: never emotions, the voice or the face. Only known fields within bounds are kept.
 */
final class Spoken {

    private Spoken() {
    }

    static JsonNode clean(JsonNode in, JsonMapper json) {
        if (in == null || !in.isObject()) {
            return null;
        }
        ObjectNode out = json.createObjectNode();
        number(in, out, "seconds", 0, 1800);
        number(in, out, "speechSeconds", 0, 1800);
        number(in, out, "wpm", 0, 400);
        number(in, out, "pauses", 0, 200);
        number(in, out, "longestPause", 0, 600);
        number(in, out, "aiSeconds", 0, 600);
        number(in, out, "aiDelay", 0, 120);
        if (in.path("fillers").isObject()) {
            ObjectNode fillers = out.putObject("fillers");
            int n = 0;
            for (Map.Entry<String, JsonNode> e : in.path("fillers").properties()) {
                String word = e.getKey().strip().toLowerCase();
                if (n++ < 12 && word.matches("[\\p{L} ’'-]{1,20}") && e.getValue().isNumber()) {
                    fillers.put(word, Math.max(0, Math.min(500, e.getValue().asInt())));
                }
            }
        }
        String light = in.path("light").asString("");
        if (light.matches("ok|dark|bright")) {
            out.put("light", light);
        }
        return out.isEmpty() ? null : out;
    }

    /** Means over the spoken answers of a session; null when none was spoken. */
    static JsonNode summary(List<JsonNode> metrics, JsonMapper json) {
        double wpm = 0;
        int wpmCount = 0;
        int fillers = 0;
        int pauses = 0;
        int spoken = 0;
        double talk = 0;
        double aiTalk = 0;
        double delay = 0;
        int delays = 0;
        Map<String, Integer> words = new TreeMap<>();
        for (JsonNode m : metrics) {
            if (m == null) {
                continue;
            }
            spoken++;
            if (m.path("wpm").asDouble() > 0) {
                wpm += m.path("wpm").asDouble();
                wpmCount++;
            }
            pauses += m.path("pauses").asInt();
            talk += m.path("seconds").asDouble();
            aiTalk += m.path("aiSeconds").asDouble();
            if (m.path("aiDelay").asDouble() > 0) {
                delay += m.path("aiDelay").asDouble();
                delays++;
            }
            for (Map.Entry<String, JsonNode> e : m.path("fillers").properties()) {
                fillers += e.getValue().asInt();
                words.merge(e.getKey(), e.getValue().asInt(), Integer::sum);
            }
        }
        if (spoken == 0) {
            return null;
        }
        ObjectNode out = json.createObjectNode();
        out.put("answers", spoken);
        if (wpmCount > 0) {
            out.put("wpm", Math.round(wpm / wpmCount));
        }
        out.put("fillers", fillers);
        out.put("pauses", pauses);
        out.put("seconds", Math.round(talk));
        if (aiTalk > 0) {
            out.put("aiSeconds", Math.round(aiTalk));
        }
        if (delays > 0) {
            out.put("aiDelay", Math.round(delay / delays * 10) / 10.0);
        }
        ObjectNode top = out.putObject("fillerWords");
        words.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(5)
                .forEach(e -> top.put(e.getKey(), e.getValue()));
        return out;
    }

    private static void number(JsonNode in, ObjectNode out, String field, double min, double max) {
        JsonNode v = in.path(field);
        if (v.isNumber() && v.asDouble() >= min && v.asDouble() <= max) {
            out.put(field, Math.round(v.asDouble() * 10) / 10.0);
        }
    }
}
