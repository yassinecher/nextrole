package tn.nextrole.career.search;

import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tn.nextrole.career.apply.Facts;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What the pages of a company say about applying: the addresses they publish, the pages worth opening, the opening hours
 * they state as data. Nothing is guessed: an address is kept only when it is written on the page, for a role (« recrutement »,
 * « contact ») and not for a person; one hidden from robots stays hidden. Pure.
 */
final class ContactPages {

    /** kind: recruitment or general. */
    record Address(String email, String kind) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern EMAIL = Pattern.compile("[a-z0-9][a-z0-9._%+-]{0,63}@[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.[a-z]{2,24}");
    private static final Pattern FILE = Pattern.compile("\\.(?:png|jpe?g|gif|webp|svg|css|js|ico|pdf)$");
    private static final Pattern RECRUITMENT = Pattern.compile("(?:^|[^a-z])(?:d?rh|hr|cv|jobs?)(?:$|[^a-z])|recru|career|carriere|emploi"
            + "|candidat|talent|stages?|apply|hiring|human|ressources|postul");
    private static final Pattern GENERAL = Pattern.compile("^(?:contact\\w*|info\\w*|hello|bonjour|accueil|office|bureau|mail|email|direction|"
            + "secretariat|administration|admin|reception|tunis|tunisie|tunisia)(?:[._-].*)?$");
    private static final Set<String> FREE_MAIL = Set.of("gmail.com", "yahoo.fr", "yahoo.com", "hotmail.com", "hotmail.fr", "outlook.com",
            "outlook.fr", "topnet.tn", "gnet.tn", "planet.tn", "hexabyte.tn", "live.fr", "laposte.net");
    private static final Pattern LINK = Pattern.compile("<a\\b[^>]*?href\\s*=\\s*[\"']([^\"'#]+)[^\"']*[\"'][^>]*>([\\s\\S]*?)</a>",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern JOBS_PAGE = Pattern.compile("recrut|carri[eè]re|career|\\bjobs?\\b|emploi|rejoi(?:gn|ndr)|join[- _]?us|candidat|talent|hiring|work[- _]with");
    private static final Pattern CONTACT_PAGE = Pattern.compile("contact|nous[- _]?[eé]crire|about|a[- _]propos|mentions");
    private static final Pattern LD_JSON = Pattern.compile("<script[^>]*type=[\"']application/ld\\+json[\"'][^>]*>([\\s\\S]*?)</script>",
            Pattern.CASE_INSENSITIVE);
    /** Sites that publish for others: never a company's own site. */
    private static final Pattern NOT_OFFICIAL = Pattern.compile("(?:^|\\.)(?:keejob|tanitjobs|tunisietravail|farojob|jobsquare|emploitunisie|optioncarriere|"
            + "jooble|bayt|indeed|linkedin|lnkd|facebook|fb|instagram|twitter|x|youtube|youtu|tiktok|whatsapp|wa|t|bit|goo|google|gle|forms|"
            + "typeform|jotform|office|microsoft|wikipedia|wikidata|maps|github|gitlab|medium|apple|play|calendly|trello|notion|"
            + "example|w3|schema|cloudflare|wordpress|wixsite)\\.[a-z.]{2,10}$");
    private static final List<String> DAYS = List.of("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday");
    private static final List<String> SHORT_DAYS = List.of("mo", "tu", "we", "th", "fr", "sa", "su");

    private ContactPages() {
    }

    // ---------------------------------------------------------------- addresses

    /**
     * The addresses a page of {@code host} publishes for a role, those for applications first. jobsPage: on a careers page, an
     * address named nothing in particular still takes applications.
     */
    static List<Address> addresses(String html, String host, boolean jobsPage) {
        // What a protection script hides is not read, and what is inside the page's code is not published.
        String visible = html.replaceAll("(?is)<(script|style|noscript|template)\\b.*?</\\1>", " ").replaceAll("(?s)<!--.*?-->", " ");
        Map<String, Address> out = new LinkedHashMap<>();
        Matcher m = EMAIL.matcher((visible.replaceAll("(?i)mailto:", " ") + "\n" + Text.htmlToText(visible)).toLowerCase(Locale.ROOT));
        while (m.find()) {
            String email = m.group().replaceAll("\\.+$", "");
            String domain = email.substring(email.indexOf('@') + 1);
            String local = email.substring(0, email.indexOf('@'));
            if (FILE.matcher(email).find() || !takesMail(email) || !sameSite(domain, host) && !FREE_MAIL.contains(domain)) {
                continue;
            }
            if (RECRUITMENT.matcher(local).find()) {
                out.put(email, new Address(email, "recruitment"));
            } else if (GENERAL.matcher(local).matches() || companyBox(local, host)) {
                out.putIfAbsent(email, new Address(email, jobsPage && asksForCv(visible, email) ? "recruitment" : "general"));
            }
        }
        return out.values().stream().sorted(Comparator.comparing((Address a) -> !"recruitment".equals(a.kind()))).limit(6).toList();
    }

    /**
     * The addresses of this company on a page or in a search result that is not its own: at its domain, at a domain with its
     * name, or a free mailbox with its name in it (« redtic.recrutement@gmail.com »). A person's own address is left out.
     */
    static List<Address> mentioned(String html, String companyKey, String domain) {
        String visible = html.replaceAll("(?is)<(script|style|noscript|template)\\b.*?</\\1>", " ").replaceAll("(?s)<!--.*?-->", " ");
        Map<String, Address> out = new LinkedHashMap<>();
        Matcher m = EMAIL.matcher((visible.replaceAll("(?i)mailto:", " ") + "\n" + Text.htmlToText(visible)).toLowerCase(Locale.ROOT));
        while (m.find()) {
            String email = m.group().replaceAll("\\.+$", "");
            String at = email.substring(email.indexOf('@') + 1);
            String local = email.substring(0, email.indexOf('@'));
            boolean free = FREE_MAIL.contains(at);
            boolean theirs = free ? local.replaceAll("[^a-z0-9]", "").contains(companyKey.replace(" ", "")) && companyKey.length() >= 4
                    : sameSite(at, domain) || domain.isBlank() && belongs(at, companyKey);
            if (FILE.matcher(email).find() || !takesMail(email) || !theirs) {
                continue;
            }
            if (RECRUITMENT.matcher(local).find()) {
                out.put(email, new Address(email, "recruitment"));
            } else if (free || GENERAL.matcher(local).matches()) {
                out.putIfAbsent(email, new Address(email, "general"));
            }
        }
        return out.values().stream().sorted(Comparator.comparing((Address a) -> !"recruitment".equals(a.kind()))).limit(4).toList();
    }

    /** Addresses that take no application, whatever is said around them. */
    static boolean takesMail(String email) {
        return !NOT_FOR_APPLICATIONS.matcher(email).matches() && !email.endsWith("@example.com") && !email.contains("sentry")
                && !email.contains("wixpress") && !email.startsWith("exemple@") && !email.startsWith("example@") && !email.startsWith("votre");
    }

    static final Pattern NOT_FOR_APPLICATIONS = Pattern.compile("^(?:no[._-]?reply|do[._-]?not[._-]?reply|ne[._-]?pas[._-]?repondre"
            + "|mailer-daemon|postmaster|bounces?|abuse|webmaster|privacy|rgpd|gdpr|dpo|donnees[._-]?personnelles|unsubscribe"
            + "|newsletters?|press|presse|legal|accommodations?|accessibility|support|helpdesk)(?:[._+-].*)?@.*");

    /** The address says it is for applications (« rh@ », « recrutement@ »). */
    static boolean recruits(String email) {
        return RECRUITMENT.matcher(email.substring(0, Math.max(0, email.indexOf('@')))).find();
    }

    /** « vermeg@gmail.com » on vermeg.com: the company's own box. */
    private static boolean companyBox(String local, String host) {
        String label = label(host);
        return label.length() >= 4 && local.replaceAll("[^a-z0-9]", "").contains(label.replaceAll("[^a-z0-9]", ""));
    }

    private static boolean asksForCv(String html, String email) {
        String text = Facts.norm(Text.htmlToText(html));
        int at = text.indexOf(email);
        return at >= 0 && Pattern.compile("\\bcv\\b|candidature|postul|\\bapply|application").matcher(text.substring(Math.max(0, at - 250),
                Math.min(text.length(), at + 60))).find();
    }

    // ---------------------------------------------------------------- links

    /** The careers page first, then the contact page: at most {@code max} links of the same site. */
    static List<String> links(String html, String base, int max) {
        Map<String, Integer> found = new LinkedHashMap<>();
        String host = host(base);
        Matcher m = LINK.matcher(html);
        while (m.find()) {
            String url = resolve(base, Text.decodeEntities(m.group(1)).strip());
            if (url == null || !sameSite(host(url), host) || FILE.matcher(url.toLowerCase(Locale.ROOT)).find()) {
                continue;
            }
            String words = (URI.create(url).getPath() + " " + Text.htmlToText(m.group(2))).toLowerCase(Locale.ROOT);
            int rank = JOBS_PAGE.matcher(words).find() ? 0 : CONTACT_PAGE.matcher(words).find() ? words.contains("contact") ? 1 : 2 : 9;
            if (rank < 9 && !strip(url).equals(strip(base))) {
                found.merge(strip(url), rank, Math::min);
            }
        }
        return found.entrySet().stream().sorted(Map.Entry.comparingByValue()).limit(max).map(Map.Entry::getKey).toList();
    }

    private static final Pattern ACTIVITY_PAGE = Pattern.compile("service|solution|expertise|m[eé]tier|activit|produit|product|technolog|savoir[- _]?faire|"
            + "about|[aà][- _]propos|qui[- _]sommes|entreprise|company");

    /** The pages that say what the company does, then its careers page. */
    static List<String> activity(String html, String base, int max) {
        Map<String, Integer> found = new LinkedHashMap<>();
        Matcher m = LINK.matcher(html);
        while (m.find()) {
            String url = resolve(base, Text.decodeEntities(m.group(1)).strip());
            if (url == null || !sameSite(host(url), host(base)) || FILE.matcher(url.toLowerCase(Locale.ROOT)).find() || strip(url).equals(strip(base))) {
                continue;
            }
            String words = (URI.create(url).getPath() + " " + Text.htmlToText(m.group(2))).toLowerCase(Locale.ROOT);
            int rank = JOBS_PAGE.matcher(words).find() ? 1 : ACTIVITY_PAGE.matcher(words).find() ? words.contains("propos") || words.contains("about") ? 0 : 2 : 9;
            if (rank < 9) {
                found.merge(strip(url), rank, Math::min);
            }
        }
        return found.entrySet().stream().sorted(Map.Entry.comparingByValue()).limit(max).map(Map.Entry::getKey).toList();
    }

    static boolean jobsPage(String url) {
        return JOBS_PAGE.matcher(url.toLowerCase(Locale.ROOT)).find();
    }

    /** The company's own site among the links a text gives: never a job board, a social network or a form. */
    static String officialSite(String text, String companyKey) {
        Matcher m = Pattern.compile("(?:https?://|www\\.)[^\\s<>\"')\\]]+", Pattern.CASE_INSENSITIVE).matcher(text == null ? "" : text);
        while (m.find()) {
            String url = m.group().replaceAll("[.,;:]+$", "");
            String site = root(url.toLowerCase(Locale.ROOT).startsWith("http") ? url : "https://" + url);
            if (site != null && belongs(host(site), companyKey)) {
                return site;
            }
        }
        return null;
    }

    /** True when the site's name is the company's (« vermeg.com » and « vermeg »): one significant word of the name, or its letters. */
    static boolean belongs(String host, String companyKey) {
        if (host == null || host.isBlank() || NOT_OFFICIAL.matcher(host).find()) {
            return false;
        }
        String label = label(host).replaceAll("[^a-z0-9]", "");
        String joined = companyKey.replace(" ", "");
        if (label.length() >= 3 && (joined.contains(label) || label.contains(joined) && joined.length() >= 3)) {
            return true;
        }
        for (String w : companyKey.split(" ")) {
            if (w.length() >= 5 && label.contains(w)) {
                return true;
            }
        }
        return false;
    }

    static boolean publishesForOthers(String host) {
        return host == null || NOT_OFFICIAL.matcher(host).find();
    }

    // ---------------------------------------------------------------- what the site says of itself

    /** True when the page names the company: every significant word of its name, in the title or the text. */
    static boolean names(String html, String companyKey) {
        if (companyKey.isBlank()) {
            return false;
        }
        Matcher title = Pattern.compile("<title[^>]*>([\\s\\S]*?)</title>", Pattern.CASE_INSENSITIVE).matcher(html);
        String head = title.find() ? Text.decodeEntities(title.group(1)) : "";
        String text = " " + Facts.norm(head + " " + Text.htmlToText(html)).replaceAll("[^a-z0-9]+", " ") + " ";
        List<String> words = java.util.Arrays.stream(companyKey.split(" ")).filter(w -> w.length() >= 4).toList();
        return text.contains(" " + companyKey + " ") || words.size() >= 2 && words.stream().allMatch(w -> text.contains(" " + w));
    }

    static boolean tunisian(String html) {
        return Pattern.compile("\\b(?:tunis|tunisie|tunisia|tunisian|tunisien|sfax|sousse|ariana|\\+216|00216|216)\\b")
                .matcher(Facts.norm(Text.htmlToText(html))).find();
    }

    /** {"days":[1,2,3,4,5],"from":"08:30","to":"17:30"} from the opening hours the page states as data (schema.org), or null. */
    static ObjectNode hours(String html) {
        Matcher m = LD_JSON.matcher(html);
        while (m.find()) {
            try {
                ObjectNode found = hours(JSON.readTree(m.group(1).replaceAll("[\\u0000-\\u001f]+", " ")), 0);
                if (found != null) {
                    return found;
                }
            } catch (RuntimeException e) {
                // not readable: the next one
            }
        }
        return null;
    }

    private static ObjectNode hours(JsonNode node, int depth) {
        if (depth > 6) {
            return null;
        }
        if (node.isObject()) {
            Set<Integer> days = new TreeSet<>();
            List<String> from = new ArrayList<>();
            List<String> to = new ArrayList<>();
            JsonNode spec = node.path("openingHoursSpecification");
            for (JsonNode s : spec.isArray() ? spec.valueStream().toList() : spec.isObject() ? List.of(spec) : List.<JsonNode>of()) {
                JsonNode d = s.path("dayOfWeek");
                for (JsonNode x : d.isArray() ? d.valueStream().toList() : List.of(d)) {
                    int i = DAYS.indexOf(x.asString("").toLowerCase(Locale.ROOT).replaceAll(".*/", ""));
                    if (i >= 0) {
                        days.add(i + 1);
                    }
                }
                from.add(s.path("opens").asString(""));
                to.add(s.path("closes").asString(""));
            }
            JsonNode plain = node.path("openingHours");
            for (JsonNode s : plain.isArray() ? plain.valueStream().toList() : plain.isString() ? List.of(plain) : List.<JsonNode>of()) {
                Matcher h = Pattern.compile("(?i)(mo|tu|we|th|fr|sa|su)(?:\\s*-\\s*(mo|tu|we|th|fr|sa|su))?\\w*[ ,]+(\\d{1,2}:\\d{2})\\s*-\\s*(\\d{1,2}:\\d{2})")
                        .matcher(s.asString(""));
                while (h.find()) {
                    int a = SHORT_DAYS.indexOf(h.group(1).toLowerCase(Locale.ROOT));
                    int b = h.group(2) == null ? a : SHORT_DAYS.indexOf(h.group(2).toLowerCase(Locale.ROOT));
                    for (int i = a; i <= Math.max(a, b); i++) {
                        days.add(i + 1);
                    }
                    from.add(h.group(3));
                    to.add(h.group(4));
                }
            }
            String opens = from.stream().map(ContactPages::time).filter(t -> t != null).min(Comparator.naturalOrder()).orElse(null);
            String closes = to.stream().map(ContactPages::time).filter(t -> t != null).max(Comparator.naturalOrder()).orElse(null);
            if (!days.isEmpty() && opens != null && closes != null && opens.compareTo("06:00") >= 0 && closes.compareTo(opens) > 0) {
                ObjectNode out = JSON.createObjectNode();
                days.forEach(out.putArray("days")::add);
                return out.put("from", opens).put("to", closes);
            }
        }
        if (node.isObject() || node.isArray()) {
            for (JsonNode child : node) {
                ObjectNode found = hours(child, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static String time(String value) {
        Matcher m = Pattern.compile("^(\\d{1,2}):(\\d{2})").matcher(value == null ? "" : value.strip());
        return m.find() && Integer.parseInt(m.group(1)) < 24 ? String.format(Locale.ROOT, "%02d:%s", Integer.parseInt(m.group(1)), m.group(2)) : null;
    }

    // ---------------------------------------------------------------- addresses of pages

    /** The name a site was registered under: « careers.vermeg.com.tn » → « vermeg ». */
    static String label(String host) {
        String[] p = registered(host).split("\\.");
        return p.length == 0 ? "" : p[0];
    }

    /** « careers.vermeg.com.tn » → « vermeg.com.tn ». */
    static String registered(String host) {
        String h = (host == null ? "" : host).toLowerCase(Locale.ROOT).replaceAll("^www\\.", "");
        String[] p = h.split("\\.");
        int keep = p.length >= 3 && Set.of("com", "co", "org", "net", "gov", "ens", "ind", "fin", "info", "nat", "intl", "tourism", "perso")
                .contains(p[p.length - 2]) && p[p.length - 1].length() == 2 ? 3 : 2;
        return p.length <= keep ? h : String.join(".", java.util.Arrays.copyOfRange(p, p.length - keep, p.length));
    }

    static boolean sameSite(String a, String b) {
        return a != null && b != null && !a.isBlank() && registered(a).equals(registered(b));
    }

    static String host(String url) {
        try {
            String h = URI.create(url).getHost();
            return h == null ? "" : h.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    /** « https://www.vermeg.com/fr/x?y » → « https://www.vermeg.com/ »; null when it is not an address. */
    static String root(String url) {
        String h = host(url);
        return h.isEmpty() || !h.contains(".") ? null : (url.toLowerCase(Locale.ROOT).startsWith("http://") ? "http://" : "https://") + h + "/";
    }

    private static String resolve(String base, String href) {
        if (href.isBlank() || href.matches("(?i)(?:mailto|tel|javascript|data|whatsapp):.*")) {
            return null;
        }
        try {
            URI u = URI.create(base).resolve(href.replace(" ", "%20"));
            return u.getHost() == null || u.getScheme() == null || !u.getScheme().startsWith("http") ? null : u.toString();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String strip(String url) {
        return url.replaceAll("#.*$", "").replaceAll("\\?(?:utm|fbclid).*$", "").replaceAll("/+$", "");
    }

    /** The sites a Keejob company page links to, the job board and the social networks left out. */
    static Set<String> outside(String html, String base) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = LINK.matcher(html);
        while (m.find()) {
            String url = resolve(base, Text.decodeEntities(m.group(1)).strip());
            if (url != null && !sameSite(host(url), host(base)) && !publishesForOthers(host(url))) {
                out.add(root(url));
            }
        }
        return out;
    }
}
