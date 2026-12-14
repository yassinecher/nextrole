package tn.nextrole.career.path;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tn.nextrole.career.apply.Facts;
import tn.nextrole.career.cv.target.ProfileQuestions;
import tn.nextrole.career.growth.Market;
import tools.jackson.databind.JsonNode;

/**
 * The jobs a person can aim at (task {@code career.paths}): what is asked to the AI, and what is kept of its answer. The AI
 * names the jobs, what they need and the words the offers use; it never says how close the person is ({@link Readiness}
 * does). Nothing about the person may come from anywhere else than their CV and profile. Pure: tested with a stubbed answer.
 */
final class Analysis {

    static final int MAX_PATHS = 12;
    static final int MAX_NEEDS = 12;

    /** by: « ai » or « market » (the AI did not answer: the needs are what the indexed offers ask for). */
    record Path(String key, String title, String why, List<String> keywords, List<Readiness.Need> needs, double years,
                String experience, List<String> next, int weeks, String by) {
    }

    record Read(List<Path> paths, List<ProfileQuestions.Ask> questions) {
    }

    private static final Pattern STUDENT = Pattern.compile("\\b(?:stage|stagiaire|pfe|intern|internship|alternance|alternant|"
            + "apprenti|apprentissage|etudiant|student|trainee|fin d'etudes)\\b");
    /** The level, the contract and (H/F) are not the job. */
    private static final Pattern EXTRA = Pattern.compile("(?iU)\\s*[(\\[][^)\\]]*[)\\]]|\\b(?:junior|senior|s[ée]nior|confirm[ée]e?|d[ée]butante?|"
            + "exp[ée]riment[ée]e?|principal|staff|lead|h\\s*/\\s*f|f\\s*/\\s*h|cdi|cdd|sivp|freelance)\\b");

    static final String SYSTEM = """
            Tu es conseiller en carrière pour des candidats en Tunisie (CDI en Tunisie ou à distance). À partir des FAITS du
            candidat, tu dis quels métiers il peut viser, même si aucune entreprise ne recrute aujourd'hui.
            Réponds seulement avec ce JSON :
            {"paths":[{"title":"","why":"","keywords":[""],"needs":[{"name":"","core":true}],"years":0,"experience":"",
              "next":[""],"weeks":0}],
             "questions":[{"key":"","question":"","why":"","kind":"entry|skill|language|fact"}]}
            paths :
            - Des métiers différents, du plus proche au plus lointain : ceux qu'il peut faire aujourd'hui, des métiers voisins
              auxquels il n'a pas pensé, et un ou deux à plus long terme. Reste dans son domaine ou juste à côté.
            - title : le nom court du métier, comme dans les offres (« Développeur Java / Spring Boot », « Ingénieur DevOps »).
              Jamais de niveau (junior, senior), de contrat, de stage ni de PFE.
            - why : une ou deux phrases au candidat (vous) : quels FAITS mènent à ce métier. Cite seulement ses FAITS.
            - keywords : 3 à 5 façons d'écrire ce métier dans une offre, en français et en anglais.
            - needs : les 8 à 12 compétences que ce métier demande vraiment, un à trois mots chacune (« Java », « Docker »,
              « CI/CD », « Tests unitaires »). core = true pour les 4 à 7 indispensables. Mets aussi celles qu'il n'a pas :
              ne choisis jamais une compétence parce qu'il l'a.
            - years : les années d'expérience demandées d'habitude pour un premier poste dans ce métier (0 : débutant accepté).
            - experience : l'expérience pratique qui lui manque le plus pour ce métier, en une phrase, ou "".
            - next : 2 ou 3 métiers vers lesquels on évolue ensuite.
            - weeks : semaines à 8 heures par semaine pour apprendre ce qui manque, 0 si rien ne manque.
            questions : 3 à 5 questions courtes sur ce que les FAITS ne disent pas et qui changerait ces choix (« Avez-vous déjà
            entraîné un modèle de machine learning ? »). Une seule chose par question. key : un mot simple en minuscules.
            Français simple et court. Jamais de nom de personne, d'e-mail, de téléphone ni de lien.""";

    private Analysis() {
    }

    /**
     * @param only a title the person typed: the AI describes this job only
     * @param known the jobs already in their list, not to be proposed again
     */
    static String prompt(String background, String goals, double years, Market.Needs market, Collection<String> known,
                         Collection<String> asked, String only) {
        StringBuilder b = new StringBuilder("FAITS DU CANDIDAT\n").append(background).append('\n');
        if (!goals.isBlank()) {
            b.append(goals).append('\n');
        }
        b.append("Années de travail comptées dans les dates : ").append(String.valueOf(years).replace('.', ',')).append('\n');
        if (market != null && !market.skills().isEmpty()) {
            b.append("\nOFFRES PROCHES DANS NEXTROLE (").append(market.offers()).append("), compétences les plus demandées : ")
                    .append(String.join(", ", market.skills().stream().limit(15).map(Market.SkillCount::skill).toList())).append('\n');
        }
        if (!asked.isEmpty()) {
            b.append("\nQUESTIONS DÉJÀ POSÉES (ne les repose pas) :\n");
            asked.stream().limit(20).forEach(q -> b.append("- ").append(q).append('\n'));
        }
        if (only != null) {
            b.append("\nDÉCRIS UN SEUL MÉTIER, celui que le candidat a écrit : « ").append(only)
                    .append(" ». Garde ce titre. Si ce n'est pas un métier, renvoie paths vide.\n");
        } else {
            if (!known.isEmpty()) {
                b.append("\nDÉJÀ DANS SA LISTE (ne les propose pas) : ").append(String.join(", ", known)).append('\n');
            }
            b.append("\nPropose 8 à 10 métiers.\n");
        }
        return b.toString();
    }

    /**
     * What is kept of the answer: real job titles, each once, with at least three skills nobody is hired without; a reason
     * that cites something the facts do not say is written again by the code.
     *
     * @param facts everything the CV and the profile say
     */
    static Read read(JsonNode data, String facts, List<String> vocabulary, Evidence evidence, Collection<String> knownKeys, String only) {
        Map<String, Path> out = new LinkedHashMap<>();
        Set<Set<String>> words = new HashSet<>();
        for (JsonNode p : data == null ? List.<JsonNode>of() : data.path("paths").valueStream().toList()) {
            String title = only != null ? only : title(p.path("title").asString(""));
            String key = key(title);
            if (title == null || key.isEmpty() || out.size() >= (only != null ? 1 : MAX_PATHS) || knownKeys.contains(key)
                    || out.containsKey(key) || !words.add(Facts.words(title))) {
                continue;
            }
            List<Readiness.Need> needs = needs(p.path("needs"));
            if (needs.stream().filter(Readiness.Need::core).count() < 3) {
                continue;
            }
            List<String> keywords = new ArrayList<>(List.of(title));
            for (JsonNode k : p.path("keywords")) {
                String v = title(k.asString(""));
                if (v != null && keywords.size() < 6 && keywords.stream().noneMatch(x -> Facts.norm(x).equals(Facts.norm(v)))) {
                    keywords.add(v);
                }
            }
            List<String> next = new ArrayList<>();
            for (JsonNode n : p.path("next")) {
                String v = line(n.asString(""), 60);
                if (v.length() >= 4 && next.size() < 3) {
                    next.add(v);
                }
            }
            String names = String.join(" ", keywords) + " " + String.join(" ", next);
            String why = line(p.path("why").asString(""), 400);
            if (why.length() < 20 || !Facts.unknownIn(why, facts, vocabulary, names).isEmpty()) {
                why = why(needs, evidence);
            }
            double years = Math.max(0, Math.min(10, p.path("years").asDouble(0)));
            int missing = (int) needs.stream().filter(n -> !evidence.shows(n.name())).count();
            out.put(key, new Path(key, title, why, List.copyOf(keywords), needs, years, line(p.path("experience").asString(""), 240),
                    List.copyOf(next), weeks(p.path("weeks").asInt(0), missing), "ai"));
        }
        return new Read(List.copyOf(out.values()), ProfileQuestions.read(data == null ? null : data.path("questions")));
    }

    /** Without the AI: the job the person wrote, with what the indexed offers ask for. Null when there is nothing to count. */
    static Path fromMarket(String title, Market.Needs market, Evidence evidence) {
        String clean = title(title);
        if (clean == null || market.skills().size() < 3) {
            return null;
        }
        List<Readiness.Need> needs = new ArrayList<>();
        for (Market.SkillCount s : market.skills().stream().limit(10).toList()) {
            needs.add(new Readiness.Need(s.skill(), needs.size() < 3 || s.percent() >= 30 && needs.size() < 6));
        }
        int missing = (int) needs.stream().filter(n -> !evidence.shows(n.name())).count();
        return new Path(key(clean), clean, why(needs, evidence), List.of(clean), List.copyOf(needs), 0, "", List.of(), missing * 2,
                "market");
    }

    private static List<Readiness.Need> needs(JsonNode array) {
        List<Readiness.Need> out = new ArrayList<>();
        for (JsonNode n : array) {
            String name = line(n.isObject() ? n.path("name").asString("") : n.asString(""), 40).replaceAll("[.;:]+$", "");
            if (name.isEmpty() || name.split("\\s+").length > 5 || out.size() >= MAX_NEEDS
                    || out.stream().anyMatch(x -> Evidence.same(x.name(), name))) {
                continue;
            }
            out.add(new Readiness.Need(name, n.path("core").asBoolean(false)));
        }
        return List.copyOf(out);
    }

    /** The reason when the AI's cannot be kept: what the person already shows of this job. */
    static String why(List<Readiness.Need> needs, Evidence evidence) {
        List<String> shown = needs.stream().map(Readiness.Need::name).filter(evidence::shows).limit(6).toList();
        return shown.isEmpty() ? "Un métier proche de ce que vous cherchez. Votre profil ne montre pas encore ses compétences."
                : "Votre profil montre déjà : " + String.join(", ", shown) + ".";
    }

    /** The learning time the AI gives, kept between one and six weeks a missing skill. */
    private static int weeks(int said, int missing) {
        return missing == 0 ? 0 : Math.max(missing, Math.min(missing * 6, said <= 0 ? missing * 2 : said));
    }

    /** A job title without the level or the contract; null for a student's offer or something that is not a title. */
    static String title(String value) {
        String v = line(value, 80);
        if (STUDENT.matcher(Facts.norm(v)).find()) {
            return null;
        }
        v = EXTRA.matcher(v).replaceAll(" ").replaceAll("\\s+", " ").replaceAll("^[\\s,/:;.-]+|[\\s,/:;.-]+$", "");
        return v.length() < 2 || v.length() > 60 || !v.matches(".*\\p{L}{2}.*") || v.contains("@") || v.contains("http") ? null : v;
    }

    /** « Développeur Java / Spring Boot » → « developpeur-java-spring-boot »; C# and C++ keep their sign's name. */
    static String key(String title) {
        String k = Facts.norm(title).replace("c#", "c-sharp").replace("c++", "c-plus").replace(".net", "dotnet")
                .replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        return k.length() > 80 ? k.substring(0, 80) : k;
    }

    static String line(String value, int max) {
        String v = value == null ? "" : value.replaceAll("[\\p{Cntrl}]+", " ").replaceAll("\\s+", " ").strip();
        return v.length() <= max ? v : v.substring(0, max).strip();
    }

    /** The titles of a list, each once, the level and the contract left out. */
    static List<String> titles(String... lists) {
        Set<String> out = new LinkedHashSet<>();
        for (String list : lists) {
            for (String part : (list == null ? "" : list).split("\\s*[,;|\\n]\\s*|\\s+(?:ou|et)\\s+")) {
                String t = title(part);
                if (t != null && t.length() >= 4) {
                    out.add(t);
                }
            }
        }
        return List.copyOf(out);
    }
}
