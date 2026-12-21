package tn.nextrole.career.search;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tn.nextrole.career.cv.CvService;
import tn.nextrole.career.profile.ProfileService;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.EventHandler;
import tn.nextrole.platform.test.ServiceIntegrationTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lot F against a stub of ai and account and a fake network: one card for the same offer on two
 * sites, with every link; closed and expired offers out; the filters and sorts; the AI's summary and
 * « pourquoi elle vous va » asked once and kept. No test reads a real site or calls a real AI.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ServiceIntegrationTest.Support.class)
class SearchFlowTest extends ServiceIntegrationTest {

    private static final List<JsonNode> CALLS = new CopyOnWriteArrayList<>();
    private static final Map<String, String> REPLIES = new ConcurrentHashMap<>();
    private static final HttpServer STUB = stub();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        database(registry, "career");
        String base = "http://localhost:" + STUB.getAddress().getPort();
        registry.add("nextrole.career.ai-url", () -> base);
        registry.add("nextrole.career.account-url", () -> base);
        registry.add("career.search.auto-when-empty", () -> "false");
        registry.add("career.apify.token", () -> "");
    }

    @AfterAll
    static void stop() {
        STUB.stop(0);
    }

    @Autowired
    Rls rls;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    JobRepository jobs;
    @Autowired
    CompanyRepository companies;
    @Autowired
    ProfileService profiles;
    @Autowired
    CvService cvs;
    @Autowired
    JsonMapper json;
    @Autowired
    List<EventHandler> handlers;

    private String tag;

    @Test
    void duplicatesExpiredFiltersAndInsights() {
        tag = UUID.randomUUID().toString().substring(0, 8);
        UUID sarra = UUID.randomUUID();
        String token = bearer(sarra, "candidate", "career", "ai");
        var saved = put("/api/career/profile", JSON.readTree("""
                {"target":"Développeuse Full Stack","contracts":["cdi"],
                 "entries":[{"kind":"job","title":"Stagiaire développeuse","org":"Vermeg","place":"Tunis","dates":"2025",
                             "bullets":["Développé une API de paiement"],"tools":["Java","Angular"]}],
                 "skills":[{"name":"Java"},{"name":"Angular"}]}"""), token);
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);

        rls.asSystem(() -> {
            job("keejob", "Keejob", "Développeur Full Stack (H/F)", "Vermeg SA", "Tunis, Tunisie",
                    "Vermeg cherche un développeur Full Stack Java et Angular pour ses produits bancaires. CDI.", false, 2, null);
            job("linkedin", "LinkedIn", "Développeuse Full Stack", "VERMEG", "Tunis", "Java, Angular.", true, 1, null);
            job("sfax", "TunisieTravail", "Développeur Full Stack", "Vermeg", "Sfax", "Java et Angular à Sfax.", false, 20, null);
            job("expired", "Keejob", "Développeur Java", "Sofrecom", "Tunis", "Java.", false, 3, "yesterday");
            job("closed", "Keejob", "Développeur Angular", "Telnet", "Tunis", "Angular.", false, 3, null);
            jdbc.sql("update career.jobs set closed_at = now() where key = ?").param(key("closed")).update();
        });

        // One card for the offer on Keejob and LinkedIn, led by the copy that says the most, with both links
        JsonNode found = mine(read(get("/api/career/search?limit=100", token)));
        assertThat(found).hasSize(2);
        JsonNode merged = byKey(found, "keejob");
        assertThat(merged.get("source").asString()).isEqualTo("Keejob");
        assertThat(merged.get("remote").asBoolean()).as("one copy says remote").isTrue();
        assertThat(merged.get("links").toString()).contains("\"source\":\"Keejob\"", "\"source\":\"LinkedIn\"");
        assertThat(byKey(found, "sfax").get("links")).hasSize(1);

        // Filters: a site, remote only, published in the last 7 days, already added; sorts
        assertThat(mine(read(get("/api/career/search?limit=100&source=LinkedIn", token)))).hasSize(1);
        assertThat(mine(read(get("/api/career/search?limit=100&remote=true", token)))).hasSize(1);
        assertThat(mine(read(get("/api/career/search?limit=100&days=7", token)))).hasSize(1);
        JsonNode recent = mine(read(get("/api/career/search?limit=100&sort=recent", token)));
        assertThat(recent.get(0).get("url").asString()).contains(key("keejob").replace(':', '-'));
        JsonNode sources = read(get("/api/career/search?limit=1", token)).get("sources");
        assertThat(sources.toString()).contains("\"name\":\"LinkedIn\"", "\"name\":\"TunisieTravail\"");
        // City, « Ville ou télétravail », and the menus' counts (each keeps the other filters, not its own)
        assertThat(mine(read(get("/api/career/search?limit=100&city=Sfax", token)))).hasSize(1);
        assertThat(mine(read(get("/api/career/search?limit=100&where=sfax", token)))).hasSize(1);
        assertThat(mine(read(get("/api/career/search?limit=100&where=t%C3%A9l%C3%A9travail", token)))).hasSize(1);
        assertThat(mine(read(get("/api/career/search?limit=100&days=3", token)))).hasSize(1);
        JsonNode facets = read(get("/api/career/search?limit=1&city=Sfax", token)).get("facets");
        assertThat(facets.get("cities").toString()).contains("{\"value\":\"Sfax\"", "{\"value\":\"Tunis\"");
        assertThat(facets.get("sources").toString()).contains("\"value\":\"TunisieTravail\"").doesNotContain("\"value\":\"LinkedIn\"");
        assertThat(facets.get("remote").asInt()).isZero();
        JsonNode inTunis = read(get("/api/career/search?limit=1&city=Tunis", token)).get("facets");
        assertThat(inTunis.get("days").toString()).contains("{\"value\":\"3\"", "{\"value\":\"30\"");
        assertThat(inTunis.get("remote").asInt()).isPositive();
        String mergedId = merged.get("id").asString();
        assertThat(post("/api/career/applications", Map.of("jobId", mergedId), token).statusCode()).isEqualTo(201);
        assertThat(mine(read(get("/api/career/search?limit=100&hideApplied=true", token)))).hasSize(1);

        // The AI reads the offer and the shared context, without the identity; once
        REPLIES.put("offer.match", """
                {"summary":"Un poste de développeur Full Stack chez Vermeg, en CDI à Tunis.","why":"Vous avez fait du Java et de l’Angular chez Vermeg."}""");
        int before = CALLS.size();
        var insight = post("/api/career/search/" + mergedId + "/insight", Map.of(), token);
        assertThat(insight.statusCode()).as(insight.body()).isEqualTo(200);
        assertThat(read(insight).get("why").asString()).startsWith("Vous avez fait");
        assertThat(CALLS).hasSize(before + 1);
        JsonNode call = CALLS.getLast();
        String prompt = call.get("messages").get(1).get("content").asString();
        assertThat(prompt).contains("Poste : Développeur Full Stack (H/F)", "Entreprise : Vermeg SA", "Profil du candidat :",
                "Développé une API de paiement").doesNotContain("Sarra", "Mansour", "@");
        assertThat(call.get("redact").toString()).contains("Sarra");
        assertThat(post("/api/career/search/" + mergedId + "/insight", Map.of(), token).statusCode()).isEqualTo(200);
        assertThat(CALLS).as("kept: never asked again").hasSize(before + 1);
        JsonNode shown = byKey(mine(read(get("/api/career/search?limit=100", token))), "keejob");
        assertThat(shown.get("summary").asString()).contains("Vermeg");
        assertThat(shown.get("why").asString()).startsWith("Vous avez fait");

        // Another member sees the summary without asking; their own « pourquoi » is theirs
        String nour = bearer(UUID.randomUUID(), "candidate", "career", "ai");
        JsonNode theirs = byKey(mine(read(get("/api/career/search?limit=100", nour))), "keejob");
        assertThat(theirs.get("summary").asString()).contains("Vermeg");
        assertThat(theirs.get("why").isNull()).isTrue();
        JsonNode noProfile = read(post("/api/career/search/" + mergedId + "/insight", Map.of(), nour));
        assertThat(noProfile.get("needsProfile").asBoolean()).isTrue();
        assertThat(CALLS).as("no profile and a kept summary: nothing to ask").hasSize(before + 1);

        // A new profile: a new « pourquoi elle vous va »
        JsonNode doc = read(get("/api/career/profile", token)).get("doc");
        assertThat(put("/api/career/profile", JSON.readTree(doc.toString().replace("Développeuse Full Stack", "Développeuse Java")), token)
                .statusCode()).isEqualTo(200);
        assertThat(byKey(mine(read(get("/api/career/search?limit=100", token))), "keejob").get("why").isNull()).isTrue();
        assertThat(post("/api/career/search/" + UUID.randomUUID() + "/insight", Map.of(), token).statusCode()).isEqualTo(404);

        // A deleted account loses its « pourquoi »; the summaries stay
        EventHandler deleted = handlers.stream().filter(h -> h.type().equals(Event.Types.USER_DELETED)).findFirst().orElseThrow();
        rls.asSystem(() -> deleted.handle(new Event(UUID.randomUUID(), Event.Types.USER_DELETED, OffsetDateTime.now(),
                JSON.readTree("{\"userId\":\"" + sarra + "\"}"))));
        assertThat(rls.asSystem(() -> jdbc.sql("select count(*) from career.job_fits where user_id = ?").param(sarra)
                .query(Integer.class).single())).isZero();
        assertThat(rls.asSystem(() -> jdbc.sql("select count(*) from career.job_summaries where job_id = ?")
                .param(UUID.fromString(mergedId)).query(Integer.class).single())).isEqualTo(1);
    }

    @Test
    void oldOffersAreCheckedAtTheirSource() {
        tag = UUID.randomUUID().toString().substring(0, 8);
        rls.asSystem(() -> {
            job("gone", "Keejob", "Comptable", "Fiduciaire A", "Tunis", "x", false, 12, null);
            job("expired", "Keejob", "Assistante", "Fiduciaire B", "Tunis", "x", false, 12, null);
            job("open", "TunisieTravail", "Technicien", "Fiduciaire C", "Sfax", "x", false, 12, null);
            job("young", "Keejob", "Commercial", "Fiduciaire D", "Tunis", "x", false, 2, null);
            job("linkedin", "LinkedIn", "Juriste", "Fiduciaire E", "Tunis", "x", false, 12, null);
        });
        List<String> asked = new CopyOnWriteArrayList<>();
        Fetcher.Transport net = new Fetcher.Transport() {
            @Override
            public Fetcher.Response get(URI uri, String accept) {
                String u = uri.toString();
                asked.add(u);
                if (u.endsWith("/robots.txt")) {
                    return new Fetcher.Response(404, null, "text/plain", new byte[0]);
                }
                if (u.contains(key("gone").replace(':', '-'))) {
                    return new Fetcher.Response(404, null, "text/html", new byte[0]);
                }
                if (u.contains(key("expired").replace(':', '-'))) {
                    return new Fetcher.Response(200, null, "text/markdown", "# Assistante\n\n- **Statut** : Expirée\n"
                            .getBytes(StandardCharsets.UTF_8));
                }
                return new Fetcher.Response(200, null, "text/html", "<html><h1>Technicien</h1></html>".getBytes(StandardCharsets.UTF_8));
            }

            @Override
            public InetAddress[] resolve(String host) throws java.net.UnknownHostException {
                return new InetAddress[] {InetAddress.getByAddress(host, new byte[] {93, (byte) 184, (byte) 216, 34})};
            }
        };
        SearchService search = new SearchService(jobs, profiles, cvs, rls, json, new Fetcher(net, 0), null, "-", 80, 30, false);
        List<String> notes = new ArrayList<>();
        Sources.Budget budget = new Sources.Budget(80, notes::add);
        rls.asSystem(() -> search.checkOpen(budget, notes::add));

        assertThat(closed("gone")).as("404").isTrue();
        assertThat(closed("expired")).as("marked expired").isTrue();
        assertThat(closed("open")).isFalse();
        assertThat(closed("young")).as("too recent to check").isFalse();
        assertThat(closed("linkedin")).as("never read directly").isFalse();
        assertThat(asked).noneMatch(u -> u.contains("linkedin") || u.contains(key("young").replace(':', '-')));
        assertThat(asked.stream().filter(u -> u.contains("/offres-")).toList()).allMatch(u -> u.endsWith(".md"));
        assertThat(budget.used()).as("within the page budget").isLessThanOrEqualTo(20);
        assertThat(rls.asSystem(() -> jdbc.sql("select checked_at is not null from career.jobs where key = ?").param(key("open"))
                .query(Boolean.class).single())).isTrue();
        // Checked: not again before 3 days
        asked.clear();
        rls.asSystem(() -> search.checkOpen(new Sources.Budget(80, notes::add), notes::add));
        assertThat(asked).noneMatch(u -> u.contains(tag));
    }

    /** The web search: for a company whose site says nothing, counted, at most once in two months, and quiet after a refusal. */
    @Test
    void aWebSearchIsMadeOnceForACompanyWithoutAddress() {
        tag = UUID.randomUUID().toString().substring(0, 8);
        String found = "Zorkan" + tag;
        String silent = "Mirvel" + tag;
        String general = "Daltor" + tag;
        Fetcher net = new Fetcher(new Fetcher.Transport() {
            @Override
            public Fetcher.Response get(URI uri, String accept) {
                if (uri.toString().contains("groupe-zorkan" + tag + ".tn/carrieres")) {
                    return new Fetcher.Response(200, null, "text/html", ("<html><title>Zorkan" + tag + "</title><p>Tunis. Envoyez votre CV à recrutement@groupe-zorkan"
                            + tag + ".tn</p></html>").getBytes(StandardCharsets.UTF_8));
                }
                return new Fetcher.Response(404, null, "text/plain", new byte[0]);
            }

            @Override
            public InetAddress[] resolve(String host) throws java.net.UnknownHostException {
                return new InetAddress[] {InetAddress.getByAddress(host, new byte[] {93, (byte) 184, (byte) 216, 34})};
            }
        }, 0);
        List<JsonNode> asked = new CopyOnWriteArrayList<>();
        boolean[] refuses = {false};
        WebSearch.Transport tavily = request -> {
            asked.add(JSON.readTree(bodyOf(request)));
            assertThat(request.uri()).hasToString("https://api.tavily.com/search");
            if (refuses[0]) {
                throw new IOException("réponse 432");
            }
            return bodyOf(request).contains(found) ? "{\"results\":[{\"url\":\"https://www.groupe-zorkan" + tag + ".tn/carrieres\",\"title\":\"" + found
                    + "\",\"content\":\"Rejoignez-nous\"}]}" : "{\"results\":[]}";
        };
        CompanyContacts off = contacts(net, new WebSearch("tavily", "", 9000, companies, rls, null, tavily));
        CompanyContacts on = contacts(net, new WebSearch("tavily", "k", 9000, companies, rls, null, tavily));

        // Without a key: the company's site alone, nothing is asked
        assertThat(off.search(found).status()).isEqualTo("no_site");
        assertThat(asked).isEmpty();

        // The key arrives: a company read the same day gets its web search at once, and no second one when the first gives the address
        CompanyContacts.Company company = on.search(found);
        assertThat(company.best().email()).isEqualTo("recrutement@groupe-zorkan" + tag + ".tn");
        assertThat(company.site()).isEqualTo("https://www.groupe-zorkan" + tag + ".tn/");
        assertThat(asked).hasSize(1);
        assertThat(asked.getFirst().path("query").asString()).isEqualTo("\"" + found + "\" recrutement RH email Tunisie");
        assertThat(asked.getFirst().path("country").asString()).isEqualTo("tunisia");
        assertThat(asked.getFirst().path("search_depth").asString()).as("one credit").isEqualTo("basic");
        on.search(found);
        assertThat(asked).hasSize(1);

        // Nothing on the web either: two searches for someone who asks, then none for two months
        assertThat(on.search(silent).best()).isNull();
        assertThat(asked).hasSize(3);
        on.search(silent);
        assertThat(asked).hasSize(3);

        // At night: one search, only for a company here that has no address at all
        rls.asSystem(() -> {
            job("night", "Keejob", "Comptable", "Nuitor" + tag, "Tunis", "Sans adresse.", false, 0, null);
            job("general", "Keejob", "Comptable", general, "Tunis", "Contact : info@daltor" + tag + ".tn", false, 0, null);
        });
        asked.clear();
        on.pass();
        assertThat(asked.stream().filter(q -> q.toString().contains("Nuitor" + tag))).hasSize(1);
        assertThat(asked.stream().filter(q -> q.toString().contains(general))).isEmpty();
        asked.clear();
        on.pass();
        assertThat(asked.stream().filter(q -> q.toString().contains(tag))).isEmpty();

        // A refusal (wrong key, the provider's limit): not counted as a search of this company, and nothing is asked for an hour
        refuses[0] = true;
        assertThat(on.search(general).best().email()).isEqualTo("info@daltor" + tag + ".tn");
        on.search(general);
        assertThat(asked).hasSize(1);
        refuses[0] = false;
        assertThat(contacts(net, new WebSearch("tavily", "k", 9000, companies, rls, null, tavily)).search(general)).isNotNull();
        assertThat(asked).as("asked again once the pause is over").hasSize(3);

        // The month's number is reached: the site alone
        assertThat(contacts(net, new WebSearch("tavily", "k", 1, companies, rls, null, tavily)).search("Pluvor" + tag).status()).isEqualTo("no_site");
        assertThat(asked).hasSize(3);
    }

    /** Request of 2026-12-16: a company added by its name, without offers on the job sites, gets the ones it publishes itself. */
    @Test
    void aCompanyAddedByNameGetsTheOffersItPublishes() {
        tag = UUID.randomUUID().toString().substring(0, 8);
        String name = "Velnor" + tag;
        String site = "https://www.velnor" + tag + ".tn/";
        List<String> opened = new CopyOnWriteArrayList<>();
        Fetcher net = new Fetcher(new Fetcher.Transport() {
            @Override
            public Fetcher.Response get(URI uri, String accept) {
                String u = uri.toString();
                opened.add(u);
                String body = null;
                if (u.equals(site)) {
                    body = "<html><a href=\"/carrieres\">Carrières</a> <a href=\"https://jobs.lever.co/velnor" + tag + "\">Nos postes</a></html>";
                } else if (u.equals(site + "carrieres")) {
                    body = "<html><h1>Rejoignez-nous</h1><a href=\"/carrieres/developpeur-java\">Développeur Java</a></html>";
                } else if (u.equals(site + "carrieres/developpeur-java")) {
                    body = "<html><script type=\"application/ld+json\">{\"@type\":\"JobPosting\",\"title\":\"Développeur Java\",\"description\":\"Java et Spring Boot.\","
                            + "\"jobLocation\":{\"address\":{\"addressLocality\":\"Tunis\",\"addressCountry\":\"TN\"}}}</script></html>";
                } else if (u.equals("https://api.lever.co/v0/postings/velnor" + tag + "?mode=json")) {
                    return new Fetcher.Response(200, null, "application/json", ("[{\"text\":\"Data Engineer\",\"hostedUrl\":\"https://jobs.lever.co/velnor" + tag
                            + "/a1\",\"categories\":{\"location\":\"Tunis\",\"commitment\":\"CDI\"},\"descriptionPlain\":\"Python et Spark.\",\"createdAt\":"
                            + System.currentTimeMillis() + "}]").getBytes(StandardCharsets.UTF_8));
                }
                return body == null ? new Fetcher.Response(404, null, "text/plain", new byte[0])
                        : new Fetcher.Response(200, null, "text/html", body.getBytes(StandardCharsets.UTF_8));
            }

            @Override
            public InetAddress[] resolve(String host) throws java.net.UnknownHostException {
                return new InetAddress[] {InetAddress.getByAddress(host, new byte[] {93, (byte) 184, (byte) 216, 34})};
            }
        }, 0);
        rls.asSystem(() -> companies.save(Companies.key(name), name, site, "web", null, "no_address", List.of()));
        WebSearch off = new WebSearch("tavily", "", 9000, companies, rls, null, request -> "{\"results\":[]}");
        CompanyContacts.Company company = contacts(net, off).of(name);
        CompanyOffers offers = new CompanyOffers(net, jobs, off, null, rls, companies, 25);

        CompanyOffers.Result r = offers.find(company);
        assertThat(r.found()).as(opened.toString()).isEqualTo(2);
        assertThat(r.added()).isEqualTo(2);
        assertThat(r.where()).isEqualTo("lever");
        List<JobRepository.Job> saved = rls.asSystem(() -> jobs.of(java.util.Set.of(Companies.key(name)), 30, 10));
        assertThat(saved).extracting(JobRepository.Job::title).containsExactlyInAnyOrder("Développeur Java", "Data Engineer");
        assertThat(saved).extracting(JobRepository.Job::source).containsExactlyInAnyOrder("Site de l’entreprise", "Lever");
        assertThat(saved).allMatch(j -> "tunisia".equals(j.zone()) && name.equals(j.company()));
        assertThat(saved.stream().filter(j -> j.title().equals("Data Engineer")).findFirst().orElseThrow().description()).contains("Spark");

        // Again: nothing twice; job boards and social networks are never opened from here
        assertThat(offers.find(company).added()).isZero();
        assertThat(opened).noneMatch(u -> u.contains("linkedin") || u.contains("indeed") || u.contains("keejob"));
    }

    /**
     * The user, 2026-12-21: « careers.dxc.com et les sites comme ça : la candidature est sur leur site web ». The careers site is
     * found from the company's home page, its offers in Tunisia come from the Workday JSON its pages read, and the night reads it again.
     */
    @Test
    void aCareersSiteOnWorkdayGivesItsOffersAndTakesTheApplications() {
        tag = UUID.randomUUID().toString().substring(0, 8);
        String name = "Daxor" + tag;
        String site = "https://www.daxor" + tag + ".com/";
        String careers = "https://careers.daxor" + tag + ".com/";
        String wd = "https://daxor" + tag + ".wd3.myworkdayjobs.com";
        List<String> opened = new CopyOnWriteArrayList<>();
        List<String> posted = new CopyOnWriteArrayList<>();
        Fetcher net = new Fetcher(new Fetcher.Transport() {
            @Override
            public Fetcher.Response get(URI uri, String accept) {
                String u = uri.toString();
                opened.add(u);
                String body = null;
                String type = "text/html";
                if (u.equals(site)) {
                    body = "<html><a href=\"" + careers + "\">Careers</a></html>";
                } else if (u.equals(careers)) {
                    body = "<html><script>var ATS={\"ATS_HOST_NAME\":\"daxor" + tag + ".wd3.myworkdayjobs.com\"}</script></html>";
                } else if (u.equals(wd + "/robots.txt")) {
                    body = "User-agent: *\nAllow: /DaxJobs/\nDisallow: /refreshFacet/\n";
                    type = "text/plain";
                } else if (u.equals(wd + "/wday/cxs/daxor" + tag + "/DaxJobs/job/TUN---ARIANA/Java-Developer_1")) {
                    body = "{\"jobPostingInfo\":{\"title\":\"Java Developer\",\"jobDescription\":\"<p>Java 21 et Spring Boot.</p>\","
                            + "\"location\":\"TUN - ARIANA\",\"timeType\":\"Full time\",\"startDate\":\"" + LocalDate.now() + "\"}}";
                    type = "application/json";
                } else if (u.endsWith("/robots.txt")) {
                    body = "User-agent: *\nAllow: /\n";
                    type = "text/plain";
                }
                return body == null ? new Fetcher.Response(404, null, "text/plain", new byte[0])
                        : new Fetcher.Response(200, null, type, body.getBytes(StandardCharsets.UTF_8));
            }

            @Override
            public Fetcher.Response post(URI uri, String jsonBody) {
                posted.add(uri + " " + jsonBody);
                String body = uri.toString().equals(wd + "/wday/cxs/daxor" + tag + "/DaxJobs/jobs") && jsonBody.contains("Tunisia")
                        ? "{\"total\":1,\"jobPostings\":[{\"title\":\"Java Developer\",\"externalPath\":\"/job/TUN---ARIANA/Java-Developer_1\","
                                + "\"locationsText\":\"TUN - ARIANA\"}]}"
                        : "{\"total\":0,\"jobPostings\":[]}";
                return new Fetcher.Response(200, null, "application/json", body.getBytes(StandardCharsets.UTF_8));
            }

            @Override
            public InetAddress[] resolve(String host) throws java.net.UnknownHostException {
                return new InetAddress[] {InetAddress.getByAddress(host, new byte[] {93, (byte) 184, (byte) 216, 34})};
            }
        }, 0);
        rls.asSystem(() -> companies.save(Companies.key(name), name, site, "web", null, "found", List.of()));
        WebSearch off = new WebSearch("tavily", "", 9000, companies, rls, null, request -> "{\"results\":[]}");
        CompanyOffers offers = new CompanyOffers(net, jobs, off, null, rls, companies, 25);

        CompanyOffers.Result r = offers.find(contacts(net, off).of(name));
        assertThat(r.where()).as(opened + " " + posted).isEqualTo("workday");
        assertThat(r.careers()).isEqualTo(careers);
        List<JobRepository.Job> saved = rls.asSystem(() -> jobs.of(java.util.Set.of(Companies.key(name)), 30, 10));
        assertThat(saved).singleElement().satisfies(j -> {
            assertThat(j.title()).isEqualTo("Java Developer");
            assertThat(j.source()).isEqualTo("Workday");
            assertThat(j.zone()).isEqualTo("tunisia");
            assertThat(j.url()).isEqualTo(wd + "/DaxJobs/job/TUN---ARIANA/Java-Developer_1");
            assertThat(j.description()).contains("Spring Boot");
        });
        CompanyContacts.Company known = rls.asSystem(() -> companies.find(Companies.key(name))).orElseThrow();
        assertThat(known.careers()).as("its applications go to its careers site").isEqualTo(careers);
        assertThat(known.best()).isNull();
        // The night: read again only after a week
        assertThat(rls.asSystem(() -> companies.toCrawl(7, 10_000)).stream().map(c -> c[0])).doesNotContain(Companies.key(name));
        assertThat(opened).noneMatch(u -> u.contains("linkedin") || u.contains("indeed") || u.contains("keejob"));
    }

    @Test
    void workdayNamesItsSiteInItsRobotsAndItsCountryInCode() {
        assertThat(CompanyOffers.workdaySite("User-agent: *\nAllow: /DXCJobs/\nAllow: /ASJobs/\nDisallow: /refreshFacet/")).isEqualTo("DXCJobs");
        assertThat(CompanyOffers.workdaySite("User-agent: *\nDisallow: /")).isNull();
        assertThat(CompanyOffers.workdayPlace("TUN - ARIANA")).isEqualTo("Tunisie, ARIANA");
        assertThat(CompanyOffers.names("Vermeg, , Talan Tunisie; Talan, KEEJOB")).as("each employer once, never a job board").containsExactly("Vermeg", "Talan Tunisie");
        assertThat(CompanyOffers.careersSite("https://dxc.com/", new java.util.LinkedHashSet<>(List.of("https://dxc.com/careers", "https://careers.dxc.com/fr")),
                java.util.Set.of(), java.util.Set.of("https://dxctechnology.wd1.myworkdayjobs.com/"))).isEqualTo("https://careers.dxc.com/");
        assertThat(CompanyOffers.careersSite("https://alpha.tn/", java.util.Set.of("https://alpha.tn/carrieres"), java.util.Set.of(),
                java.util.Set.of("https://alpha.wd3.myworkdayjobs.com/AlphaJobs"))).isEqualTo("https://alpha.wd3.myworkdayjobs.com/AlphaJobs");
        assertThat(CompanyOffers.careersSite("https://alpha.tn/", java.util.Set.of("https://alpha.tn/carrieres"), java.util.Set.of(), java.util.Set.of())).isNull();
    }

    private CompanyContacts contacts(Fetcher net, WebSearch web) {
        return new CompanyContacts(companies, jobs, rls, net, web, 200, true);
    }

    private static String bodyOf(java.net.http.HttpRequest request) {
        var body = java.net.http.HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8);
        request.bodyPublisher().orElseThrow().subscribe(new java.util.concurrent.Flow.Subscriber<>() {
            @Override
            public void onSubscribe(java.util.concurrent.Flow.Subscription s) {
                body.onSubscribe(s);
            }

            @Override
            public void onNext(java.nio.ByteBuffer b) {
                body.onNext(List.of(b));
            }

            @Override
            public void onError(Throwable t) {
                body.onError(t);
            }

            @Override
            public void onComplete() {
                body.onComplete();
            }
        });
        return body.getBody().toCompletableFuture().join();
    }

    // ---------------------------------------------------------------- helpers

    private String key(String name) {
        return "f" + tag + ":" + name;
    }

    private boolean closed(String name) {
        return rls.asSystem(() -> jdbc.sql("select closed_at is not null from career.jobs where key = ?").param(key(name))
                .query(Boolean.class).single());
    }

    /** This test's offers only (the database is shared with the other tests). */
    private JsonNode mine(JsonNode view) {
        var out = JSON.createArrayNode();
        view.get("items").forEach(i -> {
            if (i.get("url").asString().contains("/f" + tag)) {
                out.add(i);
            }
        });
        return out;
    }

    private JsonNode byKey(JsonNode items, String name) {
        for (JsonNode i : items) {
            if (i.get("url").asString().contains(key(name).replace(':', '-'))) {
                return i;
            }
        }
        throw new AssertionError("no offer " + name + " in " + items);
    }

    private void job(String name, String source, String title, String company, String location, String description,
                     boolean remote, int daysAgo, String validThrough) {
        String path = "Keejob".equals(source) ? "https://www.keejob.com/offres-emploi/" + key(name).replace(':', '-') + "/x/"
                : "https://jobs.example.com/" + key(name).replace(':', '-');
        jdbc.sql("""
                        insert into career.jobs (key, source, zone, title, company, location, url, description, remote, posted_at,
                                                 valid_through, found_at)
                        values (?, ?, 'tunisia', ?, ?, ?, ?, ?, ?, current_date - ?, case when ? then current_date - 1 end,
                                now() - make_interval(days => ?))""")
                .params(key(name), source, title, company, location, path, description, remote, daysAgo, validThrough != null,
                        daysAgo)
                .update();
    }

    private static HttpServer stub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/internal/chat", exchange -> {
                JsonNode body = JSON.readTree(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                CALLS.add(body);
                String task = body.path("task").asString("");
                reply(exchange, 200, "{\"text\":\"ok\",\"data\":" + REPLIES.getOrDefault(task, "{}")
                        + ",\"provider\":\"Stub\",\"model\":\"stub\",\"ms\":5}");
            });
            server.createContext("/internal/users/names", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String id = body.replaceAll(".*\\[\"([^\"]+)\".*", "$1");
                reply(exchange, 200, "{\"" + id + "\":\"Sarra Mansour\"}");
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void reply(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
