package tn.nextrole.career.growth;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;
import tn.nextrole.career.apply.Facts;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The courses, guides and exercises « Mes métiers » may recommend, skill by skill: a static file of the repository, each
 * link opened the day it says. Like {@link Catalog}, nothing here is called when nextrole runs, and the AI cannot add a link.
 */
@Component
public class Resources {

    static final String FILE = "/growth/resources.json";
    private static final List<String> KINDS = List.of("cours", "guide", "exercices", "livre");

    public record Entry(String id, String title, String by, String url, List<String> skills, String lang, String kind,
                        LocalDate checkedOn) {
    }

    private final List<Entry> entries;

    Resources() {
        this(read());
    }

    Resources(JsonNode file) {
        this.entries = load(file);
    }

    public List<Entry> all() {
        return entries;
    }

    public Optional<Entry> find(String id) {
        return entries.stream().filter(e -> e.id().equals(id)).findFirst();
    }

    /** What teaches one of {@code names} (the same skill under its different names): the French first, then the courses. */
    public List<Entry> forSkill(List<String> names) {
        Set<String> wanted = new HashSet<>();
        names.forEach(n -> wanted.add(Facts.norm(n)));
        return entries.stream().filter(e -> e.skills().stream().map(Facts::norm).anyMatch(wanted::contains))
                // The entry about this very skill before the one that only touches it
                .sorted(Comparator.comparingInt((Entry e) -> wanted.contains(Facts.norm(e.skills().getFirst())) ? 0 : 1)
                        .thenComparing(e -> "fr".equals(e.lang()) ? 0 : 1)
                        .thenComparing(e -> "cours".equals(e.kind()) ? 0 : 1))
                .toList();
    }

    private static JsonNode read() {
        try (InputStream in = Resources.class.getResourceAsStream(FILE)) {
            if (in == null) {
                throw new IllegalStateException("Missing " + FILE);
            }
            return JsonMapper.builder().build().readTree(in);
        } catch (IOException e) {
            throw new IllegalStateException("Unreadable " + FILE, e);
        }
    }

    /** A wrong entry stops the service: the file is fixed in the repository, so a test catches it before any deploy. */
    static List<Entry> load(JsonNode file) {
        List<Entry> out = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (JsonNode e : file.path("entries")) {
            String id = e.path("id").asString("");
            List<String> skills = e.path("skills").valueStream().map(s -> s.asString("").strip()).filter(s -> !s.isEmpty()).toList();
            String url = e.path("url").asString("");
            String lang = e.path("lang").asString("");
            String kind = e.path("kind").asString("");
            if (!id.matches("[a-z0-9]+(-[a-z0-9]+)*") || !ids.add(id)) {
                throw new IllegalStateException("Bad or duplicate resource id '" + id + "'");
            }
            if (e.path("title").asString("").isBlank() || e.path("by").asString("").isBlank() || skills.isEmpty()
                    || !List.of("fr", "en").contains(lang) || !KINDS.contains(kind)
                    || !"https".equals(URI.create(url).getScheme())) {
                throw new IllegalStateException(id + ": incomplete resource");
            }
            out.add(new Entry(id, e.path("title").asString().strip(), e.path("by").asString().strip(), url, skills, lang, kind,
                    LocalDate.parse(e.path("checkedOn").asString(""))));
        }
        if (out.isEmpty()) {
            throw new IllegalStateException("No resource");
        }
        return List.copyOf(out);
    }
}
