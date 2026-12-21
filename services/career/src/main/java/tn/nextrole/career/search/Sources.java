package tn.nextrole.career.search;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tn.nextrole.career.apply.Facts;
import tools.jackson.databind.JsonNode;

/**
 * The job boards and public job APIs of the deep search (from Job Hunter's sources, by way of
 * career-platform). Tunisian boards, each read the way its robots.txt allows:
 * <ul>
 * <li>Keejob publishes llms-full.txt, a list of every active offer for AI tools, and each offer in Markdown;</li>
 * <li>Tanitjobs forbids robots on its keyword search, so its job list is read from its sitemap;</li>
 * <li>TunisieTravail is read from its RSS feed;</li>
 * <li>LinkedIn and Indeed only through Apify's API ({@link Apify}), never directly.</li>
 * </ul>
 * World: documented public APIs of remote-job boards. Only offers whose title matches the members'
 * keywords are opened, each once, within a page budget.
 */
final class Sources {

    record Found(String key, String source, String zone, String title, String company, String location, String url,
                 String description, String employmentType, boolean remote, String applyEmail, LocalDate postedAt,
                 LocalDate validThrough, String companyPage, String companySite) {

        /** Where the source says more of the company: its page there, and its official site. */
        Found with(String page, String site) {
            return new Found(key, source, zone, title, company, location, url, description, employmentType, remote, applyEmail, postedAt,
                    validThrough, page == null || page.length() > 400 ? null : page, site == null || site.length() > 300 ? null : site);
        }
    }

    /** A shared limit on new pages per run: a few dozen pages, never a whole site. */
    static final class Budget {
        private final int max;
        private int left;
        private boolean warned;
        private final Consumer<String> log;

        Budget(int max, Consumer<String> log) {
            this.max = max;
            this.left = max;
            this.log = log;
        }

        synchronized boolean take() {
            if (left > 0) {
                left--;
                return true;
            }
            if (!warned) {
                log.accept("Limite de " + max + " nouvelles pages atteinte : la suite au prochain passage");
                warned = true;
            }
            return false;
        }

        int used() {
            return max - left;
        }

        synchronized int left() {
            return left;
        }
    }

    record Options(List<String> keywords, int maxAgeDays, Predicate<String> known, Budget budget, Consumer<String> log,
                   Apify apify) {
    }

    interface Source {
        String name();

        boolean world();

        List<Found> run(Fetcher fetcher, Options o) throws IOException;

        /** Read through Apify: paid, so not on every pass. */
        default boolean apify() {
            return false;
        }
    }

    static final Pattern TUNISIA = Pattern.compile(
            "\\b(tunis|tunisie|tunisia|sfax|sousse|ariana|monastir|nabeul|bizerte|gab[eè]s|kairouan|ben arous|la marsa|lac \\d|berges du lac|hammamet|mahdia|manouba)\\b",
            Pattern.CASE_INSENSITIVE);

    private Sources() {
    }

    static List<Source> all() {
        return List.of(source("Keejob", false, Sources::keejob), source("Tanitjobs", false, Sources::tanitjobs),
                source("TunisieTravail", false, Sources::tunisieTravail), source("Remotive", true, Sources::remotive),
                source("RemoteOK", true, Sources::remoteOk), source("Jobicy", true, Sources::jobicy),
                source("Arbeitnow", true, Sources::arbeitnow), source("Himalayas", true, Sources::himalayas),
                viaApify("LinkedIn", false, (f, o) -> linkedinJobs(o.apify().linkedin(o.keywords()), o.maxAgeDays())),
                viaApify("Indeed", true, (f, o) -> indeedJobs(o.apify().indeed(o.keywords()), o.maxAgeDays(), LocalDate.now())));
    }

    private static Source viaApify(String name, boolean world, Run run) {
        Source plain = source(name, world, run);
        return new Source() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public boolean world() {
                return world;
            }

            @Override
            public List<Found> run(Fetcher fetcher, Options o) throws IOException {
                return plain.run(fetcher, o);
            }

            @Override
            public boolean apify() {
                return true;
            }
        };
    }

    // ---------------------------------------------------------------- LinkedIn and Indeed, through Apify

    /** The items of Apify's LinkedIn jobs actor (curious_coder~linkedin-jobs-scraper). */
    static List<Found> linkedinJobs(Iterable<JsonNode> items, int maxAgeDays) {
        List<Found> out = new ArrayList<>();
        for (JsonNode j : items) {
            String title = j.path("title").asString("");
            String url = j.path("link").asString("");
            String id = blankTo(j.path("id").asString(""), url);
            if (title.isBlank() || url.isBlank() || id.isBlank()) {
                continue;
            }
            String description = blankTo(j.path("descriptionText").asString(""), Text.htmlToText(j.path("descriptionHtml").asString("")));
            LocalDate posted = Text.date(j.path("postedAt").asString(""));
            if (!Text.recent(posted, maxAgeDays)) {
                continue;
            }
            out.add(job("linkedin:" + id, "LinkedIn", null, title, j.path("companyName").asString(""), j.path("location").asString(""),
                    url, description, j.path("employmentType").asString(""), j.path("workRemoteAllowed").asBoolean(false),
                    Text.applyEmail(description), posted, null)
                    .with(null, ContactPages.root(j.path("companyWebsite").asString(""))));
        }
        return out;
    }

    /** The items of Apify's Indeed actor (misceres~indeed-scraper); its dates are relative (« 3 days ago »). */
    static List<Found> indeedJobs(Iterable<JsonNode> items, int maxAgeDays, LocalDate today) {
        List<Found> out = new ArrayList<>();
        for (JsonNode j : items) {
            String title = j.path("positionName").asString("");
            String url = j.path("url").asString("");
            String id = blankTo(j.path("id").asString(""), url);
            if (j.has("error") || title.isBlank() || url.isBlank() || id.isBlank()) {
                continue;
            }
            LocalDate posted = relativeDate(j.path("postedAt").asString(""), today);
            if (!Text.recent(posted, maxAgeDays)) {
                continue;
            }
            String location = j.path("location").asString("");
            JsonNode type = j.path("jobType");
            String employment = type.isArray() ? String.join(", ", strings(type)) : type.asString("");
            boolean remote = REMOTE.matcher(location + " " + String.join(" ", strings(j.path("jobSetting")))).find();
            out.add(job("indeed:" + id, "Indeed", null, title, j.path("company").asString(""), location, url,
                    blankTo(j.path("description").asString(""), Text.htmlToText(j.path("descriptionHTML").asString(""))),
                    employment, remote, null, posted, null));
        }
        return out;
    }

    private static final Pattern REMOTE = Pattern.compile("remote|t[eé]l[eé]travail|à distance", Pattern.CASE_INSENSITIVE);

    private static final Pattern AGO = Pattern.compile("(\\d+)\\+?\\s*(minute|hour|heure|day|jour|week|semaine|month|mois)");

    /** « Today », « Just posted », « 3 days ago », « il y a 30+ jours » → a date; null when unknown. */
    static LocalDate relativeDate(String text, LocalDate today) {
        String t = Facts.norm(text);
        if (t.isEmpty()) {
            return null;
        }
        if (t.contains("today") || t.contains("just") || t.contains("aujourd") || t.contains("instant")) {
            return today;
        }
        Matcher m = AGO.matcher(t);
        if (m.find()) {
            int n = Integer.parseInt(m.group(1));
            return switch (m.group(2)) {
                case "minute", "hour", "heure" -> today;
                case "week", "semaine" -> today.minusWeeks(n);
                case "month", "mois" -> today.minusMonths(n);
                default -> today.minusDays(n);
            };
        }
        return Text.date(text);
    }

    @FunctionalInterface
    private interface Run {
        List<Found> run(Fetcher fetcher, Options o) throws IOException;
    }

    private static Source source(String name, boolean world, Run run) {
        return new Source() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public boolean world() {
                return world;
            }

            @Override
            public List<Found> run(Fetcher fetcher, Options o) throws IOException {
                return run.run(fetcher, o);
            }
        };
    }

    private static boolean wanted(String title, Options o) {
        return Text.relevant(title, o.keywords());
    }

    static Found job(String key, String source, String zone, String title, String company, String location, String url,
                             String description, String employmentType, boolean remote, String applyEmail, LocalDate postedAt,
                             LocalDate validThrough) {
        String loc = Text.cut(location, 200);
        String z = zone != null ? zone : TUNISIA.matcher(loc).find() ? "tunisia" : "world";
        return new Found(Text.cut(key, 200), Text.cut(source, 60), z, Text.cut(title, 300), Text.cut(company, 200), loc,
                Text.cut(url, 800), Text.cut(description, 20000), Text.cut(employmentType, 120), remote, applyEmail, postedAt,
                validThrough, null, null);
    }

    // ---------------------------------------------------------------- schema.org JobPosting

    static Found fromPosting(JsonNode p, String key, String source, String url, String zone) {
        String description = Text.htmlToText(p.path("description").asString(""));
        JsonNode type = p.path("employmentType");
        String employment = type.isArray() ? String.join(", ", strings(type)) : type.asString("");
        return job(key, source, zone, Text.decodeEntities(p.path("title").asString("")),
                Text.decodeEntities(p.path("hiringOrganization").path("name").asString("")), Text.placeOf(p), url, description,
                employment, "TELECOMMUTE".equals(p.path("jobLocationType").asString("")), Text.applyEmail(description),
                Text.date(p.path("datePosted").asString("")), Text.date(p.path("validThrough").asString("")));
    }

    private static List<String> strings(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(x -> out.add(x.asString("")));
        return out;
    }

    // ---------------------------------------------------------------- Keejob

    private static final Pattern KEEJOB_LINE = Pattern.compile(
            "^- \\[(.+?)\\]\\((https://www\\.keejob\\.com/offres-emploi/(\\d+)/[^)\\s]+\\.md)\\):\\s*(.*)$");

    record KeejobLine(String title, String mdUrl, String id, String company, String location, LocalDate postedAt) {
    }

    static List<KeejobLine> parseKeejobList(String text) {
        List<KeejobLine> out = new ArrayList<>();
        for (String line : text.split("\n")) {
            Matcher m = KEEJOB_LINE.matcher(line.strip());
            if (!m.matches()) {
                continue;
            }
            String[] parts = m.group(4).split(" · ");
            Matcher date = Pattern.compile("(\\d{4}-\\d{2}-\\d{2})").matcher(parts[parts.length - 1]);
            out.add(new KeejobLine(m.group(1), m.group(2), m.group(3), parts.length > 0 ? parts[0].strip() : "",
                    parts.length > 1 ? parts[1].strip() : "", date.find() ? LocalDate.parse(date.group(1)) : null));
        }
        return out;
    }

    private static String stripMarkdown(String text) {
        return text.replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1").replace("**", "").replace("__", "")
                .replaceAll("(?m)^\\s*[*-]\\s+", "- ").replaceAll("\\n{3,}", "\n\n").strip();
    }

    record KeejobOffer(String title, String company, String location, String employmentType, boolean remote,
                       LocalDate postedAt, LocalDate validThrough, boolean active, String description, String companyPage) {
    }

    static KeejobOffer parseKeejobOffer(String md) {
        java.util.function.Function<String, String> field = name -> {
            Matcher m = Pattern.compile("^- \\*\\*" + Pattern.quote(name) + "\\*\\* : (.*)$", Pattern.MULTILINE | Pattern.CASE_INSENSITIVE)
                    .matcher(md);
            return m.find() ? m.group(1).strip() : "";
        };
        Matcher title = Pattern.compile("^# (.+)$", Pattern.MULTILINE).matcher(md);
        Matcher desc = Pattern.compile("^## Description\\s*$", Pattern.MULTILINE).matcher(md);
        String description = desc.find() ? md.substring(desc.end()) : "";
        return new KeejobOffer(title.find() ? title.group(1).strip() : "", stripMarkdown(field.apply("Entreprise")),
                field.apply("Lieu"), field.apply("Type de contrat"),
                Pattern.compile("t[ée]l[ée]travail", Pattern.CASE_INSENSITIVE).matcher(field.apply("Mode de travail")).find(),
                Text.date(field.apply("Date de publication")), Text.date(field.apply("Date d'expiration")),
                !Pattern.compile("expir|ferm|pourvu", Pattern.CASE_INSENSITIVE).matcher(field.apply("Statut")).find(),
                stripMarkdown(description), link(field.apply("Entreprise")));
    }

    /** « [VERMEG](https://…/entreprises/12/vermeg/) » → the link. */
    private static String link(String markdown) {
        Matcher m = Pattern.compile("\\]\\((https://www\\.keejob\\.com/[^)\\s]+)\\)").matcher(markdown);
        return m.find() ? m.group(1) : null;
    }

    /** The keys of every offer Keejob lists as active; empty when the list looks broken (fewer than 100 lines). */
    static Set<String> keejobActive(Fetcher fetcher) throws IOException {
        List<KeejobLine> all = parseKeejobList(fetcher.page("https://www.keejob.com/llms-full.txt", "text/plain").text());
        if (all.size() < 100) {
            return Set.of();
        }
        Set<String> keys = new java.util.HashSet<>();
        all.forEach(x -> keys.add("keejob:" + x.id()));
        return keys;
    }

    private static List<Found> keejob(Fetcher fetcher, Options o) throws IOException {
        String text = fetcher.page("https://www.keejob.com/llms-full.txt", "text/plain").text();
        List<KeejobLine> wanted = new ArrayList<>(parseKeejobList(text).stream()
                .filter(x -> wanted(x.title(), o) && Text.recent(x.postedAt(), o.maxAgeDays())).toList());
        wanted.sort(Comparator.comparing(KeejobLine::postedAt, Comparator.nullsLast(Comparator.reverseOrder())));
        List<Found> jobs = new ArrayList<>();
        for (KeejobLine x : wanted) {
            String key = "keejob:" + x.id();
            if (o.known().test(key)) {
                continue;
            }
            if (!o.budget().take()) {
                break;
            }
            try {
                KeejobOffer offer = parseKeejobOffer(fetcher.page(x.mdUrl(), "text/markdown,text/plain").text());
                if (!offer.active()) {
                    continue;
                }
                jobs.add(job(key, "Keejob", "tunisia", blankTo(offer.title(), x.title()), blankTo(offer.company(), x.company()),
                        blankTo(offer.location(), x.location()), x.mdUrl().replaceAll("\\.md$", "/"), offer.description(),
                        offer.employmentType(), offer.remote(), Text.applyEmail(offer.description()),
                        offer.postedAt() != null ? offer.postedAt() : x.postedAt(), offer.validThrough()).with(offer.companyPage(), null));
            } catch (Fetcher.Refused e) {
                // robots.txt or a blocked site: skipped without noise
            } catch (IOException | RuntimeException e) {
                o.log().accept("Keejob " + x.id() + " : " + e.getMessage());
            }
        }
        return jobs;
    }

    // ---------------------------------------------------------------- Tanitjobs

    record SitemapEntry(String url, String id, String words, LocalDate lastmod) {
    }

    static List<SitemapEntry> parseTanitSitemap(String xml) {
        List<SitemapEntry> out = new ArrayList<>();
        Matcher m = Pattern.compile("<loc>(https://www\\.tanitjobs\\.com/job/(\\d+)/([^<]*))</loc>\\s*(?:<lastmod>([^<]+)</lastmod>)?")
                .matcher(xml);
        while (m.find()) {
            String words = m.group(3);
            try {
                words = URLDecoder.decode(words, StandardCharsets.UTF_8);
            } catch (IllegalArgumentException ignored) {
                // keep the encoded slug
            }
            out.add(new SitemapEntry(m.group(1), m.group(2), words.replaceAll("[-/]+", " ").strip(), Text.date(m.group(4))));
        }
        return out;
    }

    private static List<Found> tanitjobs(Fetcher fetcher, Options o) throws IOException {
        String xml = fetcher.page("https://www.tanitjobs.com/sitemap.xml", "application/xml,text/xml").text();
        List<SitemapEntry> wanted = new ArrayList<>(parseTanitSitemap(xml).stream()
                .filter(x -> wanted(x.words(), o) && Text.recent(x.lastmod(), o.maxAgeDays())).toList());
        wanted.sort(Comparator.comparing(SitemapEntry::lastmod, Comparator.nullsLast(Comparator.reverseOrder())));
        List<Found> jobs = new ArrayList<>();
        for (SitemapEntry x : wanted) {
            String key = "tanitjobs:" + x.id();
            if (o.known().test(key)) {
                continue;
            }
            if (!o.budget().take()) {
                break;
            }
            try {
                Fetcher.Fetched page = fetcher.page(x.url(), null);
                JsonNode posting = Text.jobPosting(page.text());
                if (posting != null) {
                    jobs.add(fromPosting(posting, key, "Tanitjobs", page.url(), "tunisia"));
                }
            } catch (Fetcher.Refused e) {
                // skipped
            } catch (IOException | RuntimeException e) {
                o.log().accept("Tanitjobs " + x.id() + " : " + e.getMessage());
            }
        }
        return jobs;
    }

    // ---------------------------------------------------------------- TunisieTravail

    record RssItem(String title, String link, String guid, LocalDate pubDate, String description, List<String> categories) {
    }

    private static String cdata(String s) {
        return Text.decodeEntities(s.replaceAll("^\\s*<!\\[CDATA\\[|\\]\\]>\\s*$", "")).strip();
    }

    static List<RssItem> parseRss(String xml) {
        List<RssItem> out = new ArrayList<>();
        String[] chunks = xml.split("<item[\\s>]");
        for (int i = 1; i < chunks.length; i++) {
            String chunk = chunks[i];
            java.util.function.Function<String, String> get = tag -> {
                Matcher m = Pattern.compile("<" + tag + "[^>]*>([\\s\\S]*?)</" + tag + ">").matcher(chunk);
                return m.find() ? cdata(m.group(1)) : "";
            };
            List<String> categories = new ArrayList<>();
            Matcher c = Pattern.compile("<category[^>]*>([\\s\\S]*?)</category>").matcher(chunk);
            while (c.find()) {
                categories.add(cdata(c.group(1)));
            }
            out.add(new RssItem(get.apply("title"), get.apply("link"), get.apply("guid"), Text.date(get.apply("pubDate")),
                    Text.htmlToText(get.apply("description")), categories));
        }
        return out;
    }

    /** « Société X recrute des Développeurs Web » → company « Société X », title « Développeurs Web ». */
    static String[] splitRecrute(String text) {
        Matcher m = Pattern.compile("^(.*?)\\s+recrute\\s+(.*)$", Pattern.CASE_INSENSITIVE).matcher(text);
        if (!m.matches()) {
            return null;
        }
        String title = m.group(2).replaceFirst("(?i)^(des|un|une|deux|trois|plusieurs|\\d+)\\s+", "").strip();
        return new String[] {m.group(1).strip(), title.isEmpty() ? title : title.substring(0, 1).toUpperCase(Locale.ROOT) + title.substring(1)};
    }

    /** The ad body: from the page title down to the share buttons. */
    static String tunisieTravailText(String html) {
        int start = html.indexOf("<h1");
        if (start == -1) {
            return "";
        }
        int end = start + 30_000;
        for (String marker : List.of("CententextraCadre", "SocialShare", "<footer")) {
            int i = html.indexOf(marker, start);
            if (i > 0) {
                end = Math.min(end, i);
            }
        }
        return Text.htmlToText(html.substring(start, Math.min(end, html.length())));
    }

    private static List<Found> tunisieTravail(Fetcher fetcher, Options o) throws IOException {
        String xml = fetcher.page("https://www.tunisietravail.net/feed/", "application/rss+xml,application/xml").text();
        List<Found> jobs = new ArrayList<>();
        for (RssItem item : parseRss(xml)) {
            String[] parts = splitRecrute(item.title());
            if (parts == null || !wanted(parts[1], o) || !Text.recent(item.pubDate(), o.maxAgeDays())) {
                continue;
            }
            Matcher p = Pattern.compile("[?&]p=(\\d+)").matcher(item.guid());
            Matcher l = Pattern.compile("-(\\d+)/?$").matcher(item.link());
            String postId = p.find() ? p.group(1) : l.find() ? l.group(1) : null;
            if (postId == null) {
                continue;
            }
            String key = "tunisietravail:" + postId;
            if (o.known().test(key)) {
                continue;
            }
            if (!o.budget().take()) {
                break;
            }
            try {
                Fetcher.Fetched page = fetcher.page(item.link(), null);
                JsonNode posting = Text.jobPosting(page.text());
                String description = blankTo(tunisieTravailText(page.text()),
                        posting != null ? Text.htmlToText(posting.path("description").asString("")) : item.description());
                boolean inTunisia = item.categories().stream().anyMatch(c -> c.equalsIgnoreCase("tunisie"));
                String company = posting != null ? blankTo(posting.path("hiringOrganization").path("name").asString(""), parts[0]) : parts[0];
                String location = posting != null ? blankTo(Text.placeOf(posting), inTunisia ? "Tunisie" : "") : inTunisia ? "Tunisie" : "";
                jobs.add(job(key, "TunisieTravail", inTunisia ? "tunisia" : null, parts[1], company, location, page.url(), description,
                        posting != null ? posting.path("employmentType").asString("") : "", false, Text.applyEmail(description),
                        posting != null && Text.date(posting.path("datePosted").asString("")) != null
                                ? Text.date(posting.path("datePosted").asString("")) : item.pubDate(), null));
            } catch (Fetcher.Refused e) {
                // skipped
            } catch (IOException | RuntimeException e) {
                o.log().accept("TunisieTravail " + postId + " : " + e.getMessage());
            }
        }
        return jobs;
    }

    // ---------------------------------------------------------------- still open?

    /** The sources whose offers can be checked again cheaply: one page each, allowed by robots.txt. */
    static final List<String> CHECKED = List.of("Keejob", "TunisieTravail");

    /** What a check found: closed or not, and the end date the page gives (or null). */
    record Check(boolean closed, LocalDate validThrough) {
    }

    /**
     * Reads the offer's page again: closed when it is gone (404, 410), marked expired, or past its end
     * date. Null when nothing can be said (robots.txt, a site error, a source not checked).
     */
    static Check check(Fetcher fetcher, String source, String url, LocalDate today) {
        try {
            switch (source) {
                case "Keejob" -> {
                    String md = url.replaceAll("/+$", "") + ".md";
                    KeejobOffer offer = parseKeejobOffer(fetcher.page(md, "text/markdown,text/plain").text());
                    boolean past = offer.validThrough() != null && offer.validThrough().isBefore(today);
                    return new Check(!offer.active() || past, offer.validThrough());
                }
                case "TunisieTravail" -> {
                    Fetcher.Fetched page = fetcher.page(url, null);
                    JsonNode posting = Text.jobPosting(page.text());
                    LocalDate until = posting == null ? null : Text.date(posting.path("validThrough").asString(""));
                    return new Check(until != null && until.isBefore(today), until);
                }
                default -> {
                    return null;
                }
            }
        } catch (Fetcher.Gone e) {
            return new Check(true, null);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- world: public job APIs

    private static List<Found> keep(List<Found> jobs, Options o) {
        return jobs.stream().filter(j -> wanted(j.title(), o) && Text.recent(j.postedAt(), o.maxAgeDays())).toList();
    }

    private static List<Found> remotive(Fetcher fetcher, Options o) throws IOException {
        List<Found> out = new ArrayList<>();
        for (JsonNode j : fetcher.api("https://remotive.com/api/remote-jobs?limit=200").path("jobs")) {
            out.add(job("remotive:" + j.path("id").asString(""), "Remotive", "world", j.path("title").asString(""),
                    j.path("company_name").asString(""), blankTo(j.path("candidate_required_location").asString(""), "Remote"),
                    j.path("url").asString(""), Text.htmlToText(j.path("description").asString("")), j.path("job_type").asString(""),
                    true, null, Text.date(j.path("publication_date").asString("")), null));
        }
        return keep(out, o);
    }

    private static List<Found> remoteOk(Fetcher fetcher, Options o) throws IOException {
        List<Found> out = new ArrayList<>();
        for (JsonNode j : fetcher.api("https://remoteok.com/api")) {
            if (j.path("id").asString("").isBlank() || j.path("position").asString("").isBlank() || j.path("url").asString("").isBlank()) {
                continue;
            }
            out.add(job("remoteok:" + j.path("id").asString(""), "RemoteOK", "world", Text.fixMojibake(j.path("position").asString("")),
                    Text.fixMojibake(j.path("company").asString("")), blankTo(j.path("location").asString(""), "Remote"),
                    j.path("url").asString(""), Text.fixMojibake(Text.htmlToText(j.path("description").asString(""))), "", true, null,
                    Text.date(j.path("date").asString(j.path("epoch").asString(""))), null));
        }
        return keep(out, o);
    }

    private static List<Found> jobicy(Fetcher fetcher, Options o) throws IOException {
        List<Found> out = new ArrayList<>();
        for (JsonNode j : fetcher.api("https://jobicy.com/api/v2/remote-jobs?count=100").path("jobs")) {
            out.add(job("jobicy:" + j.path("id").asString(""), "Jobicy", "world", Text.htmlToText(j.path("jobTitle").asString("")),
                    j.path("companyName").asString(""), blankTo(j.path("jobGeo").asString(""), "Remote"), j.path("url").asString(""),
                    Text.htmlToText(blankTo(j.path("jobDescription").asString(""), j.path("jobExcerpt").asString(""))),
                    j.path("jobType").isArray() ? String.join(", ", strings(j.path("jobType"))) : j.path("jobType").asString(""),
                    true, null, Text.date(j.path("pubDate").asString("")), null));
        }
        return keep(out, o);
    }

    private static List<Found> arbeitnow(Fetcher fetcher, Options o) throws IOException {
        List<Found> out = new ArrayList<>();
        for (JsonNode j : fetcher.api("https://www.arbeitnow.com/api/job-board-api").path("data")) {
            out.add(job("arbeitnow:" + j.path("slug").asString(""), "Arbeitnow", "world", j.path("title").asString(""),
                    j.path("company_name").asString(""), j.path("location").asString(""), j.path("url").asString(""),
                    Text.htmlToText(j.path("description").asString("")), "", j.path("remote").asBoolean(false), null,
                    Text.date(j.path("created_at").asString("")), null));
        }
        return keep(out, o);
    }

    private static List<Found> himalayas(Fetcher fetcher, Options o) throws IOException {
        List<Found> out = new ArrayList<>();
        for (JsonNode j : fetcher.api("https://himalayas.app/jobs/api?limit=100").path("jobs")) {
            List<String> where = strings(j.path("locationRestrictions"));
            out.add(job("himalayas:" + j.path("guid").asString(""), "Himalayas", "world", j.path("title").asString(""),
                    j.path("companyName").asString(""), where.isEmpty() ? "Worldwide" : String.join(", ", where),
                    j.path("guid").asString(""), Text.htmlToText(blankTo(j.path("description").asString(""), j.path("excerpt").asString(""))),
                    "", true, null, Text.date(j.path("pubDate").asString("")), null));
        }
        return keep(out, o);
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? (fallback == null ? "" : fallback) : value;
    }
}
