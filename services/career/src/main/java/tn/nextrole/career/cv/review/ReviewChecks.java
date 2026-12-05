package tn.nextrole.career.cv.review;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import tn.nextrole.career.cv.CvDesign;
import tn.nextrole.career.cv.CvTree;
import tools.jackson.databind.JsonNode;

/**
 * What the code checks in a CV without the AI: the contact details, the sections a recruiter looks
 * for, their titles, the dates, the length, and the template (one or two columns, its ATS flag from
 * lot CV-2). Each weakness says why it matters. The scores of presentation and ATS come from here.
 */
final class ReviewChecks {

    /** A weakness: its area (content, presentation, ats, relevance), what it is about, how much it matters. */
    record Finding(String id, String area, String topic, String priority, String text, String why) {
    }

    /** A check and whether the CV passes it, shown as a list. */
    record Check(String id, String area, String label, boolean ok) {
    }

    record Result(List<Finding> findings, List<Check> checks, int words) {

        int score(String area) {
            int score = 100;
            for (Finding f : findings) {
                if (f.area().equals(area)) {
                    score -= switch (f.priority()) {
                        case "high" -> 25;
                        case "medium" -> 12;
                        default -> 5;
                    };
                }
            }
            return Math.max(0, score);
        }
    }

    /** Words above which one page is too full, and under which a CV says too little. */
    static final int ONE_PAGE_WORDS = 650;
    static final int TWO_PAGES_WORDS = 380;
    static final int FEW_WORDS = 150;
    static final int LONG_BULLET = 35;
    static final int LONG_SUMMARY = 90;

    private static final Pattern YEAR = Pattern.compile("(19|20)\\d{2}");
    private static final Pattern NOW = Pattern.compile("(?i)aujourd|pr[ée]sent|en cours|actuel|now|current|today");
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");
    private static final Pattern NUMERIC_MONTH = Pattern.compile("\\b\\d{1,2}[/.-](19|20)\\d{2}");
    private static final Pattern MONTH_NAME = Pattern.compile("(?i)\\b(janv|f[ée]v|mars|avr|mai|juin|juil|ao[uû]|sept|oct|nov|d[ée]c|jan|feb|mar|apr|may|jun|jul|aug|sep)[a-zé]*\\.?\\s+(19|20)\\d{2}");

    /** Words that make a section title one that recruiters and their software recognise (accents removed). */
    private static final List<String> STANDARD = List.of(
            "experience", "parcours professionnel", "emploi", "employment", "work history", "stage", "internship",
            "formation", "education", "etudes", "diplome", "parcours academique", "academic", "competence", "skill",
            "projet", "project", "langue", "language", "certific", "realisation", "achievement", "accomplishment",
            "distinction", "award", "prix", "interet", "interest", "loisir", "hobbies", "benevol", "volunteer",
            "associati", "activite", "publication", "reference", "profil", "profile", "summary", "resume", "a propos",
            "about", "outils", "tools", "cours", "course", "training", "qualites", "informations", "information");

    private ReviewChecks() {
    }

    static Result run(JsonNode tree, String lang, String targetRole) {
        List<Finding> out = new ArrayList<>();
        List<Check> checks = new ArrayList<>();
        JsonNode header = tree.path("header");
        JsonNode design = CvDesign.clean(tree.path("design"));

        // ---- contact
        boolean name = !CvTree.pick(header.get("name"), lang).isBlank();
        String email = CvTree.pick(header.get("email"), lang).strip();
        boolean phone = !CvTree.pick(header.get("phone"), lang).isBlank();
        if (!name) {
            out.add(new Finding("contact.name", "presentation", "contact", "high", "Votre nom n’est pas en haut du CV.",
                    "Le recruteur doit savoir tout de suite à qui est le CV."));
        }
        if (email.isEmpty()) {
            out.add(new Finding("contact.email", "ats", "contact", "high", "Pas d’e-mail sur le CV.",
                    "Sans e-mail, le recruteur ne peut pas vous répondre, et les logiciels de recrutement ne trouvent pas de contact."));
        } else if (!EMAIL.matcher(email).matches()) {
            out.add(new Finding("contact.email", "ats", "contact", "medium", "L’e-mail semble mal écrit.",
                    "Un e-mail faux, et aucune réponse ne vous arrive."));
        }
        if (!phone) {
            out.add(new Finding("contact.phone", "presentation", "contact", "medium", "Pas de téléphone sur le CV.",
                    "En Tunisie, beaucoup de recruteurs appellent avant d’écrire."));
        }
        if (CvTree.pick(header.get("location"), lang).isBlank()) {
            out.add(new Finding("contact.city", "presentation", "contact", "low", "La ville n’est pas indiquée.",
                    "Le recruteur voit vite si le trajet ou le déménagement pose question."));
        }
        checks.add(new Check("contact", "ats", "Nom, e-mail et téléphone", name && EMAIL.matcher(email).matches() && phone));

        // ---- title and summary
        String title = CvTree.pick(header.get("title"), lang).strip();
        if (title.isEmpty()) {
            out.add(new Finding("title.missing", "content", "summary", "medium", "Le CV n’a pas de titre sous votre nom.",
                    "Le titre dit en un coup d’œil le poste que vous visez."));
        } else if (targetRole != null && !targetRole.isBlank() && !shares(title, targetRole)) {
            out.add(new Finding("title.target", "relevance", "relevance", "low",
                    "Le titre du CV ne reprend pas le poste visé (« " + targetRole + " »).",
                    "Le recruteur et les logiciels cherchent d’abord l’intitulé du poste."));
        }
        String summary = CvTree.pick(tree.get("summary"), lang).strip();
        if (summary.isEmpty()) {
            out.add(new Finding("summary.missing", "content", "summary", "medium", "Pas de résumé en haut du CV.",
                    "Deux ou trois phrases aident le recruteur à vous situer en quelques secondes."));
        } else if (words(summary) > LONG_SUMMARY) {
            out.add(new Finding("summary.long", "presentation", "summary", "low", "Le résumé est long (" + words(summary) + " mots).",
                    "Un résumé se lit en quelques secondes : visez 2 ou 3 phrases."));
        }

        // ---- sections
        boolean jobs = false;
        boolean projects = false;
        boolean education = false;
        boolean skills = false;
        boolean languages = false;
        int datesMissing = 0;
        int datesUnclear = 0;
        int noBullets = 0;
        int longBullets = 0;
        Set<String> dateStyles = new LinkedHashSet<>();
        List<String> oddTitles = new ArrayList<>();
        int words = words(title) + words(summary);
        for (JsonNode section : tree.path("sections")) {
            if (ReviewText.hidden(tree, section)) {
                continue;
            }
            String type = section.path("type").asString("");
            String sectionTitle = CvTree.pick(section.get("title"), lang).strip();
            List<JsonNode> items = new ArrayList<>();
            for (JsonNode item : section.path("items")) {
                if (!ReviewText.hidden(tree, item)) {
                    items.add(item);
                }
            }
            if (items.isEmpty()) {
                continue;
            }
            if (!sectionTitle.isEmpty() && !standard(sectionTitle)) {
                oddTitles.add(sectionTitle);
            }
            String t = Invented.norm(sectionTitle);
            switch (type) {
                case "jobs" -> jobs = true;
                case "projects" -> projects = true;
                case "education" -> education = true;
                case "skills" -> skills = true;
                default -> {
                    if (t.contains("langue") || t.contains("language")) {
                        languages = true;
                    } else if (t.contains("competence") || t.contains("skill")) {
                        skills = true;
                    } else if (t.contains("formation") || t.contains("education")) {
                        education = true;
                    } else if (t.contains("experience")) {
                        jobs = true;
                    }
                }
            }
            for (JsonNode item : items) {
                for (String f : List.of("title", "name", "degree", "school", "where", "place", "label", "text")) {
                    words += words(CvTree.pick(item.get(f), lang));
                }
                for (JsonNode term : item.path("terms")) {
                    words += words(CvTree.pick(term, lang));
                }
                if (List.of("jobs", "projects", "education").contains(type)) {
                    String date = CvTree.pick(item.get("date"), lang).strip();
                    if (date.isEmpty()) {
                        if (!"projects".equals(type)) {
                            datesMissing++;
                        }
                    } else {
                        if (!YEAR.matcher(date).find() && !NOW.matcher(date).find()) {
                            datesUnclear++;
                        }
                        dateStyles.add(NUMERIC_MONTH.matcher(date).find() ? "numeric" : MONTH_NAME.matcher(date).find() ? "month" : "year");
                    }
                }
                int visibleBullets = 0;
                for (JsonNode b : item.path("bullets")) {
                    if (ReviewText.hidden(tree, b)) {
                        continue;
                    }
                    visibleBullets++;
                    int w = words(CvTree.pick(b.get("text"), lang));
                    words += w;
                    if (w > LONG_BULLET) {
                        longBullets++;
                    }
                }
                if ("jobs".equals(type) && visibleBullets == 0 && CvTree.pick(item.get("text"), lang).isBlank()) {
                    noBullets++;
                }
            }
        }
        if (!jobs) {
            out.add(projects
                    ? new Finding("section.experience", "content", "experience", "medium", "Pas de section Expériences.",
                            "Vos projets la remplacent : gardez-les en haut, avec ce que vous y avez fait.")
                    : new Finding("section.experience", "content", "experience", "high", "Pas d’expérience ni de projet sur le CV.",
                            "C’est la partie que le recruteur lit en premier. Un stage ou un projet d’études compte."));
        }
        if (!education) {
            out.add(new Finding("section.education", "content", "education", "high", "Pas de section Formation.",
                    "Le diplôme est souvent un critère de tri, surtout pour un premier emploi."));
        }
        if (!skills) {
            out.add(new Finding("section.skills", "ats", "skills", "high", "Pas de section Compétences.",
                    "Les logiciels de recrutement cherchent les compétences de l’offre dans cette section."));
        }
        if (!languages) {
            out.add(new Finding("section.languages", "content", "languages", "medium", "Pas de section Langues.",
                    "En Tunisie, le français, l’anglais et l’arabe sont souvent demandés : dites votre niveau."));
        }
        checks.add(new Check("sections", "ats", "Expériences ou projets, formation, compétences, langues",
                (jobs || projects) && education && skills && languages));

        if (!oddTitles.isEmpty()) {
            out.add(new Finding("titles.standard", "ats", "sections", "medium",
                    "Titres de section peu courants : « " + String.join(" », « ", oddTitles) + " ».",
                    "Les logiciels de recrutement reconnaissent les titres habituels (Expériences, Formation, Compétences…)."));
        }
        checks.add(new Check("titles", "ats", "Titres de section habituels", oddTitles.isEmpty()));

        if (datesMissing > 0) {
            out.add(new Finding("dates.missing", "ats", "dates", "medium",
                    datesMissing == 1 ? "Une expérience ou une formation n’a pas de date." : datesMissing + " expériences ou formations n’ont pas de date.",
                    "Sans dates, le recruteur ne voit pas votre parcours, et le logiciel ne compte pas votre expérience."));
        }
        if (datesUnclear > 0) {
            out.add(new Finding("dates.unclear", "ats", "dates", "low",
                    datesUnclear == 1 ? "Une date n’a pas d’année." : datesUnclear + " dates n’ont pas d’année.",
                    "Une année claire (par exemple 2023 – 2024) se lit partout."));
        }
        if (dateStyles.size() > 1) {
            out.add(new Finding("dates.style", "presentation", "dates", "low", "Les dates n’ont pas toutes la même forme.",
                    "Une seule forme de date donne un CV plus net."));
        }
        checks.add(new Check("dates", "ats", "Dates présentes et claires", datesMissing == 0 && datesUnclear == 0));

        if (noBullets > 0) {
            out.add(new Finding("experience.empty", "content", "experience", "medium",
                    noBullets == 1 ? "Une expérience n’a aucune ligne sur ce que vous avez fait." : noBullets + " expériences n’ont aucune ligne sur ce que vous avez fait.",
                    "Le recruteur veut voir vos tâches et vos résultats, pas seulement le poste."));
        }
        if (longBullets > 0) {
            out.add(new Finding("bullets.long", "presentation", "experience", "low",
                    longBullets == 1 ? "Une ligne est très longue." : longBullets + " lignes sont très longues.",
                    "Une ligne courte, une idée : le CV se lit plus vite."));
        }

        // ---- length
        int pages = design.path("pages").asInt(1);
        if (words < FEW_WORDS) {
            out.add(new Finding("length.short", "content", "length", "high", "Le CV est très court (" + words + " mots).",
                    "Il en dit trop peu pour que le recruteur vous imagine dans le poste."));
        } else if (pages == 1 && words > ONE_PAGE_WORDS) {
            out.add(new Finding("length.long", "presentation", "length", "medium",
                    "Beaucoup de texte pour une page (" + words + " mots).",
                    "Une page trop pleine se lit mal : raccourcissez, ou passez à deux pages."));
        } else if (pages == 2 && words < TWO_PAGES_WORDS) {
            out.add(new Finding("length.pages", "presentation", "length", "low", "Deux pages pour " + words + " mots.",
                    "Ce contenu tient sur une page, plus facile à lire."));
        }
        checks.add(new Check("length", "presentation", "Longueur adaptée", out.stream().noneMatch(f -> f.topic().equals("length"))));

        // ---- template (lot CV-2)
        String templateId = design.path("template").asString("");
        CvDesign.Template template = CvDesign.TEMPLATES.stream().filter(x -> x.id().equals(templateId)).findFirst()
                .orElse(CvDesign.TEMPLATES.getFirst());
        boolean twoColumns = design.path("columns").asInt(1) == 2;
        if (!template.ats()) {
            out.add(new Finding("template.ats", "ats", "template", "medium",
                    "Le modèle choisi n’est pas fait pour les logiciels de recrutement.",
                    "Ces logiciels lisent mal certaines mises en page : ils peuvent mélanger ou perdre une partie du texte."));
        } else if (twoColumns) {
            out.add(new Finding("template.columns", "ats", "template", "medium", "Le CV est sur deux colonnes.",
                    "Les logiciels de recrutement lisent souvent les deux colonnes ligne par ligne et mélangent le texte."));
        }
        if (design.path("icons").asBoolean(false)) {
            out.add(new Finding("template.icons", "ats", "template", "low", "Le CV a des icônes.",
                    "Les logiciels de recrutement ne lisent pas les icônes : le texte à côté doit suffire."));
        }
        if (design.path("photo").asBoolean(false)) {
            out.add(new Finding("template.photo", "presentation", "template", "low", "Le CV a une photo.",
                    "Les logiciels de recrutement l’ignorent. Gardez-la seulement si l’offre ou le pays l’attend."));
        }
        checks.add(new Check("template", "ats", "Modèle lisible par les logiciels (une colonne)", template.ats() && !twoColumns));
        return new Result(out, checks, words);
    }

    static boolean standard(String title) {
        String t = Invented.norm(title);
        return STANDARD.stream().anyMatch(t::contains);
    }

    static int words(String s) {
        String v = s == null ? "" : s.strip();
        return v.isEmpty() ? 0 : v.split("\\s+").length;
    }

    private static boolean shares(String a, String b) {
        Set<String> wa = new LinkedHashSet<>(List.of(Invented.norm(a).split("[^\\p{L}\\p{N}+#]+")));
        for (String w : Invented.norm(b).split("[^\\p{L}\\p{N}+#]+")) {
            if (w.length() > 2 && wa.contains(w)) {
                return true;
            }
        }
        return false;
    }
}
