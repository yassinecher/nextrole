package tn.nextrole.career.cv.target;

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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.events.Event;
import tn.nextrole.platform.events.EventHandler;
import tn.nextrole.platform.test.ServiceIntegrationTest;
import tools.jackson.databind.JsonNode;

/**
 * Lot CV-5 « CV par objectif » against a stub of ai and account (no real AI): an engineer's profile
 * becomes a new restaurant CV in « Mes CV » without invented hospitality, the questions come one at a
 * time, a skipped one is not asked again, an answer enters the profile only once accepted (then the CV
 * is made again), the comparison with a job description, and another candidate's CV is refused.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ServiceIntegrationTest.Support.class)
class TargetFlowTest extends ServiceIntegrationTest {

    private static final List<JsonNode> CALLS = new CopyOnWriteArrayList<>();
    private static final Map<String, String> REPLIES = new ConcurrentHashMap<>();
    private static final HttpServer STUB = stub();
    private static final String JOB = "44444444-4444-4444-8444-444444444444";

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
    void anEngineerAimsAtARestaurant() {
        UUID sarra = UUID.randomUUID();
        String token = bearer(sarra, "candidate", "career", "ai");
        var saved = put("/api/career/profile", JSON.readTree("""
                {"target": "Ingénieur logiciel Java",
                 "entries": [{"id": "%s", "kind": "job", "title": "Stagiaire développeur Java", "org": "Vermeg", "dates": "2024 - 2025",
                              "bullets": ["Développé une API REST en Java avec Spring Boot", "Travaillé en équipe de 4 avec Scrum"],
                              "tools": ["Java", "Spring Boot"]}],
                 "skills": [{"name": "Java"}, {"name": "Spring Boot"}],
                 "languages": [{"name": "Arabe", "level": "native"}, {"name": "Anglais", "level": "professional"}]}""".formatted(JOB)), token);
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);

        REPLIES.put("plan", """
                {"summary": "Ingénieur avec une expérience du service en salle.",
                 "transferable": [{"id": "teamwork", "proof": "%s"}],
                 "questions": [
                   {"key": "served_customers", "question": "Avez-vous déjà servi des clients ?",
                    "why": "Une expérience de service compte beaucoup pour un restaurant.", "kind": "entry"},
                   {"key": "driving_licence", "question": "Avez-vous le permis de conduire ?",
                    "why": "Certains restaurants livrent.", "kind": "fact"}],
                 "gaps": ["Expérience en restauration"]}""".formatted(JOB));
        var made = post("/api/career/cv-target", Map.of("source", "profile", "goal", "serveur dans un restaurant"), token);
        assertThat(made.statusCode()).as(made.body()).isEqualTo(200);
        JsonNode target = read(made);
        String cvId = target.get("cvId").asString();
        assertThat(target.get("sector").asString()).isEqualTo("hospitality");
        assertThat(target.get("template").asString()).isEqualTo("hospitality");
        assertThat(target.get("view").get("change").asBoolean()).isTrue();
        assertThat(target.get("view").get("transferable").toString()).contains("Travail en équipe");
        assertThat(target.get("question").get("question").asString()).isEqualTo("Avez-vous déjà servi des clients ?");
        assertThat(target.get("questionsLeft").asInt()).isEqualTo(2);

        JsonNode call = CALLS.getLast();
        assertThat(call.get("task").asString()).isEqualTo("cv.target");
        String prompt = call.get("messages").get(1).get("content").asString();
        assertThat(prompt).contains("Poste visé : serveur dans un restaurant", "Changement de secteur : oui")
                .doesNotContain("Sarra", "Mansour", "@");
        assertThat(call.get("redact").toString()).contains("Sarra");

        // A new CV of « Mes CV », with its target; no invented hospitality
        JsonNode list = read(get("/api/career/cvs", token));
        assertThat(list.toString()).contains("CV serveur dans un restaurant", "Restauration et hôtellerie");
        JsonNode cv = read(get("/api/career/cvs/" + cvId, token));
        assertThat(cv.get("tree").toString()).doesNotContain("service en salle").contains("Objectif : serveur dans un restaurant.");
        assertThat(cv.get("tree").get("design").get("template").asString()).isEqualTo("hospitality");

        // Skipped: not asked again, even when the AI asks it again in other words
        String profileBefore = profile(token);
        String served = target.get("question").get("id").asString();
        JsonNode afterSkip = read(post("/api/career/cv-target/questions/" + served + "/skip", Map.of("cvId", cvId), token));
        assertThat(afterSkip.get("question").get("question").asString()).isEqualTo("Avez-vous le permis de conduire ?");
        REPLIES.put("plan", """
                {"questions": [
                   {"key": "customers_served", "question": "Avez-vous déjà servi des clients ?", "why": "x", "kind": "entry"},
                   {"key": "served_customers", "question": "Avez-vous servi des clients ?", "why": "x", "kind": "entry"},
                   {"key": "driving_licence", "question": "Avez-vous le permis de conduire ?", "why": "x", "kind": "fact"}]}""");
        JsonNode remade = read(post("/api/career/cv-target/" + cvId + "/remake", Map.of(), token));
        assertThat(CALLS.getLast().get("messages").get(1).get("content").asString()).contains("Avez-vous déjà servi des clients ? (passée)");
        assertThat(remade.get("question").get("question").asString()).isEqualTo("Avez-vous le permis de conduire ?");
        assertThat(rls.asSystem(() -> jdbc.sql("select count(*) from career.cv_target_questions where user_id = ?").param(sarra)
                .query(Integer.class).single())).isEqualTo(2);

        // An answer: a proposal, the profile unchanged until the candidate accepts
        String driving = remade.get("question").get("id").asString();
        REPLIES.put("answer", "{\"skills\": [{\"name\": \"Permis B\", \"evidence\": \"Depuis 2020\"}, {\"name\": \"HACCP\"}]}");
        JsonNode answered = read(post("/api/career/cv-target/questions/" + driving + "/answer",
                Map.of("cvId", cvId, "text", "Oui, j’ai le permis B depuis 2020."), token));
        assertThat(answered.get("question").get("status").asString()).isEqualTo("answered");
        assertThat(answered.get("question").get("proposal").toString()).contains("Permis B").doesNotContain("HACCP");
        assertThat(profile(token)).isEqualTo(profileBefore);

        int versions = read(get("/api/career/cvs/" + cvId + "/versions", token)).size();
        var accepted = post("/api/career/cv-target/questions/" + driving + "/accept", Map.of("cvId", cvId, "accept", true), token);
        assertThat(accepted.statusCode()).as(accepted.body()).isEqualTo(200);
        assertThat(profile(token)).contains("Permis B", "\"source\":\"cv-target\"");
        JsonNode history = read(get("/api/career/cvs/" + cvId + "/versions", token));
        assertThat(history.size()).isEqualTo(versions + 1);
        assertThat(history.get(0).get("note").asString()).startsWith("Refait avec votre réponse");
        assertThat(read(accepted).get("question").isNull()).isTrue();
        assertThat(post("/api/career/cv-target/questions/" + driving + "/accept", Map.of("cvId", cvId, "accept", true), token)
                .statusCode()).as("already added").isEqualTo(409);

        // The comparison with a job description, said plainly
        JsonNode compare = read(post("/api/career/cv-target/compare", Map.of("cvId", cvId, "text", """
                Développeur Java confirmé. Java, Spring Boot et Kubernetes. 3 ans d’expérience minimum. Anglais courant.
                Poste à Tunis, en CDI, dans une équipe de dix personnes."""), token));
        assertThat(compare.get("matched").toString()).contains("Java");
        assertThat(compare.get("missing").toString()).contains("Kubernetes");
        assertThat(compare.get("unmet").toString()).contains("3 ans d’expérience", "Kubernetes");

        // Someone else's CV, question or application: 404
        String nour = bearer(UUID.randomUUID(), "candidate", "career", "ai");
        put("/api/career/profile", JSON.readTree("{\"target\":\"Vendeuse\",\"skills\":[{\"name\":\"Vente\"}]}"), nour);
        assertThat(get("/api/career/cv-target/" + cvId, nour).statusCode()).isEqualTo(404);
        assertThat(post("/api/career/cv-target", Map.of("source", "cv", "sourceCvId", cvId, "role", "Vendeuse"), nour).statusCode())
                .isEqualTo(404);
        assertThat(post("/api/career/cv-target/compare", Map.of("cvId", cvId, "text", "x".repeat(80)), nour).statusCode()).isEqualTo(404);
        assertThat(post("/api/career/cv-target/questions/" + served + "/skip", Map.of("cvId", cvId), nour).statusCode()).isEqualTo(404);
        assertThat(post("/api/career/cv-target/" + cvId + "/remake", Map.of(), nour).statusCode()).isEqualTo(404);
        assertThat(read(get("/api/career/cvs/" + cvId, token)).get("name").asString()).isEqualTo("CV serveur dans un restaurant");

        // A CV from another CV: the facts of that CV only
        REPLIES.put("plan", "{\"summary\": \"Développeur Java avec Spring Boot et Kubernetes.\", \"terms_first\": [\"Kubernetes\", \"Java\"]}");
        JsonNode java = read(post("/api/career/cv-target", Map.of("source", "cv", "sourceCvId", cvId, "role", "Développeur Java",
                "sector", "tech", "name", "CV Java"), token));
        JsonNode javaCv = read(get("/api/career/cvs/" + java.get("cvId").asString(), token));
        assertThat(javaCv.get("tree").toString()).contains("Spring Boot").doesNotContain("Kubernetes", "key-skills");
        assertThat(java.get("template").asString()).isEqualTo("technical");

        // Closing the account deletes the questions and the targets
        EventHandler deleted = handlers.stream().filter(h -> h.type().equals(Event.Types.USER_DELETED)).findFirst().orElseThrow();
        rls.asSystem(() -> deleted.handle(new Event(UUID.randomUUID(), Event.Types.USER_DELETED, OffsetDateTime.now(),
                JSON.readTree("{\"userId\":\"" + sarra + "\"}"))));
        assertThat(rls.asSystem(() -> jdbc.sql("select count(*) from career.cv_target_questions where user_id = ?").param(sarra)
                .query(Integer.class).single())).isZero();
        assertThat(rls.asSystem(() -> jdbc.sql("select count(*) from career.cv_targets where user_id = ?").param(sarra)
                .query(Integer.class).single())).isZero();
    }

    // ---------------------------------------------------------------- helpers

    private String profile(String token) {
        return read(get("/api/career/profile", token)).get("doc").toString();
    }

    private static HttpServer stub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/internal/chat", exchange -> {
                JsonNode body = JSON.readTree(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                CALLS.add(body);
                String system = body.path("messages").path(0).path("content").asString("");
                String key = system.startsWith("Tu lis la réponse") ? "answer" : "plan";
                reply(exchange, 200, "{\"text\":\"ok\",\"data\":" + REPLIES.getOrDefault(key, "{}")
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
