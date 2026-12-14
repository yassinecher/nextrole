package tn.nextrole.career.pdf;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tn.nextrole.career.cv.CvDesign;
import tn.nextrole.career.cv.CvTree;
import tn.nextrole.career.pdf.Sheet.Align;
import tn.nextrole.career.pdf.Sheet.Box;
import tn.nextrole.career.pdf.Sheet.Line;
import tn.nextrole.career.pdf.Sheet.Op;
import tn.nextrole.career.pdf.Sheet.Style;
import tn.nextrole.career.pdf.Sheet.Words;
import tools.jackson.databind.JsonNode;

/**
 * The CV of an application as a PDF, made on the server so that it can leave without the person's browser. It keeps the look
 * they chose for their CV (template, colour, font, size, margins, spacing) in one column of real text, the layout recruiting
 * software reads best: no photo, no icon. The measures are those of the web's sheet (cv-sheet.ts), in points.
 */
public final class CvPdf {

    /** @param pages how many pages it takes */
    public record Made(byte[] bytes, int pages) {
    }

    /** Lines that stay together on a page. */
    private record Block(float gap, List<Line> lines) {

        float height() {
            float h = 0;
            for (int i = 0; i < lines.size(); i++) {
                h += (i == 0 ? 0 : lines.get(i).gap()) + lines.get(i).height();
            }
            return h;
        }
    }

    /** Below 9 points nobody reads: a CV that does not fit then takes a second page. */
    private static final float[] SCALES = {1f, .97f, .94f, .91f, .88f, .85f, .82f};
    private static final Color INK = new Color(0x1b, 0x24, 0x20);
    private static final Color MUTED = new Color(0x48, 0x54, 0x4e);
    private static final float PX = 0.75f;
    private static final Set<String> LOWER_NAMES = Set.of("npm", "pnpm", "yarn", "git", "kubectl", "webpack", "vite", "macos", "ios", "ipad",
            "iphone", "ebay", "jquery", "bash", "zsh");

    private final Sheet sheet;
    private final JsonNode cv;
    private final String lang;
    private final String template;
    private final Color accent;
    private final float size;
    private final float spacing;
    private final float left;
    private final float top;
    private final float width;

    private CvPdf(Sheet sheet, JsonNode cv, String lang, JsonNode design, float scale) {
        this.sheet = sheet;
        this.cv = cv;
        this.lang = lang;
        this.template = design.path("template").asString("modern");
        this.accent = Color.decode(design.path("color").asString("#2f7053"));
        this.size = scale * switch (design.path("size").asString("m")) {
            case "s" -> 10.5f;
            case "l" -> 11.5f;
            default -> 11f;
        };
        this.spacing = PX * scale * switch (design.path("spacing").asString("normal")) {
            case "tight" -> .7f;
            case "airy" -> 1.35f;
            default -> 1f;
        };
        String margins = design.path("margins").asString("normal");
        this.left = PX * ("narrow".equals(margins) ? 40 : "wide".equals(margins) ? 72 : 54);
        this.top = PX * ("narrow".equals(margins) ? 34 : "wide".equals(margins) ? 60 : 46);
        this.width = Sheet.WIDTH - 2 * left;
    }

    /** The CV in {@code lang}, on as many pages as its design says when it can fit there. */
    public static Made of(JsonNode cv, String lang) {
        JsonNode design = CvDesign.clean(cv.path("design"));
        int wanted = design.path("pages").asInt(1);
        Made last = null;
        for (float scale : SCALES) {
            last = draw(cv, lang, design, scale);
            if (last.pages() <= wanted) {
                return last;
            }
        }
        // Too long for one page even in small: two pages at a comfortable size
        for (float scale : SCALES) {
            Made two = draw(cv, lang, design, scale);
            if (two.pages() <= 2) {
                return two;
            }
        }
        return last;
    }

    private static Made draw(JsonNode cv, String lang, JsonNode design, float scale) {
        String font = design.path("font").asString("sans");
        try (Sheet sheet = new Sheet("georgia".equals(font) || "times".equals(font))) {
            CvPdf pdf = new CvPdf(sheet, cv, lang, design, scale);
            List<List<Line>> pages = pdf.pages();
            String name = pdf.text(cv.path("header").get("name"));
            return new Made(sheet.write(pages, pdf.top, ("CV " + name).strip(), name, "en".equals(lang) ? "en" : "fr"), pages.size());
        }
    }

    // ---------------------------------------------------------------- pages

    private List<List<Line>> pages() {
        float room = Sheet.HEIGHT - 2 * top;
        List<List<Line>> pages = new ArrayList<>();
        List<Line> page = new ArrayList<>(header());
        float used = height(page);
        for (Block b : blocks()) {
            if (!page.isEmpty() && used + b.gap() + b.height() > room) {
                if (b.height() > room) {
                    // An entry longer than a page: cut between its lines
                    for (Line l : b.lines()) {
                        if (used + l.gap() + l.height() > room) {
                            pages.add(page);
                            page = new ArrayList<>(running(pages.size()));
                            used = height(page);
                        }
                        page.add(l);
                        used += l.gap() + l.height();
                    }
                    continue;
                }
                pages.add(page);
                page = new ArrayList<>(running(pages.size()));
                used = height(page);
            }
            List<Line> lines = new ArrayList<>(b.lines());
            lines.set(0, lines.getFirst().gap(page.isEmpty() ? 0 : b.gap()));
            page.addAll(lines);
            used += b.gap() + b.height();
        }
        pages.add(page);
        return pages;
    }

    private static float height(List<Line> lines) {
        return new Block(0, lines).height();
    }

    /** The name on the pages after the first one. */
    private List<Line> running(int page) {
        String name = text(cv.path("header").get("name"));
        if (name.isEmpty()) {
            return List.of();
        }
        Line l = sheet.paragraph(name, left, width, size * .85f, 1.4f, Style.REGULAR, MUTED, Align.LEFT, 0).getFirst();
        List<Op> ops = new ArrayList<>(l.ops());
        String number = String.valueOf(page + 1);
        ops.add(new Words(left + width - sheet.width(number, Style.REGULAR, size * .85f), Sheet.baseline(size * .85f, l.height()), number,
                Style.REGULAR, size * .85f, MUTED, null));
        ops.add(new Box(left, l.height() + 2, width, .7f, Sheet.tint(accent, .45f)));
        return List.of(new Line(0, l.height() + 2, ops));
    }

    private List<Line> header() {
        JsonNode h = cv.path("header");
        boolean centered = "executive".equals(template) || "academic".equals(template);
        boolean band = "creative".equals(template);
        boolean side = "european".equals(template);
        Align align = centered ? Align.CENTER : Align.LEFT;
        float x = side ? left + 10 : left;
        float w = side ? width - 10 : width;
        Color ink = band ? Color.WHITE : INK;
        List<Line> out = new ArrayList<>(sheet.paragraph(text(h.get("name")), x, w, size * 2.05f, 1.1f, Style.BOLD, ink, align, 0));
        String title = capital(h.get("title"));
        if (!title.isEmpty()) {
            boolean plain = centered || "ats".equals(template);
            Color color = band ? Color.WHITE : plain ? INK : "minimal".equals(template) ? MUTED : accent;
            Style style = "executive".equals(template) ? Style.ITALIC : "academic".equals(template) ? Style.REGULAR : Style.BOLD;
            List<Line> lines = sheet.paragraph(title, x, w, size * 1.12f, 1.3f, style, color, align, 0);
            lines.set(0, lines.getFirst().gap(3));
            out.addAll(lines);
        }
        List<Line> contact = contact(h, x, w, align, band ? Color.WHITE : MUTED);
        if (!contact.isEmpty()) {
            contact.set(0, contact.getFirst().gap(5));
            out.addAll(contact);
        }
        if (band) {
            // The colour goes to the edges of the page
            float all = height(out);
            List<Op> ops = new ArrayList<>(List.of(new Box(0, -top, Sheet.WIDTH, all + top + 14, accent)));
            ops.addAll(out.getFirst().ops());
            out.set(0, new Line(0, out.getFirst().height(), ops));
            out.add(new Line(0, 14 + 4 * spacing, List.of()));
        } else if ("corporate".equals(template) || "technical".equals(template)) {
            out.add(new Line(0, 8 * spacing + 3, List.of(new Box(left, 8 * spacing, width, 2.2f, accent))));
        } else if (side) {
            float all = height(out);
            List<Op> ops = new ArrayList<>(List.of(new Box(left, 0, 3.7f, all, accent)));
            ops.addAll(out.getFirst().ops());
            out.set(0, new Line(0, out.getFirst().height(), ops));
        }
        return out;
    }

    /** Place, e-mail, phone, links: whole pieces, several lines when they need it; addresses open. */
    private List<Line> contact(JsonNode h, float x, float w, Align align, Color color) {
        record Piece(String text, String link) {
        }
        List<Piece> pieces = new ArrayList<>();
        for (String f : List.of("location", "email", "phone")) {
            String v = text(h.get(f));
            if (!v.isEmpty()) {
                pieces.add(new Piece(v, "email".equals(f) ? "mailto:" + v.strip() : null));
            }
        }
        for (JsonNode l : h.path("links")) {
            String url = l.path("url").asString("");
            String label = text(l.get("label"));
            if (!url.isEmpty()) {
                // The address itself: on paper, « GitHub » alone would lead nowhere
                String shown = url.replaceAll("^https?://(?:www\\.)?", "").replaceAll("/+$", "");
                pieces.add(new Piece(shown.length() <= 45 || label.isEmpty() ? shown : label, url));
            }
        }
        float s = size * .9f;
        float lineHeight = s * 1.4f;
        String between = "  |  ";
        float gap = sheet.width(between, Style.REGULAR, s);
        List<Line> out = new ArrayList<>();
        List<Piece> row = new ArrayList<>();
        float used = 0;
        for (int i = 0; i <= pieces.size(); i++) {
            Piece p = i < pieces.size() ? pieces.get(i) : null;
            String shown = p == null ? "" : sheet.drawable(p.text());
            float pw = p == null ? 0 : sheet.width(shown, Style.REGULAR, s);
            if (!row.isEmpty() && (p == null || used + gap + pw > w)) {
                float at = x + (align == Align.CENTER ? (w - used) / 2 : 0);
                List<Op> ops = new ArrayList<>();
                for (int k = 0; k < row.size(); k++) {
                    if (k > 0) {
                        ops.add(new Words(at, Sheet.baseline(s, lineHeight), between, Style.REGULAR, s, color, null));
                        at += gap;
                    }
                    ops.add(new Words(at, Sheet.baseline(s, lineHeight), row.get(k).text(), Style.REGULAR, s, color, row.get(k).link()));
                    at += sheet.width(row.get(k).text(), Style.REGULAR, s);
                }
                out.add(new Line(1.5f, lineHeight, ops));
                row = new ArrayList<>();
                used = 0;
            }
            if (p != null && !shown.isBlank()) {
                used += (row.isEmpty() ? 0 : gap) + pw;
                row.add(new Piece(shown, p.link()));
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- the content

    private List<Block> blocks() {
        List<Block> out = new ArrayList<>();
        float section = ("minimal".equals(template) ? 20 : 16) * spacing + 1.5f;
        String summary = sentences(text(cv.get("summary")));
        if (!summary.isEmpty()) {
            out.add(new Block(section, body(summary, left, width)));
        }
        for (JsonNode s : cv.path("sections")) {
            List<JsonNode> items = hidden(s) ? List.of() : s.path("items").valueStream().filter(i -> !hidden(i) && hasContent(i)).toList();
            String type = s.path("type").asString("");
            boolean entry = Set.of("jobs", "projects", "education").contains(type);
            for (int n = 0; n < items.size(); n++) {
                List<Line> lines = new ArrayList<>();
                if (n == 0) {
                    lines.addAll(heading(capital(s.get("title"))));
                }
                List<Line> content = entry ? entry(items.get(n), type) : simple(items.get(n), type);
                if (content.isEmpty()) {
                    continue;
                }
                if (!lines.isEmpty()) {
                    content.set(0, content.getFirst().gap(6 * spacing + 1.5f));
                }
                lines.addAll(content);
                out.add(new Block(n == 0 ? section : (entry ? 9 : 3) * spacing, lines));
            }
        }
        String note = text(cv.get("footnote"));
        if (!note.isEmpty()) {
            out.add(new Block(section, new ArrayList<>(sheet.paragraph(note, left, width, size * .85f, 1.4f, Style.REGULAR, MUTED, Align.LEFT, 0))));
        }
        return out;
    }

    /** The title of a section, drawn as the template does. */
    private List<Line> heading(String title) {
        if (title.isEmpty()) {
            return List.of();
        }
        float s = size * ("minimal".equals(template) ? 1.14f : "hospitality".equals(template) ? 1f : 1.1f);
        float h = s * 1.25f;
        boolean inkTitle = Set.of("minimal", "executive", "ats").contains(template);
        Color color = inkTitle ? INK : accent;
        float w = sheet.width(sheet.drawable(title), Style.BOLD, s);
        return switch (template) {
            case "corporate" -> List.of(new Line(0, h + 5, List.of(new Box(left, 0, width, h + 5, Sheet.tint(accent, .07f)),
                    new Box(left, 0, 2.2f, h + 5, accent), words(title, left + 9, 2.5f, s, h, color))));
            case "hospitality" -> List.of(new Line(0, h + 4, List.of(new Box(left, 0, w + 18, h + 4, accent),
                    words(title, left + 9, 2, s, h, Color.WHITE))));
            case "sales" -> List.of(new Line(0, h, List.of(new Box(left, 1, 3, h - 2, accent), words(title, left + 9, 0, s, h, color))));
            case "creative" -> List.of(new Line(0, h + 5, List.of(words(title, left, 0, s, h, color), new Box(left, h + 1.5f, 24, 2.2f, accent))));
            case "international" -> List.of(rule(new ArrayList<>(List.of(new Box(left, h / 2 - 3, 6, 6, accent), words(title, left + 11, 0, s, h, color))), h,
                    Sheet.tint(accent, .45f), .7f));
            case "minimal" -> List.of(new Line(0, h, List.of(words(title, left, 0, s, h, color))));
            default -> List.of(rule(new ArrayList<>(List.of(words(title, left, 0, s, h, color))), h,
                    "executive".equals(template) ? accent : Set.of("ats", "academic").contains(template) ? INK : Sheet.tint(accent, .45f),
                    "executive".equals(template) ? 1.1f : .7f));
        };
    }

    private Line rule(List<Op> ops, float h, Color color, float thick) {
        ops.add(new Box(left, h + 2.2f, width, thick, color));
        return new Line(0, h + 2.2f + thick, ops);
    }

    private Words words(String title, float x, float down, float s, float h, Color color) {
        return new Words(x, down + Sheet.baseline(s, h), sheet.drawable(title), Style.BOLD, s, color, null);
    }

    /** A job, a project or a diploma: its name and its dates, where, what was done, with what. */
    private List<Line> entry(JsonNode i, String type) {
        List<Line> out = new ArrayList<>();
        boolean school = "education".equals(type);
        String name = school ? first(capital(i.get("degree")), capital(i.get("title"))) : first(capital(i.get("title")), capital(i.get("name")));
        String date = text(i.get("date"));
        float ds = size * .88f;
        float dateWidth = date.isEmpty() ? 0 : sheet.width(sheet.drawable(date), Style.REGULAR, ds) + 10;
        if (!name.isEmpty() || !date.isEmpty()) {
            List<Line> title = new ArrayList<>(sheet.paragraph(name.isEmpty() ? " " : name.replace("**", ""), left, width - dateWidth, size * 1.02f, 1.36f,
                    Style.BOLD, INK, Align.LEFT, 0));
            if (title.isEmpty()) {
                title.add(new Line(0, size * 1.36f, List.of()));
            }
            if (!date.isEmpty()) {
                Line firstLine = title.getFirst();
                List<Op> ops = new ArrayList<>(firstLine.ops());
                ops.add(new Words(left + width - dateWidth + 10, Sheet.baseline(size * 1.02f, firstLine.height()), sheet.drawable(date), Style.REGULAR, ds,
                        MUTED, null));
                title.set(0, new Line(0, firstLine.height(), ops));
            }
            out.addAll(title);
        }
        String where = school ? first(join(text(i.get("school")), text(i.get("place"))), text(i.get("where"))) : text(i.get("where"));
        if (!where.isEmpty()) {
            out.addAll(sheet.paragraph(where, left, width, size * .94f, 1.36f, "ats".equals(template) ? Style.REGULAR : Style.ITALIC, MUTED, Align.LEFT, 0));
        }
        String text = sentences(text(i.get("text")));
        if (!text.isEmpty()) {
            List<Line> lines = body(text, left, width);
            lines.set(0, lines.getFirst().gap(1.5f));
            out.addAll(lines);
        }
        boolean firstBullet = true;
        for (JsonNode b : i.path("bullets")) {
            String t = sentences(text(b.get("text")));
            if (hidden(b) || t.isEmpty()) {
                continue;
            }
            List<Line> lines = bullet(t);
            lines.set(0, lines.getFirst().gap((firstBullet ? 4 : 2) * spacing));
            firstBullet = false;
            out.addAll(lines);
        }
        String terms = terms(i);
        if (!terms.isEmpty()) {
            List<Line> lines = sheet.paragraph(terms, left, width, size * .9f, 1.38f, Style.REGULAR, MUTED, Align.LEFT, 0);
            lines.set(0, lines.getFirst().gap(2.2f));
            out.addAll(lines);
        }
        return out;
    }

    /** One line of a list: a family of skills, a language, an interest. */
    private List<Line> simple(JsonNode i, String type) {
        if ("skills".equals(type)) {
            String label = capital(i.get("label"));
            String terms = terms(i);
            return body((label.isEmpty() ? "" : "**" + label + " :** ") + terms, left, width);
        }
        String text = sentences(text(i.get("text")));
        if (text.isEmpty()) {
            return new ArrayList<>();
        }
        return "bullets".equals(type) ? bullet(text) : body(text, left, width);
    }

    private List<Line> body(String rich, float x, float w) {
        return new ArrayList<>(sheet.paragraph(rich, x, w, size, 1.38f, Style.REGULAR, INK, Align.LEFT, 0));
    }

    private List<Line> bullet(String rich) {
        float indent = size * 1.05f;
        List<Line> lines = body(rich, left + indent, width - indent);
        Line l = lines.getFirst();
        List<Op> ops = new ArrayList<>(l.ops());
        ops.addFirst(new Words(left + size * .3f, Sheet.baseline(size, l.height()), "•", Style.REGULAR, size, "ats".equals(template) ? INK : accent, null));
        lines.set(0, new Line(l.gap(), l.height(), ops));
        return lines;
    }

    // ---------------------------------------------------------------- texts

    private boolean hidden(JsonNode node) {
        return cv.path("hidden").path(node.path("id").asString("")).asBoolean(false);
    }

    private boolean hasContent(JsonNode i) {
        return List.of("title", "name", "degree", "label", "text", "where", "school").stream().anyMatch(f -> !text(i.get(f)).isEmpty())
                || !i.path("terms").isEmpty() || !i.path("bullets").isEmpty();
    }

    private String terms(JsonNode i) {
        return i.path("terms").valueStream().map(this::text).filter(t -> !t.isEmpty()).collect(Collectors.joining(", "));
    }

    /** The text in the CV's language, with the French spaces that never break a line (« Outils : »). */
    private String text(JsonNode node) {
        return CvTree.pick(node, lang).strip().replaceAll(" +([%:;!?»])", " $1").replaceAll("« +", "« ")
                .replaceAll("(\\d) (\\d{3})(?!\\d)", "$1 $2");
    }

    private String capital(JsonNode node) {
        return sentences(text(node));
    }

    /** A capital at the start; a name written in lower case on purpose keeps it (« npm », « node.js »). */
    static String sentences(String text) {
        Matcher m = Pattern.compile("^(\\s*(?:\\*\\*)?[\"«(\\s ]*)(\\S+)").matcher(text);
        if (!m.find()) {
            return text;
        }
        String word = m.group(2);
        String bare = word.replaceAll("[^\\p{L}\\p{N}.]", "");
        if (bare.isEmpty() || !bare.equals(bare.toLowerCase(Locale.ROOT)) || !Character.isLowerCase(bare.charAt(0)) || bare.contains(".")
                || LOWER_NAMES.contains(bare)) {
            return text;
        }
        int at = m.start(2) + word.indexOf(bare.charAt(0));
        return text.substring(0, at) + Character.toUpperCase(text.charAt(at)) + text.substring(at + 1);
    }

    private static String first(String a, String b) {
        return a.isEmpty() ? b : a;
    }

    private static String join(String a, String b) {
        return a.isEmpty() ? b : b.isEmpty() ? a : a + ", " + b;
    }
}
