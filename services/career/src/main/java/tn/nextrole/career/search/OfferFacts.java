package tn.nextrole.career.search;

import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What an offer itself states, for the filters of the offers page (sprint phase 3). Only what its site gives or its text
 * says plainly: a field is null when the offer does not say it, and the page then shows no filter for it. Nothing is
 * guessed: no country from a company name, no salary from a job title, no industry (no source gives one we can trust).
 */
public final class OfferFacts {

    /**
     * @param country     ISO code, from the place the site gives (or the Tunisian zone); null when not stated
     * @param mode        remote, hybrid or onsite, when the site or the text says it
     * @param minYears    the fewest years of experience the offer asks for, when it gives a number
     * @param salary      the pay as the offer writes it (« 2 500 DT »), when it gives an amount
     * @param language    the offer's own language: fr, en or ar
     * @param relocation  true when the offer offers help to move
     * @param sponsorship true when it offers a visa or work permit; false when it says it does not
     */
    public record Facts(String country, String mode, Integer minYears, String salary, String language, boolean relocation,
                        Boolean sponsorship) {
    }

    /** Country names (French, English, local spellings) and the capitals and big cities a site may give alone. */
    static final Map<String, String> COUNTRY_WORDS = new LinkedHashMap<>();

    static {
        put("TN", "tunisie", "tunisia", "tunis", "sfax", "sousse", "ariana", "nabeul", "monastir", "bizerte", "ben arous", "gabes",
                "kairouan", "mahdia", "manouba", "la marsa", "lac 1", "lac 2", "megrine", "charguia", "hammamet");
        put("FR", "france", "paris", "lyon", "marseille", "toulouse", "lille", "nantes", "bordeaux", "ile-de-france");
        put("DE", "allemagne", "germany", "deutschland", "berlin", "munich", "munchen", "hamburg", "frankfurt");
        put("BE", "belgique", "belgium", "bruxelles", "brussels");
        put("CH", "suisse", "switzerland", "geneve", "geneva", "zurich", "lausanne");
        put("LU", "luxembourg");
        put("NL", "pays-bas", "netherlands", "amsterdam", "rotterdam");
        put("IT", "italie", "italy", "milan", "rome", "roma");
        put("ES", "espagne", "spain", "madrid", "barcelona", "barcelone");
        put("PT", "portugal", "lisbonne", "lisbon", "porto");
        put("GB", "royaume-uni", "united kingdom", "london", "londres", "england");
        put("IE", "irlande", "ireland", "dublin");
        put("MT", "malte", "malta");
        put("PL", "pologne", "poland", "warsaw", "varsovie");
        put("SE", "suede", "sweden", "stockholm");
        put("CA", "canada", "montreal", "toronto", "quebec", "ottawa", "vancouver");
        put("US", "etats-unis", "united states", "usa", "new york", "san francisco");
        put("MA", "maroc", "morocco", "casablanca", "rabat");
        put("DZ", "algerie", "algeria", "alger");
        put("LY", "libye", "libya", "tripoli");
        put("EG", "egypte", "egypt", "cairo", "le caire");
        put("AE", "emirats", "united arab emirates", "uae", "dubai", "abu dhabi");
        put("SA", "arabie saoudite", "saudi arabia", "riyadh", "jeddah");
        put("QA", "qatar", "doha");
        put("KW", "koweit", "kuwait");
        put("OM", "oman", "muscat");
        put("BH", "bahrein", "bahrain", "manama");
    }

    private static void put(String code, String... words) {
        for (String w : words) {
            COUNTRY_WORDS.put(w, code);
        }
    }

    private static final Pattern YEARS = Pattern.compile(
            "(?:(?:minimum|min\\.?|au moins|at least)\\s+)?(\\d{1,2})\\s*(?:\\+|ou plus|or more)?\\s*(?:(?:a|-|to|à)\\s*\\d{1,2}\\s*)?"
                    + "(?:ans|annees|years?|yrs)\\s+(?:d'|de |of |d’)?(?:\\w+\\s+){0,2}?(?:experience|exp\\b)");
    private static final Pattern YEARS_AFTER = Pattern.compile(
            "experience\\s*(?:professionnelle\\s*)?(?:de|d'au moins|minimum|min\\.?|of at least|of|:)?\\s*(\\d{1,2})\\s*(?:\\+\\s*)?(?:ans|annees|years?)");
    private static final Pattern SALARY = Pattern.compile(
            "(\\d{1,3}(?:[ .,\\u00a0]\\d{3})+|\\d{3,6})(?:\\s*(?:-|a|à|to)\\s*(\\d{1,3}(?:[ .,\\u00a0]\\d{3})+|\\d{3,6}))?\\s*"
                    + "(dt|tnd|dinars?|eur|euros?|€|usd|\\$|aed|sar|qar|mad|chf|gbp|£)\\b?", Pattern.CASE_INSENSITIVE);
    private static final Pattern PAY_WORD = Pattern.compile("salaire|remuneration|salary|pay|brut|net|gross|par mois|/mois|per month|annuel|k€");
    private static final Pattern HYBRID = Pattern.compile("\\bhybride?\\b|teletravail partiel|partial remote|remote partiel|\\d jours? de teletravail|\\d days? (?:of )?remote");
    private static final Pattern ONSITE = Pattern.compile("\\ben presentiel\\b|\\bpresentiel\\b|\\bsur site\\b|\\bon-?site\\b|\\bin[- ]office\\b|\\bfull[- ]time in office");
    private static final Pattern REMOTE = Pattern.compile("full[- ]?remote|100 ?% (?:remote|teletravail)|teletravail complet|fully remote|\\bremote first\\b");
    private static final Pattern RELOCATION = Pattern.compile("relocation|relocalisation|aide (?:au|a la) (?:demenagement|reinstallation|installation)|prise en charge du demenagement");
    private static final Pattern NO_SPONSOR = Pattern.compile("(?:no|not|without|pas de|aucun|sans)\\s+(?:\\w+\\s+){0,2}(?:visa\\s+)?sponsor|unable to sponsor|cannot sponsor|ne (?:peut|pouvons) pas (?:sponsoriser|parrainer)");
    private static final Pattern SPONSOR = Pattern.compile("visa sponsor|sponsor(?:ship)? (?:de |du |for )?(?:visa|work permit)|parrainage (?:de |du )?visa|work permit (?:support|sponsorship|provided)|visa (?:fourni|pris en charge|provided)");
    private static final Pattern ARABIC = Pattern.compile("[\\u0600-\\u06FF]");
    private static final List<String> FRENCH = List.of(" le ", " la ", " les ", " des ", " de ", " du ", " et ", " un ", " une ", " en ", " vous ",
            " nous ", " pour ", " avec ", " est ");
    private static final List<String> ENGLISH = List.of(" the ", " and ", " of ", " to ", " a ", " you ", " we ", " for ", " with ", " is ",
            " our ", " will ", " are ");

    private OfferFacts() {
    }

    public static Facts read(String title, String description, String location, String zone, boolean remote) {
        String raw = (title == null ? "" : title) + "\n" + (description == null ? "" : description);
        String text = norm(raw);
        String country = country(location, zone);
        String mode = mode(text, remote);
        Integer years = years(text);
        String salary = salary(raw, text);
        String language = language(raw);
        boolean relocation = RELOCATION.matcher(text).find();
        Boolean sponsorship = NO_SPONSOR.matcher(text).find() ? Boolean.FALSE : SPONSOR.matcher(text).find() ? Boolean.TRUE : null;
        return new Facts(country, mode, years, salary, language, relocation, sponsorship);
    }

    /** From the place the site gives; an offer of the Tunisian zone with no other country is in Tunisia. */
    static String country(String location, String zone) {
        String place = " " + norm(location == null ? "" : location).replaceAll("[^\\p{L}\\p{N}-]+", " ") + " ";
        // The last place named is the widest one (« Lyon, Auvergne, France » → France)
        String found = null;
        int at = -1;
        for (Map.Entry<String, String> e : COUNTRY_WORDS.entrySet()) {
            int i = place.lastIndexOf(" " + e.getKey() + " ");
            if (i > at) {
                found = e.getValue();
                at = i;
            }
        }
        if (found != null) {
            return found;
        }
        return "tunisia".equals(zone) ? "TN" : null;
    }

    static String mode(String text, boolean remote) {
        if (HYBRID.matcher(text).find()) {
            return "hybrid";
        }
        if (remote || REMOTE.matcher(text).find()) {
            return "remote";
        }
        return ONSITE.matcher(text).find() ? "onsite" : null;
    }

    public static Integer years(String text) {
        Integer best = null;
        for (Pattern p : List.of(YEARS, YEARS_AFTER)) {
            Matcher m = p.matcher(text);
            while (m.find()) {
                int y = Integer.parseInt(m.group(1));
                if (y <= 20 && (best == null || y < best)) {
                    best = y;
                }
            }
        }
        return best;
    }

    /** An amount with a currency, close to a word about pay: written as the offer writes it. */
    static String salary(String raw, String text) {
        Matcher m = SALARY.matcher(raw);
        while (m.find()) {
            String digits = m.group(1).replaceAll("\\D", "");
            if (digits.length() < 3 || digits.length() > 7) {
                continue;
            }
            int from = Math.max(0, m.start() - 80);
            String around = norm(raw.substring(from, Math.min(raw.length(), m.end() + 40)));
            if (PAY_WORD.matcher(around).find()) {
                String s = m.group().strip().replaceAll("\\s+", " ");
                return s.length() > 40 ? s.substring(0, 40) : s;
            }
        }
        return null;
    }

    static String language(String raw) {
        if (raw.isBlank()) {
            return null;
        }
        long arabic = ARABIC.matcher(raw).results().count();
        if (arabic > raw.length() / 4) {
            return "ar";
        }
        String t = " " + raw.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}]+", " ") + " ";
        int fr = 0;
        int en = 0;
        for (String w : FRENCH) {
            fr += count(t, w);
        }
        for (String w : ENGLISH) {
            en += count(t, w);
        }
        if (fr + en < 4) {
            return null;
        }
        return fr >= en ? "fr" : "en";
    }

    private static int count(String text, String word) {
        int n = 0;
        for (int i = text.indexOf(word); i >= 0; i = text.indexOf(word, i + 1)) {
            n++;
        }
        return n;
    }

    static String norm(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT).replace('’', '\'');
    }
}
