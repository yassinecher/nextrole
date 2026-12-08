package tn.nextrole.career.abroad;

import jakarta.validation.Valid;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.platform.security.ActorContext;
import tn.nextrole.platform.web.ApiException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Working abroad: per country, a checklist where each step comes from an official page that was read (with its link
 * and the date). A country without a checked source says so; nothing is guessed. The candidate ticks the steps done.
 */
@RestController
class AbroadController {

    record StepBody(boolean done) {
    }

    static final String FILE = "/abroad/countries.json";
    private static final Pattern CODE = Pattern.compile("[A-Z]{2}");
    private static final Pattern STEP = Pattern.compile("[a-z0-9-]{2,40}");

    private final JsonNode data;
    private final JdbcClient jdbc;

    AbroadController(JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.data = check(read());
    }

    static JsonNode read() {
        try (InputStream in = AbroadController.class.getResourceAsStream(FILE)) {
            if (in == null) {
                throw new IllegalStateException("Missing " + FILE);
            }
            return JsonMapper.builder().build().readTree(in);
        } catch (IOException e) {
            throw new IllegalStateException("Unreadable " + FILE, e);
        }
    }

    /** Refuses to start with a step that has no source, or a source that is not an https page. */
    static JsonNode check(JsonNode file) {
        for (JsonNode c : file.get("countries")) {
            Set<String> ids = new HashSet<>();
            for (JsonNode s : c.get("sources")) {
                if (!s.get("url").asString().startsWith("https://")) {
                    throw new IllegalStateException(c.get("code").asString() + ": source without https");
                }
                ids.add(s.get("id").asString());
            }
            for (JsonNode step : c.get("steps")) {
                if (!ids.contains(step.get("source").asString()) || !STEP.matcher(step.get("id").asString()).matches()) {
                    throw new IllegalStateException(c.get("code").asString() + ": step " + step.get("id") + " without a source");
                }
            }
        }
        return file;
    }

    private static UUID me() {
        return ActorContext.current().userId();
    }

    /** The countries, with how many steps have a checked source and how many the candidate ticked. */
    @GetMapping("/api/career/abroad")
    Map<String, Object> countries() {
        Map<String, Integer> done = new LinkedHashMap<>();
        jdbc.sql("select country, count(*) from career.abroad_steps where user_id = ? group by country").param(me())
                .query((rs, n) -> done.put(rs.getString(1), rs.getInt(2))).list();
        List<Map<String, Object>> out = new ArrayList<>();
        for (JsonNode c : data.get("countries")) {
            Map<String, Object> row = new LinkedHashMap<>();
            String code = c.get("code").asString();
            row.put("code", code);
            row.put("name", c.get("name").asString());
            row.put("steps", c.get("steps").size());
            row.put("sources", c.get("sources").size());
            row.put("done", done.getOrDefault(code, 0));
            out.add(row);
        }
        return Map.of("checked", data.get("checked").asString(), "countries", out);
    }

    @GetMapping("/api/career/abroad/{code}")
    Map<String, Object> country(@PathVariable String code) {
        JsonNode c = find(code);
        List<String> done = jdbc.sql("select step from career.abroad_steps where user_id = ? and country = ?")
                .params(me(), code).query(String.class).list();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("country", c);
        out.put("checked", data.get("checked").asString());
        out.put("centres", data.get("centres").asString());
        out.put("advice", data.get("advice"));
        out.put("done", done);
        return out;
    }

    @PutMapping("/api/career/abroad/{code}/steps/{step}")
    Map<String, Object> tick(@PathVariable String code, @PathVariable String step, @Valid @RequestBody StepBody body) {
        JsonNode c = find(code);
        boolean known = false;
        for (JsonNode s : c.get("steps")) {
            known |= s.get("id").asString().equals(step);
        }
        for (JsonNode a : data.get("advice")) {
            known |= ("conseil-" + a.get("id").asString()).equals(step);
        }
        if (!known || !STEP.matcher(step).matches()) {
            throw ApiException.notFound();
        }
        if (body.done()) {
            jdbc.sql("insert into career.abroad_steps (user_id, country, step) values (?, ?, ?) on conflict do nothing")
                    .params(me(), code, step).update();
        } else {
            jdbc.sql("delete from career.abroad_steps where user_id = ? and country = ? and step = ?").params(me(), code, step).update();
        }
        return country(code);
    }

    private JsonNode find(String code) {
        if (code == null || !CODE.matcher(code).matches()) {
            throw ApiException.notFound();
        }
        for (JsonNode c : data.get("countries")) {
            if (c.get("code").asString().equals(code)) {
                return c;
            }
        }
        throw ApiException.notFound();
    }
}
