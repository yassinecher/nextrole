package tn.nextrole.career.apply;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * « Retravailler avec l’IA » (2026-12-16): the person writes what they want changed in one prepared application, and the AI
 * makes its CV, its letter and its e-mail again with that, the facts checked as ever. Every remake starts from the main CV, so
 * all the person's requests of this application are told again, the latest winning. Pure: tested alone.
 */
public final class Talk {

    /** What one request makes again. */
    public enum Parts {
        CV, LETTER, BOTH;

        boolean cv() {
            return this != LETTER;
        }

        boolean letter() {
            return this != CV;
        }

        String label() {
            return switch (this) {
                case CV -> "cv";
                case LETTER -> "letter";
                case BOTH -> "both";
            };
        }
    }

    public static final int MAX_TEXT = 1000;
    /** The person's requests told again to the AI, and the messages kept with the application. */
    static final int REQUESTS = 6;
    static final int KEPT = 30;

    private static final Pattern LETTER = Pattern.compile("(?i)\\b(?:lettres?|e-?mails?|mails?|objet|paragraphes?|formule|motivation|letter|cover)\\b");
    private static final Pattern CV = Pattern.compile("(?i)\\b(?:cv|r[ée]sum[ée]|exp[ée]riences?|comp[ée]tences?|projets?|formation|titre|lignes?|"
            + "skills?|section)\\b");

    private Talk() {
    }

    /** What the person asks to change, when they did not say: the letter, the CV, or both. */
    public static Parts parts(String asked, String text) {
        for (Parts p : Parts.values()) {
            if (p.label().equals(asked)) {
                return p;
            }
        }
        boolean letter = LETTER.matcher(text == null ? "" : text).find();
        boolean cv = CV.matcher(text == null ? "" : text).find();
        return letter && !cv ? Parts.LETTER : cv && !letter ? Parts.CV : Parts.BOTH;
    }

    private static final Pattern SHORTER = Pattern.compile("(?i)plus court|raccourc|moins long|trop long|concis|shorter|too long");

    /** The person asks for a shorter letter: the code checks it was done. */
    static boolean shorter(String text) {
        return SHORTER.matcher(text == null ? "" : text).find();
    }

    /** The person's requests of this application, oldest first, the new one last. */
    static List<String> requests(JsonNode talk, String now) {
        List<String> out = new ArrayList<>();
        for (JsonNode m : talk == null ? List.<JsonNode>of() : talk.valueStream().toList()) {
            if ("user".equals(m.path("role").asString(""))) {
                out.add(m.path("text").asString("").strip());
            }
        }
        out.add(now.strip());
        out.removeIf(String::isEmpty);
        return out.subList(Math.max(0, out.size() - REQUESTS), out.size());
    }

    /** The block added to the AI's message: what the person asks, and how far to follow it. */
    public static String wish(List<String> requests, String letter, String mail) {
        if (requests == null || requests.isEmpty()) {
            return "";
        }
        StringBuilder b = new StringBuilder("\n\nDEMANDES DU CANDIDAT pour cette candidature (la dernière compte le plus). Suis-les, sauf ce qui "
                + "demanderait d'inventer un fait : jamais une compétence, une expérience, un chiffre, un diplôme ni un outil absent des données "
                + "ci-dessus.\n");
        for (String r : requests) {
            b.append("- ").append(OfferCv.cut(r.replaceAll("\\s+", " "), MAX_TEXT)).append('\n');
        }
        if (letter != null && !letter.isBlank()) {
            b.append("\nLETTRE ACTUELLE (garde ce que les demandes ne visent pas) :\n").append(OfferCv.cut(unsigned(letter), 4000)).append('\n');
        }
        if (mail != null && !mail.isBlank()) {
            b.append("\nE-MAIL ACTUEL :\n").append(OfferCv.cut(unsigned(mail), 2500)).append('\n');
        }
        return b.append("\nAjoute au JSON \"answer\" : une ou deux phrases simples au candidat, en le vouvoyant, qui disent ce que tu as changé, "
                + "et ce que tu n'as pas fait parce que ce serait inventer.").toString();
    }

    private static final Pattern CLOSING = Pattern.compile("(?i)^\\s*(?:bien )?(?:cordialement|bien à vous|salutations|sinc[eè]res salutations|"
            + "respectueusement|best regards|kind regards|regards|sincerely|veuillez agréer)\\b.*");
    private static final Pattern CONTACT = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+|\\+\\d{2,3}[\\d .()-]{6,}\\d|https?://\\S+|www\\.\\S+");
    private static final Pattern PHONE_LINE = Pattern.compile("^\\s*(?:t[ée]l\\w*\\s*:?\\s*)?[\\d +().-]{8,}\\s*$", Pattern.CASE_INSENSITIVE);

    /**
     * The text without its signature: what follows the closing line (the name, the phone, the e-mail) never goes to the AI, and
     * a line with an address or a phone number neither. The AI writes no signature: it is added afterwards.
     */
    static String unsigned(String text) {
        List<String> kept = new java.util.ArrayList<>();
        for (String line : text.split("\\R", -1)) {
            if (CLOSING.matcher(line).matches()) {
                kept.add(line.strip());
                break;
            }
            kept.add(PHONE_LINE.matcher(line).matches() ? "…" : CONTACT.matcher(line).replaceAll("…"));
        }
        return String.join("\n", kept).strip();
    }

    /** What the person reads back when the AI said nothing of its own. */
    static String plainAnswer(Parts parts, boolean cvMade) {
        if (parts.cv() && !cvMade) {
            return parts.letter() ? "C’est fait pour la lettre et l’e-mail. Le CV joint est votre PDF : je ne le change pas."
                    : "Le CV joint est votre PDF : je ne peux pas le changer. Choisissez « CV fait pour chaque offre » dans les réglages.";
        }
        return switch (parts) {
            case CV -> "C’est fait : le CV de cette offre est refait selon votre demande.";
            case LETTER -> "C’est fait : la lettre et l’e-mail sont refaits selon votre demande.";
            case BOTH -> "C’est fait : le CV, la lettre et l’e-mail sont refaits selon votre demande.";
        };
    }

    /** The answer of the AI, short and plain, or null. */
    static String answer(JsonNode data) {
        String a = data == null ? "" : data.path("answer").asString("").replaceAll("\\s+", " ").strip();
        return a.length() < 4 ? null : OfferCv.cut(a, 600);
    }
}
