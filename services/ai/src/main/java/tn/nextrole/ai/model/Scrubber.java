package tn.nextrole.ai.model;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Takes out of a prompt what identifies a person before it leaves for a provider: e-mail addresses,
 * links, phone numbers, and the names the caller lists (the user's own name, a company contact).
 * Dates and year ranges stay (« 2019 - 2023 »): a CV needs them.
 */
public final class Scrubber {

    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern URL = Pattern.compile("\\b(?:https?://|www\\.)\\S+", Pattern.CASE_INSENSITIVE);
    private static final Pattern PHONE_LIKE = Pattern.compile("(?<![\\w/.])\\+?\\d[\\d .()-]{6,18}\\d(?![\\w/])");
    private static final Pattern YEAR_RANGE = Pattern.compile("^(19|20)\\d\\d\\s*[-–]\\s*(19|20)\\d\\d$");

    private Scrubber() {
    }

    public static String scrub(String text, List<String> names) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String out = EMAIL.matcher(text).replaceAll("[e-mail]");
        out = URL.matcher(out).replaceAll("[lien]");
        Matcher phone = PHONE_LIKE.matcher(out);
        StringBuilder sb = new StringBuilder();
        while (phone.find()) {
            String candidate = phone.group();
            long digits = candidate.chars().filter(Character::isDigit).count();
            boolean isPhone = digits >= 8 && digits <= 15 && !YEAR_RANGE.matcher(candidate.strip()).matches();
            phone.appendReplacement(sb, Matcher.quoteReplacement(isPhone ? "[téléphone]" : candidate));
        }
        phone.appendTail(sb);
        out = sb.toString();
        if (names != null) {
            for (String name : names) {
                if (name == null || name.strip().length() < 2) {
                    continue;
                }
                for (String part : name.strip().split("\\s+")) {
                    if (part.length() >= 2) {
                        out = Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(part) + "(?![\\p{L}\\p{N}])",
                                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(out).replaceAll("[nom]");
                    }
                }
            }
        }
        return out;
    }
}
