package tn.nextrole.career.growth;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tn.nextrole.career.apply.Facts;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The certifications, courses and learning paths « Progresser » may name (lot CV-3): a static file of
 * the repository, each entry read on its official page the day it says. nextrole never calls these
 * sites when it runs, and the AI may only pick from this list. A course-completion certificate is
 * never shown as a certification: the label comes from {@link Kind}.
 */
@Component
public class Catalog {

    static final String FILE = "/growth/certifications.json";
    static final String PRICE_UNKNOWN = "à vérifier";

    public enum Kind {
        certification("Certification"), training("Formation"), path("Parcours"), completion("Attestation de suivi");

        public final String label;

        Kind(String label) {
            this.label = label;
        }
    }

    /** names: how the offers call it (« ISTQB », « AZ-104 »), to count those that ask for it; empty when they have no short name. */
    public record Entry(String id, String name, String issuer, Kind kind, String kindLabel, List<String> skills, String level,
                        String prep, String price, boolean free, String url, LocalDate checkedOn, String note, List<String> names) {
    }

    /** Words a market skill and a catalogue skill may share without being spelled the same. */
    static final Map<String, List<String>> RELATED = Map.of(
            "docker", List.of("conteneurs", "podman"),
            "kubernetes", List.of("openshift"),
            "openshift", List.of("kubernetes"),
            "cisco", List.of("reseaux"),
            "reseaux", List.of("cisco"),
            "cybersecurite", List.of("securite reseau", "securite"),
            "llm", List.of("ia generative"),
            "data science", List.of("machine learning", "data"),
            "devops", List.of("ci/cd"),
            "gcp", List.of("google cloud"));

    private static final Pattern ID = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");
    private static final Pattern NUMBER = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(USD|EUR|TND)");

    private final List<Entry> entries;

    Catalog() {
        this(read());
    }

    Catalog(JsonNode file) {
        this.entries = load(file);
    }

    private static JsonNode read() {
        try (InputStream in = Catalog.class.getResourceAsStream(FILE)) {
            if (in == null) {
                throw new IllegalStateException("Missing " + FILE);
            }
            return JsonMapper.builder().build().readTree(in);
        } catch (IOException e) {
            throw new IllegalStateException("Unreadable " + FILE, e);
        }
    }

    /** Every entry, the free and cheaper starting points first. */
    public List<Entry> all() {
        return entries;
    }

    public Optional<Entry> find(String id) {
        return entries.stream().filter(e -> e.id().equals(id)).findFirst();
    }

    /** The entries that teach {@code skill}: those that are most about it first, then the free and cheaper. */
    public List<Entry> forSkill(String skill) {
        Set<String> wanted = new HashSet<>();
        String n = Facts.norm(skill);
        wanted.add(n);
        wanted.addAll(RELATED.getOrDefault(n, List.of()));
        Map<Entry, Integer> about = new LinkedHashMap<>();
        for (Entry e : entries) {
            int count = (int) e.skills().stream().map(Facts::norm).filter(wanted::contains).count();
            if (count > 0) {
                about.put(e, count);
            }
        }
        return about.entrySet().stream().sorted(Comparator.comparingInt(e -> -e.getValue())).map(Map.Entry::getKey).toList();
    }

    // ---------------------------------------------------------------- loading and checks (tested alone)

    /**
     * Reads and checks the file: each entry has an id, a name, a known issuer, a valid kind, skills,
     * an https link on the issuer's own site and the date it was checked. A wrong entry stops the
     * service: the catalogue is fixed in the repository, so a test catches it before any deploy.
     */
    static List<Entry> load(JsonNode file) {
        Map<String, List<String>> domains = new LinkedHashMap<>();
        file.path("issuers").properties().forEach(p -> {
            List<String> hosts = new ArrayList<>();
            p.getValue().forEach(h -> hosts.add(h.asString("").toLowerCase(Locale.ROOT)));
            domains.put(p.getKey(), hosts);
        });
        List<Entry> out = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (JsonNode e : file.path("entries")) {
            Entry entry = entry(e, domains);
            if (!ids.add(entry.id())) {
                throw new IllegalStateException("Duplicate catalogue id " + entry.id());
            }
            out.add(entry);
        }
        if (out.isEmpty()) {
            throw new IllegalStateException("Empty catalogue");
        }
        out.sort(ORDER);
        return List.copyOf(out);
    }

    static Entry entry(JsonNode e, Map<String, List<String>> domains) {
        String id = e.path("id").asString("");
        if (!ID.matcher(id).matches()) {
            throw new IllegalStateException("Bad catalogue id '" + id + "'");
        }
        String name = required(e, "name", id);
        String issuer = required(e, "issuer", id);
        if (!domains.containsKey(issuer)) {
            throw new IllegalStateException(id + ": unknown issuer " + issuer);
        }
        Kind kind;
        try {
            kind = Kind.valueOf(e.path("kind").asString(""));
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException(id + ": bad kind '" + e.path("kind").asString("") + "'");
        }
        if (kind != Kind.certification && Facts.norm(name).matches(".*\\bcertif(ied|ication)\\b.*")) {
            throw new IllegalStateException(id + ": a " + kind + " may not be named as a certification");
        }
        String url = required(e, "url", id);
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException(id + ": bad url");
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (!"https".equals(uri.getScheme()) || !domains.get(issuer).contains(host)) {
            throw new IllegalStateException(id + ": the url must be https on " + issuer + "'s own site");
        }
        LocalDate checked;
        try {
            checked = LocalDate.parse(required(e, "checkedOn", id));
        } catch (RuntimeException ex) {
            throw new IllegalStateException(id + ": bad checkedOn");
        }
        List<String> skills = new ArrayList<>();
        e.path("skills").forEach(s -> {
            String v = s.asString("").strip();
            if (!v.isEmpty()) {
                skills.add(v);
            }
        });
        if (skills.isEmpty()) {
            throw new IllegalStateException(id + ": no skills");
        }
        String price = e.path("price").asString("").strip();
        if (price.isEmpty()) {
            price = PRICE_UNKNOWN;
        }
        boolean free = "gratuit".equalsIgnoreCase(price);
        if (!free && !PRICE_UNKNOWN.equals(price) && !NUMBER.matcher(price).find()) {
            throw new IllegalStateException(id + ": a price is « gratuit », « à vérifier » or an amount with its currency");
        }
        return new Entry(id, name, issuer, kind, kind.label, List.copyOf(skills), required(e, "level", id),
                required(e, "prep", id), price, free, url, checked, e.path("note").asString("").strip(),
                e.path("names").valueStream().map(n -> n.asString("").strip()).filter(n -> n.length() >= 3).toList());
    }

    private static String required(JsonNode e, String field, String id) {
        String v = e.path(field).asString("").strip();
        if (v.isEmpty()) {
            throw new IllegalStateException(id + ": missing " + field);
        }
        return v;
    }

    /** The amount written in the price, or null (unknown). */
    static Double amount(String price) {
        if ("gratuit".equalsIgnoreCase(price)) {
            return 0.0;
        }
        Matcher m = NUMBER.matcher(price == null ? "" : price);
        return m.find() ? Double.parseDouble(m.group(1).replace(',', '.')) : null;
    }

    /** Free first, then the cheaper with a known price, then the unknown prices; a non-exam before an exam. */
    static final Comparator<Entry> ORDER = Comparator
            .comparingDouble((Entry e) -> amount(e.price()) == null ? Double.MAX_VALUE : amount(e.price()))
            .thenComparing(e -> e.kind() == Kind.certification)
            .thenComparing(Entry::issuer)
            .thenComparing(Entry::name);
}
