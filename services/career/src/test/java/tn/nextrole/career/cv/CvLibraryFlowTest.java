package tn.nextrole.career.cv;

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
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.EventHandler;
import tn.nextrole.platform.test.ServiceIntegrationTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * « Mes CV » against stubs of ai and account: create (blank, from the profile, a copy), the primary
 * CV that /api/career/cv and /internal/cvs serve, rename and target, versions kept per CV, the compare
 * of two versions, the last CV that cannot be deleted, another candidate's ids refused, and a closed
 * account that loses every CV.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ServiceIntegrationTest.Support.class)
class CvLibraryFlowTest extends ServiceIntegrationTest {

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
    List<EventHandler> handlers;
    @Autowired
    JdbcClient jdbc;

    @Test
    void severalCvsPerCandidate() {
        UUID sarra = UUID.randomUUID();
        String token = bearer(sarra, "candidate", "career", "ai");
        assertThat(read(get("/api/career/cvs", token))).isEmpty();

        // The first CV, blank: the primary one, served by /api/career/cv
        var made = post("/api/career/cvs", Map.of("from", "empty", "name", "CV Java", "targetRole", "Développeuse Java",
                "email", "sarra@example.com"), token);
        assertThat(made.statusCode()).as(made.body()).isEqualTo(200);
        JsonNode java = read(made);
        String javaId = java.get("id").asString();
        assertThat(java.get("primary").asBoolean()).isTrue();
        assertThat(java.get("name").asString()).isEqualTo("CV Java");
        assertThat(read(get("/api/career/cv", token)).get("id").asString()).isEqualTo(javaId);
        assertThat(post("/api/career/cvs", Map.of("from", "moon"), token).statusCode()).isEqualTo(400);

        // The last CV cannot be deleted
        var last = delete("/api/career/cvs/" + javaId, token);
        assertThat(last.statusCode()).isEqualTo(409);
        assertThat(read(last).get("error").asString()).isEqualTo("last_cv");

        // An edit of the CV Java: its own versions
        ObjectNode tree = (ObjectNode) java.get("tree");
        tree.put("summary", "Développeuse Java à Tunis.");
        JsonNode saved = read(put("/api/career/cvs/" + javaId, Map.of("tree", tree, "version", java.get("version").asInt(),
                "note", "Résumé ajouté"), token));
        assertThat(saved.get("version").asInt()).isEqualTo(2);
        assertThat(put("/api/career/cvs/" + javaId, Map.of("tree", tree, "version", 1), token).statusCode()).as("stale").isEqualTo(409);
        JsonNode javaVersions = read(get("/api/career/cvs/" + javaId + "/versions", token));
        assertThat(javaVersions).hasSize(2);

        // A copy: its own history, starting at one version; the source is unchanged
        JsonNode copy = read(post("/api/career/cvs", Map.of("from", "copy", "sourceId", javaId, "sector", "Restauration"), token));
        String copyId = copy.get("id").asString();
        assertThat(copy.get("name").asString()).isEqualTo("Copie de CV Java");
        assertThat(copy.get("targetRole").asString()).isEqualTo("Développeuse Java");
        assertThat(copy.get("sector").asString()).isEqualTo("Restauration");
        assertThat(copy.get("primary").asBoolean()).isFalse();
        assertThat(copy.get("tree").get("summary").asString()).isEqualTo("Développeuse Java à Tunis.");
        JsonNode copyVersions = read(get("/api/career/cvs/" + copyId + "/versions", token));
        assertThat(copyVersions).hasSize(1);
        assertThat(copyVersions.get(0).get("note").asString()).isEqualTo("Copié de « CV Java »");
        assertThat(read(get("/api/career/cvs/" + javaId + "/versions", token))).hasSize(2);

        // Rename and target
        JsonNode renamed = read(put("/api/career/cvs/" + copyId + "/details", Map.of("name", "CV restaurant",
                "targetRole", "Serveuse", "sector", "Restauration"), token));
        assertThat(renamed.get("name").asString()).isEqualTo("CV restaurant");
        assertThat(renamed.get("targetRole").asString()).isEqualTo("Serveuse");
        assertThat(put("/api/career/cvs/" + copyId + "/details", Map.of("name", " "), token).statusCode()).isEqualTo(400);
        assertThat(put("/api/career/cvs/" + copyId + "/details", Map.of("name", "x", "jobId", UUID.randomUUID()), token)
                .statusCode()).as("unknown offer").isEqualTo(404);

        // An edit of the copy, then the compare: the summary changed, the sections did not
        ObjectNode copyTree = (ObjectNode) copy.get("tree");
        copyTree.put("summary", "Serveuse rigoureuse, à l’écoute des clients.");
        read(put("/api/career/cvs/" + copyId, Map.of("tree", copyTree, "version", copy.get("version").asInt(), "note", "Pour la restauration"), token));
        String firstCopyVersion = copyVersions.get(0).get("id").asString();
        JsonNode diff = read(get("/api/career/cvs/" + copyId + "/compare?from=" + firstCopyVersion, token));
        assertThat(diff.get("to").get("note").asString()).isEqualTo("Version actuelle");
        JsonNode summary = part(diff, "summary");
        assertThat(summary.get("status").asString()).isEqualTo("changed");
        assertThat(summary.get("before").get(0).asString()).isEqualTo("Développeuse Java à Tunis.");
        assertThat(summary.get("after").get(0).asString()).contains("Serveuse");
        assertThat(part(diff, "header").get("status").asString()).isEqualTo("same");
        assertThat(diff.get("changed").asInt()).isEqualTo(1);
        String secondCopyVersion = read(get("/api/career/cvs/" + copyId + "/versions", token)).get(0).get("id").asString();
        JsonNode between = read(get("/api/career/cvs/" + copyId + "/compare?from=" + firstCopyVersion + "&to=" + secondCopyVersion, token));
        assertThat(part(between, "summary").get("status").asString()).isEqualTo("changed");
        assertThat(get("/api/career/cvs/" + copyId + "/compare?from=" + javaVersions.get(0).get("id").asString(), token).statusCode())
                .as("a version of another CV").isEqualTo(404);

        // The copy becomes the primary CV: /api/career/cv, the list and coach's read follow
        assertThat(read(post("/api/career/cvs/" + copyId + "/primary", Map.of(), token)).get("primary").asBoolean()).isTrue();
        assertThat(read(get("/api/career/cv", token)).get("id").asString()).isEqualTo(copyId);
        assertThat(read(get("/internal/cvs/" + sarra, internal())).get("id").asString()).isEqualTo(copyId);
        JsonNode list = read(get("/api/career/cvs", token));
        assertThat(list).hasSize(2);
        assertThat(list.get(0).get("id").asString()).isEqualTo(copyId);
        assertThat(list.get(0).get("primary").asBoolean()).isTrue();
        assertThat(list.get(1).get("primary").asBoolean()).isFalse();
        assertThat(list.get(0).get("template").asString()).isNotBlank();

        // A version restored in one CV leaves the other alone
        JsonNode restored = read(post("/api/career/cvs/" + copyId + "/versions/" + firstCopyVersion + "/restore", Map.of(), token));
        assertThat(restored.get("tree").get("summary").asString()).isEqualTo("Développeuse Java à Tunis.");
        assertThat(read(get("/api/career/cvs/" + javaId + "/versions", token))).hasSize(2);

        // Someone else's ids: 404 everywhere, nothing changed
        UUID nour = UUID.randomUUID();
        String other = bearer(nour, "candidate", "career", "ai");
        String javaPath = "/api/career/cvs/" + javaId;
        assertThat(get(javaPath, other).statusCode()).isEqualTo(404);
        assertThat(put(javaPath, Map.of("tree", tree, "version", 2), other).statusCode()).isEqualTo(404);
        assertThat(put(javaPath + "/details", Map.of("name", "Volé"), other).statusCode()).isEqualTo(404);
        assertThat(post(javaPath + "/primary", Map.of(), other).statusCode()).isEqualTo(404);
        assertThat(delete(javaPath, other).statusCode()).isEqualTo(404);
        assertThat(get(javaPath + "/versions", other).statusCode()).isEqualTo(404);
        assertThat(get(javaPath + "/versions/" + javaVersions.get(0).get("id").asString(), other).statusCode()).isEqualTo(404);
        assertThat(post(javaPath + "/versions/" + javaVersions.get(0).get("id").asString() + "/restore", Map.of(), other).statusCode())
                .isEqualTo(404);
        assertThat(get(javaPath + "/compare?from=" + javaVersions.get(0).get("id").asString(), other).statusCode()).isEqualTo(404);
        assertThat(post("/api/career/cvs", Map.of("from", "copy", "sourceId", javaId), other).statusCode()).isEqualTo(404);
        assertThat(get("/api/career/cv/versions/" + javaVersions.get(0).get("id").asString(), other).statusCode()).isEqualTo(404);
        assertThat(read(get("/api/career/cvs", other))).isEmpty();
        assertThat(read(get(javaPath, token)).get("name").asString()).isEqualTo("CV Java");

        // From the profile (the AI gives nothing: the profile's words)
        var profile = put("/api/career/profile", JSON.readTree("""
                {"target":"Développeuse Java","entries":[{"kind":"job","title":"Stagiaire","org":"Vermeg","dates":"2025"}]}"""), token);
        assertThat(profile.statusCode()).as(profile.body()).isEqualTo(200);
        REPLIES.put("cv.write", "{}");
        JsonNode fromProfile = read(post("/api/career/cvs", Map.of("from", "profile", "name", "CV profil"), token));
        assertThat(fromProfile.get("tree").toString()).contains("Vermeg");
        assertThat(fromProfile.get("primary").asBoolean()).isFalse();

        // The primary CV deleted: the CV changed last takes its place
        assertThat(delete("/api/career/cvs/" + copyId, token).statusCode()).isEqualTo(204);
        assertThat(get("/api/career/cvs/" + copyId + "/versions", token).statusCode()).isEqualTo(404);
        JsonNode left = read(get("/api/career/cvs", token));
        assertThat(left).hasSize(2);
        assertThat(left.get(0).get("primary").asBoolean()).isTrue();
        assertThat(rls.asSystem(() -> jdbc.sql("select count(*) from career.cv_versions where cv_id = cast(? as uuid)")
                .param(copyId).query(Integer.class).single())).isZero();

        // A closed account loses every CV and every version
        EventHandler deleted = handlers.stream().filter(h -> h.type().equals(Event.Types.USER_DELETED)).findFirst().orElseThrow();
        rls.asSystem(() -> deleted.handle(new Event(UUID.randomUUID(), Event.Types.USER_DELETED, OffsetDateTime.now(),
                JSON.readTree("{\"userId\":\"" + sarra + "\"}"))));
        assertThat(read(get("/api/career/cvs", token))).isEmpty();
        assertThat(get("/api/career/cv", token).statusCode()).isEqualTo(404);
        assertThat(rls.asSystem(() -> jdbc.sql("select count(*) from career.cv_versions where user_id = ?")
                .param(sarra).query(Integer.class).single())).isZero();
    }

    private static JsonNode part(JsonNode diff, String key) {
        for (JsonNode p : diff.get("parts")) {
            if (p.get("key").asString().equals(key)) {
                return p;
            }
        }
        throw new AssertionError("No part " + key + " in " + diff);
    }

    private static HttpServer stub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/internal/chat", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String task = body.replaceAll("(?s).*\"task\"\\s*:\\s*\"([^\"]+)\".*", "$1");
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

    private static void reply(com.sun.net.httpserver.HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
