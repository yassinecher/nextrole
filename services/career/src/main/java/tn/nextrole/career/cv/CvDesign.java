package tn.nextrole.career.cv;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The look of the CV (lot CV-2): one of 12 templates and its options. Every option has a safe
 * default, taken from the template; an unknown value falls back to it. The accent colour is always
 * dark enough to read on white and to carry white text (5:1 at least, above WCAG AA 4.5:1, so it
 * stays readable on the light tints of the templates). The same rules run in the web
 * ({@code cv-design.ts}), so the preview shows what is saved.
 */
public final class CvDesign {

    /** A template: its name, whether recruiting software (ATS) reads it well, and its defaults. */
    public record Template(String id, boolean ats, String color, String font, int columns, boolean icons) {
    }

    public static final List<Template> TEMPLATES = List.of(
            new Template("modern", true, "#2f7053", "sans", 1, false),
            new Template("minimal", true, "#374151", "sans", 1, false),
            new Template("corporate", true, "#1f4e79", "arial", 1, false),
            new Template("executive", true, "#111111", "georgia", 1, false),
            new Template("creative", false, "#5b3a8c", "sans", 2, true),
            new Template("technical", false, "#0f5e66", "sans", 2, false),
            new Template("academic", true, "#8b1e3f", "times", 1, false),
            new Template("ats", true, "#111111", "arial", 1, false),
            new Template("hospitality", false, "#a3460f", "trebuchet", 2, true),
            new Template("sales", true, "#1d4ed8", "arial", 1, false),
            new Template("international", true, "#1f4e79", "sans", 1, false),
            new Template("european", false, "#1f4e79", "arial", 1, false));

    /** The three templates before lot CV-2, still read: each becomes the template closest to it. */
    static final Map<String, String> OLD_NAMES = Map.of("original", "modern", "classique", "executive", "compact", "technical");

    /** Colours checked against white (5:1 at least); a custom colour is darkened until it is. */
    public static final List<String> PALETTE = List.of(
            "#2f7053", "#1f4e79", "#1d4ed8", "#0f5e66", "#8b1e3f", "#5b3a8c", "#a3460f", "#7a4a1f", "#374151", "#111111");

    /** Fonts already on the computer (no download), each with system fallbacks in the web. */
    public static final List<String> FONTS = List.of("sans", "arial", "verdana", "trebuchet", "georgia", "times");
    static final List<String> SIZES = List.of("s", "m", "l");
    static final List<String> MARGINS = List.of("narrow", "normal", "wide");
    static final List<String> SPACINGS = List.of("tight", "normal", "airy");

    /** The least contrast of the accent colour against white. */
    static final double MIN_CONTRAST = 5.0;

    private static final Pattern HEX = Pattern.compile("#[0-9a-f]{6}");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private CvDesign() {
    }

    static Template template(String id) {
        return TEMPLATES.stream().filter(t -> t.id().equals(id)).findFirst().orElse(TEMPLATES.getFirst());
    }

    /** The design with every option known and valid. */
    public static ObjectNode clean(JsonNode in) {
        JsonNode d = in != null && in.isObject() ? in : JSON.createObjectNode();
        String asked = d.path("template").asString("");
        String id = OLD_NAMES.getOrDefault(asked, asked);
        Template t = template(id);
        String fallbackColor = "compact".equals(asked) ? "#2f7053" : t.color();
        ObjectNode out = JSON.createObjectNode();
        out.put("template", t.id());
        out.put("pages", d.path("pages").asInt(1) == 2 ? 2 : 1);
        out.put("color", color(d.path("color").asString(""), fallbackColor));
        out.put("font", oneOf(d.path("font").asString(""), FONTS, t.font()));
        out.put("size", oneOf(d.path("size").asString(""), SIZES, "m"));
        out.put("margins", oneOf(d.path("margins").asString(""), MARGINS, "normal"));
        out.put("spacing", oneOf(d.path("spacing").asString(""), SPACINGS, "normal"));
        int columns = d.path("columns").asInt(t.columns());
        boolean plain = "ats".equals(t.id());
        // The ATS template stays one column, without icons or photo: that is what makes it ATS.
        out.put("columns", plain ? 1 : columns == 2 ? 2 : 1);
        out.put("icons", !plain && bool(d.get("icons"), t.icons()));
        out.put("photo", !plain && bool(d.get("photo"), false));
        return out;
    }

    /** {@code value} when it is a #rrggbb colour, darkened until it reads on white; else the fallback. */
    static String color(String value, String fallback) {
        String v = value.strip().toLowerCase(Locale.ROOT);
        return HEX.matcher(v).matches() ? readable(v) : fallback;
    }

    /** The colour, darkened by steps of 10 % until its contrast with white is {@link #MIN_CONTRAST}. */
    static String readable(String hex) {
        int r = Integer.parseInt(hex.substring(1, 3), 16);
        int g = Integer.parseInt(hex.substring(3, 5), 16);
        int b = Integer.parseInt(hex.substring(5, 7), 16);
        for (int i = 0; i < 40 && contrastWithWhite(r, g, b) < MIN_CONTRAST; i++) {
            r = (int) Math.round(r * 0.9);
            g = (int) Math.round(g * 0.9);
            b = (int) Math.round(b * 0.9);
        }
        return String.format(Locale.ROOT, "#%02x%02x%02x", r, g, b);
    }

    /** WCAG 2 contrast ratio between the colour and white. */
    static double contrastWithWhite(int r, int g, int b) {
        double l = 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b);
        return 1.05 / (l + 0.05);
    }

    private static double channel(int c) {
        double v = c / 255.0;
        return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    private static String oneOf(String value, List<String> allowed, String fallback) {
        return allowed.contains(value) ? value : fallback;
    }

    private static boolean bool(JsonNode node, boolean fallback) {
        return node != null && node.isBoolean() ? node.asBoolean() : fallback;
    }
}
