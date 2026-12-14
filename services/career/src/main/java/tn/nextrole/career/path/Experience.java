package tn.nextrole.career.path;

import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tn.nextrole.career.apply.Facts;
import tn.nextrole.career.cv.CvTree;
import tools.jackson.databind.JsonNode;

/**
 * The years of work a CV or a profile shows, from the dates written there (« 02/2025 – 08/2025 », « depuis 2023 »). An
 * internship counts for half of its time, the way most offers read it. Nothing dated: zero, never a guess.
 */
public final class Experience {

    private static final Pattern MONTH_YEAR = Pattern.compile("(?<!\\d)(1[0-2]|0?[1-9])\\s*[/.-]\\s*((?:19|20)\\d{2})(?!\\d)");
    private static final Pattern NAME_YEAR = Pattern.compile("([a-z]{3,9})\\.?\\s+((?:19|20)\\d{2})(?!\\d)");
    private static final Pattern YEAR = Pattern.compile("(?<!\\d)((?:19|20)\\d{2})(?!\\d)");
    private static final Pattern NOW = Pattern.compile("present|aujourd|en cours|actuel|\\bnow\\b|today|current|depuis|since");
    private static final Pattern INTERNSHIP = Pattern.compile("\\b(?:stage|stagiaire|intern|internship|pfe|alternance|alternant|trainee)\\b");
    private static final Map<String, Integer> MONTHS = Map.ofEntries(Map.entry("jan", 1), Map.entry("fev", 2), Map.entry("feb", 2),
            Map.entry("mar", 3), Map.entry("avr", 4), Map.entry("apr", 4), Map.entry("mai", 5), Map.entry("may", 5), Map.entry("juin", 6),
            Map.entry("jun", 6), Map.entry("juil", 7), Map.entry("jul", 7), Map.entry("aou", 8), Map.entry("aug", 8), Map.entry("sep", 9),
            Map.entry("oct", 10), Map.entry("nov", 11), Map.entry("dec", 12));

    private Experience() {
    }

    /** The CV or the profile, whichever says the more; in years, one decimal. */
    public static double years(JsonNode cv, JsonNode profile, YearMonth today) {
        double fromCv = 0;
        for (JsonNode s : cv == null ? List.<JsonNode>of() : list(cv.path("sections"))) {
            if ("jobs".equals(s.path("type").asString(""))) {
                for (JsonNode i : s.path("items")) {
                    fromCv += months(CvTree.pick(i.get("date"), "fr"), CvTree.pick(i.get("title"), "fr"), today);
                }
            }
        }
        double fromProfile = 0;
        for (JsonNode e : profile == null ? List.<JsonNode>of() : list(profile.path("entries"))) {
            if ("job".equals(e.path("kind").asString(""))) {
                fromProfile += months(e.path("dates").asString(""), e.path("title").asString(""), today);
            }
        }
        return Math.round(Math.max(fromCv, fromProfile) / 12.0 * 10) / 10.0;
    }

    private static List<JsonNode> list(JsonNode array) {
        return array.valueStream().toList();
    }

    static double months(String dates, String title, YearMonth today) {
        String d = Facts.norm(dates == null ? "" : dates);
        YearMonth first = null;
        YearMonth last = null;
        boolean yearsOnly = false;
        Matcher m = MONTH_YEAR.matcher(d);
        while (m.find()) {
            YearMonth x = YearMonth.of(Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1)));
            first = first == null ? x : first;
            last = x;
        }
        if (first == null) {
            Matcher n = NAME_YEAR.matcher(d);
            while (n.find()) {
                Integer month = MONTHS.entrySet().stream().filter(e -> n.group(1).startsWith(e.getKey())).map(Map.Entry::getValue)
                        .findFirst().orElse(null);
                if (month != null) {
                    YearMonth x = YearMonth.of(Integer.parseInt(n.group(2)), month);
                    first = first == null ? x : first;
                    last = x;
                }
            }
        }
        if (first == null) {
            Matcher y = YEAR.matcher(d);
            while (y.find()) {
                YearMonth x = YearMonth.of(Integer.parseInt(y.group(1)), 1);
                first = first == null ? x : first;
                last = x;
                yearsOnly = true;
            }
        }
        if (first == null) {
            return 0;
        }
        if (NOW.matcher(d).find()) {
            last = today;
            yearsOnly = false;
        }
        if (last.isAfter(today)) {
            last = today;
        }
        double months = yearsOnly ? Math.max(6, (last.getYear() - first.getYear()) * 12.0)
                : Math.max(1, (last.getYear() - first.getYear()) * 12.0 + last.getMonthValue() - first.getMonthValue() + 1);
        if (months < 0 || first.isAfter(today)) {
            return 0;
        }
        return INTERNSHIP.matcher(Facts.norm(title == null ? "" : title)).find() ? months / 2 : months;
    }
}
