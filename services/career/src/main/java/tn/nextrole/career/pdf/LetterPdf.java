package tn.nextrole.career.pdf;

import java.awt.Color;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import tn.nextrole.career.cv.CvDesign;
import tn.nextrole.career.cv.CvTree;
import tn.nextrole.career.pdf.Sheet.Align;
import tn.nextrole.career.pdf.Sheet.Line;
import tn.nextrole.career.pdf.Sheet.Style;
import tools.jackson.databind.JsonNode;

/** The cover letter of an application as a PDF of one page, with the colour and the font of the person's CV. */
public final class LetterPdf {

    private static final Color INK = new Color(0x1b, 0x24, 0x20);
    private static final Color MUTED = new Color(0x48, 0x54, 0x4e);
    private static final float LEFT = 62;
    private static final float TOP = 56;

    private LetterPdf() {
    }

    /**
     * @param cv     the CV it goes with: the sender's details and the look
     * @param letter the whole letter, from the greeting to the name
     */
    public static byte[] of(JsonNode cv, String lang, String job, String company, String letter, LocalDate day) {
        JsonNode design = CvDesign.clean(cv.path("design"));
        String font = design.path("font").asString("sans");
        byte[] last = null;
        for (float size : new float[] {11f, 10.5f, 10f, 9.5f}) {
            try (Sheet sheet = new Sheet("georgia".equals(font) || "times".equals(font))) {
                List<Line> lines = lines(sheet, cv, lang, Color.decode(design.path("color").asString("#2f7053")), job, company, letter, day, size);
                List<List<Line>> pages = pages(lines);
                JsonNode name = cv.path("header").get("name");
                last = sheet.write(pages, TOP, ("en".equals(lang) ? "Cover letter " : "Lettre de motivation ") + CvTree.pick(name, lang),
                        CvTree.pick(name, lang), "en".equals(lang) ? "en" : "fr");
                if (pages.size() == 1) {
                    return last;
                }
            }
        }
        return last;
    }

    private static List<Line> lines(Sheet sheet, JsonNode cv, String lang, Color accent, String job, String company, String letter, LocalDate day, float size) {
        boolean en = "en".equals(lang);
        float width = Sheet.WIDTH - 2 * LEFT;
        JsonNode h = cv.path("header");
        List<Line> out = new ArrayList<>(sheet.paragraph(CvTree.pick(h.get("name"), lang), LEFT, width, size * 1.45f, 1.25f, Style.BOLD, accent, Align.LEFT, 0));
        List<String> contact = Stream.of("location", "phone", "email").map(f -> CvTree.pick(h.get(f), lang).strip()).filter(v -> !v.isEmpty()).toList();
        add(out, 2, sheet.paragraph(String.join("  |  ", contact), LEFT, width, size * .92f, 1.4f, Style.REGULAR, MUTED, Align.LEFT, 0));
        if (company != null && !company.isBlank()) {
            add(out, 22, sheet.paragraph(company.strip(), LEFT, width, size, 1.4f, Style.BOLD, INK, Align.RIGHT, 0));
            add(out, 0, sheet.paragraph(en ? "Recruitment team" : "Service recrutement", LEFT, width, size, 1.4f, Style.REGULAR, INK, Align.RIGHT, 0));
        }
        String city = CvTree.pick(h.get("location"), lang).split("[,(/]")[0].strip();
        String date = day.format(DateTimeFormatter.ofPattern("d MMMM yyyy", en ? Locale.ENGLISH : Locale.FRENCH));
        add(out, 14, sheet.paragraph(en ? (city.isEmpty() ? "" : city + ", ") + date : (city.isEmpty() ? "Le " : city + ", le ") + date, LEFT, width, size, 1.4f,
                Style.REGULAR, MUTED, Align.RIGHT, 0));
        add(out, 20, sheet.paragraph((en ? "Subject: application for the position of " : "Objet : candidature au poste de ") + job.strip(), LEFT, width, size, 1.4f,
                Style.BOLD, INK, Align.LEFT, 0));
        float gap = 16;
        for (String paragraph : letter.replace("\r\n", "\n").split("\n\\s*\n")) {
            for (String line : paragraph.strip().split("\n")) {
                add(out, gap, sheet.paragraph(line, LEFT, width, size, 1.5f, Style.REGULAR, INK, Align.LEFT, 0));
                gap = 0;
            }
            gap = size * .8f;
        }
        return out;
    }

    private static void add(List<Line> out, float gap, List<Line> lines) {
        for (int i = 0; i < lines.size(); i++) {
            out.add(i == 0 ? lines.get(i).gap(gap) : lines.get(i));
        }
    }

    private static List<List<Line>> pages(List<Line> lines) {
        float room = Sheet.HEIGHT - 2 * TOP;
        List<List<Line>> pages = new ArrayList<>(List.of(new ArrayList<>()));
        float used = 0;
        for (Line l : lines) {
            if (used + l.gap() + l.height() > room && !pages.getLast().isEmpty()) {
                pages.add(new ArrayList<>());
                used = 0;
            }
            pages.getLast().add(l);
            used += l.gap() + l.height();
        }
        return pages;
    }
}
