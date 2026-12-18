package tn.nextrole.career.search;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tn.nextrole.career.apply.Facts;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Text helpers of the deep search (from Job Hunter's util.js, by way of career-platform). */
final class Text {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Map<String, String> ENTITIES = Map.of("amp", "&", "lt", "<", "gt", ">", "quot", "\"", "apos", "'",
            "nbsp", " ", "#39", "'", "rsquo", "’", "eacute", "é", "egrave", "è");
    private static final Pattern NUM_ENTITY = Pattern.compile("&#(\\d+);");
    private static final Pattern HEX_ENTITY = Pattern.compile("&#x([0-9a-fA-F]+);");
    private static final Pattern NAMED_ENTITY = Pattern.compile("&([a-zA-Z0-9#]+);");

    private Text() {
    }

    static String decodeEntities(String text) {
        if (text == null) {
            return "";
        }
        String s = replace(NUM_ENTITY, text, m -> codePoint(parse(m.group(1), 10)));
        s = replace(HEX_ENTITY, s, m -> codePoint(parse(m.group(1), 16)));
        return replace(NAMED_ENTITY, s, m -> ENTITIES.getOrDefault(m.group(1).toLowerCase(), m.group()));
    }

    private static long parse(String n, int radix) {
        try {
            return Long.parseLong(n, radix);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String codePoint(long n) {
        return n > 0 && n <= 0x10FFFF ? new String(Character.toChars((int) n)) : "";
    }

    private static String replace(Pattern p, String text, java.util.function.Function<Matcher, String> f) {
        Matcher m = p.matcher(text);
        StringBuilder b = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(b, Matcher.quoteReplacement(f.apply(m)));
        }
        m.appendTail(b);
        return b.toString();
    }

    /** Repairs UTF-8 text decoded as Latin-1 (« Ã© » instead of « é »). */
    static String fixMojibake(String s) {
        if (s == null || !Pattern.compile("[ÃÂâð][\\u0080-ÿ]").matcher(s).find()) {
            return s == null ? "" : s;
        }
        String repaired = new String(s.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
        return repaired.contains("�") ? s : repaired;
    }

    static String htmlToText(String html) {
        if (html == null) {
            return "";
        }
        return decodeEntities(decodeEntities(html))
                .replaceAll("(?i)<(script|style|noscript)[\\s\\S]*?</\\1>", " ")
                .replaceAll("(?i)<(br|/p|/li|/h\\d|/div)[^>]*>", "\n")
                .replaceAll("(?i)<li[^>]*>", "- ")
                .replaceAll("<[^>]+>", " ")
                .replaceAll("[ \\t\\u00A0]+", " ")
                .replaceAll("\\n\\s*\\n+", "\n")
                .strip();
    }

    /** True when {@code text} has a word starting with one of {@code keywords}; no keywords: true. */
    static boolean containsAny(String text, List<String> keywords) {
        List<String> keys = keywords.stream().map(Text::words).filter(k -> !k.isBlank()).toList();
        if (keys.isEmpty()) {
            return true;
        }
        String padded = " " + words(text) + " ";
        return keys.stream().anyMatch(k -> padded.contains(" " + k));
    }

    /** The contract filter's codes, in the order they are shown. */
    static final List<String> CONTRACTS = List.of("cdi", "cdd", "sivp", "stage", "freelance");

    /**
     * The contracts an offer names, as codes of {@link #CONTRACTS}: from the source's contract field
     * (« CDI, SIVP », schema.org « INTERN ») and from the title (« Stage PFE »). Empty: not said.
     */
    static List<String> contracts(String employmentType, String title) {
        String type = " " + words(employmentType == null ? "" : employmentType) + " ";
        String head = " " + words(title == null ? "" : title) + " ";
        Set<String> out = new LinkedHashSet<>();
        if (type.contains(" cdi ") || type.contains(" permanent ")) out.add("cdi");
        if (type.contains(" cdd ") || type.contains(" temporary ") || type.contains(" interim ")) out.add("cdd");
        if (type.contains(" sivp ") || head.contains(" sivp ")) out.add("sivp");
        if (type.contains(" stage ") || type.contains(" pfe ") || type.contains(" intern ") || type.contains(" internship ")
                || head.contains(" stage ") || head.contains(" pfe ") || head.contains(" stagiaire ") || head.contains(" internship ")
                || head.contains(" intern ")) out.add("stage");
        if (type.contains(" freelance ") || type.contains(" independant ") || type.contains(" contractor ")
                || head.contains(" freelance ")) out.add("freelance");
        return CONTRACTS.stream().filter(out::contains).toList();
    }

    /**
     * The contracts of an offer, also read in the first lines of its text when the source says nothing:
     * « Type de contrat : CDI », « stage de fin d'études », « Internship ». Only clear words count.
     */
    static List<String> contracts(String employmentType, String title, String description) {
        List<String> said = contracts(employmentType, title);
        if (!said.isEmpty() || description == null || description.isBlank()) {
            return said;
        }
        String head = " " + words(description.length() > 2500 ? description.substring(0, 2500) : description)
                .replaceAll("[^a-z0-9]+", " ") + " ";
        Set<String> out = new LinkedHashSet<>();
        if (head.contains(" cdi ") || head.contains(" contrat a duree indeterminee ")) out.add("cdi");
        if (head.contains(" cdd ") || head.contains(" contrat a duree determinee ")) out.add("cdd");
        if (head.contains(" sivp ")) out.add("sivp");
        if (head.contains(" stage pfe ") || head.contains(" pfe ") || head.contains(" stage de fin d etudes ")
                || head.contains(" projet de fin d etudes ") || head.contains(" offre de stage ") || head.contains(" stage d ete ")
                || head.contains(" internship ") || head.contains(" stagiaire ")) out.add("stage");
        if (head.contains(" mission freelance ") || head.contains(" en freelance ")) out.add("freelance");
        return CONTRACTS.stream().filter(out::contains).toList();
    }

    /** The words a candidate typed to search the offers (« angular sfax »): at most 6, accents and case ignored. */
    static List<String> queryWords(String q) {
        if (q == null || q.isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String w : words(q.length() > 120 ? q.substring(0, 120) : q).replaceAll("[^a-z0-9+#. ]", " ").split(" +")) {
            String x = w.replaceAll("^\\.+|\\.+$", "");
            if (x.length() >= 2 && !out.contains(x) && out.size() < 6) {
                out.add(x);
            }
        }
        return out;
    }

    /**
     * True when every typed word is in the text: a short word (« c », « java ») as a whole word, a longer one
     * also as the start of a word (« develop » finds « développeur »). {@code text} is already {@link #words}.
     */
    static boolean hasAll(String text, List<String> query) {
        return namesAll(searchable(text), query);
    }

    /** A text ready for {@link #namesAll}: worth keeping when the same text is searched again and again. */
    static String searchable(String text) {
        return " " + text.replaceAll("[^a-z0-9+#. ]", " ") + " ";
    }

    /** {@link #hasAll} on a text already made {@link #searchable}. */
    static boolean namesAll(String t, List<String> query) {
        for (String w : query) {
            if (!(t.contains(" " + w + " ") || t.contains(" " + w + ". ") || w.length() > 4 && t.contains(" " + w))) {
                return false;
            }
        }
        return true;
    }

    /** What a candidate looks for: « stage » (stage, PFE, alternance), « job » (CDI, CDD, SIVP, freelance), both or none. */
    static Set<String> wantedKinds(List<String> contracts, List<String> targets) {
        Set<String> kinds = new LinkedHashSet<>();
        for (String c : contracts) {
            if (!c.isBlank()) {
                kinds.add("stage".equals(c) || "alternance".equals(c) ? "stage" : "job");
            }
        }
        if (kinds.isEmpty()) {
            for (String t : targets) {
                String w = " " + words(t) + " ";
                if (w.contains(" pfe ") || w.contains(" stage ") || w.contains(" stagiaire ") || w.contains(" alternance ")
                        || w.contains(" internship ")) {
                    kinds.add("stage");
                }
            }
        }
        return kinds;
    }

    /**
     * Whether an offer is of the kind the candidate looks for: null when either side does not say
     * (no preference, both kinds, or a contract the offer does not name).
     */
    static Boolean kindFits(Set<String> wanted, List<String> offerContracts) {
        if (wanted.size() != 1 || offerContracts.isEmpty()) {
            return null;
        }
        boolean stage = offerContracts.contains("stage");
        boolean job = offerContracts.stream().anyMatch(c -> !"stage".equals(c));
        return wanted.contains("stage") ? stage : job;
    }

    /** French and English names of the same job word, to one form: « developer » and « développeur » meet. */
    private static final Map<String, String> SAME = Map.ofEntries(
            Map.entry("developer", "developpeur"), Map.entry("developpeuse", "developpeur"), Map.entry("dev", "developpeur"),
            Map.entry("engineer", "ingenieur"), Map.entry("ingenieure", "ingenieur"), Map.entry("software", "logiciel"),
            Map.entry("accountant", "comptable"), Map.entry("accounting", "comptabilite"), Map.entry("sales", "commercial"),
            Map.entry("commerciale", "commercial"), Map.entry("network", "reseau"), Map.entry("networks", "reseau"),
            Map.entry("reseaux", "reseau"), Map.entry("donnees", "data"), Map.entry("donnee", "data"), Map.entry("tester", "testeur"), Map.entry("qa", "testeur"),
            Map.entry("designer", "design"), Map.entry("graphiste", "design"), Map.entry("nurse", "infirmier"),
            Map.entry("infirmiere", "infirmier"), Map.entry("teacher", "enseignant"), Map.entry("professeur", "enseignant"),
            Map.entry("formateur", "enseignant"), Map.entry("lawyer", "juriste"), Map.entry("legal", "juriste"),
            Map.entry("mechanical", "mecanique"), Map.entry("electrical", "electrique"), Map.entry("electricien", "electrique"),
            Map.entry("hr", "rh"), Map.entry("recruiter", "recruteur"), Map.entry("recrutement", "recruteur"),
            Map.entry("marketer", "marketing"), Map.entry("translator", "traducteur"), Map.entry("administrator", "administrateur"),
            Map.entry("admin", "administrateur"), Map.entry("architect", "architecte"), Map.entry("analyst", "analyste"),
            Map.entry("consultante", "consultant"), Map.entry("manager", "responsable"),
            Map.entry("technical", "technique"), Map.entry("tech", "technique"), Map.entry("ai", "ia"), Map.entry("security", "securite"),
            Map.entry("team", "equipe"), Map.entry("solutions", "solution"));

    /** The job words of a text, one form per job word; « Fullstack » also gives « full » and « stack ». */
    private static Set<String> jobWords(String text) {
        Set<String> out = new LinkedHashSet<>();
        for (String w : Facts.words(text)) {
            out.add(SAME.getOrDefault(w, w));
            switch (w) {
                case "fullstack" -> { out.add("full"); out.add("stack"); }
                case "frontend" -> { out.add("front"); out.add("end"); }
                case "backend" -> { out.add("back"); out.add("end"); }
                default -> { }
            }
        }
        return out;
    }

    /** Words that say the level or the contract, not the job: they never decide alone if a title fits. */
    private static final Set<String> GENERIC = Set.of("pfe", "stage", "stagiaire", "junior", "senior", "confirme", "experimente",
            "ingenieur", "technicien", "superieur", "responsable", "charge", "assistant", "cdi", "cdd", "alternance", "freelance");

    /**
     * True when a title fits one of the wanted jobs: the whole phrase, or at least a third of its job words
     * (« Ingénieur Logiciel Full-Stack pfe » fits « Développeur Full Stack » and « Fullstack Developer »).
     * The search reads broadly; the ranking against the CV puts the best offers first. No keyword: everything fits.
     */
    static boolean relevant(String title, List<String> keywords) {
        if (containsAny(title, keywords)) {
            return true;
        }
        Set<String> have = jobWords(title);
        for (String keyword : keywords) {
            Set<String> wanted = new LinkedHashSet<>(jobWords(keyword));
            wanted.removeAll(GENERIC);
            if (wanted.isEmpty()) {
                wanted.addAll(jobWords(keyword));
            }
            if (wanted.isEmpty()) {
                continue;
            }
            long hits = wanted.stream().filter(w -> have.stream().anyMatch(x -> x.startsWith(w) || w.startsWith(x))).count();
            if (hits >= 1 && hits * 3 >= wanted.size()) {
                return true;
            }
        }
        return false;
    }

    /** The level and the contract: never part of the job. */
    private static final Set<String> LEVEL = Set.of("pfe", "stage", "stagiaire", "junior", "senior", "confirme", "experimente", "superieur",
            "cdi", "cdd", "alternance", "freelance");

    /** Those who build software: « Software Engineer » and « Développeur logiciel » name the same job. */
    private static final Set<String> MAKERS = Set.of("ingenieur", "developpeur", "programmeur", "concepteur");

    /** Job words too common to say which job it is: « développeur » alone does not make a Java developer. */
    private static final Set<String> COMMON = Set.of("developpeur", "logiciel", "consultant", "analyste", "architecte",
            "administrateur", "specialiste", "expert", "lead", "concepteur", "integrateur", "application", "applicatif", "system",
            "systeme", "senior", "junior", "chef", "projet", "equipe", "end", "site", "remote", "solution", "programmeur", "technique",
            "data", "it", "ia", "informatique", "digital", "web", "mobile", "cloud", "qualite", "securite", "reseau", "testeur", "support",
            "commercial");

    /**
     * Stricter than {@link #relevant}: the words that make the job must be in the title (two thirds of them), « développeur »
     * or « ingénieur » alone is not enough. A role made of common words only (« Ingénieur logiciel », « Consultant technique »)
     * needs all of them: « Responsable technique » of a quarry and « Sports Data Collector » are other jobs.
     * « Développeur Java / Spring Boot » counts as two ways to write the same job.
     */
    static boolean precise(String title, List<String> roles) {
        Set<String> have = jobWords(title);
        for (String role : roles) {
            boolean maker = jobWords(role == null ? "" : role).stream().anyMatch(MAKERS::contains);
            for (String part : (role == null ? "" : role).split("\\s*[/,;|]\\s*|\\s+(?:ou|or)\\s+")) {
                Set<String> all = new LinkedHashSet<>(jobWords(part));
                all.removeAll(LEVEL);
                Set<String> wanted = new LinkedHashSet<>(all);
                wanted.removeAll(GENERIC);
                wanted.removeAll(COMMON);
                if (!wanted.isEmpty()) {
                    if (hits(wanted, have) * 3 >= wanted.size() * 2L) {
                        return true;
                    }
                    continue;
                }
                Set<String> field = new LinkedHashSet<>(all);
                field.removeAll(MAKERS);
                if (field.isEmpty() ? !all.isEmpty() && hits(all, have) == all.size()
                        : hits(field, have) == field.size() && (!maker || have.stream().anyMatch(MAKERS::contains))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * A role that says which job it is: « Engineer », « Développeur » or « Technical » alone does not; « Ingénieur logiciel »,
     * « Consultant technique » and « Data Engineer » do.
     */
    static boolean specific(String role) {
        Set<String> all = new LinkedHashSet<>(jobWords(role == null ? "" : role));
        all.removeAll(LEVEL);
        boolean maker = all.stream().anyMatch(MAKERS::contains);
        all.removeAll(GENERIC);
        all.removeAll(MAKERS);
        long common = all.stream().filter(COMMON::contains).count();
        return all.size() > common || common >= 2 || common == 1 && maker;
    }

    /** « Architecte Logiciel / Technical » is two roles: each one that says which job it is. */
    static List<String> specificRoles(List<String> roles) {
        List<String> out = new ArrayList<>();
        for (String role : roles) {
            for (String part : (role == null ? "" : role).split("\\s*[/,;|]\\s*|\\s+(?:ou|or)\\s+")) {
                if (specific(part) && !out.contains(part.strip())) {
                    out.add(part.strip());
                }
            }
        }
        return out;
    }

    private static long hits(Set<String> wanted, Set<String> have) {
        return wanted.stream().filter(w -> have.stream().anyMatch(x -> sameWord(x, w))).count();
    }

    /** The same word, or two forms of a long one (« automatisation », « automatisé »); « java » is not « javascript ». */
    private static boolean sameWord(String a, String b) {
        return a.equals(b) || Math.min(a.length(), b.length()) >= 5 && (a.startsWith(b) || b.startsWith(a));
    }

    /** Lower case, no accents, the separators as single spaces: « Full-Stack (H/F) » → « full stack h f ». */
    static String words(String text) {
        return Facts.norm(text).replaceAll("[\\s_/()\\-|,:;!?«»\"]+", " ").strip();
    }

    static LocalDate date(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String v = value.strip();
        try {
            if (v.matches("\\d{9,13}")) {
                long n = Long.parseLong(v);
                return Instant.ofEpochMilli(n < 1_000_000_000_000L ? n * 1000 : n).atOffset(ZoneOffset.UTC).toLocalDate();
            }
            if (v.matches("\\d{4}-\\d{2}-\\d{2}.*")) {
                return LocalDate.parse(v.substring(0, 10));
            }
            if (v.matches("\\d{2}/\\d{2}/\\d{4}.*")) {
                return LocalDate.parse(v.substring(0, 10), DateTimeFormatter.ofPattern("dd/MM/yyyy"));
            }
            return ZonedDateTime.parse(v, DateTimeFormatter.RFC_1123_DATE_TIME).toLocalDate();
        } catch (RuntimeException e) {
            try {
                return OffsetDateTime.parse(v).toLocalDate();
            } catch (RuntimeException ignored) {
                return null;
            }
        }
    }

    static boolean recent(LocalDate date, int days) {
        return date == null || !date.isBefore(LocalDate.now(ZoneOffset.UTC).minusDays(days));
    }

    private static final Pattern LD_JSON = Pattern.compile(
            "<script[^>]*type=[\"']application/ld\\+json[\"'][^>]*>([\\s\\S]*?)</script>", Pattern.CASE_INSENSITIVE);

    /** The schema.org JobPosting of a page, or null. */
    static JsonNode jobPosting(String html) {
        Matcher m = LD_JSON.matcher(html == null ? "" : html);
        while (m.find()) {
            JsonNode data;
            try {
                data = JSON.readTree(m.group(1).replaceAll("[\\u0000-\\u001f]+", " "));
            } catch (RuntimeException e) {
                continue;
            }
            List<JsonNode> items = new ArrayList<>();
            (data.isArray() ? data : JSON.createArrayNode().add(data)).forEach(d -> {
                if (d.path("@graph").isArray()) {
                    d.path("@graph").forEach(items::add);
                } else {
                    items.add(d);
                }
            });
            for (JsonNode item : items) {
                JsonNode type = item.path("@type");
                boolean posting = type.isString() && "JobPosting".equals(type.asString());
                if (type.isArray()) {
                    for (JsonNode t : type) {
                        posting |= "JobPosting".equals(t.asString(""));
                    }
                }
                if (posting) {
                    return item;
                }
            }
        }
        return null;
    }

    static String placeOf(JsonNode posting) {
        JsonNode loc = posting.path("jobLocation");
        JsonNode a = (loc.isArray() ? loc.path(0) : loc).path("address");
        JsonNode countryNode = a.path("addressCountry");
        String country = countryNode.isObject() ? countryNode.path("name").asString("") : countryNode.asString("");
        Set<String> parts = new LinkedHashSet<>();
        for (String p : List.of(a.path("addressLocality").asString(""), a.path("addressRegion").asString(""),
                "TN".equals(country) ? "Tunisie" : country)) {
            if (!p.isBlank()) {
                parts.add(p);
            }
        }
        return String.join(", ", parts);
    }

    private static final Pattern EMAIL = Pattern.compile("[a-z0-9._%+-]+@[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.[a-z]{2,}", Pattern.CASE_INSENSITIVE);
    private static final Pattern NOT_A_CONTACT = Pattern.compile("\\.(png|jpe?g|gif|webp|svg|css|js)$|@(example|sentry|wixpress|domain)\\.",
            Pattern.CASE_INSENSITIVE);
    static final List<String> BOARD_DOMAINS = List.of("keejob.com", "tanitjobs.com", "tunisietravail.net", "farojob.net", "jobsquare.tn");

    /** The address an ad asks applications to be sent to, the job board's own addresses left out. */
    static String applyEmail(String text) {
        String plain = (text == null ? "" : text)
                .replaceAll("(?i)\\s*[\\[(]\\s*(?:at|arobase)\\s*[\\])]\\s*", "@")
                .replaceAll("(?i)\\s*[\\[(]\\s*(?:dot|point)\\s*[\\])]\\s*", ".");
        Matcher m = EMAIL.matcher(plain);
        while (m.find()) {
            String e = m.group().toLowerCase().replaceAll("\\.+$", "");
            if (NOT_A_CONTACT.matcher(e).find()) {
                continue;
            }
            if (BOARD_DOMAINS.stream().noneMatch(d -> e.endsWith("@" + d) || e.endsWith("." + d))) {
                return e.length() <= 200 ? e : null;
            }
        }
        return null;
    }

    static String cut(String value, int max) {
        if (value == null) {
            return "";
        }
        String v = value.strip();
        return v.length() <= max ? v : v.substring(0, max);
    }
}
