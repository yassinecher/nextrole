package tn.nextrole.career.search;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The same offer published on several sites (Keejob and LinkedIn, say) becomes one card: same title,
 * same company and same city once written the same way. A city left out on one side does not keep
 * two copies apart; two different cities do. An offer with no company is never merged.
 */
final class Duplicates {

    /** One copy of an offer, as the deep search found it. */
    record Copy<T>(T item, String title, String company, String location, String description) {
    }

    private Duplicates() {
    }

    // « (H/F) », « F/H », « m/w/d », « (e) », « urgent », « Tunisie »…
    private static final Pattern NOISE = Pattern.compile(
            "\\((?:[hfmwd]\\s*/\\s*)+[hfmwd]\\)|\\b(?:[hfmwd]\\s*/\\s*)+[hfmwd]\\b|\\(e\\)|\\(s\\)|\\b(?:urgent|urgente|offre d.emploi|recrutement)\\b");
    private static final Pattern CITY = Pattern.compile(
            "\\b(tunis|sfax|sousse|ariana|monastir|nabeul|bizerte|gabes|kairouan|ben arous|la marsa|hammamet|mahdia|manouba|"
                    + "zaghouan|beja|jendouba|le kef|siliana|kasserine|sidi bouzid|gafsa|tozeur|kebili|medenine|djerba|tataouine|"
                    + "zarzis|megrine|rades|msaken|el mourouj|ezzahra|hammam lif|la soukra|soukra|raoued|la goulette|carthage|le bardo|bardo|"
                    + "el menzah|menzah|ennasr|charguia|lac 1|lac 2|berges du lac|fouchana|mornag|boumhel|bou mhel|oued ellil|denden|"
                    + "sidi bou said|gammarth|el aouina|ain zaghouan|montplaisir|mutuelleville|"
                    + "paris|lyon|marseille|toulouse|lille|nantes|bordeaux|montreal|berlin|london|londres|madrid|dubai|doha)\\b");
    /** Grand Tunis is one place for a job: Ariana, Ben Arous, Manouba and their towns (Mégrine, Radès, Lac 2…). */
    private static final Map<String, String> CITY_SAME = grandTunis();

    private static Map<String, String> grandTunis() {
        Map<String, String> m = new java.util.HashMap<>(Map.of("londres", "london"));
        for (String t : List.of("la marsa", "ariana", "ben arous", "manouba", "megrine", "rades", "el mourouj", "ezzahra", "hammam lif",
                "la soukra", "soukra", "raoued", "la goulette", "carthage", "le bardo", "bardo", "el menzah", "menzah", "ennasr",
                "charguia", "lac 1", "lac 2", "berges du lac", "fouchana", "mornag", "boumhel", "bou mhel", "oued ellil", "denden",
                "sidi bou said", "gammarth", "el aouina", "ain zaghouan", "montplaisir", "mutuelleville")) {
            m.put(t, "tunis");
        }
        return Map.copyOf(m);
    }

    static String plain(String s) {
        if (s == null) {
            return "";
        }
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }

    /** « Développeur Full Stack (H/F) - URGENT » → « developpeur full stack ». */
    static String title(String title) {
        String t = NOISE.matcher(plain(title)).replaceAll(" ");
        t = t.replaceAll("[^a-z0-9+#]+", " ").strip();
        // « développeuse » and « développeur », « ingénieure » and « ingénieur »
        return t.replaceAll("\\b(\\w+?)(?:euse|rice)\\b", "$1eur").replaceAll("\\b(\\w+eur)e\\b", "$1").replaceAll("\\s+", " ");
    }

    /** « Vermeg SA », « VERMEG » → « vermeg ». */
    static String company(String name) {
        return SearchService.companyKey(name == null ? "" : name);
    }

    /** « Tunis, Tunisie » → « tunis », « Lac 2, Tunis » → « tunis », « Tunisie » → « » (not a city). */
    static String city(String location) {
        Matcher m = CITY.matcher(plain(location));
        if (!m.find()) {
            return "";
        }
        return CITY_SAME.getOrDefault(m.group(1), m.group(1));
    }

    /** The city of a place as a filter shows it: « Lac 2, Tunis » → « Tunis », « la marsa » → « La Marsa »; « » when none. */
    static String cityName(String location) {
        Matcher m = CITY.matcher(plain(location));
        if (!m.find()) {
            return "";
        }
        // A town of Grand Tunis (El Menzah, Lac 2) is shown as Tunis in the filters; the governorates keep their name
        if ("tunis".equals(CITY_SAME.get(m.group(1))) && !List.of("la marsa", "ariana", "ben arous", "manouba", "megrine", "rades").contains(m.group(1))) {
            return "Tunis";
        }
        StringBuilder out = new StringBuilder();
        for (String w : m.group(1).split(" ")) {
            out.append(out.isEmpty() ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return switch (out.toString()) {
            case "Gabes" -> "Gabès";
            case "Beja" -> "Béja";
            case "Medenine" -> "Médenine";
            case "Kebili" -> "Kébili";
            case "Megrine" -> "Mégrine";
            case "Rades" -> "Radès";
            case "Montreal" -> "Montréal";
            default -> out.toString();
        };
    }

    /** The groups of copies, in the order of their first copy; the best copy of each group first. */
    static <T> List<List<T>> group(List<T> items, Function<T, Copy<T>> copyOf) {
        Map<String, List<List<Copy<T>>>> byTitleAndCompany = new LinkedHashMap<>();
        List<List<Copy<T>>> groups = new ArrayList<>();
        for (T item : items) {
            Copy<T> c = copyOf.apply(item);
            String co = company(c.company());
            String t = title(c.title());
            if (co.isEmpty() || t.isEmpty()) {
                List<Copy<T>> alone = new ArrayList<>(List.of(c));
                groups.add(alone);
                continue;
            }
            List<List<Copy<T>>> candidates = byTitleAndCompany.computeIfAbsent(t + "|" + co, k -> new ArrayList<>());
            String city = city(c.location());
            List<Copy<T>> home = null;
            for (List<Copy<T>> g : candidates) {
                if (g.stream().map(x -> city(x.location())).allMatch(x -> x.isEmpty() || city.isEmpty() || x.equals(city))) {
                    home = g;
                    break;
                }
            }
            if (home == null) {
                home = new ArrayList<>();
                candidates.add(home);
                groups.add(home);
            }
            home.add(c);
        }
        List<List<T>> out = new ArrayList<>(groups.size());
        for (List<Copy<T>> g : groups) {
            // the copy that says the most first: the best text for the score and the summary
            List<Copy<T>> sorted = new ArrayList<>(g);
            sorted.sort(Comparator.comparingInt((Copy<T> x) -> x.description() == null ? 0 : x.description().length()).reversed());
            out.add(sorted.stream().map(Copy::item).toList());
        }
        return out;
    }
}
