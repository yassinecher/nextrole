package tn.nextrole.career.search;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tn.nextrole.career.apply.Facts;
import tn.nextrole.career.clients.AiClient;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.ApiException;
import tools.jackson.databind.JsonNode;

/**
 * « Ajouter une entreprise » (the user, 2026-12-16): when the job sites give no offer of a company, the offers it publishes
 * itself are looked for, and join the index like the others (Offres, its page, the automatic search). Read in this order:
 * <ol>
 * <li>the public job boards of Lever, Greenhouse, Workable, Ashby and Recruitee, through their documented APIs;</li>
 * <li>its careers pages, where robots.txt allows it, and their schema.org JobPosting;</li>
 * <li>a careers page without them, read by the AI, which keeps only the offers whose title the page writes.</li>
 * </ol>
 * Without a known site, one web search through the provider gives its careers pages. Job boards and social networks are never
 * opened from here: their offers come through the usual sources.
 */
@Service
public class CompanyOffers {

    /** where: « site », « lever »… the first place that gave offers; « none » when nothing was found. */
    public record Result(int found, int added, String where) {
        static final Result NONE = new Result(0, 0, "none");
    }

    private static final Logger log = LoggerFactory.getLogger(CompanyOffers.class);
    /** Careers pages read, then offer pages read from them. */
    private static final int CAREERS = 3;
    private static final int DETAILS = 12;
    private static final int MAX = 30;
    private static final Pattern HREF = Pattern.compile("href\\s*=\\s*[\"']([^\"'#]+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATS = Pattern.compile(
            "https?://(jobs\\.lever\\.co|(?:job-)?boards\\.greenhouse\\.io|apply\\.workable\\.com|jobs\\.ashbyhq\\.com)/([A-Za-z0-9._-]+)"
                    + "|https?://([a-z0-9-]+)\\.recruitee\\.com", Pattern.CASE_INSENSITIVE);
    private static final Pattern OFFER_PATH = Pattern.compile("offre|offer|job|poste|emploi|vacanc|position|opening|recrut|career|carri",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CAREERS_PATH = Pattern.compile(
            "open-?positions|/positions|opportunit|vacanc|nos-offres|offres-d-?emploi|/offres|/jobs|career|carri[eè]re|recrut|join-?us|rejoign",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern FILE = Pattern.compile("\\.(?:png|jpe?g|gif|svg|webp|css|js|pdf|zip|ico|woff2?)(?:$|\\?)|/wp-json/|/feed/?$",
            Pattern.CASE_INSENSITIVE);
    /** Never opened from here (robots, terms): their offers come through the usual sources. */
    private static final Pattern BOARDS = Pattern.compile(
            "linkedin\\.|indeed\\.|bayt\\.|facebook\\.|google\\.|glassdoor\\.|keejob\\.|tanitjobs\\.|tunisietravail\\.|emploi\\.tn|welcometothejungle\\.");
    private static final String SYSTEM = """
            Tu lis les pages carrières d’une entreprise. Réponds en JSON :
            {"jobs":[{"title":"","url":"","location":"","contract":"","text":""}]}
            - jobs : les offres d’emploi ouvertes que les pages publient, 15 au plus. Une page qui ne publie aucune offre : {"jobs":[]}.
            - title : l’intitulé du poste écrit exactement comme dans la page.
            - url : le lien de cette offre, pris dans les LIENS de la page ; vide si la page n’en donne pas.
            - location, contract : comme la page les écrit, vides sinon.
            - text : la description de l’offre avec les mots de la page (missions, profil, compétences), 1200 caractères au plus.
            N’invente rien : une offre que les pages ne nomment pas n’existe pas.""";

    private final Fetcher fetcher;
    private final JobRepository jobs;
    private final WebSearch web;
    private final AiClient ai;
    private final Rls rls;

    @org.springframework.beans.factory.annotation.Autowired
    CompanyOffers(JobRepository jobs, WebSearch web, AiClient ai, Rls rls) {
        this(Fetcher.shared(), jobs, web, ai, rls);
    }

    CompanyOffers(Fetcher fetcher, JobRepository jobs, WebSearch web, AiClient ai, Rls rls) {
        this.fetcher = fetcher;
        this.jobs = jobs;
        this.web = web;
        this.ai = ai;
        this.rls = rls;
    }

    /** Its offers, looked for now and saved in the index. Some seconds; never inside a transaction. */
    public Result find(CompanyContacts.Company company) {
        if (company == null || !Companies.named(company.key())) {
            return Result.NONE;
        }
        Map<String, Sources.Found> found = new LinkedHashMap<>();
        String where = "none";
        Set<String> careers = new LinkedHashSet<>();
        Set<String> boards = new LinkedHashSet<>();
        String site = company.site() != null ? company.site() : siteOf(company);
        if (site != null) {
            try {
                String home = fetcher.page(site, null).text();
                links(home, site, careers, boards);
            } catch (IOException | RuntimeException e) {
                log.debug("A company's site does not answer: {}", e.getMessage());
            }
        }
        if (careers.isEmpty() && boards.isEmpty() && web.on()) {
            fromTheWeb(company, careers, boards);
        }
        for (String board : boards) {
            List<Sources.Found> got = board(board, company);
            if (!got.isEmpty() && "none".equals(where)) {
                where = ContactPages.host(board).replaceAll("^(?:jobs|job-boards|boards|apply)\\.|\\.(?:co|io|com)$", "");
            }
            got.forEach(f -> found.putIfAbsent(f.key(), f));
        }
        int read = 0;
        for (String page : careers) {
            if (read++ >= CAREERS || found.size() >= MAX) {
                break;
            }
            int before = found.size();
            careersPage(page, company, found, boards);
            if (found.size() > before && "none".equals(where)) {
                where = "site";
            }
        }
        List<Sources.Found> all = found.values().stream().limit(MAX).toList();
        int added = all.isEmpty() ? 0 : rls.asSystem(() -> jobs.insert(null, all));
        log.info("Offers of one company looked for: {} found, {} new ({})", all.size(), added, where);
        return new Result(all.size(), added, where);
    }

    // ---------------------------------------------------------------- where to look

    /** The careers pages of its own site, and the job boards it links to. */
    private static void links(String html, String base, Set<String> careers, Set<String> boards) {
        Matcher a = ATS.matcher(html == null ? "" : html);
        while (a.find()) {
            boards.add(a.group());
        }
        for (String url : ContactPages.activity(html == null ? "" : html, base, 12)) {
            if (ContactPages.jobsPage(url)) {
                careers.add(url);
            }
        }
        // « /open-positions », « /nos-offres »: named by their address only
        for (String url : sameSite(html, base)) {
            String path = URI.create(url).getPath();
            if (path != null && CAREERS_PATH.matcher(path).find() && careers.size() < 4) {
                careers.add(url.replaceAll("/$", ""));
            }
        }
        if (careers.isEmpty()) {
            // The careers page may be named only by its link's words
            ContactPages.activity(html == null ? "" : html, base, 6).stream().limit(2).forEach(careers::add);
        }
    }

    /** « contact@proxym-group.com »: the domain of one of its addresses, when it carries the company's name, is its site. */
    private static String siteOf(CompanyContacts.Company company) {
        for (CompanyContacts.Contact c : company.contacts()) {
            String domain = c.email() == null ? "" : c.email().substring(c.email().indexOf('@') + 1).toLowerCase(Locale.ROOT);
            if (domain.contains(".") && !BOARDS.matcher(domain).find() && ContactPages.belongs(domain, company.key())) {
                return "https://" + domain + "/";
            }
        }
        return null;
    }

    /** « "Vermeg" offre d'emploi »: its own pages and its job boards among the results; nothing else is opened. */
    private void fromTheWeb(CompanyContacts.Company company, Set<String> careers, Set<String> boards) {
        Optional<List<WebSearch.Hit>> hits = web.ask("\"" + company.name().replace("\"", " ") + "\" offre d'emploi carrière", true, false);
        for (WebSearch.Hit h : hits.orElse(List.of())) {
            String host = ContactPages.host(h.url());
            if (BOARDS.matcher(host).find()) {
                continue;
            }
            Matcher a = ATS.matcher(h.url());
            if (a.find()) {
                boards.add(a.group());
            } else if (ContactPages.belongs(host, company.key()) && (ContactPages.jobsPage(h.url()) || OFFER_PATH.matcher(h.url()).find())) {
                careers.add(h.url());
            }
        }
    }

    // ---------------------------------------------------------------- the public job boards

    private List<Sources.Found> board(String url, CompanyContacts.Company company) {
        Matcher m = ATS.matcher(url);
        if (!m.find()) {
            return List.of();
        }
        String host = m.group(1) == null ? "recruitee.com" : m.group(1).toLowerCase(Locale.ROOT);
        String slug = m.group(1) == null ? m.group(3) : m.group(2);
        List<Sources.Found> out = new ArrayList<>();
        try {
            if (host.equals("jobs.lever.co")) {
                for (JsonNode j : fetcher.api("https://api.lever.co/v0/postings/" + slug + "?mode=json")) {
                    out.add(found(company, "Lever", j.path("text").asString(""), j.path("hostedUrl").asString(""),
                            j.path("categories").path("location").asString(""), j.path("descriptionPlain").asString("") + "\n" + lists(j),
                            j.path("categories").path("commitment").asString(""), j.path("workplaceType").asString("").equals("remote"),
                            millis(j.path("createdAt").asLong(0))));
                }
            } else if (host.endsWith("greenhouse.io")) {
                for (JsonNode j : fetcher.api("https://boards-api.greenhouse.io/v1/boards/" + slug + "/jobs?content=true").path("jobs")) {
                    out.add(found(company, "Greenhouse", j.path("title").asString(""), j.path("absolute_url").asString(""),
                            j.path("location").path("name").asString(""), Text.htmlToText(Text.decodeEntities(j.path("content").asString(""))), "",
                            false, Text.date(j.path("updated_at").asString(""))));
                }
            } else if (host.equals("apply.workable.com")) {
                for (JsonNode j : fetcher.api("https://apply.workable.com/api/v1/widget/accounts/" + slug).path("jobs")) {
                    out.add(found(company, "Workable", j.path("title").asString(""), j.path("url").asString(""),
                            String.join(", ", j.path("city").asString(""), j.path("country").asString("")).replaceAll("^, |, $", ""),
                            Text.htmlToText(j.path("description").asString("")), j.path("employment_type").asString(""),
                            j.path("telecommuting").asBoolean(false), Text.date(j.path("published_on").asString(""))));
                }
            } else if (host.equals("jobs.ashbyhq.com")) {
                for (JsonNode j : fetcher.api("https://api.ashbyhq.com/posting-api/job-board/" + slug).path("jobs")) {
                    out.add(found(company, "Ashby", j.path("title").asString(""), j.path("jobUrl").asString(""), j.path("location").asString(""),
                            j.path("descriptionPlain").asString(""), j.path("employmentType").asString(""), j.path("isRemote").asBoolean(false),
                            Text.date(j.path("publishedAt").asString(""))));
                }
            } else {
                for (JsonNode j : fetcher.api("https://" + slug + ".recruitee.com/api/offers/").path("offers")) {
                    out.add(found(company, "Recruitee", j.path("title").asString(""), j.path("careers_url").asString(""),
                            j.path("location").asString(""), Text.htmlToText(j.path("description").asString("") + "\n" + j.path("requirements").asString("")),
                            j.path("employment_type_code").asString(""), j.path("remote").asBoolean(false), Text.date(j.path("created_at").asString(""))));
                }
            }
        } catch (IOException | RuntimeException e) {
            log.debug("A company's job board not read: {}", e.getMessage());
        }
        return out.stream().filter(f -> f != null).limit(MAX).toList();
    }

    private static String lists(JsonNode lever) {
        StringBuilder b = new StringBuilder();
        lever.path("lists").forEach(l -> b.append(l.path("text").asString("")).append("\n").append(Text.htmlToText(l.path("content").asString(""))).append("\n"));
        return b.toString();
    }

    private static LocalDate millis(long at) {
        return at <= 0 ? null : LocalDate.ofInstant(Instant.ofEpochMilli(at), ZoneOffset.UTC);
    }

    // ---------------------------------------------------------------- its own pages

    /** One careers page: its structured offers, those of the offer pages it links to, or what the AI reads in it. */
    private void careersPage(String page, CompanyContacts.Company company, Map<String, Sources.Found> found, Set<String> boards) {
        String html;
        try {
            html = fetcher.page(page, null).text();
        } catch (IOException | RuntimeException e) {
            log.debug("A careers page not read: {}", e.getMessage());
            return;
        }
        Matcher a = ATS.matcher(html);
        while (a.find()) {
            if (boards.add(a.group())) {
                board(a.group(), company).forEach(f -> found.putIfAbsent(f.key(), f));
            }
        }
        posting(html, page, company).ifPresent(f -> found.putIfAbsent(f.key(), f));
        List<String> offers = offerLinks(html, page);
        int read = 0;
        int before = found.size();
        for (String url : offers) {
            if (read++ >= DETAILS || found.size() >= MAX) {
                break;
            }
            try {
                posting(fetcher.page(url, null).text(), url, company).ifPresent(f -> found.putIfAbsent(f.key(), f));
            } catch (IOException | RuntimeException e) {
                log.debug("An offer page not read: {}", e.getMessage());
            }
        }
        if (found.size() == before) {
            byTheAi(html, page, sameSite(html, page), company).forEach(f -> found.putIfAbsent(f.key(), f));
        }
    }

    private static Optional<Sources.Found> posting(String html, String url, CompanyContacts.Company company) {
        JsonNode p = Text.jobPosting(html);
        if (p == null) {
            return Optional.empty();
        }
        Sources.Found f = Sources.fromPosting(p, key(url), "Site de l’entreprise", url, null);
        return f.title().isBlank() ? Optional.empty()
                : Optional.of(Sources.job(f.key(), f.source(), zone(f.location()), f.title(), company.name(), f.location(), f.url(), f.description(),
                f.employmentType(), f.remote(), f.applyEmail(), f.postedAt(), f.validThrough()));
    }

    /** Every page link of the same site, absolute, without files and anchors. */
    private static List<String> sameSite(String html, String page) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = HREF.matcher(html == null ? "" : html);
        String host = ContactPages.host(page).replaceFirst("^www\\.", "");
        while (m.find()) {
            String url = ContactPages.resolve(page, Text.decodeEntities(m.group(1)).strip());
            if (url != null && ContactPages.host(url).replaceFirst("^www\\.", "").equals(host) && !FILE.matcher(url).find()
                    && !url.replaceAll("/$", "").equals(page.replaceAll("/$", ""))) {
                out.add(url);
            }
        }
        return List.copyOf(out);
    }

    /** The links of a careers page that lead to one offer each, on the same site. */
    private static List<String> offerLinks(String html, String page) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = HREF.matcher(html);
        String host = ContactPages.host(page);
        while (m.find()) {
            String url = ContactPages.resolve(page, Text.decodeEntities(m.group(1)).strip());
            if (url == null || !ContactPages.host(url).equals(host) || url.equals(page)) {
                continue;
            }
            String path = URI.create(url).getPath();
            // « /carrieres/developpeur-java-h-f » : deeper than the careers page, and named like an offer
            if (path != null && path.length() > URI.create(page).getPath().length() + 3 && OFFER_PATH.matcher(path).find()) {
                out.add(url);
            }
        }
        return List.copyOf(out);
    }

    private List<Sources.Found> byTheAi(String html, String page, List<String> links, CompanyContacts.Company company) {
        String text = Text.cut(Text.htmlToText(html), 12000);
        if (text.length() < 200) {
            return List.of();
        }
        String user = "ENTREPRISE : " + company.name() + "\nPAGE " + page + "\n" + text + "\nLIENS :\n" + String.join("\n", links.stream().limit(80).toList());
        JsonNode data;
        try {
            data = ai.chat("company.jobs", List.of(new AiClient.Message("system", SYSTEM), new AiClient.Message("user", user)), 2500, 0.1, true,
                    List.of()).data();
        } catch (RuntimeException e) {
            log.warn("A careers page was not read by the AI: {}", e instanceof ApiException refusal ? refusal.code() : e.toString());
            return List.of();
        }
        String n = Facts.norm(text);
        List<Sources.Found> out = new ArrayList<>();
        for (JsonNode j : data == null ? List.<JsonNode>of() : data.path("jobs").valueStream().toList()) {
            String title = j.path("title").asString("").strip();
            // Only an offer the page writes: a title the AI made up is dropped
            if (title.length() < 4 || !n.contains(Facts.norm(title))) {
                continue;
            }
            String url = j.path("url").asString("").strip();
            boolean own = links.contains(url);
            String link = own ? url : page + (page.contains("#") ? "" : "#" + Facts.norm(title).replace(' ', '-'));
            String about = j.path("text").asString("").strip();
            if (own && about.length() < 300 && out.size() < DETAILS) {
                // The list gives the title only: the offer's own page says what it asks
                try {
                    about = Text.cut(Text.htmlToText(fetcher.page(url, null).text()), 6000);
                } catch (IOException | RuntimeException e) {
                    log.debug("An offer page not read: {}", e.getMessage());
                }
            }
            out.add(found(company, "Site de l’entreprise", title, link, j.path("location").asString(""), about, j.path("contract").asString(""), false, null));
            if (out.size() >= 15) {
                break;
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- one offer

    private static Sources.Found found(CompanyContacts.Company company, String source, String title, String url, String location,
                                       String description, String contract, boolean remote, LocalDate postedAt) {
        if (title == null || title.isBlank() || url == null || !url.startsWith("http")) {
            return null;
        }
        return Sources.job(key(url), source, zone(location), Text.decodeEntities(title.strip()), company.name(), location == null ? "" : location.strip(), url,
                description == null ? "" : description.strip(), contract, remote, Text.applyEmail(description), postedAt, null);
    }

    private static String key(String url) {
        return "company:" + url.toLowerCase(Locale.ROOT).replaceAll("^https?://(www\\.)?", "").replaceAll("[?].*$", "");
    }

    /** A Tunisian company's offer that names no place is in Tunisia. */
    private static String zone(String location) {
        return location == null || location.isBlank() || Sources.TUNISIA.matcher(location).find() ? "tunisia" : "world";
    }
}
