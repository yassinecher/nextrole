package tn.nextrole.career.pdf;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDBorderStyleDictionary;

/**
 * An A4 document written line by line, for the CV and the letter that leave with an application: fonts, line breaking,
 * drawing. Everything is real text, so recruiting software reads it as a person does. Sizes are in points, {@code down} goes
 * from the top of a line. No network, no file.
 */
final class Sheet implements AutoCloseable {

    static final float WIDTH = PDRectangle.A4.getWidth();
    static final float HEIGHT = PDRectangle.A4.getHeight();

    enum Style { REGULAR, BOLD, ITALIC }

    enum Align { LEFT, CENTER, RIGHT }

    sealed interface Op permits Words, Box {
    }

    /** Words in one style on one line; link: the address they open, or null. */
    record Words(float x, float down, String text, Style style, float size, Color color, String link) implements Op {
    }

    record Box(float x, float down, float width, float height, Color color) implements Op {
    }

    /** gap: the room above it, forgotten at the top of a page. */
    record Line(float gap, float height, List<Op> ops) {

        Line gap(float above) {
            return new Line(above, height, ops);
        }
    }

    private record Bit(String text, Style style) {
    }

    private static final char NBSP = ' ';
    private static final String FALLBACK = "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf";
    /** Characters no font here draws, and what a reader understands in their place. */
    private static final Map<Character, String> CLOSE = Map.of('→', "->", '←', "<-", '✓', "-", '✔', "-", '●', "•",
            '◦', "•", '▪', "•", '−', "-", '‐', "-", '‑', "-");

    private final PDDocument document = new PDDocument();
    private final Map<Style, PDFont> fonts;
    private final Map<Character, Boolean> plain = new HashMap<>();
    private PDFont fallback;

    /** serif: Times, else Helvetica; both are known by every reader and every recruiting software. */
    Sheet(boolean serif) {
        fonts = serif
                ? Map.of(Style.REGULAR, new PDType1Font(FontName.TIMES_ROMAN), Style.BOLD, new PDType1Font(FontName.TIMES_BOLD),
                        Style.ITALIC, new PDType1Font(FontName.TIMES_ITALIC))
                : Map.of(Style.REGULAR, new PDType1Font(FontName.HELVETICA), Style.BOLD, new PDType1Font(FontName.HELVETICA_BOLD),
                        Style.ITALIC, new PDType1Font(FontName.HELVETICA_OBLIQUE));
    }

    // ---------------------------------------------------------------- measuring and breaking

    /** The text with the characters a font can draw; what nobody could read is left out. */
    String drawable(String text) {
        StringBuilder b = new StringBuilder();
        for (char c : (text == null ? "" : text).toCharArray()) {
            if (c == '\n' || c == '\t' || c == ' ') {
                b.append(' ');
            } else if (c == NBSP || c == ' ' || c == ' ') {
                b.append(NBSP);
            } else if (c >= ' ' && (isPlain(c) || inFallback(c))) {
                b.append(c);
            } else {
                b.append(CLOSE.getOrDefault(c, ""));
            }
        }
        return b.toString();
    }

    private boolean isPlain(char c) {
        return plain.computeIfAbsent(c, x -> encodes(fonts.get(Style.REGULAR), x));
    }

    private boolean inFallback(char c) {
        return !Character.isSurrogate(c) && encodes(fallback(), c);
    }

    private static boolean encodes(PDFont font, char c) {
        try {
            return font.getStringWidth(String.valueOf(c)) >= 0;
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            return false;
        }
    }

    private PDFont fallback() {
        if (fallback == null) {
            try (InputStream in = Sheet.class.getResourceAsStream(FALLBACK)) {
                fallback = PDType0Font.load(document, in);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return fallback;
    }

    float width(String text, Style style, float size) {
        float total = 0;
        for (Part p : parts(text.replace(NBSP, ' '), style)) {
            try {
                total += p.font().getStringWidth(p.text()) / 1000 * size;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return total;
    }

    private record Part(String text, PDFont font) {
    }

    /** A text cut where the font must change for a character the usual one does not have. */
    private List<Part> parts(String text, Style style) {
        List<Part> out = new ArrayList<>();
        StringBuilder run = new StringBuilder();
        boolean usual = true;
        for (char c : text.toCharArray()) {
            boolean ok = isPlain(c);
            if (ok != usual && !run.isEmpty()) {
                out.add(new Part(run.toString(), usual ? fonts.get(style) : fallback()));
                run.setLength(0);
            }
            usual = ok;
            run.append(c);
        }
        if (!run.isEmpty()) {
            out.add(new Part(run.toString(), usual ? fonts.get(style) : fallback()));
        }
        return out;
    }

    /**
     * A text with its {@code **bold**} parts on as many lines as it needs.
     *
     * @param leading the height of a line, as a share of the size
     * @param hang    how far the lines after the first one start
     */
    List<Line> paragraph(String rich, float x, float width, float size, float leading, Style base, Color color, Align align, float hang) {
        List<List<Bit>> words = words(drawable(rich), base);
        List<Line> lines = new ArrayList<>();
        List<List<Bit>> line = new ArrayList<>();
        float used = 0;
        float space = width(" ", base, size);
        float height = size * leading;
        for (List<Bit> given : words) {
            for (List<Bit> word : fit(given, width, size)) {
                float w = measure(word, size);
                float room = width - (lines.isEmpty() ? 0 : hang);
                if (!line.isEmpty() && used + space + w > room) {
                    lines.add(line(line, x + (lines.isEmpty() ? 0 : hang), room, used, size, height, color, align));
                    line = new ArrayList<>();
                    used = 0;
                }
                used += (line.isEmpty() ? 0 : space) + w;
                line.add(word);
            }
        }
        if (!line.isEmpty()) {
            lines.add(line(line, x + (lines.isEmpty() ? 0 : hang), width - (lines.isEmpty() ? 0 : hang), used, size, height, color, align));
        }
        return lines;
    }

    private Line line(List<List<Bit>> words, float x, float room, float used, float size, float height, Color color, Align align) {
        float at = x + switch (align) {
            case LEFT -> 0;
            case CENTER -> (room - used) / 2;
            case RIGHT -> room - used;
        };
        // Neighbours of one style are one text: a reader that copies the line gets its spaces
        List<Op> ops = new ArrayList<>();
        StringBuilder run = new StringBuilder();
        Style style = null;
        float start = at;
        float down = baseline(size, height);
        for (int i = 0; i < words.size(); i++) {
            for (int b = 0; b < words.get(i).size(); b++) {
                Bit bit = words.get(i).get(b);
                String text = (i > 0 && b == 0 ? " " : "") + bit.text();
                if (style != null && bit.style() != style) {
                    ops.add(new Words(start, down, run.toString(), style, size, color, null));
                    start += width(run.toString(), style, size);
                    run.setLength(0);
                }
                style = bit.style();
                run.append(text);
            }
        }
        if (style != null) {
            ops.add(new Words(start, down, run.toString(), style, size, color, null));
        }
        return new Line(0, height, ops);
    }

    /** Where the letters stand in a line of this height. */
    static float baseline(float size, float height) {
        return (height - size) / 2 + size * 0.79f;
    }

    private float measure(List<Bit> word, float size) {
        float w = 0;
        for (Bit b : word) {
            w += width(b.text(), b.style(), size);
        }
        return w;
    }

    /** A word longer than the line (a web address) is cut; any other one stays whole. */
    private List<List<Bit>> fit(List<Bit> word, float width, float size) {
        if (measure(word, size) <= width) {
            return List.of(word);
        }
        List<List<Bit>> out = new ArrayList<>();
        for (Bit b : word) {
            StringBuilder piece = new StringBuilder();
            for (char c : b.text().toCharArray()) {
                if (!piece.isEmpty() && width(piece.toString() + c, b.style(), size) > width) {
                    out.add(List.of(new Bit(piece.toString(), b.style())));
                    piece.setLength(0);
                }
                piece.append(c);
            }
            if (!piece.isEmpty()) {
                out.add(List.of(new Bit(piece.toString(), b.style())));
            }
        }
        return out;
    }

    /** The words of a text, each with its styles (« **Java**, » is one word in two styles). */
    private static List<List<Bit>> words(String rich, Style base) {
        List<List<Bit>> out = new ArrayList<>();
        List<Bit> word = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        boolean bold = false;
        for (int i = 0; i <= rich.length(); i++) {
            boolean end = i == rich.length();
            boolean mark = !end && rich.startsWith("**", i);
            char c = end ? ' ' : rich.charAt(i);
            if (end || mark || c == ' ') {
                if (!text.isEmpty()) {
                    word.add(new Bit(text.toString(), bold ? Style.BOLD : base));
                    text.setLength(0);
                }
                if (mark) {
                    bold = !bold;
                    i++;
                } else if (!word.isEmpty()) {
                    out.add(word);
                    word = new ArrayList<>();
                }
            } else {
                text.append(c);
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- drawing

    /** Each page is its lines, from {@code top} down. */
    byte[] write(List<List<Line>> pages, float top, String title, String author, String language) {
        try {
            for (List<Line> lines : pages) {
                PDPage page = new PDPage(PDRectangle.A4);
                document.addPage(page);
                try (PDPageContentStream out = new PDPageContentStream(document, page)) {
                    float y = HEIGHT - top;
                    for (int i = 0; i < lines.size(); i++) {
                        Line l = lines.get(i);
                        y -= i == 0 ? 0 : l.gap();
                        for (Op op : l.ops()) {
                            if (op instanceof Box b) {
                                out.setNonStrokingColor(b.color());
                                out.addRect(b.x(), y - b.down() - b.height(), b.width(), b.height());
                                out.fill();
                            }
                        }
                        for (Op op : l.ops()) {
                            if (op instanceof Words w) {
                                words(out, page, w, y);
                            }
                        }
                        y -= l.height();
                    }
                }
            }
            document.getDocumentInformation().setTitle(title);
            document.getDocumentInformation().setAuthor(author);
            document.getDocumentCatalog().setLanguage(language);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            document.save(bytes);
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void words(PDPageContentStream out, PDPage page, Words w, float top) throws IOException {
        float x = w.x();
        float y = top - w.down();
        out.setNonStrokingColor(w.color());
        for (Part p : parts(w.text().replace(NBSP, ' '), w.style())) {
            out.beginText();
            out.setFont(p.font(), w.size());
            out.newLineAtOffset(x, y);
            out.showText(p.text());
            out.endText();
            x += p.font().getStringWidth(p.text()) / 1000 * w.size();
        }
        if (w.link() != null) {
            PDAnnotationLink link = new PDAnnotationLink();
            link.setRectangle(new PDRectangle(w.x(), y - w.size() * 0.25f, x - w.x(), w.size() * 1.2f));
            PDBorderStyleDictionary none = new PDBorderStyleDictionary();
            none.setWidth(0);
            link.setBorderStyle(none);
            PDActionURI open = new PDActionURI();
            open.setURI(w.link());
            link.setAction(open);
            page.getAnnotations().add(link);
        }
    }

    /** The colour mixed with white: 0.07 keeps 7 % of it. */
    static Color tint(Color c, float share) {
        return new Color(mix(c.getRed(), share), mix(c.getGreen(), share), mix(c.getBlue(), share));
    }

    private static int mix(int channel, float share) {
        return Math.round(channel * share + 255 * (1 - share));
    }

    @Override
    public void close() {
        try {
            document.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
