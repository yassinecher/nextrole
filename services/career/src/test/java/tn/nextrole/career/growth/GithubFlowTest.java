package tn.nextrole.career.growth;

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
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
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
 * The candidate's GitHub projects against a stub of GitHub, account and ai: only the linked account's
 * public repositories, nothing in the profile or the CV without a yes. No real call leaves.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ServiceIntegrationTest.Support.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DirtiesContext // gives its database connections back to the next tests
class GithubFlowTest extends ServiceIntegrationTest {

    private static final List<JsonNode> AI_CALLS = new CopyOnWriteArrayList<>();
    private static final List<String> GITHUB_CALLS = new CopyOnWriteArrayList<>();
    private static final Map<String, String> LINKED = new ConcurrentHashMap<>();
    private static volatile String review = "{}";
    private static volatile boolean aiDown;
    private static final HttpServer STUB = stub();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        database(registry, "career");
        String base = "http://localhost:" + STUB.getAddress().getPort();
        registry.add("nextrole.career.ai-url", () -> base);
        registry.add("nextrole.career.account-url", () -> base);
        registry.add("career.github.api-url", () -> base + "/gh");
        registry.add("career.github.min-interval-ms", () -> "0");
        registry.add("GITHUB_CLIENT_ID", () -> "");
        registry.add("GITHUB_CLIENT_SECRET", () -> "");
        registry.add("GITHUB_TOKEN", () -> "");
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
    @Order(2) // ends with GitHub refusing more calls, which the shared client remembers
    void importReviewAndDeletion() {
        GITHUB_CALLS.clear();
        AI_CALLS.clear();
        UUID lina = UUID.randomUUID();
        String token = bearer(lina, "candidate", "career", "ai");
        put("/api/career/profile", JSON.readTree("{\"target\":\"Développeuse Java\"}"), token);

        // Not linked: said, and GitHub is not asked anything
        assertThat(read(get("/api/career/github/account", token)).get("linked").asBoolean()).isFalse();
        assertThat(get("/api/career/github/repos", token).statusCode()).isEqualTo(409);
        assertThat(GITHUB_CALLS).isEmpty();

        // Not linked either: the account the candidate gives, kept as the GitHub link of their profile
        String nour = bearer(UUID.randomUUID(), "candidate", "career", "ai");
        for (String unknown : List.of("inconnu", "une-entreprise", "../user", " ")) {
            assertThat(put("/api/career/github/account", Map.of("login", unknown), nour).statusCode()).as(unknown).isEqualTo(400);
        }
        JsonNode mine = read(put("/api/career/github/account", Map.of("login", "https://github.com/lina-dev/"), nour));
        assertThat(mine.get("login").asString()).isEqualTo("lina-dev");
        assertThat(mine.get("declared").asBoolean()).isTrue();
        assertThat(profile(nour)).contains("https://github.com/lina-dev");
        assertThat(read(get("/api/career/github/repos", nour))).hasSize(1);

        // Linked: only the account's own public repositories
        LINKED.put(lina.toString(), "98765");
        assertThat(read(get("/api/career/github/account", token)).get("login").asString()).isEqualTo("lina-dev");
        JsonNode repos = read(get("/api/career/github/repos", token));
        assertThat(repos).hasSize(1);
        assertThat(repos.get(0).get("name").asString()).isEqualTo("gestion-stock");
        assertThat(post("/api/career/github/repos/linux/read", Map.of(), token).statusCode()).as("a fork").isEqualTo(404);
        assertThat(post("/api/career/github/repos/autre-depot/read", Map.of(), token).statusCode()).isEqualTo(404);

        // Read: a project is offered, nothing enters the profile
        String before = profile(token);
        var got = post("/api/career/github/repos/gestion-stock/read", Map.of(), token);
        assertThat(got.statusCode()).as(got.body()).isEqualTo(200);
        JsonNode proposal = read(got).get("proposal");
        assertThat(proposal.get("text").asString()).isEqualTo("Suivi du stock d’un magasin");
        assertThat(proposal.get("dates").asString()).isEqualTo("2024 – 2025");
        assertThat(proposal.get("tools").toString()).contains("Java", "Spring Boot", "Docker");
        assertThat(profile(token)).isEqualTo(before);
        assertThat(post("/api/career/github/repos/gestion-stock/cv", Map.of(), token).statusCode()).as("not accepted").isEqualTo(409);

        // Accepted, with an edit; a technology the repository does not show is left out
        var accepted = post("/api/career/github/repos/gestion-stock/profile",
                Map.of("accept", true, "title", "Gestion de stock", "tools", List.of("Java", "Docker", "Rust")), token);
        assertThat(accepted.statusCode()).as(accepted.body()).isEqualTo(200);
        assertThat(profile(token)).contains("Gestion de stock", "\"source\":\"github\"", "https://github.com/lina-dev/gestion-stock")
                .doesNotContain("Rust");
        assertThat(post("/api/career/github/repos/gestion-stock/profile", Map.of("accept", true), token).statusCode()).isEqualTo(409);

        // Into the CV: asked for, once
        var noCv = post("/api/career/github/repos/gestion-stock/cv", Map.of(), token);
        assertThat(noCv.statusCode()).as("no CV yet").isEqualTo(409);
        rls.asSystem(() -> jdbc.sql("""
                        insert into career.cvs (user_id, name, tree, is_primary) values (?, 'Mon CV', cast(? as jsonb), true)""")
                .params(lina, "{\"header\":{\"name\":\"L\"},\"sections\":[]}").update());
        for (int i = 0; i < 2; i++) {
            var cv = post("/api/career/github/repos/gestion-stock/cv", Map.of(), token);
            assertThat(cv.statusCode()).as(cv.body()).isEqualTo(200);
            assertThat(read(cv).get("inCv").asBoolean()).isTrue();
        }
        String tree = rls.asSystem(() -> jdbc.sql("select tree::text from career.cvs where user_id = ?").param(lina)
                .query(String.class).single());
        assertThat(tree.split("Gestion de stock", -1)).hasSize(2);
        assertThat(tree).contains("https://github.com/lina-dev/gestion-stock");

        // Review: the AI's invented lines are left out, and no secret or address reaches it
        review = """
                {"recruiter":"Une application de stock claire, en Java.","strengths":["API Spring Boot organisée","Utilisée par 500 magasins"],
                 "fixes":[{"priority":"haute","text":"Expliquez les choix de conception."}],"cvAfter":"Application de stock en Java."}""";
        var reviewed = post("/api/career/github/repos/gestion-stock/review", Map.of(), token);
        assertThat(reviewed.statusCode()).as(reviewed.body()).isEqualTo(200);
        JsonNode r = read(reviewed);
        assertThat(r.get("ai").get("strengths")).hasSize(1);
        assertThat(r.get("checks")).hasSize(9);
        assertThat(r.get("fixes").toString()).contains("Expliquez les choix", "Aucun fichier de test");
        JsonNode call = AI_CALLS.getLast();
        assertThat(call.get("task").asString()).isEqualTo("github.review");
        assertThat(call.get("messages").toString()).contains("gestion-stock").doesNotContain("lina@example.com", "s3cr3t", ".env");
        assertThat(call.get("redact").toString()).contains("Lina", "lina-dev");

        // The AI is down: the code's checks stay
        aiDown = true;
        JsonNode alone = read(post("/api/career/github/repos/gestion-stock/review", Map.of(), token));
        assertThat(alone.get("ai").isNull()).isTrue();
        assertThat(alone.get("aiNote").asString()).contains("contrôles du code");
        aiDown = false;

        // Another candidate sees nothing of it
        String other = bearer(UUID.randomUUID(), "candidate", "career", "ai");
        assertThat(get("/api/career/github/repos/gestion-stock", other).statusCode()).isEqualTo(404);

        // Closing the account deletes the repositories read
        EventHandler deleted = handlers.stream().filter(h -> h.type().equals(Event.Types.USER_DELETED)).findFirst().orElseThrow();
        rls.asSystem(() -> deleted.handle(new Event(UUID.randomUUID(), Event.Types.USER_DELETED, OffsetDateTime.now(),
                JSON.readTree("{\"userId\":\"" + lina + "\"}"))));
        assertThat(rls.asSystem(() -> jdbc.sql("select count(*) from career.github_repos where user_id = ?").param(lina)
                .query(Integer.class).single())).isZero();

        // GitHub's limit: a clear message, and no more request before its time
        UUID sami = UUID.randomUUID();
        LINKED.put(sami.toString(), "429");
        String samiToken = bearer(sami, "candidate", "career", "ai");
        var busy = get("/api/career/github/repos", samiToken);
        assertThat(busy.statusCode()).isEqualTo(503);
        assertThat(busy.body()).contains("github_busy");
        int calls = GITHUB_CALLS.size();
        assertThat(get("/api/career/github/repos", samiToken).statusCode()).isEqualTo(503);
        assertThat(GITHUB_CALLS).hasSize(calls);
    }

    /** A public repository given as proof of an answer: read once, the part of a team asked for, nothing kept without a yes. */
    @Test
    @Order(1)
    void aRepositoryProvesAnAnswer() {
        UUID rim = UUID.randomUUID();
        String token = bearer(rim, "candidate", "career", "ai");
        put("/api/career/profile", JSON.readTree("{\"target\":\"Développeuse Java\"}"), token);
        UUID id = rls.asSystem(() -> jdbc.sql("insert into career.cv_target_questions (user_id, key, question, why, kind) values (?, 'offer_spring_boot', "
                + "'Dans quel projet avez-vous utilisé Spring Boot ?', 'L’offre le demande.', 'entry') returning id").param(rim).query(UUID.class).single());
        String at = "/api/career/paths/questions/" + id;
        assertThat(post(at + "/repo", Map.of("url", "https://github.com/lina-dev/gestion-stock"), token).statusCode()).as("the answer first").isEqualTo(409);
        review = """
                {"text":"J’ai développé une application de stock avec Spring Boot.","ask":"",
                 "entries":[{"into":"","kind":"project","type":"personal","title":"Application de stock","org":"","dates":"","text":"Une application de stock.",
                   "bullets":["Développé une application de stock avec Spring Boot"],"tools":["Spring Boot"]}],"skills":[],"languages":[]}""";
        JsonNode v = read(post(at + "/answer", Map.of("answer", "J’ai développé une application de stock avec Spring Boot, un projet personnel."), token));
        assertThat(v.get("steps").get(0).get("kind").asString()).as(v.toString()).isEqualTo("repo");
        assertThat(post(at + "/follow", Map.of("answer", "https://gitlab.com/x/y"), token).statusCode()).isEqualTo(400);
        assertThat(post(at + "/follow", Map.of("answer", "https://github.com/lina-dev/prive"), token).statusCode()).as("private or unknown").isEqualTo(400);

        review = """
                {"title":"Suivi du stock d’un magasin","summary":"Une application Spring Boot pour suivre le stock.","architecture":"Une API Spring Boot dans un conteneur Docker.",
                 "features":[{"text":"Suivi du stock","file":"src/Main.java"},{"text":"Connexion des vendeurs","file":"README.md"}],"planned":[],
                 "bullets":[{"text":"Développé une API Spring Boot pour le stock","file":"src/Main.java"}]}""";
        v = read(post(at + "/follow", Map.of("answer", "Le voici : github.com/lina-dev/gestion-stock"), token));
        JsonNode repo = v.get("repo");
        assertThat(repo.get("mine").asBoolean()).as("nothing says that it is theirs").isFalse();
        assertThat(repo.get("features")).hasSize(1);
        assertThat(repo.get("planned").toString()).contains("Connexion des vendeurs");
        assertThat(v.get("steps").get(1).get("kind").asString()).isEqualTo("part");
        assertThat(v.get("adds").get("entries").get(0).get("repo").asString()).isEqualTo("https://github.com/lina-dev/gestion-stock");
        assertThat(v.get("adds").toString()).as("not theirs until they say what they did").doesNotContain("pour le stock\"]");
        assertThat(AI_CALLS.getLast().get("task").asString()).isEqualTo("github.project");
        assertThat(AI_CALLS.getLast().get("messages").toString()).doesNotContain("s3cr3t", "lina@example.com", ".env");
        assertThat(profile(token)).doesNotContain("gestion-stock");

        v = read(post(at + "/follow", Map.of("answer", ""), token));
        assertThat(v.get("ask").asString()).isEmpty();
        JsonNode kept = read(post(at + "/keep", Map.of("toCv", true), token));
        assertThat(kept.get("inCv").asBoolean()).as("no CV yet").isFalse();
        assertThat(profile(token)).contains("https://github.com/lina-dev/gestion-stock", "\"type\":\"personal\"");
        assertThat(read(get("/api/career/profile/overview", token)).get("repositories")).hasSize(1);
        assertThat(read(get("/api/career/github/account", token)).get("linked").asBoolean()).as("a repository given as proof links no account").isFalse();
    }

    /** The AI is silent: the person's words stay, what it had found stays too, and the page says why. */
    @Test
    @Order(3)
    void aSilentAiLosesNothing() {
        UUID sana = UUID.randomUUID();
        String token = bearer(sana, "candidate", "career", "ai");
        put("/api/career/profile", JSON.readTree("{\"target\":\"Développeuse Java\"}"), token);
        UUID id = rls.asSystem(() -> jdbc.sql("insert into career.cv_target_questions (user_id, key, question, why, kind) values (?, 'offer_docker', "
                + "'Dans quel projet avez-vous utilisé Docker ?', 'L’offre le demande.', 'entry') returning id").param(sana).query(UUID.class).single());
        String at = "/api/career/paths/questions/" + id;
        String said = "J’ai développé une application de stock pour un client avec Spring Boot et Docker.";
        try {
            aiDown = true;
            JsonNode v = read(post(at + "/answer", Map.of("answer", said), token));
            assertThat(v.get("note").asString()).contains("réessayez");
            assertThat(v.get("adds").get("quote").asString()).isEqualTo(said);
            assertThat(v.get("adds").has("note")).isFalse();

            aiDown = false;
            review = """
                    {"text":"J’ai développé une application de stock avec Spring Boot et Docker.","ask":"Quel était votre rôle ?",
                     "entries":[{"into":"","kind":"project","type":"client","title":"Application de stock","org":"","dates":"","text":"",
                       "bullets":["Développé une application de stock avec Spring Boot"],"tools":["Spring Boot","Docker"]}],"skills":[],"languages":[]}""";
            v = read(post(at + "/answer", Map.of("answer", said), token));
            assertThat(v.path("note").asString(null)).isNull();
            v = read(post(at + "/follow", Map.of("answer", ""), token));
            assertThat(v.get("steps").get(1).get("kind").asString()).isEqualTo("detail");

            aiDown = true;
            v = read(post(at + "/follow", Map.of("answer", "J’ai tout fait seule."), token));
            assertThat(v.get("note").asString()).isNotBlank();
            assertThat(v.get("adds").get("entries").get(0).get("title").asString()).isEqualTo("Application de stock");
        } finally {
            aiDown = false;
        }
    }

    private String profile(String token) {
        return read(get("/api/career/profile", token)).get("doc").toString();
    }

    private static HttpServer stub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/gh", GithubFlowTest::github);
            server.createContext("/internal/chat", x -> {
                AI_CALLS.add(JSON.readTree(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
                if (aiDown) {
                    reply(x, 503, "{\"error\":\"ai_unavailable\",\"message\":\"x\"}");
                } else {
                    reply(x, 200, "{\"text\":\"ok\",\"data\":" + review + ",\"provider\":\"Stub\",\"model\":\"stub\",\"ms\":5}");
                }
            });
            server.createContext("/internal/users/names", x -> {
                String body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                reply(x, 200, "{\"" + body.replaceAll(".*\\[\"([^\"]+)\".*", "$1") + "\":\"Lina Trabelsi\"}");
            });
            server.createContext("/internal/users/github", x -> {
                String id = LINKED.get(JSON.readTree(x.getRequestBody().readAllBytes()).path("userId").asString(""));
                reply(x, id == null ? 404 : 200, id == null ? "{}" : "{\"id\":\"" + id + "\"}");
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void github(HttpExchange x) throws IOException {
        String path = x.getRequestURI().toString().substring(3);
        GITHUB_CALLS.add(path);
        String repo = "/repos/lina-dev/gestion-stock";
        if (path.equals("/user/98765")) {
            reply(x, 200, "{\"login\":\"lina-dev\",\"html_url\":\"https://github.com/lina-dev\"}");
        } else if (path.equals("/users/lina-dev")) {
            reply(x, 200, "{\"login\":\"lina-dev\",\"type\":\"User\",\"html_url\":\"https://github.com/lina-dev\"}");
        } else if (path.equals("/users/une-entreprise")) {
            reply(x, 200, "{\"login\":\"une-entreprise\",\"type\":\"Organization\",\"html_url\":\"https://github.com/une-entreprise\"}");
        } else if (path.startsWith("/user/429")) {
            x.getResponseHeaders().add("x-ratelimit-remaining", "0");
            x.getResponseHeaders().add("x-ratelimit-reset", String.valueOf(System.currentTimeMillis() / 1000 + 600));
            reply(x, 403, "{}");
        } else if (path.startsWith("/users/lina-dev/repos")) {
            reply(x, 200, """
                    [{"id":11,"name":"gestion-stock","owner":{"login":"lina-dev"},"private":false,"visibility":"public","fork":false,
                      "description":"Suivi du stock d’un magasin","html_url":"https://github.com/lina-dev/gestion-stock","language":"Java",
                      "default_branch":"main","pushed_at":"2025-01-10T10:00:00Z","created_at":"2024-02-01T10:00:00Z",
                      "stargazers_count":2,"topics":["java"],"license":null,"homepage":null,"archived":false},
                     {"id":12,"name":"linux","owner":{"login":"lina-dev"},"private":false,"fork":true},
                     {"id":13,"name":"prive","owner":{"login":"lina-dev"},"private":true,"fork":false}]""");
        } else if (path.equals(repo)) {
            reply(x, 200, """
                    {"id":11,"name":"gestion-stock","owner":{"login":"lina-dev"},"private":false,"visibility":"public","fork":false,
                     "description":"Suivi du stock d’un magasin","html_url":"https://github.com/lina-dev/gestion-stock","language":"Java",
                     "default_branch":"main","pushed_at":"2025-01-10T10:00:00Z","created_at":"2024-02-01T10:00:00Z","stargazers_count":2,"topics":["java"]}""");
        } else if (path.startsWith(repo + "/contributors")) {
            reply(x, 200, "[{\"login\":\"lina-dev\",\"type\":\"User\",\"contributions\":40},{\"login\":\"dependabot[bot]\",\"type\":\"Bot\",\"contributions\":9}]");
        } else if (path.equals(repo + "/languages")) {
            reply(x, 200, "{\"Java\":9000,\"HTML\":100}");
        } else if (path.startsWith(repo + "/git/trees/main")) {
            reply(x, 200, """
                    {"truncated":false,"tree":[{"path":"pom.xml","type":"blob"},{"path":"src","type":"tree"},
                     {"path":"src/Main.java","type":"blob"},{"path":"Dockerfile","type":"blob"},{"path":".env","type":"blob"}]}""");
        } else if (path.equals(repo + "/contents/pom.xml")) {
            reply(x, 200, "<artifactId>spring-boot-starter-web</artifactId>");
        } else if (path.equals(repo + "/readme")) {
            reply(x, 200, "# Stock\n\nAPI Spring Boot pour le stock. Contact : lina@example.com\n\npassword=s3cr3t");
        } else if (path.equals(repo + "/commits?per_page=1")) {
            x.getResponseHeaders().add("Link", "<http://localhost:" + STUB.getAddress().getPort() + "/gh" + repo
                    + "/commits?per_page=1&page=40>; rel=\"last\"");
            reply(x, 200, "[{\"commit\":{\"committer\":{\"date\":\"2025-01-10T10:00:00Z\"}}}]");
        } else if (path.startsWith(repo + "/commits")) {
            reply(x, 200, "[{\"commit\":{\"committer\":{\"date\":\"2024-02-01T10:00:00Z\"}}}]");
        } else {
            reply(x, 404, "{}");
        }
    }

    private static void reply(HttpExchange x, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().add("Content-Type", "application/json");
        x.sendResponseHeaders(status, bytes.length);
        x.getResponseBody().write(bytes);
        x.close();
    }
}
