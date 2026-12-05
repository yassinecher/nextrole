package tn.nextrole.career.cv.review;

import java.text.Normalizer;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * The guard of the corrections: a suggestion may change the words, never the facts. It is refused when
 * it brings a number, a year, a month, a name (an employer, a school, a place) or a skill that neither
 * the CV nor the profile contains. A pasted job description is not a source: a skill an offer asks for
 * never enters the CV because the offer asks for it.
 */
final class Invented {

    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,]\\d+)?");
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N}+#.’'/-]*");
    private static final Pattern BOLD_MARKS = Pattern.compile("\\*+\\s*$");
    private static final Pattern ELISION = Pattern.compile("^(?i:qu|[ldjmnstc])[’']");
    private static final Pattern SENTENCE_END = Pattern.compile("(^|[.!?:;•\\-–—(\\[\"«]\\s*)$");

    private static final Set<String> MONTHS = Set.of(
            "janvier", "fevrier", "mars", "avril", "mai", "juin", "juillet", "aout", "septembre", "octobre", "novembre", "decembre",
            "janv", "fevr", "avr", "juil", "sept", "oct", "nov", "dec",
            "january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november",
            "december", "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep");

    /** Skills and tools often written in lower case: a new one is a new fact even without a capital letter. */
    private static final Set<String> SKILLS = Set.of(
            "java", "python", "javascript", "typescript", "php", "ruby", "golang", "kotlin", "swift", "rust", "scala", "perl",
            "c++", "c#", "sql", "mysql", "postgresql", "postgres", "oracle", "mongodb", "redis", "kafka", "rabbitmq", "spark",
            "hadoop", "docker", "kubernetes", "k8s", "terraform", "ansible", "jenkins", "gitlab", "github", "git", "linux",
            "windows", "aws", "azure", "gcp", "react", "angular", "vue", "node", "node.js", "nodejs", "spring", "django",
            "flask", "laravel", "symfony", "express", "nestjs", "html", "css", "sass", "graphql", "rest", "soap", "excel",
            "word", "powerpoint", "sap", "salesforce", "tableau", "powerbi", "figma", "photoshop", "illustrator", "autocad",
            "solidworks", "matlab", "pandas", "numpy", "tensorflow", "pytorch", "scrum", "agile", "kanban", "jira", "selenium",
            "cypress", "junit", "flutter", "android", "ios", "wordpress", "shopify", "seo", "sage", "odoo", "erp", "crm");

    private final Set<String> words = new HashSet<>();
    private final Set<String> numbers = new HashSet<>();
    private final String all;

    private Invented(String source) {
        String norm = norm(source);
        this.all = norm;
        Matcher w = WORD.matcher(norm);
        while (w.find()) {
            String t = trim(w.group());
            words.add(t);
            for (String part : t.split("[/’'-]")) {
                words.add(part);
            }
        }
        Matcher n = NUMBER.matcher(norm);
        while (n.find()) {
            numbers.add(number(n.group()));
        }
    }

    /** The facts a suggestion may use: every text of the CV (both languages) and of the profile. */
    static Invented of(JsonNode cvTree, JsonNode profile) {
        StringBuilder sb = new StringBuilder();
        collect(cvTree, sb, true);
        collect(profile, sb, false);
        return new Invented(sb.toString());
    }

    static Invented of(String source) {
        return new Invented(source);
    }

    /** What the suggestion brings that the sources do not have; empty when it only rewords. */
    List<String> unknown(String suggestion) {
        Set<String> out = new LinkedHashSet<>();
        Matcher n = NUMBER.matcher(suggestion);
        while (n.find()) {
            if (!numbers.contains(number(n.group()))) {
                out.add(n.group());
            }
        }
        Matcher w = WORD.matcher(suggestion);
        while (w.find()) {
            String raw = trimRaw(ELISION.matcher(w.group()).replaceFirst(""));
            if (raw.isEmpty() || raw.chars().allMatch(Character::isDigit)) {
                continue;
            }
            String t = norm(raw);
            // bold marks (**…**) are not words: « **Java** » at the start is still the start of the sentence
            boolean startOfSentence = SENTENCE_END.matcher(BOLD_MARKS.matcher(suggestion.substring(0, w.start())).replaceAll("")).find();
            if (nameLike(raw, startOfSentence) || MONTHS.contains(t) || SKILLS.contains(t)) {
                if (!known(t)) {
                    out.add(raw);
                }
            }
        }
        return List.copyOf(out);
    }

    /** A proper name, an acronym or a tool: a capital letter inside or after the start of a sentence, a digit or + # . inside. */
    private static boolean nameLike(String raw, boolean startOfSentence) {
        if (raw.length() < 2) {
            return false;
        }
        if (raw.matches(".*[\\p{L}][+#].*|.*[\\p{L}]\\.[\\p{L}].*|.*\\p{L}\\d.*|.*\\d\\p{L}.*")) {
            return true;
        }
        boolean upperInside = raw.substring(1).chars().anyMatch(Character::isUpperCase);
        return upperInside || (!startOfSentence && Character.isUpperCase(raw.charAt(0)));
    }

    private boolean known(String t) {
        if (words.contains(t)) {
            return true;
        }
        // a plural of a known word (APIs, tests), a word with signs found as is in the sources (node.js, c++)
        if (t.length() > 3 && t.endsWith("s") && words.contains(t.substring(0, t.length() - 1))) {
            return true;
        }
        if (t.matches(".*[+#./].*")) {
            return all.contains(t);
        }
        for (String part : t.split("[/’'-]")) {
            if (!part.isEmpty() && !words.contains(part)) {
                return false;
            }
        }
        return t.matches(".*[/’'-].*");
    }

    private static void collect(JsonNode node, StringBuilder sb, boolean cv) {
        if (node == null) {
            return;
        }
        if (node.isString()) {
            sb.append(node.asString()).append('\n');
        } else if (node.isNumber()) {
            sb.append(node.asString()).append('\n');
        } else if (node.isArray()) {
            for (JsonNode n : node) {
                collect(n, sb, cv);
            }
        } else if (node.isObject()) {
            for (var e : node.properties()) {
                // contact details are not facts a sentence may use; the design and hidden flags are not texts
                if (cv && List.of("email", "phone", "design", "hidden", "id").contains(e.getKey())) {
                    continue;
                }
                collect(e.getValue(), sb, cv);
            }
        }
    }

    private static String number(String s) {
        String v = s.replace(',', '.');
        return v.contains(".") ? v.replaceAll("\\.?0+$", "") : v.replaceFirst("^0+(?=\\d)", "");
    }

    private static String trim(String t) {
        return t.replaceAll("[.’'/-]+$", "");
    }

    private static String trimRaw(String t) {
        return t.replaceAll("[.’'/-]+$", "");
    }

    static String norm(String s) {
        String d = Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return d.replaceAll("\\p{M}+", "");
    }
}
