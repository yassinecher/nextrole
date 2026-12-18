package tn.nextrole.career.apply;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Words of a job and of a CV, compared without the AI: which skills an offer asks for, which of them
 * the candidate shows, and what a text written by the AI states that the CV does not (« rien d’inventé »).
 */
public final class Facts {

    /** Skills and tools often asked for in Tunisian and remote offers; the candidate's own skills are added to them. */
    static final List<String> VOCABULARY = List.of(
            "Java", "Spring", "Spring Boot", "Hibernate", "Kotlin", "Scala", "Python", "Django", "Flask", "FastAPI",
            "JavaScript", "TypeScript", "Node.js", "Express", "NestJS", "Next.js", "Nuxt", "React", "React Native",
            "Angular", "Vue.js", "Svelte", "HTML", "CSS", "Sass", "Tailwind", "Bootstrap", "jQuery", "Redux", "GraphQL",
            "REST", "PHP", "Laravel", "Symfony", "WordPress", "Drupal", "Magento", "Ruby", "Rails", "Go", "Rust", "C",
            "C++", "C#", ".NET", "ASP.NET", "Entity Framework", "Blazor", "Flutter", "Dart", "Swift", "Android", "iOS", "Unity", "SQL", "PostgreSQL",
            "MySQL", "MariaDB", "Oracle", "SQL Server", "MongoDB", "Redis", "Elasticsearch", "Kafka", "RabbitMQ",
            "Docker", "Kubernetes", "OpenShift", "Terraform", "Ansible", "Jenkins", "GitLab", "GitHub Actions", "CI/CD",
            "Git", "Linux", "Bash", "AWS", "Azure", "GCP", "Firebase", "Microservices", "Jest", "JUnit", "Selenium",
            "Cypress", "Playwright", "Postman", "Jira", "Scrum", "Agile", "Figma", "Adobe XD", "Photoshop",
            "Illustrator", "UX", "UI", "Power BI", "Tableau", "Excel", "VBA", "SAP", "Sage", "Odoo", "Salesforce",
            "Machine Learning", "Deep Learning", "TensorFlow", "PyTorch", "Pandas", "NumPy", "Spark", "Hadoop", "NLP",
            "LLM", "Data Science", "Big Data", "ETL", "DevOps", "SEO", "SEA", "Google Ads", "Marketing digital",
            "Community management", "Comptabilité", "Audit", "Fiscalité", "Contrôle de gestion", "IFRS", "Paie",
            "Ressources humaines", "Recrutement", "Logistique", "Supply chain", "Achats", "Qualité", "ISO 9001",
            "AutoCAD", "SolidWorks", "CATIA", "Revit", "Matlab", "Électronique", "Automatisme", "Réseaux", "Cisco",
            "Cybersécurité", "Pentest", "Anglais", "Français", "Allemand", "Italien", "Arabe");

    /** The part of the vocabulary that only software work uses: up to « Postman », then the data tools. */
    private static final class Software {
        static final List<String> TOOLS = java.util.stream.Stream.concat(VOCABULARY.subList(0, VOCABULARY.indexOf("Postman") + 1).stream(),
                        VOCABULARY.subList(VOCABULARY.indexOf("Machine Learning"), VOCABULARY.indexOf("DevOps") + 1).stream())
                .filter(t -> t.length() > 2 || t.equals("C#")).map(Facts::norm).toList();
    }

    /** A text already made {@link #norm} names a language, a framework or a tool of software work. */
    public static boolean namesATool(String normalizedText) {
        return Software.TOOLS.stream().anyMatch(t -> hasNorm(normalizedText, t));
    }

    private static final Set<String> STOP = Set.of(
            "le", "la", "les", "un", "une", "des", "de", "du", "et", "ou", "en", "au", "aux", "pour", "par", "sur", "avec",
            "dans", "the", "a", "an", "and", "or", "of", "for", "to", "in", "on", "with", "h/f", "f/h", "m/f", "junior",
            "senior", "confirme", "stage", "stagiaire", "sivp", "cdi", "cdd", "tunis", "tunisie");

    private Facts() {
    }

    /** « API RESTful » and « API REST » say the same thing. */
    private static final Pattern RESTFUL = Pattern.compile("\\brestful\\b");

    /** Lower case, no accents, single spaces: « Développeur Node.js » → « developpeur node.js ». */
    public static String norm(String text) {
        if (text == null) {
            return "";
        }
        String n = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return RESTFUL.matcher(n.toLowerCase(Locale.ROOT).replace('’', '\'')).replaceAll("rest").replaceAll("\\s+", " ").trim();
    }

    /** True when {@code term} appears in {@code text} as a whole word (« Java » is not in « JavaScript »). */
    public static boolean has(String text, String term) {
        return hasNorm(norm(text), norm(term));
    }

    /** {@link #has} on a text already made {@link #norm}: for many terms looked for in one long text. */
    public static boolean hasIn(String normalizedText, String term) {
        return hasNorm(normalizedText, norm(term));
    }

    /** The BI tool, not the French word: « un tableau », « tableau de bord » and « tableau des ventes » do not name it. */
    private static final Pattern TABLEAU = Pattern.compile("(?<![\\p{L}\\p{N}+#.])(?<!\\b(?:un|le|ce|chaque|en) )tableau(?![\\p{L}\\p{N}+#])"
            + "(?! (?:de|des|du|blanc|comparatif|croise|excel|recapitulatif)\\b| d')");

    /** The word patterns, by normalized term; cleared when it grows too big (each user adds their own skills). */
    private static final Map<String, Pattern> WORD = new ConcurrentHashMap<>();

    /**
     * {@link #has} on texts already normalized. The offers page ranks every offer against the whole
     * vocabulary: a plain {@code contains} first skips most terms, and no text is normalized twice
     * (9 s per page on staging, 2026-11-25).
     */
    /** {@link #hasNorm}, or another name of the same thing (« Server-Sent Events » for « SSE »). */
    static boolean hasNamed(String n, String t) {
        return hasNorm(n, t) || Abbreviations.others(t).stream().anyMatch(o -> hasNorm(n, o));
    }

    private static boolean hasNorm(String n, String t) {
        if (t.isEmpty() || !n.contains(t)) {
            return false;
        }
        if (t.equals("tableau")) {
            return TABLEAU.matcher(n).find();
        }
        if (WORD.size() > 5000) {
            WORD.clear();
        }
        // One letter: « C’est », « C.V. » and « R&D » name neither C nor R
        return WORD.computeIfAbsent(t, x -> Pattern.compile(x.length() > 1 ? "(?<![\\p{L}\\p{N}+#.])" + Pattern.quote(x) + "(?![\\p{L}\\p{N}+#])"
                        : "(?<![\\p{L}\\p{N}+#.&'])" + Pattern.quote(x) + "(?![\\p{L}\\p{N}+#&']|\\.\\p{L})"))
                .matcher(n).find();
    }

    /** « to go further » does not ask for Go; « Java, go, SQL » does. */
    private static final Pattern GO = Pattern.compile("(?<![,;/(•·-]\\s{0,2})(?<![\\p{L}\\p{N}])go(?![\\p{L}\\p{N}])(?!\\s{0,2}[,;/)])");

    /** The words of an offer or a letter as the skills are looked for in them: no e-mail and no link. */
    private static String readable(String text) {
        return norm(GO.matcher(LINK.matcher(EMAIL.matcher(text == null ? "" : text).replaceAll(" ")).replaceAll(" ")).replaceAll(" "));
    }

    /** The vocabulary plus the candidate's own skills, the longest first so that « Spring Boot » wins over « Spring ». */
    public static List<String> vocabulary(Collection<String> own) {
        Set<String> all = new LinkedHashSet<>();
        own.stream().map(String::trim).filter(s -> !s.isEmpty() && s.length() <= 40).forEach(all::add);
        all.addAll(VOCABULARY);
        Map<String, String> byNorm = new LinkedHashMap<>();
        for (String s : all) {
            byNorm.putIfAbsent(norm(s), s);
        }
        List<String> list = new ArrayList<>(byNorm.values());
        list.sort((a, b) -> Integer.compare(b.length(), a.length()));
        return list;
    }

    /**
     * The terms of {@code vocabulary} that {@code text} names; a shorter term inside a longer one found is
     * left out. E-mails and links are not read: « recrutement@… » does not ask for « Recrutement ».
     */
    public static List<String> termsIn(String text, List<String> vocabulary) {
        List<String> found = new ArrayList<>();
        String n = readable(text);
        for (String term : vocabulary) {
            String t = norm(term);
            if (hasNorm(n, t) && found.stream().noneMatch(f -> hasNorm(norm(f), t))) {
                found.add(term);
            }
        }
        return found;
    }

    /** How an offer and a candidate meet: the terms the candidate shows, the ones they do not, and a score. */
    public record Match(int score, List<String> matched, List<String> missing) {
    }

    /**
     * The skills the offer names, split between those the candidate's text shows and the others. The score
     * is the share of the offer's skills the candidate shows, plus a little when the job title is close to
     * what the candidate looks for.
     */
    public static Match match(String offerTitle, String offerText, String candidateText, List<String> targets,
                              List<String> vocabulary) {
        List<String> asked = termsIn(offerTitle + "\n" + offerText, vocabulary);
        List<String> matched = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        String candidate = norm(candidateText);
        for (String term : asked) {
            (hasNamed(candidate, norm(term)) ? matched : missing).add(term);
        }
        double share = asked.isEmpty() ? 0.4 : (double) matched.size() / asked.size();
        double title = titleCloseness(offerTitle, targets);
        int score = (int) Math.round(Math.min(1.0, share * 0.8 + title * 0.2) * 100);
        return new Match(score, matched, missing);
    }

    /**
     * An offer read once for every candidate (the deep search keeps these in memory): its text as
     * {@link #termsIn} reads it, and the normalized terms of the fixed vocabulary it names.
     */
    public record Offer(String text, Set<String> named) {
    }

    /** The fixed vocabulary's skills as written (« Node.js »), by their normalized form: for the skill filter. */
    public static final java.util.Map<String, String> SKILL_NAMES = VOCABULARY.stream()
            .collect(java.util.stream.Collectors.toUnmodifiableMap(Facts::norm, t -> t, (a, b) -> a));

    private static final Set<String> VOCABULARY_NORMS = VOCABULARY.stream().map(Facts::norm)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());

    public static Offer offer(String offerTitle, String offerText) {
        String text = offerTitle + "\n" + offerText;
        String n = readable(text);
        Set<String> named = new java.util.HashSet<>();
        for (String t : VOCABULARY_NORMS) {
            if (hasNorm(n, t)) {
                named.add(t);
            }
        }
        return new Offer(n, named);
    }

    /** A candidate's vocabulary ({@link #vocabulary}) with each term normalized once, for many offers. */
    public record Terms(List<String> terms, List<String> norms, boolean[] fixed) {
    }

    public static Terms terms(List<String> vocabulary) {
        List<String> norms = vocabulary.stream().map(Facts::norm).toList();
        boolean[] fixed = new boolean[norms.size()];
        for (int i = 0; i < fixed.length; i++) {
            fixed[i] = VOCABULARY_NORMS.contains(norms.get(i));
        }
        return new Terms(vocabulary, norms, fixed);
    }

    /**
     * The same as {@link #match(String, String, String, List, List)}, from an offer read once, the
     * candidate's text already normalized ({@link #norm}) and their terms ({@link #terms}): only the
     * candidate's own words are looked for in the offer's text.
     */
    public static Match match(Offer offer, String offerTitle, String normalizedCandidate, List<String> targets, Terms terms) {
        List<String> asked = new ArrayList<>();
        List<String> askedNorms = new ArrayList<>();
        for (int i = 0; i < terms.terms().size(); i++) {
            String t = terms.norms().get(i);
            boolean named = terms.fixed()[i] ? offer.named().contains(t) : hasNorm(offer.text(), t);
            if (named && askedNorms.stream().noneMatch(f -> hasNorm(f, t))) {
                asked.add(terms.terms().get(i));
                askedNorms.add(t);
            }
        }
        List<String> matched = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (int i = 0; i < asked.size(); i++) {
            (hasNamed(normalizedCandidate, askedNorms.get(i)) ? matched : missing).add(asked.get(i));
        }
        double share = asked.isEmpty() ? 0.4 : (double) matched.size() / asked.size();
        double title = titleCloseness(offerTitle, targets);
        int score = (int) Math.round(Math.min(1.0, share * 0.8 + title * 0.2) * 100);
        return new Match(score, matched, missing);
    }

    /** The share of the words of the closest target found in the title (0 to 1). */
    public static double titleCloseness(String title, List<String> targets) {
        Set<String> words = words(title);
        double best = 0;
        for (String target : targets) {
            Set<String> wanted = words(target);
            if (wanted.isEmpty()) {
                continue;
            }
            long hits = wanted.stream().filter(w -> words.stream().anyMatch(x -> x.startsWith(w) || w.startsWith(x))).count();
            best = Math.max(best, (double) hits / wanted.size());
        }
        return best;
    }

    public static Set<String> words(String text) {
        Set<String> out = new LinkedHashSet<>();
        for (String w : norm(text).split("[^\\p{L}\\p{N}+#.]+")) {
            String x = w.replaceAll("^\\.+|\\.+$", "");
            if (x.length() >= 2 && !STOP.contains(x)) {
                out.add(x.length() > 5 && x.endsWith("s") ? x.substring(0, x.length() - 1) : x);
            }
        }
        return out;
    }

    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,]\\d+)?");
    private static final Pattern NAME_LIKE = Pattern.compile("(?<![\\p{L}\\p{N}])([\\p{Lu}][\\p{L}\\p{N}+#.]*[\\p{Lu}\\p{N}+#][\\p{L}\\p{N}+#.]*|[\\p{L}]+[+#]+|\\.[A-Za-z]+|[\\p{Lu}][\\p{Ll}]+(?:\\.[a-z]+)+)");

    /** « des APIs » names an API. */
    private static final Pattern PLURAL = Pattern.compile("(?<![\\p{L}\\p{N}])(\\p{Lu}[\\p{Lu}\\p{N}]+)s(?![\\p{L}\\p{N}])");

    /** What people do at work, in the words of both languages: no tool is named, yet it is a fact about the person. */
    private static final Map<String, Pattern> PRACTICES = Map.of(
            "revues de code", Pattern.compile("\\bcode reviews?\\b|\\breview(?:s|ed|ing)? (?:of )?(?:the )?code\\b|\\b(?:pull|merge) requests?\\b"
                    + "|\\b(?:revues?|relectures?) (?:de|du) code\\b"),
            "pair programming", Pattern.compile("\\bpair[- ]programming\\b|\\bprogrammation en (?:binome|paire)\\b"),
            "TDD", Pattern.compile("\\btdd\\b|\\btest[- ]driven\\b|\\b(?:pilotee?s?|dirigee?s?) par les tests\\b"),
            "encadrement d’une équipe", Pattern.compile("\\b(?:led|leading|managed|managing|supervis(?:ed|ing)|mentor(?:ed|ing))"
                    + " (?:(?!by )[\\w-]+ ){0,3}(?:teams?|interns?|developers?|engineers?|juniors?)\\b"
                    + "|\\b(?:encadr|dirig|manag|supervis|mentor)(?:e|er|es|ait|ais|eant|ant|ement|ement de|ement d') ?(?:(?!par )[\\w-]+[ '])"
                    + "{0,3}(?:equipes?|stagiaires?|developpeu(?:rs?|ses?)|ingenieure?s?|juniors?)\\b"));

    /**
     * What {@code text} states that {@code source} never says: numbers, acronyms and tool names (« AWS »,
     * « Node.js », « C# »), the vocabulary's skills, and ways of working (« revues de code »). {@code allowed}
     * holds words that may be repeated (the offer's title and company).
     */
    public static List<String> unknownIn(String written, String source, List<String> vocabulary, String allowed) {
        Set<String> problems = new LinkedHashSet<>();
        String text = PLURAL.matcher(written).replaceAll("$1");
        String src = norm(PLURAL.matcher(source).replaceAll("$1")) + "\n" + norm(allowed);
        Matcher m = NUMBER.matcher(text);
        while (m.find()) {
            String number = m.group();
            // « disponible début 2027 »: a date to come is no claim
            boolean coming = number.matches("20\\d\\d") && Integer.parseInt(number) >= java.time.Year.now().getValue();
            if (!coming && !src.contains(number.replace(',', '.')) && !src.contains(number.replace('.', ','))) {
                problems.add(number);
            }
        }
        Matcher n = NAME_LIKE.matcher(text);
        while (n.find()) {
            // « JUnit. » at the end of a sentence is « JUnit »
            String word = n.group(1).replaceAll("\\.+$", "");
            if (word.length() > 1 && !Abbreviations.has(src, word)) {
                problems.add(word);
            }
        }
        for (String term : termsIn(text, vocabulary)) {
            if (!Abbreviations.has(src, term) && (!ORDINARY.contains(norm(term)) || asWritten(text, term))) {
                problems.add(term);
            }
        }
        String said = norm(text);
        PRACTICES.forEach((practice, words) -> {
            if (words.matcher(said).find() && !words.matcher(src).find()) {
                problems.add(practice);
            }
        });
        return new ArrayList<>(problems).subList(0, Math.min(problems.size(), 8));
    }

    /** A way of working (« revues de code ») or a language (« anglais »): all the person's work, never the tool of one project. */
    public static boolean practice(String term) {
        String n = norm(term);
        return LANGUAGES.contains(n) || PRACTICES.keySet().stream().anyMatch(p -> norm(p).equals(n));
    }

    private static final Set<String> LANGUAGES = Set.of("francais", "anglais", "arabe", "allemand", "espagnol", "italien", "derja", "tunisien",
            "french", "english", "arabic", "german", "spanish", "italian");

    /** Skills that are also ordinary words: « la qualité du code » claims nothing, « Excel » does. */
    private static final Set<String> ORDINARY = Set.of("go", "express", "excel", "rest", "spring", "swift", "rust", "dart", "spark", "unity", "rails",
            "sage", "flask", "audit", "achats", "qualite", "paie", "logistique", "automatisme", "reseaux", "recrutement", "electronique");

    /** True when the text has the term with the same capitals. */
    private static boolean asWritten(String text, String term) {
        return Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(term) + "(?![\\p{L}\\p{N}])").matcher(text).find();
    }

    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern LINK = Pattern.compile("(?:https?://|www\\.)\\S+", Pattern.CASE_INSENSITIVE);
    private static final List<String> BOARD_DOMAINS = List.of("keejob.com", "tanitjobs.com", "tunisietravail.net",
            "farojob.net", "jobsquare.tn", "example.com");

    /** The first e-mail written in the offer that is not the job board's own. */
    public static String contactEmail(String offerText) {
        return contactEmails(offerText).stream().findFirst().orElse(null);
    }

    /** The e-mails written in the offer, in its order, the job boards' own left out. */
    public static List<String> contactEmails(String offerText) {
        Set<String> found = new LinkedHashSet<>();
        Matcher m = EMAIL.matcher(offerText == null ? "" : offerText);
        while (m.find()) {
            String email = m.group().replaceAll("\\.+$", "");
            String domain = email.substring(email.indexOf('@') + 1).toLowerCase(Locale.ROOT);
            if (BOARD_DOMAINS.stream().noneMatch(d -> domain.equals(d) || domain.endsWith("." + d)) && email.length() <= 200) {
                found.add(email);
            }
        }
        return List.copyOf(found);
    }

    /** French or English, from the most common small words of the text. */
    public static String language(String text) {
        String n = " " + norm(text).replaceAll("[^a-z ]", " ") + " ";
        int fr = 0;
        int en = 0;
        for (String w : List.of(" le ", " la ", " les ", " des ", " et ", " vous ", " nous ", " pour ", " une ", " avec ")) {
            fr += count(n, w);
        }
        for (String w : List.of(" the ", " and ", " you ", " we ", " for ", " with ", " our ", " will ", " are ", " to ")) {
            en += count(n, w);
        }
        return en > fr * 1.2 ? "en" : "fr";
    }

    private static int count(String text, String word) {
        int n = 0;
        for (int i = text.indexOf(word); i >= 0; i = text.indexOf(word, i + 1)) {
            n++;
        }
        return n;
    }
}
