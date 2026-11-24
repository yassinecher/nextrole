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
