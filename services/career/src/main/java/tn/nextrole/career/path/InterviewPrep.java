package tn.nextrole.career.path;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import tn.nextrole.career.apply.Facts;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The interview of one job (task {@code career.interview}): technical questions, real cases, code, architecture and
 * behaviour, each with what the recruiter checks and a model answer. The person says which ones they know; what is left
 * becomes their weak points. An answer about the person never states something their CV does not. Pure.
 */
final class InterviewPrep {

    static final List<String> KINDS = List.of("technical", "scenario", "coding", "architecture", "behavioural");
    static final int MAX = 16;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    static final String SYSTEM = """
            Tu prépares un candidat en Tunisie à l'entretien d'embauche d'un métier. Réponds seulement avec ce JSON :
            {"questions":[{"kind":"technical|scenario|coding|architecture|behavioural","skill":"","question":"","why":"","answer":""}]}
            - Exactement les questions qu'on te demande à la fin, du plus simple au plus difficile. scenario : un problème concret
              du métier à résoudre. coding : un petit exercice avec son énoncé complet.
            - Pars des compétences demandées, des offres données, et surtout de CE QUI LUI MANQUE : c'est là qu'on le testera.
            - skill : la compétence du métier testée, écrite comme dans la liste ; "" pour behavioural.
            - why : ce que le recruteur veut vérifier, en une phrase.
            - answer : une bonne réponse, juste et claire, en 3 à 5 phrases. coding : l'idée, puis un code court.
              behavioural : un conseil pour préparer SA réponse : quel moment de SON PARCOURS choisir, puis quoi dire de la situation,
              de son action et du résultat. Ne raconte jamais à sa place ce qu'il a fait, dit ou obtenu : tu ne le sais pas.
            - Texte simple, sans ** ni titre. Le code seulement entre trois accents graves.
            - Des questions qu'un vrai recruteur pose pour ce métier. Français simple. Jamais de nom de personne ni de lien.""";

    /** What each of the calls made together asks for: twelve questions in one answer are cut before the end. */
    static final List<String> PARTS = List.of("ÉCRIS 4 questions technical.", "ÉCRIS 2 questions coding, puis 1 question architecture.",
            "ÉCRIS 2 questions scenario, puis 3 questions behavioural.");

    private InterviewPrep() {
    }

    /** @param ask what this call asks for ({@link #PARTS}) */
    static String prompt(String title, Readiness.Result r, String background, List<String> offers, Collection<String> known, String ask) {
        StringBuilder b = new StringBuilder("MÉTIER : ").append(title).append('\n');
        b.append("COMPÉTENCES DEMANDÉES : ").append(String.join(", ", r.needs().stream().map(Readiness.Row::name).toList())).append('\n');
        b.append("CE QUI LUI MANQUE : ").append(r.missing().isEmpty() ? "rien d'indispensable"
                : String.join(", ", r.missing().stream().map(Readiness.Row::name).toList())).append('\n');
        if (!offers.isEmpty()) {
            b.append("\nOFFRES RÉELLES DE CE MÉTIER\n");
            offers.forEach(o -> b.append("- ").append(o).append('\n'));
        }
        b.append("\nSON PARCOURS\n").append(background.length() > 2600 ? background.substring(0, 2600) : background).append('\n');
        if (!known.isEmpty()) {
            b.append("\nQUESTIONS DÉJÀ VUES (poses-en d'autres) :\n");
            known.stream().limit(16).forEach(q -> b.append("- ").append(q).append('\n'));
        }
        b.append('\n').append(ask).append('\n');
        return b.toString();
    }

    /** The questions kept from the answers of the calls made together, kind by kind; null when fewer than five hold. */
    static ObjectNode read(List<JsonNode> answers, Readiness.Result r, String facts, List<String> vocabulary) {
        ObjectNode out = JSON.createObjectNode();
        ArrayNode list = out.putArray("questions");
        Set<String> seen = new HashSet<>();
        for (JsonNode q : answers.stream().filter(Objects::nonNull).flatMap(a -> a.path("questions").valueStream())
                .sorted(Comparator.comparingInt(q -> KINDS.indexOf(q.path("kind").asString("").strip()))).toList()) {
            String kind = q.path("kind").asString("").strip();
            String question = block(q.path("question").asString(""), 900);
            String answer = block(q.path("answer").asString(""), 2200);
            if (!KINDS.contains(kind) || question.length() < 12 || answer.length() < 30 || list.size() >= MAX
                    || !seen.add(Facts.norm(question))) {
                continue;
            }
            // About the person: only their own facts
            if ("behavioural".equals(kind) && !Facts.unknownIn(answer, facts + "\n" + question, vocabulary, "STAR RH").isEmpty()) {
                answer = "Choisissez un vrai moment de votre parcours. Dites la situation, ce que vous avez fait vous-même, puis le "
                        + "résultat. Une minute suffit, avec un chiffre si vous en avez un.";
            }
            String skill = r.needs().stream().map(Readiness.Row::name).filter(n -> Evidence.same(n, q.path("skill").asString("")))
                    .findFirst().orElse("");
            list.addObject().put("n", list.size() - 1).put("kind", kind).put("skill", skill).put("question", question)
                    .put("why", Analysis.line(q.path("why").asString(""), 240)).put("answer", answer).putNull("mark");
        }
        if (list.size() < 5) {
            return null;
        }
        out.put("madeAt", OffsetDateTime.now().toString());
        return out;
    }

    /** « Je sais » (known), « À revoir » (review) or nothing; false when there is no such question. */
    static boolean mark(ObjectNode interview, int n, String mark) {
        JsonNode q = interview.path("questions").path(n);
        if (!q.isObject()) {
            return false;
        }
        ((ObjectNode) q).put("mark", "known".equals(mark) || "review".equals(mark) ? mark : null);
        return true;
    }

    static int count(JsonNode interview, String mark) {
        return interview == null ? 0 : (int) interview.path("questions").valueStream()
                .filter(q -> mark == null || mark.equals(q.path("mark").asString(""))).count();
    }

    /** The weak points: the skills of the questions to see again, then the indispensable ones the profile does not show. */
    static List<String> weak(JsonNode interview, Readiness.Result r) {
        Set<String> out = new LinkedHashSet<>();
        if (interview != null) {
            interview.path("questions").forEach(q -> {
                if ("review".equals(q.path("mark").asString("")) && !q.path("skill").asString("").isEmpty()) {
                    out.add(q.path("skill").asString(""));
                }
            });
        }
        r.missing().stream().filter(Readiness.Row::core).map(Readiness.Row::name).forEach(out::add);
        return new ArrayList<>(out).subList(0, Math.min(out.size(), 6));
    }

    /** The page shows text and blocks of code: no mark of bold or of a word of code outside the blocks. */
    private static String plain(String value) {
        String[] parts = value.split("```", -1);
        for (int i = 0; i < parts.length; i += 2) {
            parts[i] = parts[i].replaceAll("\\*\\*([^*\\n]+)\\*\\*", "$1").replaceAll("`([^`\\n]+)`", "$1");
        }
        return String.join("```", parts);
    }

    /** Keeps the lines of a code answer; no control character, no more than two empty lines. */
    private static String block(String value, int max) {
        String v = plain(value).replace("\r", "").replaceAll("[\\p{Cntrl}&&[^\\n\\t]]+", " ").replaceAll("\\n{3,}", "\n\n").strip();
        return v.length() <= max ? v : v.substring(0, max).strip() + "…";
    }
}
