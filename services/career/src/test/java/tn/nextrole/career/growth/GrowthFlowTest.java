package tn.nextrole.career.growth;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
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
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.EventHandler;
import tn.nextrole.platform.test.ServiceIntegrationTest;
import tools.jackson.databind.JsonNode;

/**
 * Lot CV-3 « Progresser » against a stub of ai and account: the market counted on the indexed offers,
 * the gaps, the AI's advice checked (catalogue only, no claim), the roadmap's statuses, and the profile
 * changed only after the candidate accepts. No real AI is called.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ServiceIntegrationTest.Support.class)
@DirtiesContext // gives its database connections back to the next tests
class GrowthFlowTest extends ServiceIntegrationTest {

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
    List<EventHandler> handlers;

    @Test
    void marketGapsAdviceRoadmapAndProfile() {
        String tag = "q" + UUID.randomUUID().toString().substring(0, 7).replaceAll("[^a-z0-9]", "x");
        String role = "Quokkiste " + tag;
        UUID sarra = UUID.randomUUID();
        String token = bearer(sarra, "candidate", "career", "ai");
        var saved = put("/api/career/profile", JSON.readTree("""
                {"target":"%s",
                 "entries":[{"kind":"job","title":"Stagiaire","org":"Vermeg","bullets":["Une API Spring Boot en Java"],"tools":["Java"]}],
                 "skills":[{"name":"Java"},{"name":"Spring Boot"}]}""".formatted(role)), token);
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);

        // 12 offers of the role: Java and Spring Boot in all, Docker in 9, Kubernetes in 4, Linux in 2;
        // one is also on a second site (counted once), one is older than 60 days (not counted)
        rls.asSystem(() -> {
            for (int i = 0; i < 12; i++) {
                job(tag, "o" + i, "Keejob", role + " Java", "Entreprise " + i, "Java et Spring Boot."
                        + (i < 9 ? " Docker." : "") + (i < 4 ? " Kubernetes." : "") + (i < 2 ? " Linux." : ""), 3);
            }
            job(tag, "copy", "TunisieTravail", role + " Java", "Entreprise 0", "Java et Spring Boot. Docker. Kubernetes. Linux.", 2);
            job(tag, "old", "Keejob", role + " Java", "Ancienne", "Java. Docker.", 70);
            job(tag, "other", "Keejob", "Comptable fiduciaire", "Fiduciaire", "Docker partout.", 3);
        });

        JsonNode market = read(get("/api/career/growth/market", token));
        assertThat(market.get("offers").asInt()).isEqualTo(12);
        assertThat(market.get("enough").asBoolean()).isTrue();
        assertThat(skill(market.get("skills"), "Docker").get("offers").asInt()).isEqualTo(9);
        assertThat(skill(market.get("skills"), "Java").get("offers").asInt()).isEqualTo(12);

        JsonNode gaps = read(get("/api/career/growth/gaps", token));
        assertThat(gaps.get("proven").toString()).contains("\"skill\":\"Java\"", "\"skill\":\"Spring Boot\"");
        assertThat(gaps.get("gaps").get(0).get("skill").asString()).isEqualTo("Docker");
        assertThat(gaps.get("gaps").get(0).get("catalogue").toString()).contains("redhat-ex188-cloud-native");
        assertThat(read(get("/api/career/growth/catalogue", token)).get("entries").size()).isBetween(25, 40);
        assertThat(read(get("/api/career/growth/targets", token)).get(0).get("role").asString()).isEqualTo(role);
        assertThat(get("/api/career/growth/plan", token).statusCode()).as("no plan yet").isEqualTo(204);

        // The AI's advice: an unknown certification and a claim are left out
        REPLIES.put("career.growth", """
                {"certifications":[
                  {"id":"redhat-ex188-cloud-native","why":"Docker est demandé dans 9 offres sur 12.","answers":["Docker"],
                   "practice":"Construire et lancer des images avec Podman.","cvAfter":"Certification EX188 (Red Hat).",
                   "priority":"haute","weeks":6},
                  {"id":"cka-not-in-catalogue","why":"x","answers":["Kubernetes"],"practice":"x","cvAfter":"x"},
                  {"id":"redhat-rh024-overview","why":"Linux : 2 offres.","answers":["Linux"],"practice":"Bases",
                   "cvAfter":"Vous avez déjà terminé RH024."}],
                 "projects":[
                  {"title":"API Spring Boot conteneurisée","why":"Docker et Kubernetes reviennent souvent.",
                   "answers":["Docker","Kubernetes"],"build":"Mettre l'API dans un conteneur et la déployer sur un petit cluster.",
                   "cvAfter":"Projet : API déployée sur Kubernetes.","resources":["redhat-ex188-cloud-native"],"priority":"haute",
                   "weeks":3}],
                 "phases":[{"title":"Projet","items":["project:1"]},{"title":"Certification","items":["cert:redhat-ex188-cloud-native"]}]}""");
        int before = CALLS.size();
        var built = post("/api/career/growth/plan", Map.of(), token);
        assertThat(built.statusCode()).as(built.body()).isEqualTo(200);
        assertThat(CALLS).hasSize(before + 1);
        JsonNode call = CALLS.getLast();
        assertThat(call.get("task").asString()).isEqualTo("career.growth");
        String prompt = call.get("messages").get(1).get("content").asString();
        assertThat(prompt).contains("POSTE VISÉ : " + role, "Docker : 9 offres sur 12", "redhat-ex188-cloud-native")
                .doesNotContain("Sarra", "Mansour", "@");
        assertThat(call.get("redact").toString()).contains("Sarra");

        JsonNode plan = read(built);
        assertThat(plan.get("phases")).hasSize(2);
        assertThat(plan.get("phases").get(0).get("title").asString()).isEqualTo("Projet");
        JsonNode project = plan.get("phases").get(0).get("items").get(0);
        JsonNode cert = plan.get("phases").get(1).get("items").get(0);
        assertThat(plan.toString()).doesNotContain("cka-not-in-catalogue", "déjà terminé");
        assertThat(project.get("detail").get("offers")).isNotEmpty();
        assertThat(project.get("resources").get(0).get("url").asString()).startsWith("https://www.redhat.com/");
        assertThat(cert.get("status").asString()).isEqualTo("todo");
        assertThat(plan.get("counts").get("todo").asInt()).isEqualTo(2);

        // Statuses: à faire → en cours → fait; « fait » offers the profile, nothing is added yet
        assertThat(patch("/api/career/growth/plan/items/" + cert.get("id").asString(), Map.of("status", "finished"), token)
                .statusCode()).isEqualTo(400);
        JsonNode doing = read(patch("/api/career/growth/plan/items/" + cert.get("id").asString(), Map.of("status", "doing"), token));
        assertThat(doing.get("status").asString()).isEqualTo("doing");
        assertThat(doing.get("proposal").isNull()).isTrue();
        assertThat(post("/api/career/growth/plan/items/" + cert.get("id").asString() + "/profile", Map.of("accept", true), token)
                .statusCode()).as("not done yet").isEqualTo(409);
        JsonNode done = read(patch("/api/career/growth/plan/items/" + cert.get("id").asString(), Map.of("status", "done"), token));
        assertThat(done.get("profileStatus").asString()).isEqualTo("offered");
        assertThat(done.get("proposal").get("title").asString()).isEqualTo("Red Hat Certified Developer in Cloud-native Applications (EX188)");
        assertThat(done.get("proposal").get("org").asString()).isEqualTo("Red Hat");
        assertThat(profile(token)).doesNotContain("EX188", "\"Docker\"");

        // Accepted, with an edit: the entry and the skill enter the profile; a skill it did not offer does not
        var accepted = post("/api/career/growth/plan/items/" + cert.get("id").asString() + "/profile",
                Map.of("accept", true, "text", "Certification obtenue en 2027", "skills", List.of("Docker", "Rust")), token);
        assertThat(accepted.statusCode()).as(accepted.body()).isEqualTo(200);
        assertThat(read(accepted).get("profileStatus").asString()).isEqualTo("added");
        String after = profile(token);
        assertThat(after).contains("EX188", "Certification obtenue en 2027", "\"name\":\"Docker\"", "\"source\":\"growth\"")
                .doesNotContain("Rust");

        // Declined: the profile does not change
        patch("/api/career/growth/plan/items/" + project.get("id").asString(), Map.of("status", "done"), token);
        var declined = post("/api/career/growth/plan/items/" + project.get("id").asString() + "/profile", Map.of("accept", false), token);
        assertThat(read(declined).get("profileStatus").asString()).isEqualTo("declined");
        assertThat(profile(token)).isEqualTo(after);

        // A new plan keeps what is done, in a phase of its own
        JsonNode again = read(post("/api/career/growth/plan", Map.of(), token));
        assertThat(again.get("phases").get(0).get("title").asString()).isEqualTo("Déjà commencé");
        assertThat(again.get("phases").get(0).get("items")).hasSize(2);
        assertThat(again.get("counts").get("done").asInt()).isEqualTo(2);

        // No offer for a role: said, no AI call
        String nour = bearer(UUID.randomUUID(), "candidate", "career", "ai");
        put("/api/career/profile", JSON.readTree("{\"target\":\"Astronaute lunaire\"}"), nour);
        int calls = CALLS.size();
        var none = post("/api/career/growth/plan", Map.of(), nour);
        assertThat(none.statusCode()).isEqualTo(409);
        assertThat(read(get("/api/career/growth/market", nour)).get("note").asString()).contains("Aucune offre");
        assertThat(CALLS).hasSize(calls);

        // Closing the account deletes the roadmap
        EventHandler deleted = handlers.stream().filter(h -> h.type().equals(Event.Types.USER_DELETED)).findFirst().orElseThrow();
        rls.asSystem(() -> deleted.handle(new Event(UUID.randomUUID(), Event.Types.USER_DELETED, OffsetDateTime.now(),
                JSON.readTree("{\"userId\":\"" + sarra + "\"}"))));
        assertThat(rls.asSystem(() -> jdbc.sql("select count(*) from career.growth_items where user_id = ?").param(sarra)
                .query(Integer.class).single())).isZero();
        assertThat(rls.asSystem(() -> jdbc.sql("select count(*) from career.growth_plans where user_id = ?").param(sarra)
                .query(Integer.class).single())).isZero();
    }

    // ---------------------------------------------------------------- helpers

    private String profile(String token) {
        return read(get("/api/career/profile", token)).get("doc").toString();
    }

    private static JsonNode skill(JsonNode skills, String name) {
        for (JsonNode s : skills) {
            if (s.get("skill").asString().equals(name)) {
                return s;
            }
        }
        throw new AssertionError("no " + name + " in " + skills);
    }

    private void job(String tag, String name, String source, String title, String company, String description, int daysAgo) {
        String key = "g" + tag + ":" + name;
        jdbc.sql("""
                        insert into career.jobs (key, source, zone, title, company, location, url, description, remote, posted_at, found_at)
                        values (?, ?, 'tunisia', ?, ?, 'Tunis', ?, ?, false, current_date - ?, now() - make_interval(days => ?))""")
                .params(key, source, title, company, "https://jobs.example.com/" + key.replace(':', '-'), description, daysAgo, daysAgo)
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
