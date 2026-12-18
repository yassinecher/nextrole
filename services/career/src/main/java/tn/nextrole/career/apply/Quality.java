package tn.nextrole.career.apply;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import tn.nextrole.career.cv.CvTree;
import tn.nextrole.career.pdf.CvPdf;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The score of one application before it leaves (the user, 2026-12-16: « the CV score should be perfect for the job, enhanced
 * until 90 %, the letter too, not too long, not too short »). Measured by the code, never by what the AI says of itself: the CV
 * shows every skill of the job the person has, in bold, under the job's title, the main experience first; the letter has the
 * right length, names the company and the skills, and states nothing the CV does not show. A skill the person does not have
 * never lowers the score: no CV can show it. Pure: tested alone.
 */
public final class Quality {

    /** Raised when the measure changes: the scores of an older one are measured again. */
    public static final int VERSION = 8;

    /** Under this, the application is made again (twice at most) before it waits for the person. */
    public static final int GOOD = 90;

    /** Words of a letter: a recruiter reads it whole between these. */
    static final int LETTER_MIN = 180;
    static final int LETTER_MAX = 320;
    static final int LONG_LINE = 35;
    static final int MAIL_MIN = 50;
    static final int MAIL_MAX = 160;

    /** One thing left to make better, said to the AI and shown to the person. */
    public record Point(String part, String text, String ask) {
    }

    public record Score(int cv, int letter, List<Point> left) {

        boolean good() {
            return cv >= GOOD && letter >= GOOD;
        }

        int total() {
            return cv + letter;
        }

        Talk.Parts parts() {
            return cv < GOOD && letter < GOOD ? Talk.Parts.BOTH : cv < GOOD ? Talk.Parts.CV : Talk.Parts.LETTER;
        }

        /** What the AI is asked, in the person's place: the points it can change. */
        String ask() {
            return String.join(" ", left.stream().map(Point::ask).filter(a -> !a.isBlank()).distinct().toList());
        }

        ObjectNode json(JsonMapper json) {
            ObjectNode o = json.createObjectNode().put("cv", cv).put("letter", letter).put("v", VERSION);
            var a = o.putArray("left");
            left.forEach(p -> a.addObject().put("part", p.part()).put("text", p.text()));
            return o;
        }
    }

    private static final Pattern BOLD = Pattern.compile("\\*\\*([^*]+)\\*\\*");
    private static final Pattern FILLER = Pattern.compile("(?i)\\b(?:passionn[ée]e?s?|(?:profil|personne|jeune|esprit|caract[eè]re|tempérament) dynamique|dynamique et motiv[ée]e?|motiv[ée]e?|rigoureu(?:x|se)|je me permets|n['’]h[ée]sitez pas|"
            + "s[ée]rieu(?:x|se)|polyvalente?|perfectionniste|team player|hard[- ]working|highly motivated|passionate)\\b");
    private static final Pattern LEVEL = Pattern.compile("(?i)\\b(?:je ma[iî]trise|ma[iî]trise (?:de|du|des|d['’])|expert(?:e|ise)? (?:en|in)|"
            + "niveau (?:avancé|expert)|confirmée? en|solides? (?:compétences|connaissances|expérience)|proven (?:experience|track record)|"
            + "proficient in|mastery of|strong (?:experience|expertise|skills))\\b");
    private static final Pattern GREETING = Pattern.compile("(?i)^\\s*(?:madame|monsieur|bonjour|dear|hello|à l['’]attention)");
    private static final Pattern CLOSING = Pattern.compile("(?i)(?:cordialement|salutations|sinc[eè]res|regards|sincerely|bien à vous|respectueusement)");
    private static final Pattern YEAR = Pattern.compile("^(?:19|20)\\d{2}$");
    private static final Pattern TECH = Pattern.compile(".*(?:\\p{Lu}|\\d|/|\\+|#).*");

    private Quality() {
    }

    /**
     * @param cv      the CV that leaves with it (the one made for this job)
     * @param shown   the skills the job asks for that the person shows somewhere (their profile, their code)
     * @param checks  what the letter states that the CV does not show
     */
    public static Score of(JsonNode cv, String lang, String jobTitle, String company, List<String> shown, String letter, String mail, List<String> checks) {
        List<Point> left = new ArrayList<>();
        int cvScore = cv(cv, lang, jobTitle, shown, left);
        int letterScore = letter(letter, mail, company, shown, checks, left);
        return new Score(cvScore, letterScore, List.copyOf(left));
    }

    static int cv(JsonNode cv, String lang, String jobTitle, List<String> shown, List<Point> left) {
        if (cv == null || !cv.isObject()) {
            left.add(new Point("cv", "Le CV joint est votre PDF : il n’est pas fait pour cette offre.", ""));
            return GOOD;
        }
        String text = OfferCv.allText(cv);
        List<String> wanted = shown == null ? List.of() : shown.stream().filter(s -> s != null && !s.isBlank()).distinct().toList();
        int score = 0;
        // 35: every skill of the job the person has is in the CV
        List<String> absent = wanted.stream().filter(s -> !Abbreviations.has(text, s)).toList();
        score += wanted.isEmpty() ? 35 : (int) Math.round(35.0 * (wanted.size() - absent.size()) / wanted.size());
        if (!absent.isEmpty()) {
            left.add(new Point("cv", "Le CV ne montre pas encore : " + String.join(", ", absent.stream().limit(6).toList()) + ".",
                    "Dans le CV, montrez " + String.join(", ", absent.stream().limit(6).toList()) + " dans les lignes de l’expérience ou du projet "
                            + "où vous les avez vraiment utilisés."));
        }
        // 10: in bold, where the recruiter's eye goes
        String bold = bold(cv, lang);
        List<String> plain = wanted.stream().filter(s -> !absent.contains(s) && !Abbreviations.has(bold, s)).toList();
        score += wanted.isEmpty() ? 10 : (int) Math.round(10.0 * (wanted.size() - absent.size() - plain.size()) / Math.max(1, wanted.size()));
        if (!plain.isEmpty() && plain.size() * 2 >= wanted.size()) {
            left.add(new Point("cv", "Peu de compétences demandées en gras.", "Dans le CV, mettez en gras les compétences que l’offre demande."));
        }
        // 10: the job's title on top
        String title = CvTree.pick(cv.path("header").get("title"), lang);
        boolean titled = shares(title, jobTitle);
        score += titled ? 10 : 0;
        if (!titled) {
            left.add(new Point("cv", "Le titre du CV n’est pas celui du poste.", "Donnez au CV le titre du poste, comme l’offre l’écrit."));
        }
        // 10: a short summary that names the job's skills
        String summary = CvTree.pick(cv.get("summary"), lang).replace("**", "");
        long named = wanted.stream().filter(s -> Abbreviations.has(summary, s)).count();
        boolean summed = !summary.isBlank() && words(summary) <= 90 && (wanted.isEmpty() || named >= Math.min(2, wanted.size()));
        score += summed ? 10 : summary.isBlank() ? 0 : 5;
        if (!summed) {
            left.add(new Point("cv", summary.isBlank() ? "Le CV n’a pas de résumé." : "Le résumé ne nomme pas assez les compétences demandées.",
                    "Écrivez un résumé de 3 phrases qui nomme les compétences demandées que vous avez."));
        }
        // 10: the main experience weighs more than any project
        int mainLines = -1;
        int projectLines = 0;
        JsonNode hidden = cv.path("hidden");
        for (JsonNode s : cv.path("sections")) {
            String type = s.path("type").asString("");
            for (JsonNode i : s.path("items")) {
                if (hidden.path(i.path("id").asString("")).asBoolean(false)) {
                    continue;
                }
                int n = (int) i.path("bullets").valueStream().filter(b -> !hidden.path(b.path("id").asString("")).asBoolean(false)).count();
                if ("jobs".equals(type) && mainLines < 0) {
                    mainLines = n;
                } else if ("projects".equals(type)) {
                    projectLines = Math.max(projectLines, n);
                }
            }
        }
        boolean weighs = mainLines < 0 || mainLines >= Math.max(1, Math.min(3, projectLines + 1)) && mainLines >= projectLines;
        score += weighs ? 10 : 0;
        if (!weighs) {
            left.add(new Point("cv", "Un projet a plus de lignes que votre expérience principale.",
                    "Dans le CV, l’expérience principale passe avant les projets et a plus de lignes qu’eux."));
        }
        // 10: each line is read at a glance
        List<String> lines = lines(cv, lang);
        long readable = lines.stream().filter(l -> words(l) <= LONG_LINE).count();
        score += lines.isEmpty() ? 10 : (int) Math.round(10.0 * readable / lines.size());
        if (readable < lines.size()) {
            left.add(new Point("cv", (lines.size() - readable) + " ligne(s) du CV dépassent " + LONG_LINE + " mots.",
                    "Dans le CV, aucune ligne ne dépasse " + LONG_LINE + " mots : coupez les plus longues."));
        }
        // 15: one page, as the PDF prints it (its type shrinks a little before it goes to a second page)
        int pages = pages(cv, lang);
        score += pages <= 1 ? 15 : 0;
        if (pages > 1) {
            left.add(new Point("cv", "Le CV fait " + pages + " pages.", "Raccourcissez le CV pour qu’il tienne sur une page : gardez les lignes qui servent ce poste."));
        }
        return Math.min(100, score);
    }

    static int letter(String letter, String mail, String company, List<String> shown, List<String> checks, List<Point> left) {
        if (letter == null || letter.isBlank()) {
            left.add(new Point("letter", "Pas de lettre.", "Écrivez la lettre."));
            return 0;
        }
        int score = 0;
        int count = words(letter);
        if (count >= LETTER_MIN && count <= LETTER_MAX) {
            score += 25;
        } else {
            score += count >= LETTER_MIN - 40 && count <= LETTER_MAX + 60 ? 12 : 0;
            left.add(new Point("letter", "La lettre fait " + count + " mots : visez " + LETTER_MIN + " à " + LETTER_MAX + ".",
                    count > LETTER_MAX ? "La lettre doit faire au plus " + LETTER_MAX + " mots (elle en fait " + count + ") : gardez les faits les plus forts."
                            : "La lettre doit faire au moins " + LETTER_MIN + " mots (elle en fait " + count + ") : écrivez 4 paragraphes de 3 ou 4 phrases (environ 230 mots), avec un fait de plus de votre parcours."));
        }
        // 10: it is written for this company
        boolean named = company == null || company.isBlank() || Facts.norm(letter).contains(Facts.norm(company).split(" ")[0]);
        score += named ? 10 : 0;
        if (!named) {
            left.add(new Point("letter", "La lettre ne nomme pas l’entreprise.", "Nommez l’entreprise dans la lettre."));
        }
        // 20: the job's skills the person has
        List<String> wanted = shown == null ? List.of() : shown.stream().filter(s -> s != null && !s.isBlank()).distinct().toList();
        long said = wanted.stream().filter(s -> Abbreviations.has(letter, s)).count();
        long need = Math.min(3, wanted.size());
        score += need == 0 ? 20 : (int) Math.round(20.0 * Math.min(said, need) / need);
        if (said < need) {
            left.add(new Point("letter", "La lettre nomme peu de compétences demandées.", "Dans la lettre, nommez " + String.join(", ",
                    wanted.stream().filter(s -> !Abbreviations.has(letter, s)).limit(3).toList()) + " avec le projet où vous les avez utilisés."));
        }
        // 10: three to five paragraphs, a greeting, a closing
        String[] parts = letter.strip().split("\\n\\s*\\n");
        boolean shaped = parts.length >= 4 && parts.length <= 8 && GREETING.matcher(letter).find() && CLOSING.matcher(letter).find();
        score += shaped ? 10 : 5;
        if (!shaped) {
            left.add(new Point("letter", "La lettre n’a pas la forme d’une lettre.", "Écrivez la lettre en 3 ou 4 paragraphes, avec une formule au début et à la fin."));
        }
        // 20: nothing the CV does not show
        List<String> unproven = unproven(checks, company);
        score += Math.max(0, 20 - 7 * unproven.size());
        if (!unproven.isEmpty()) {
            left.add(new Point("letter", "La lettre dit ce que le CV ne montre pas : " + String.join(", ", unproven) + ".",
                    "Retirez de la lettre ce que le CV ne montre pas : " + String.join(", ", unproven) + "."));
        }
        // 10: plain facts: no empty words, no level the work does not show (« Je maîtrise », « expert »)
        var filler = FILLER.matcher(letter);
        var level = LEVEL.matcher(letter);
        boolean empty = filler.find();
        boolean claims = level.find();
        score += empty || claims ? 0 : 10;
        if (empty) {
            left.add(new Point("letter", "La lettre a des mots creux (« " + filler.group() + " »).", "Retirez les mots creux comme « " + filler.group()
                    + " » : dites des faits."));
        }
        if (claims) {
            score -= 10;
            left.add(new Point("letter", "La lettre affirme un niveau (« " + level.group() + " ») au lieu de le montrer.", "Retirez « " + level.group()
                    + " » de la lettre : nommez chaque outil avec le projet où il a servi."));
        }
        // 5: the e-mail is short
        if (mail != null && !mail.isBlank()) {
            int m = words(mail);
            boolean shortMail = m >= MAIL_MIN && m <= MAIL_MAX;
            score += shortMail ? 5 : 0;
            if (!shortMail) {
                left.add(new Point("letter", "L’e-mail fait " + m + " mots : visez " + MAIL_MIN + " à " + MAIL_MAX + ".",
                        "L’e-mail doit faire entre " + MAIL_MIN + " et " + MAIL_MAX + " mots."));
            }
        } else {
            score += 5;
        }
        return Math.min(100, score);
    }

    /** What the letter states that the CV does not, without the company's own name, a date or a plain word: tools, numbers. */
    static List<String> unproven(List<String> checks, String company) {
        String firm = Facts.norm(company == null ? "" : company);
        return (checks == null ? List.<String>of() : checks).stream()
                .map(c -> c.replaceAll("\\s*\\(.*\\)\\s*$", "").strip())
                .filter(c -> !c.isEmpty() && !YEAR.matcher(c).matches() && TECH.matcher(c).matches()
                        && (firm.isEmpty() || !firm.contains(Facts.norm(c))))
                .distinct().limit(6).toList();
    }

    private static int pages(JsonNode cv, String lang) {
        try {
            return CvPdf.of(cv, lang).pages();
        } catch (RuntimeException e) {
            return 1;
        }
    }

    static int words(String text) {
        String t = text == null ? "" : text.strip();
        return t.isEmpty() ? 0 : t.split("\\s+").length;
    }

    private static boolean shares(String a, String b) {
        List<String> mine = Arrays.stream(Facts.norm(a == null ? "" : a).split("[^\\p{L}\\p{N}+#.]+")).filter(w -> w.length() >= 3).toList();
        String theirs = Facts.norm(b == null ? "" : b);
        return !mine.isEmpty() && mine.stream().anyMatch(theirs::contains);
    }

    private static String bold(JsonNode cv, String lang) {
        StringBuilder b = new StringBuilder();
        var m = BOLD.matcher(CvTree.pick(cv.get("summary"), lang) + "\n" + String.join("\n", lines(cv, lang)));
        while (m.find()) {
            b.append(m.group(1)).append('\n');
        }
        // The skills section lists them too: a recruiter's eye stops there
        for (JsonNode s : cv.path("sections")) {
            if ("skills".equals(s.path("type").asString(""))) {
                s.path("items").forEach(i -> i.path("terms").valueStream().limit(8).forEach(t -> b.append(CvTree.pick(t, lang)).append('\n')));
            }
        }
        return b.toString();
    }

    /** The lines the PDF prints: those hidden to fit one page are not read. */
    private static List<String> lines(JsonNode cv, String lang) {
        JsonNode hidden = cv.path("hidden");
        List<String> out = new ArrayList<>();
        for (JsonNode s : cv.path("sections")) {
            if (List.of("jobs", "projects").contains(s.path("type").asString(""))) {
                for (JsonNode i : s.path("items")) {
                    if (!hidden.path(i.path("id").asString("")).asBoolean(false)) {
                        i.path("bullets").valueStream().filter(b -> !hidden.path(b.path("id").asString("")).asBoolean(false))
                                .forEach(b -> out.add(CvTree.pick(b.get("text"), lang)));
                    }
                }
            }
        }
        return out;
    }
}
