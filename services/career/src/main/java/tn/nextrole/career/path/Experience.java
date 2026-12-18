package tn.nextrole.career.path;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tn.nextrole.career.apply.Facts;
import tn.nextrole.career.cv.CvTree;
import tn.nextrole.career.profile.Work;
import tn.nextrole.career.search.OfferFacts;
import tools.jackson.databind.JsonNode;

/**
 * The experience a CV and a profile show, from the dates written there, counted apart: the years inside a company, the years
 * as a freelancer, the internships, and all the development work together. Nothing dated: zero, never a guess, and a month
 * worked twice counts once. Freelance years never become company years, and they count as experience only for a freelance
 * mission or an offer that says it takes them (the user's rule, 2026-12-15): {@link #compare} says both.
 */
public final class Experience {

    /**
     * Years, two decimals: a month is 0.08.
     *
     * @param development      all the work together: freelance and company months whole, an internship for half of its time
     * @param company          jobs inside a company only
     * @param freelance        contracts and projects for clients
     * @param internshipMonths internships, in months, never in {@code company}
     * @param toConfirm        dated entries whose type the person has not confirmed
     * @param elsewhere        years in another line of work (a developer who was once a waiter): in none of the figures above
     * @param software         the figures are about software work; otherwise about whatever the person does
     * @param besides          all the work but the freelance months: what counts for a job that is not a freelance mission
     */
    public record Total(double development, double company, double freelance, int internshipMonths, int toConfirm, double elsewhere,
                        boolean software, double besides) {

        public static final Total NONE = new Total(0, 0, 0, 0, 0, 0, false, 0);

        public Total(double development, double company, double freelance, int internshipMonths, int toConfirm) {
            this(development, company, freelance, internshipMonths, toConfirm, 0, true, Math.max(company, Math.round((development - freelance) * 100) / 100.0));
        }

        /** The figures one offer may count: without the freelance years, unless it is a freelance mission or says it takes them. */
        public Total forOffer(Asked asked) {
            return asked.countsFreelance() || freelance <= 0 ? this : new Total(besides, company, 0, internshipMonths, toConfirm, elsewhere, software, besides);
        }

        /** « 8 ans de développement », or « 8 ans d’expérience » for any other job. */
        String what(boolean en) {
            return software ? en ? " of development" : " de développement" : en ? " of experience" : " d’expérience";
        }

        /** The line every AI prompt reads: what may be said of the person's experience, and what may not. */
        public String line(String lang) {
            if ("en".equals(lang)) {
                return development <= 0 ? "no dated experience." : english(development) + what(true) + " in total: "
                        + (company > 0 ? english(company) : "0") + " employed inside a company, " + (freelance > 0 ? english(freelance) : "0")
                        + " freelance (contracts and projects for clients)" + (internshipMonths > 0 ? ", " + internshipMonths + " months of internship" : "")
                        + ". Freelance work is never a job inside a company: never write it as one. It counts as years of experience only for a "
                        + "freelance mission: for any other job, give no number of years for it and speak of the projects delivered.";
            }
            if (development <= 0) {
                return "aucune expérience datée.";
            }
            return say(development) + what(false) + " au total, dont " + (company > 0 ? say(company) : "0") + " comme salarié en entreprise et "
                    + (freelance > 0 ? say(freelance) : "0") + " en freelance (contrats et projets pour des clients)"
                    + (internshipMonths > 0 ? ", plus " + internshipMonths + " mois de stage" : "")
                    + ". Le freelance n'est jamais un emploi dans une entreprise : ne l'écris jamais ainsi. Il compte comme années d'expérience "
                    + "seulement pour une mission freelance : pour un autre poste, ne donne aucun nombre d'années pour lui, parle des projets livrés.";
        }
    }

    /**
     * What an offer asks. where: company (it says so), any (it says freelance, internships or projects count), freelance (the
     * offer itself is a freelance mission), or unsaid.
     */
    public record Asked(double years, String where) {
        public static final Asked NOTHING = new Asked(0, "unsaid");

        /** The freelance years count for this offer. */
        public boolean countsFreelance() {
            return "any".equals(where) || "freelance".equals(where);
        }
    }

    /**
     * The two figures against what is asked.
     *
     * @param level    ok, partly (enough development, not enough inside a company) or short
     * @param credited the years a score may use: never more than what was really worked
     */
    public record Compared(double asked, String where, String level, double credited, String note, Total total) {
    }

    private static String english(double years) {
        double y = Math.round(years * 10) / 10.0;
        return years < 1 ? Math.max(1, Math.round(years * 12)) + " months" : (y == Math.rint(y) ? String.valueOf((int) y) : String.valueOf(y))
                + (y == 1 ? " year" : " years");
    }

    /** What a year that is neither in a company nor freelance (an internship) weighs when the offer does not say where, and when it asks for years inside a company. */
    private static final double UNSAID = 0.7;
    private static final double IN_COMPANY = 0.4;

    private static final Pattern MONTH_YEAR = Pattern.compile("(?<!\\d)(1[0-2]|0?[1-9])\\s*[/.-]\\s*((?:19|20)\\d{2})(?!\\d)");
    private static final Pattern NAME_YEAR = Pattern.compile("([a-z]{3,9})\\.?\\s+((?:19|20)\\d{2})(?!\\d)");
    private static final Pattern YEAR = Pattern.compile("(?<!\\d)((?:19|20)\\d{2})(?!\\d)");
    private static final Pattern LENGTH = Pattern.compile("(?<![\\d.,])(\\d{1,2})\\s*\\+?\\s*(ans?|annees?|years?|yrs|mois|months?)\\b");
    private static final Pattern NOW = Pattern.compile("present|aujourd|en cours|actuel|\\bnow\\b|today|current|depuis|since");
    private static final Map<String, Integer> MONTHS = Map.ofEntries(Map.entry("jan", 1), Map.entry("fev", 2), Map.entry("feb", 2),
            Map.entry("mar", 3), Map.entry("avr", 4), Map.entry("apr", 4), Map.entry("mai", 5), Map.entry("may", 5), Map.entry("juin", 6),
            Map.entry("jun", 6), Map.entry("juil", 7), Map.entry("jul", 7), Map.entry("aou", 8), Map.entry("aug", 8), Map.entry("sep", 9),
            Map.entry("oct", 10), Map.entry("nov", 11), Map.entry("dec", 12));

    private static final Pattern ASKED_YEARS = Pattern.compile("\\d{1,2}\\s*(?:\\+|ou plus|or more)?\\s*(?:(?:a|-|to)\\s*\\d{1,2}\\s*)?"
            + "(?:ans|annees|years?|yrs)\\b");
    private static final Pattern COMPANY_ASKED = Pattern.compile("\\ben entreprise\\b|au sein d'une? (?:entreprise|equipe|societe|esn|ssii)"
            + "|\\ben (?:esn|ssii|cdi)\\b|\\bsalariee?\\b|(?:poste|fonction|role) similaire|similar (?:role|position)|in a company|\\bcorporate\\b"
            + "|\\benterprise(?:[- ]level)?\\b|industry experience|within an? [a-z ]{0,30}(?:team|company)|established [a-z ]{0,20}team"
            + "|equipe (?:de developpement|technique|d'ingenierie)|engineering team");
    private static final Pattern ANY_ASKED = Pattern.compile("\\bfree-?lance\\b|stages? (?:inclus|compris)"
            + "|(?:y compris|including) [a-z ]{0,20}(?:stage|internship|projet|project)|projets? (?:personnels?|academiques?)|personal projects?"
            + "|debutants? accepte");
    /** The offer is a freelance mission: « Mission freelance », « TJM », « contrat freelance ». */
    private static final Pattern FREELANCE_OFFER = Pattern.compile("\\bfree-?lances?\\b(?! ?(?:s'abstenir|non|exclu|not|excluded))|\\bfree-?lancer\\b|\\btjm\\b|taux journalier|daily rate"
            + "|\\bportage salarial\\b|independent contractor|consultante? independante?|\\bcontractors?\\b(?! (?:management|relations))");
    private static final Pattern FREELANCE_TITLE = Pattern.compile("\\bfree-?lances?\\b|\\bmission\\b|\\bcontractor\\b|\\bindependante?\\b|\\bfreelancer\\b");
    private static final Pattern FREELANCE_SAID = Pattern.compile("(?:mission|contrat|poste|projet|offre|collaboration|position|contract|role|job|recrute\\w*|recherch\\w+"
            + "|cherch\\w+|looking for|hiring|type)[^.\\n]{0,40}\\bfree-?lance|\\bfree-?lance\\b[^.\\n]{0,25}(?:mission|contrat|contract|position|role|projet|project|basis)"
            + "|\\btjm\\b|taux journalier|daily rate|portage salarial|independent contractor");

    private Experience() {
    }

    // ---------------------------------------------------------------- what the person did

    /** The CV and the profile together. An entry in both is counted once, with the type and the dates of the profile. */
    public static Total total(JsonNode cv, JsonNode profile, YearMonth today) {
        Set<YearMonth> company = new HashSet<>();
        Set<YearMonth> freelance = new HashSet<>();
        Set<YearMonth> internships = new HashSet<>();
        Set<YearMonth> other = new HashSet<>();
        Set<String> counted = new HashSet<>();
        List<Worked> worked = new ArrayList<>();
        for (JsonNode e : list(profile, "entries")) {
            String kind = e.path("kind").asString("");
            String title = e.path("title").asString("");
            Work.Guess g = Work.settle(kind, e.path("type").asString(""), e.path("typeSure").asBoolean(false), title, e.path("org").asString(""),
                    e.path("text").asString(""));
            if (!"job".equals(kind) && !Work.CLIENT.equals(g.type())) {
                continue;
            }
            Set<YearMonth> months = months(e.path("dates").asString(""), today);
            if (months.isEmpty()) {
                continue;
            }
            counted.add(e.path("id").asString(""));
            counted.add(words(title, e.path("org").asString("")));
            worked.add(new Worked(g.type(), g.sure(), months, software(title + "\n" + e.path("text").asString("") + "\n" + strings(e.path("bullets")) + "\n"
                    + strings(e.path("tools")))));
        }
        JsonNode hidden = cv == null ? null : cv.path("hidden");
        for (JsonNode s : list(cv, "sections")) {
            if (!"jobs".equals(s.path("type").asString("")) || hidden.path(s.path("id").asString("")).asBoolean(false)) {
                continue;
            }
            String head = s.path("id").asString("") + " " + CvTree.pick(s.get("title"), "fr") + " " + CvTree.pick(s.get("title"), "en");
            boolean forClients = Work.FREELANCE.equals(Work.guess("job", head, "", "").type());
            for (JsonNode i : s.path("items")) {
                String title = CvTree.pick(i.get("title"), "fr");
                String where = CvTree.pick(i.get("where"), "fr");
                if (hidden.path(i.path("id").asString("")).asBoolean(false) || counted.contains(i.path("id").asString("-")) || counted.contains(words(title, where.split(" · ")[0]))) {
                    continue;
                }
                Work.Guess g = Work.guess("job", title, where, "");
                String type = forClients && !g.sure() ? Work.FREELANCE : g.type();
                StringBuilder said = new StringBuilder(title).append('\n').append(strings(i.path("terms")));
                i.path("bullets").forEach(b -> said.append('\n').append(CvTree.pick(b.get("text"), "fr")));
                worked.add(new Worked(type, true, months(CvTree.pick(i.get("date"), "fr"), today), software(said.toString())));
            }
        }
        boolean software = worked.stream().anyMatch(Worked::software) || software(profile == null ? "" : profile.path("target").asString("") + "\n"
                + profile.path("skills").valueStream().map(x -> x.path("name").asString("")).collect(Collectors.joining(", ")))
                || software(cv == null ? "" : CvTree.pick(cv.path("header").get("title"), "fr"));
        Set<YearMonth> elsewhere = new HashSet<>();
        int toConfirm = 0;
        for (Worked w : worked) {
            // Work for clients has no job title that says otherwise: it stays with the rest of what the person does
            if (software && !w.software() && !Work.freelance(w.type())) {
                elsewhere.addAll(w.months());
                continue;
            }
            toConfirm += w.sure() || w.months().isEmpty() ? 0 : 1;
            (Work.freelance(w.type()) ? freelance : Work.INTERNSHIP.equals(w.type()) ? internships : Work.EMPLOYMENT.equals(w.type()) ? company : other)
                    .addAll(w.months());
        }
        Set<YearMonth> whole = new HashSet<>(company);
        whole.addAll(freelance);
        whole.addAll(other);
        long half = internships.stream().filter(m -> !whole.contains(m)).count();
        Set<YearMonth> notFreelance = new HashSet<>(company);
        notFreelance.addAll(other);
        long halfBesides = internships.stream().filter(m -> !notFreelance.contains(m)).count();
        return new Total(years(whole.size() + half / 2.0), years(company.size()), years(freelance.size()), internships.size(), toConfirm,
                years(elsewhere.size()), software, years(notFreelance.size() + halfBesides / 2.0));
    }

    private record Worked(String type, boolean sure, Set<YearMonth> months, boolean software) {
    }

    private static final Pattern SOFTWARE = Pattern.compile("\\b(?:develop(?:p?eu\\w*|p?ement|er|ers|ment)|programm\\w+|software|logiciels?|informati\\w+|devops|"
            + "full[- ]?stack|front[- ]?end|back[- ]?end|web|mobile|cloud|data|cyber\\w*|sysadmin|reseaux?|systemes?|applications?|api|ingenieure?|engineer\\w*|"
            + "architecte?|tech(?:nique|nicien\\w*|nical)?|cto|it|qa|ux|ui|product owner|scrum\\w*|chef(?:fe)? de projets?|consultante?)\\b");

    /** The words of an entry name software work: a developer's years as a waiter are not years of development. */
    private static boolean software(String text) {
        String t = Facts.norm(text);
        return SOFTWARE.matcher(t).find() || Facts.namesATool(t);
    }

    private static String strings(JsonNode list) {
        return list.valueStream().map(x -> x.asString("")).collect(Collectors.joining(", "));
    }

    private static String words(String title, String org) {
        return Facts.norm(title + "|" + org).replaceAll("[^a-z0-9+#|]+", " ").strip();
    }

    private static double years(double months) {
        return Math.round(months / 12.0 * 100) / 100.0;
    }

    private static List<JsonNode> list(JsonNode node, String field) {
        return node == null ? List.of() : node.path(field).valueStream().toList();
    }

    /** « 02/2025 – 08/2025 », « mars 2023 - aujourd'hui », « 2018 – 2021 », « depuis 2019 », « 8 ans »: the months they cover. */
    static Set<YearMonth> months(String dates, YearMonth today) {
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
            Matcher l = LENGTH.matcher(d);
            if (!l.find()) {
                return Set.of();
            }
            int n = Integer.parseInt(l.group(1)) * (l.group(2).startsWith("m") ? 1 : 12);
            return n == 0 ? Set.of() : span(today.minusMonths(Math.min(n, 480) - 1L), today, today);
        }
        if (NOW.matcher(d).find()) {
            last = today;
        } else if (yearsOnly) {
            // « 2021 » alone: six months; « 2021 – 2023 »: two years
            last = first.plusMonths(Math.max(6, (last.getYear() - first.getYear()) * 12L) - 1);
        }
        return span(first, last, today);
    }

    private static Set<YearMonth> span(YearMonth first, YearMonth last, YearMonth today) {
        Set<YearMonth> out = new HashSet<>();
        for (YearMonth x = first; !x.isAfter(last) && !x.isAfter(today) && out.size() < 600; x = x.plusMonths(1)) {
            out.add(x);
        }
        return out;
    }

    // ---------------------------------------------------------------- against what an offer asks

    /** The years an offer asks for and where, from its own words. */
    public static Asked asked(String title, String text) {
        String all = Facts.norm((title == null ? "" : title) + "\n" + (text == null ? "" : text));
        Asked a = asked(OfferFacts.years(all), all);
        return freelanceOffer(title, text) ? new Asked(a.years(), "freelance") : a;
    }

    /** The offer is a freelance mission, by its title or by its words: then the freelance years count. */
    public static boolean freelanceOffer(String title, String text) {
        String t = Facts.norm(title == null ? "" : title);
        String body = Facts.norm(text == null ? "" : text);
        return FREELANCE_TITLE.matcher(t).find() && FREELANCE_OFFER.matcher(t + "\n" + body).find() || FREELANCE_SAID.matcher(body).find();
    }

    /** {@code years}: what the offer asks for, or null; {@code text}: its words, to know where these years must have been. */
    public static Asked asked(Integer years, String text) {
        if (years == null || years <= 0) {
            return Asked.NOTHING;
        }
        String t = Facts.norm(text == null ? "" : text);
        String where = "unsaid";
        Matcher m = ASKED_YEARS.matcher(t);
        while (m.find()) {
            String around = t.substring(Math.max(0, m.start() - 60), Math.min(t.length(), m.end() + 140));
            if (ANY_ASKED.matcher(around).find()) {
                return new Asked(years, "any");
            }
            if (COMPANY_ASKED.matcher(around).find()) {
                where = "company";
            }
        }
        return new Asked(years, where);
    }

    /** Nobody is refused here: the figure a score may use, and the sentence that says both sides. */
    public static Compared compare(Total t, Asked a) {
        if (a.years() <= 0) {
            return new Compared(0, a.where(), "ok", t.development(), "", t);
        }
        boolean freelanceToo = a.countsFreelance();
        // Internships and other work: for less when the offer asks for years in a company. The freelance months: in full for a
        // freelance mission or an offer that takes them, never for another job.
        double others = Math.max(0, t.besides() - t.company());
        double onlyFreelance = Math.max(0, t.development() - t.besides());
        double weight = switch (a.where()) {
            case "any", "freelance" -> 1;
            case "company" -> IN_COMPANY;
            default -> UNSAID;
        };
        double credited = Math.round((t.company() + others * weight + (freelanceToo ? onlyFreelance : 0)) * 10) / 10.0;
        String asks = "L’offre demande " + say(a.years()) + " d’expérience" + ("company".equals(a.where()) ? " en entreprise" : "")
                + ("freelance".equals(a.where()) ? " pour une mission freelance" : "") + ". ";
        if (t.company() + 0.25 >= a.years()) {
            return new Compared(a.years(), a.where(), "ok", credited, asks + "Vous avez " + say(t.company()) + " en entreprise"
                    + (t.toConfirm() > 0 ? " (à confirmer dans votre profil)." : "."), t);
        }
        String yours = asks + "Vous avez " + both(t) + ".";
        if (freelanceToo) {
            return new Compared(a.years(), a.where(), t.development() + 0.25 >= a.years() ? "ok" : "short", credited, yours, t);
        }
        boolean enough = t.besides() + 0.25 >= a.years();
        return new Compared(a.years(), a.where(), enough ? "partly" : "short", credited, yours + (onlyFreelance > 0
                ? " Le freelance ne compte pas pour cette offre : il compte seulement pour une mission freelance." : ""), t);
    }

    /** « 8 ans de développement : 7,5 ans en freelance, 6 mois de stage, aucun emploi en entreprise ». */
    public static String both(Total t) {
        if (t.development() <= 0) {
            return "aucune expérience datée";
        }
        StringBuilder b = new StringBuilder(say(t.development())).append(t.what(false)).append(" : ");
        if (t.freelance() > 0) {
            b.append(say(t.freelance())).append(" en freelance, ");
        }
        if (t.internshipMonths() > 0) {
            b.append(t.internshipMonths()).append(" mois de stage, ");
        }
        return b.append(t.company() > 0 ? say(t.company()) + " en entreprise" + (t.toConfirm() > 0 ? " (à confirmer dans votre profil)" : "")
                : "aucun emploi en entreprise").append(t.elsewhere() > 0 ? " ; et " + say(t.elsewhere()) + " dans un autre métier" : "").toString();
    }

    /** 0.5 → « 6 mois », 1 → « 1 an », 2.5 → « 2,5 ans ». */
    public static String say(double years) {
        if (years < 1) {
            return Math.max(1, Math.round(years * 12)) + " mois";
        }
        double y = Math.round(years * 10) / 10.0;
        String n = y == Math.rint(y) ? String.valueOf((int) y) : String.format(Locale.FRENCH, "%.1f", y);
        return n + (y >= 2 ? " ans" : " an");
    }

    // ---------------------------------------------------------------- what a text claims

    private static final Pattern CLAIM = Pattern.compile("(?<![\\d.,])(\\d{1,2})(?:[.,]\\d)?\\s*\\+?\\s*(?:ans|annees|years)\\b");
    private static final Pattern EMPLOYED = Pattern.compile("\\ben entreprise\\b|\\bsalariee?\\b|\\ben cdi\\b|au sein d'(?:une? )?(?:entreprises?|societes?)"
            + "|in a company|in companies|as an employee|\\bcorporate\\b|\\bemployed\\b");
    private static final Pattern CONTRACTS = Pattern.compile("\\bfree-?lance\\w*\\b|\\bindependante?\\b|\\bindependent\\b|self-?employed");
    private static final Pattern MINE = Pattern.compile("\\b(?:j'ai|je|mon|mes|ma|fort de|i have|i've|i|my|with)\\b|d'experience|of experience");

    /**
     * « 8 ans en entreprise » when these years were freelance: the sentences of a letter or a mail that give the person more
     * years than their profile shows, in the place they name. Empty: nothing to correct.
     */
    public static List<String> overstated(String text, Total t) {
        return Arrays.stream((text == null ? "" : text).split("(?<=[.!?])\\s+|\\n+")).map(String::strip).filter(s -> overstates(Facts.norm(s), t))
                .limit(3).toList();
    }

    private static boolean overstates(String sentence, Total t) {
        Matcher m = CLAIM.matcher(sentence);
        while (m.find()) {
            String around = sentence.substring(Math.max(0, m.start() - 70), Math.min(sentence.length(), m.end() + 70));
            boolean employed = EMPLOYED.matcher(around).find();
            boolean contracts = CONTRACTS.matcher(around).find();
            double real = employed == contracts ? t.development() : employed ? t.company() : t.freelance();
            if (MINE.matcher(around).find() && Double.parseDouble(m.group(1)) > Math.ceil(real)) {
                return true;
            }
        }
        return false;
    }
}
