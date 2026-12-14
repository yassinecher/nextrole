package tn.nextrole.career.path;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import tn.nextrole.career.apply.Facts;
import tn.nextrole.career.cv.target.ProfileQuestions;
import tn.nextrole.career.growth.Market;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The jobs a person can aim at (task {@code career.paths}): what is asked to the AI, and what is kept of its answer. The AI
 * names the jobs, what they need and the words the offers use; it never says how close the person is ({@link Readiness}
 * does). Nothing about the person may come from anywhere else than their CV and profile. Pure: tested with a stubbed answer.
 */
final class Analysis {

    static final int MAX_PATHS = 12;
    static final int MAX_NEEDS = 12;
    /** Without the AI, fewer offers than this say nothing of a job. */
    static final int FEWEST_OFFERS = 5;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** Asked by the offers, but nobody becomes a developer by them. */
    private static final Set<String> TONGUES = Set.of("anglais", "francais", "arabe", "allemand", "italien", "espagnol");

    /** by: « ai » or « market » (the AI did not answer: the needs are what the indexed offers ask for). */
    record Path(String key, String title, String why, List<String> keywords, List<Readiness.Need> needs, double years,
                String experience, List<String> next, int weeks, String by) {
    }

    record Read(List<Path> paths, List<ProfileQuestions.Ask> questions) {
    }

    private static final Pattern STUDENT = Pattern.compile("\\b(?:stage|stagiaire|pfe|intern|internship|alternance|alternant|"
            + "apprenti|apprentissage|etudiant|student|trainee|fin d'etudes)\\b");
    /** Words of the vocabulary that name a field, not a skill to show: « Ingénieur DevOps », « Développeur Big Data ». */
    private static final Set<String> FIELDS = Set.of("devops", "data science", "big data", "qualite", "audit", "comptabilite", "logistique", "ui", "ux",
            "ressources humaines", "recrutement", "marketing digital", "electronique", "automatisme", "reseaux", "cybersecurite", "achats", "paie");
    /** The level, the contract and (H/F) are not the job; « Tech Lead » is one, « Lead Developer » is a developer. */
    private static final Pattern EXTRA = Pattern.compile("(?iU)\\s*[(\\[][^)\\]]*[)\\]]|\\b(?:junior|senior|s[ée]nior|confirm[ée]e?|d[ée]butante?|"
            + "exp[ée]riment[ée]e?|principal|staff|lead(?=\\s+(?:d[ée]v|eng|ing|software))|h\\s*/\\s*f|f\\s*/\\s*h|cdi|cdd|sivp|freelance)\\b");

    static final String SYSTEM = """
            Tu es conseiller en carrière pour des candidats en Tunisie (CDI en Tunisie ou à distance). À partir des FAITS du
            candidat, tu dis quels métiers il peut viser, même si aucune entreprise ne recrute aujourd'hui.
            Réponds seulement avec ce JSON :
            {"paths":[{"title":"","why":"","keywords":[""],"core":[""],"useful":[""],"years":0,"experience":"","next":[""],
              "weeks":0}],
             "questions":[{"key":"","question":"","why":"","kind":"entry|skill|language|fact"}]}
            paths :
            - Autant de métiers qu'on t'en demande à la fin, tous différents. Reste dans son domaine ou juste à côté.
            - title : le nom court du métier, comme dans les offres (« Développeur Full Stack », « Développeur Java », « Ingénieur
              DevOps »). Une seule technologie au plus. Jamais deux noms pour le même travail, jamais de niveau (junior, senior),
              de contrat, de stage ni de PFE.
            - why : une phrase au candidat (vous) : quels FAITS mènent à ce métier. Cite seulement ses FAITS.
            - keywords : 2 à 4 autres façons d'écrire ce métier dans une offre, en français et en anglais.
            - core : les 4 à 7 compétences indispensables de ce métier, un à trois mots chacune (« Java », « Docker », « CI/CD »,
              « Tests unitaires »). useful : 3 à 5 autres que les offres demandent souvent. Une seule compétence par ligne : « Linux »,
              pas « Linux/Shell ». Mets aussi celles qu'il n'a pas :
              ne choisis jamais une compétence parce qu'il l'a. Pas de langue ni de qualité humaine.
            - years : les années d'expérience demandées d'habitude pour un premier poste dans ce métier (0 : débutant accepté).
            - experience : l'expérience pratique qui lui manque le plus pour ce métier, en une phrase, ou "".
            - next : 2 ou 3 métiers vers lesquels on évolue ensuite.
            - weeks : semaines à 8 heures par semaine pour apprendre ce qui manque, 0 si rien ne manque.
            questions : seulement si on te les demande à la fin, sinon []. Des questions courtes sur ce que les FAITS ne disent pas et qui changerait ces choix (« Avez-vous déjà
            entraîné un modèle de machine learning ? »). Une seule chose par question. key : un mot simple en minuscules.
            Français simple et court. Jamais de nom de personne, d'e-mail, de téléphone ni de lien.""";

    /** What each of the calls made together asks for: ten jobs in one answer are cut before the end. */
    static final List<String> PARTS = List.of(
            "Propose 4 métiers qu'il peut faire aujourd'hui ou presque, d'après ce que ses FAITS montrent déjà : d'abord son métier au sens "
                    + "large, puis un métier pour chaque spécialité ou technologie principale qu'il a vraiment pratiquée. questions : [].",
            "Propose 4 métiers voisins auxquels il n'a sans doute pas pensé et où ses compétences servent déjà. Chacun dans une autre famille de "
                    + "métiers : pour un développeur, par exemple, les tests, le cloud et le DevOps, les données ou l'IA, le conseil technique. Jamais "
                    + "son métier actuel, même avec une autre technologie. questions : [].",
            "Propose 2 métiers à plus long terme, qu'il peut atteindre en apprenant et en gagnant de l'expérience, par exemple celui qui conçoit "
                    + "ou qui dirige. Écris aussi 3 à 5 questions.");

    /** « Développeur », « ingénieur » or « developer » before the same words: the same job. */
    private static final Set<String> MAKERS = Set.of("developpeur", "developpeuse", "developer", "dev", "ingenieur", "ingenieure", "engineer",
            "programmeur", "programmer");

    private Analysis() {
    }

    /**
     * @param ask   what this call asks for ({@link #PARTS}); not read when {@code only} is there
     * @param only  a title the person typed: the AI describes this job only
     * @param known the jobs already in their list, not to be proposed again
     */
    static String prompt(String background, String goals, Experience.Total years, Market.Needs market, Collection<String> known,
                         Collection<String> asked, String ask, String only) {
        StringBuilder b = new StringBuilder("FAITS DU CANDIDAT\n").append(background).append('\n');
        if (!goals.isBlank()) {
            b.append(goals).append('\n');
        }
        b.append("Expérience comptée dans les dates : ").append(years.line("fr")).append('\n');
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
            b.append('\n').append(ask).append('\n');
        }
        return b.toString();
    }

    /** The answers of the calls made together, as one: the jobs, then the questions, in the order asked. */
    static JsonNode joined(List<JsonNode> answers) {
        return joined(answers, List.of("paths", "questions"));
    }

    static JsonNode joined(List<JsonNode> answers, List<String> lists) {
        ObjectNode all = JSON.createObjectNode();
        for (String list : lists) {
            var out = all.putArray(list);
            answers.stream().filter(Objects::nonNull).flatMap(a -> a.path(list).valueStream()).forEach(out::add);
        }
        return all;
    }

    /**
     * What is kept of the answer: real job titles, each once, with at least three skills nobody is hired without; a reason
     * that cites something the facts do not say is written again by the code.
     *
     * @param facts everything the CV and the profile say
     */
    static Read read(JsonNode data, String facts, List<String> vocabulary, Evidence evidence, Collection<String> knownKeys, String only) {
        Map<String, Path> out = new LinkedHashMap<>();
        List<Job> jobs = new ArrayList<>();
        // A key holds the words of its title: « developpeur-java »
        knownKeys.forEach(k -> jobs.add(Job.of(k)));
        for (JsonNode p : data == null ? List.<JsonNode>of() : data.path("paths").valueStream().toList()) {
            String title = only != null ? only : title(p.path("title").asString(""));
            String key = key(title);
            if (title == null || key.isEmpty() || out.size() >= (only != null ? 1 : MAX_PATHS) || knownKeys.contains(key)
                    || out.containsKey(key) || only == null && jobs.stream().anyMatch(Job.of(title)::same)) {
                continue;
            }
            List<Readiness.Need> needs = needs(p, title, vocabulary);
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
            jobs.add(Job.of(title));
        }
        return new Read(List.copyOf(out.values()), ProfileQuestions.read(data == null ? null : data.path("questions")));
    }

    /** What makes a title one job: « Ingénieur Backend Java » after « Développeur Java » is the same one, « Architecte logiciel » is not « Ingénieur logiciel ». */
    private record Job(boolean maker, Set<String> words) {

        static Job of(String title) {
            Set<String> words = new LinkedHashSet<>(Facts.words(Facts.norm(title).replaceAll("\\b(back|front|full)[\\s-]+(end|stack)\\b", "$1$2")));
            boolean maker = words.removeAll(MAKERS);
            return new Job(maker, words);
        }

        boolean same(Job other) {
            return maker == other.maker && (words.equals(other.words)
                    || !words.isEmpty() && !other.words.isEmpty() && (words.containsAll(other.words) || other.words.containsAll(words)));
        }
    }

    /** Without the AI: the job the person wrote, with what the indexed offers ask for. Null when there are too few of them to count. */
    static Path fromMarket(String title, Market.Needs market, Evidence evidence) {
        String clean = title(title);
        List<Market.SkillCount> skills = market.skills().stream().filter(s -> !TONGUES.contains(Facts.norm(s.skill()))).limit(10).toList();
        if (clean == null || market.offers() < FEWEST_OFFERS || skills.size() < 3) {
            return null;
        }
        List<Readiness.Need> needs = new ArrayList<>();
        for (Market.SkillCount s : skills) {
            needs.add(new Readiness.Need(s.skill(), needs.size() < 3 || s.percent() >= 30 && needs.size() < 6));
        }
        int missing = (int) needs.stream().filter(n -> !evidence.shows(n.name())).count();
        return new Path(key(clean), clean, why(needs, evidence), List.of(clean), List.copyOf(needs), 0, "", List.of(), missing * 2,
                "market");
    }

    /** The skills of a job: {@code core} then {@code useful}, or {@code needs} as {name, core}. */
    private static List<Readiness.Need> needs(JsonNode path, String title, List<String> vocabulary) {
        List<Readiness.Need> out = new ArrayList<>();
        // Nobody is hired as « Développeur Python » without Python
        Facts.termsIn(title, vocabulary).stream().filter(t -> !FIELDS.contains(Facts.norm(t))).forEach(t -> need(out, t, true));
        path.path("core").forEach(n -> need(out, n.asString(""), true));
        path.path("useful").forEach(n -> need(out, n.asString(""), false));
        path.path("needs").forEach(n -> need(out, n.path("name").asString(""), n.path("core").asBoolean(false)));
        return List.copyOf(out);
    }

    private static void need(List<Readiness.Need> out, String value, boolean core) {
        String name = line(line(value, 120).replaceAll("\\s*\\([^)]*\\)?", " "), 40).replaceAll("[.;:]+$", "");
        // « Anglais, Français » is not a skill to learn for a job: the languages are read apart
        List<String> words = Arrays.stream(Facts.norm(name).split("[^a-z]+")).filter(w -> w.length() > 2).toList();
        boolean tongues = !words.isEmpty() && TONGUES.containsAll(words);
        if (!name.isEmpty() && !tongues && name.split("\\s+").length <= 5 && out.size() < MAX_NEEDS
                && out.stream().noneMatch(x -> Evidence.same(x.name(), name))) {
            out.add(new Readiness.Need(name, core));
        }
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
