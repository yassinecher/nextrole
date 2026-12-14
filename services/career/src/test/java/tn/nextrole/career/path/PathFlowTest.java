package tn.nextrole.career.path;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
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
 * « Mes métiers » against a stub of ai and account: the jobs read from the profile, how close each one is, the roadmap, what
 * a finished step adds to the profile, the interview, and the questions that complete it. No real AI is called.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ServiceIntegrationTest.Support.class)
@DirtiesContext // gives its database connections back to the next tests
class PathFlowTest extends ServiceIntegrationTest {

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
        registry.add("career.auto-apply.scheduled", () -> "false");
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
    void fromTheProfileToTheRoadmapAndBack() {
        UUID sarra = UUID.randomUUID();
        String token = bearer(sarra, "candidate", "career", "ai");
        assertThat(read(get("/api/career/paths", token)).get("empty").asBoolean()).isTrue();
        assertThat(post("/api/career/paths/analyse", Map.of(), token).statusCode()).as("nothing to read yet").isEqualTo(409);

        assertThat(put("/api/career/profile", JSON.readTree("""
                {"target":"Développeur Full Stack",
                 "entries":[{"kind":"job","title":"Développeur","org":"Vermeg","dates":"01/2025 - 12/2025",
                   "bullets":["Une API Spring Boot en Java avec PostgreSQL","Des images Docker"],"tools":["Java","Docker"]}],
                 "skills":[{"name":"Java"},{"name":"Spring Boot"},{"name":"Angular"}]}"""), token).statusCode()).isEqualTo(200);
        rls.asSystem(() -> {
            job("ops1", "Ingénieur DevOps (H/F)", "Docker, Kubernetes et Terraform.");
            job("ops2", "DevOps Engineer", "Docker, CI/CD, Kubernetes, AWS.");
            job("js", "Développeur JavaScript", "JavaScript seulement.");
            job("java", "Développeur Java Spring Boot", "Java, Spring Boot et SQL.");
        });

        // The analysis: an invented reason is written again, a student job is left out, a question is asked
        REPLIES.put("career.paths", """
                {"paths":[
                  {"title":"Développeur Java / Spring Boot","why":"Vous avez écrit une API Spring Boot en Java chez Vermeg.",
                   "keywords":["Java Developer"],"years":1,"weeks":3,"next":["Architecte logiciel"],
                   "needs":[{"name":"Java","core":true},{"name":"Spring Boot","core":true},{"name":"SQL","core":true},{"name":"Docker","core":false}]},
                  {"title":"Ingénieur DevOps","why":"Vous avez déployé 40 clusters chez Amazon.","keywords":["DevOps Engineer"],"years":1,"weeks":10,
                   "needs":[{"name":"Docker","core":true},{"name":"Kubernetes","core":true},{"name":"Terraform","core":true},{"name":"CI/CD","core":false}]},
                  {"title":"Stage PFE DevOps","why":"x","needs":[{"name":"Docker","core":true},{"name":"Kubernetes","core":true},{"name":"Git","core":true}]}],
                 "questions":[{"key":"kube","question":"Avez-vous déjà utilisé Kubernetes ?","why":"Demandé en DevOps","kind":"skill"}]}""");
        var analysed = post("/api/career/paths/analyse", Map.of(), token);
        assertThat(analysed.statusCode()).as(analysed.body()).isEqualTo(200);
        JsonNode board = read(analysed);
        assertThat(board.get("stale").asBoolean()).isFalse();
        assertThat(board.get("paths")).hasSize(2);
        JsonNode java = board.get("paths").get(0);
        JsonNode devops = board.get("paths").get(1);
        assertThat(java.get("title").asString()).isEqualTo("Développeur Java / Spring Boot");
        assertThat(java.get("fit").get("level").asString()).isEqualTo("ready");
        // The tests share their offers: at least ours, never the JavaScript one
        assertThat(java.get("offers").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(java.get("examples").toString()).doesNotContain("JavaScript");
        assertThat(devops.get("why").asString()).isEqualTo("Votre profil montre déjà : Docker.");
        assertThat(devops.get("idea").asBoolean()).isTrue();
        assertThat(devops.get("offers").asInt()).isGreaterThanOrEqualTo(2);
        JsonNode kubernetes = devops.get("fit").get("needs").valueStream().filter(n -> "Kubernetes".equals(n.get("name").asString())).findFirst().orElseThrow();
        assertThat(kubernetes.get("by").isNull()).isTrue();
        assertThat(kubernetes.get("offers").asInt()).isGreaterThanOrEqualTo(2);
        assertThat(board.get("questions")).as("the AI's, and what « Développeur · Vermeg » was").hasSize(2);
        assertThat(board.get("questions").get(0).get("kind").asString()).isEqualTo("type");
        JsonNode call = CALLS.getLast();
        assertThat(call.get("messages").get(1).get("content").asString()).contains("Expérience comptée dans les dates : 1 an de développement au total, dont 1 an comme salarié en entreprise")
                .doesNotContain("Sarra", "@");
        assertThat(call.get("redact").toString()).contains("Sarra");

        // A job typed by the person, the AI silent: what the offers ask for; a word that is no job is refused
        REPLIES.put("career.paths", "{}");
        assertThat(post("/api/career/paths", Map.of("title", "Stage DevOps"), token).statusCode()).isEqualTo(400);
        assertThat(post("/api/career/paths", Map.of("title", "Dompteur de quokkas"), token).statusCode()).isEqualTo(400);

        // The roadmap
        String id = devops.get("id").asString();
        REPLIES.put("career.plan", """
                {"learn":[{"skill":"Kubernetes","goal":"Déployer une application avec un Deployment et un Service.","weeks":3}],
                 "certifications":[{"id":"lf-kcna","essential":false,"why":"Elle prouve les bases de Kubernetes pour ce métier."},{"id":"inventee","why":"x"}],
                 "projects":[{"title":"Déployer une API sur Kubernetes","why":"Vous partez de votre API.","skills":["Docker","Kubernetes"],
                   "steps":["Écrire le Dockerfile","Créer un cluster local","Déployer avec un manifeste"],"result":"Un dépôt GitHub","weeks":2}],
                 "questions":[]}""");
        JsonNode plan = read(post("/api/career/paths/" + id + "/plan", Map.of(), token));
        assertThat(plan.get("path").get("status").asString()).isEqualTo("chosen");
        assertThat(plan.get("path").get("planned").asBoolean()).isTrue();
        assertThat(plan.get("scores")).hasSize(1);
        assertThat(plan.get("steps").toString()).contains("lf-kcna").doesNotContain("inventee");
        JsonNode learn = step(plan, "learn", "Kubernetes");
        assertThat(learn.get("resources").get(0).get("url").asString()).startsWith("https://");
        assertThat(step(plan, "certification", "KCNA").get("certification").get("price").asString()).isNotBlank();
        int before = plan.get("path").get("fit").get("score").asInt();

        // One piece of the project ticked: the project is under way
        JsonNode project = step(plan, "project", "API");
        plan = read(patch("/api/career/paths/" + id + "/steps/" + project.get("id").asString(), Map.of("piece", 0, "done", true), token));
        assertThat(step(plan, "project", "API").get("status").asString()).isEqualTo("doing");
        assertThat(step(plan, "project", "API").get("detail").get("build").get(0).get("done").asBoolean()).isTrue();

        // Kubernetes learnt: the readiness moves at once, the profile only with a yes
        String at = "/api/career/paths/" + id + "/steps/" + learn.get("id").asString();
        plan = read(patch(at, Map.of("status", "done"), token));
        assertThat(plan.get("path").get("fit").get("score").asInt()).isGreaterThan(before);
        assertThat(step(plan, "learn", "Kubernetes").get("profileStatus").asString()).isEqualTo("offered");
        assertThat(plan.get("path").get("progress").get("learnDone").asInt()).isEqualTo(1);
        assertThat(profile(token)).doesNotContain("Kubernetes");
        plan = read(post(at + "/profile", Map.of("accept", true, "skills", List.of("Kubernetes", "Rust")), token));
        assertThat(step(plan, "learn", "Kubernetes").get("profileStatus").asString()).isEqualTo("added");
        assertThat(profile(token)).contains("\"name\":\"Kubernetes\"").doesNotContain("Rust");
        assertThat(read(get("/api/career/paths", token)).get("stale").asBoolean()).as("the profile changed").isTrue();

        // A new roadmap keeps what is done and what is under way
        plan = read(post("/api/career/paths/" + id + "/plan", Map.of(), token));
        assertThat(step(plan, "learn", "Kubernetes").get("status").asString()).isEqualTo("done");
        assertThat(plan.get("steps").valueStream().filter(s -> "project".equals(s.get("kind").asString()))).hasSize(1);

        // The interview of the job
        StringBuilder b = new StringBuilder("{\"questions\":[");
        for (String skill : List.of("Docker", "Kubernetes", "Terraform", "CI/CD", "Docker", "Terraform")) {
            b.append("{\"kind\":\"technical\",\"skill\":\"").append(skill).append("\",\"question\":\"À quoi sert ").append(skill)
                    .append(" dans un projet numéro ").append(b.length()).append(" ?\",\"why\":\"Bases\",")
                    .append("\"answer\":\"Expliquez le besoin, puis un exemple simple et une limite.\"},");
        }
        REPLIES.put("career.interview", b.substring(0, b.length() - 1) + "]}");
        JsonNode interview = read(post("/api/career/paths/" + id + "/interview", Map.of(), token));
        assertThat(interview.get("interview").get("questions")).hasSize(6);
        interview = read(patch("/api/career/paths/" + id + "/interview", Map.of("question", 2, "mark", "review"), token));
        assertThat(interview.get("weak").get(0).get("skill").asString()).isEqualTo("Terraform");
        assertThat(interview.get("weak").get(0).get("resources")).isNotEmpty();

        // A question: the AI tidies the answer, an invented figure is refused, the profile changes only on « oui »
        String question = "/api/career/paths/questions/" + board.get("questions").get(1).get("id").asString();
        String type = "/api/career/paths/questions/" + board.get("questions").get(0).get("id").asString();
        assertThat(post(type + "/answer", Map.of("answer", "diploma"), token).statusCode()).isEqualTo(400);
        assertThat(read(post(type + "/answer", Map.of("answer", "freelance"), token)).get("status").asString()).isEqualTo("added");
        JsonNode overview = read(get("/api/career/profile/overview", token));
        assertThat(overview.get("experience").get("freelance").asDouble()).isEqualTo(1.0);
        assertThat(overview.get("experience").get("company").asDouble()).isZero();
        assertThat(overview.get("sections").get("freelance").asInt()).isEqualTo(1);
        REPLIES.put("career.answer", """
                {"text":"J'ai déployé 12 applications sur Kubernetes chez Google.","ask":"Combien d'applications ?",
                 "skills":[{"name":"Helm","evidence":"x"}]}""");
        JsonNode answer = read(post(question + "/answer", Map.of("answer", "oui avec Helm dans mon projet d'études"), token));
        assertThat(answer.get("improved").isNull()).as("it said more than the person").isTrue();
        REPLIES.put("career.answer", """
                {"text":"J'ai utilisé Helm dans mon projet d'études.","ask":"Combien d'applications ?",
                 "skills":[{"name":"Helm","evidence":"projet d'études"}]}""");
        answer = read(post(question + "/answer", Map.of("answer", "oui avec Helm dans mon projet d'études"), token));
        assertThat(answer.get("improved").asString()).isEqualTo("J'ai utilisé Helm dans mon projet d'études.");
        assertThat(answer.get("ask").asString()).isEqualTo("Combien d'applications ?");
        assertThat(profile(token)).doesNotContain("Helm");
        assertThat(read(post(question + "/keep", Map.of("text", "J'ai utilisé Helm dans mon projet d'études.", "skills", List.of("Helm")), token)).get("questions"))
                .noneMatch(q -> q.get("question").asString().contains("Kubernetes"));
        assertThat(profile(token)).contains("\"name\":\"Helm\"");

        // Someone else sees nothing of it
        String other = bearer(UUID.randomUUID(), "candidate", "career", "ai");
        assertThat(get("/api/career/paths/" + id, other).statusCode()).isEqualTo(404);
        assertThat(post(question + "/skip", Map.of(), other).statusCode()).isEqualTo(404);

        // Hidden, chosen again, then the account closes: nothing stays
        assertThat(read(patch("/api/career/paths/" + id, Map.of("status", "hidden"), token)).get("status").asString()).isEqualTo("hidden");
        assertThat(patch("/api/career/paths/" + id, Map.of("status", "loved"), token).statusCode()).isEqualTo(400);
        EventHandler deleted = handlers.stream().filter(h -> h.type().equals(Event.Types.USER_DELETED)).findFirst().orElseThrow();
        rls.asSystem(() -> deleted.handle(new Event(UUID.randomUUID(), Event.Types.USER_DELETED, OffsetDateTime.now(),
                JSON.readTree("{\"userId\":\"" + sarra + "\"}"))));
        for (String table : List.of("paths", "path_steps", "path_scores", "path_boards", "cv_target_questions")) {
            assertThat(rls.asSystem(() -> jdbc.sql("select count(*) from career." + table + " where user_id = ?").param(sarra)
                    .query(Integer.class).single())).as(table).isZero();
        }
    }

    // ---------------------------------------------------------------- helpers

    private String profile(String token) {
        return read(get("/api/career/profile", token)).get("doc").toString();
    }

    private static JsonNode step(JsonNode detail, String kind, String title) {
        return detail.get("steps").valueStream().filter(s -> kind.equals(s.get("kind").asString()) && s.get("title").asString().contains(title))
                .findFirst().orElseThrow(() -> new AssertionError("no " + kind + " " + title + " in " + detail.get("steps")));
    }

    private void job(String name, String title, String description) {
        jdbc.sql("""
                        insert into career.jobs (key, source, zone, title, company, location, url, description, remote, posted_at, found_at)
                        values (?, 'Keejob', 'tunisia', ?, ?, 'Tunis', ?, ?, false, current_date, now())""")
                .params("path:" + name, title, "Entreprise " + name, "https://jobs.example.com/path-" + name, description)
                .update();
    }

    private static HttpServer stub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/internal/chat", exchange -> {
                JsonNode body = JSON.readTree(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                CALLS.add(body);
                reply(exchange, "{\"text\":\"ok\",\"data\":" + REPLIES.getOrDefault(body.path("task").asString(""), "{}")
                        + ",\"provider\":\"Stub\",\"model\":\"stub\",\"ms\":5}");
            });
            server.createContext("/internal/users/names", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                reply(exchange, "{\"" + body.replaceAll(".*\\[\"([^\"]+)\".*", "$1") + "\":\"Sarra Mansour\"}");
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void reply(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
