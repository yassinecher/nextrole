package tn.nextrole.career.growth;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tn.nextrole.career.apply.Facts;

/**
 * What a public repository shows, read by the code only (CV-3, GitHub projects): its technologies
 * (languages and dependency files), the project entry it allows, and the checks a recruiter looks at.
 * Pure: tested alone, no network.
 */
public final class GithubRead {

    /** One repository as nextrole keeps it: only what GitHub's API gave. */
    public record Snapshot(long id, String owner, String name, String url, String description, List<String> topics,
                           Map<String, Long> languages, List<String> technologies, String license, String homepage,
                           String createdAt, String pushedAt, String firstCommit, String lastCommit, int stars, boolean archived,
                           String defaultBranch, boolean treeTruncated, List<String> files, String readme) {
    }

    /** The project entry offered to the profile, built from the repository only. */
    public record Proposal(String title, String text, String dates, List<String> tools, String url) {
    }

    /** One check: {@code priority} high, medium or low, for the fix when it fails. */
    public record Check(String id, String label, boolean ok, String detail, String priority) {
    }

    /** The dependency files read, at the root or one folder down. */
    static final List<String> DEPENDENCY_FILES = List.of("package.json", "pom.xml", "build.gradle", "build.gradle.kts",
            "requirements.txt", "pyproject.toml", "composer.json", "go.mod", "Cargo.toml", "Gemfile", "pubspec.yaml");
    /** A monorepo has one per module (MEDIANET: eight, two folders down); read from GitHub's file host, outside the API's limit. */
    static final int MAX_DEPENDENCY_FILES = 8;

    /** GitHub language names as the market's vocabulary writes them; others kept, noise left out. */
    private static final Map<String, String> LANGUAGES = Map.ofEntries(
            Map.entry("Shell", "Bash"), Map.entry("SCSS", "Sass"), Map.entry("Vue", "Vue.js"), Map.entry("Dockerfile", "Docker"),
            Map.entry("Jupyter Notebook", "Python"), Map.entry("TSQL", "SQL"), Map.entry("PLpgSQL", "PostgreSQL"));
    private static final Set<String> NOISE = Set.of("Makefile", "Procfile", "Batchfile", "PowerShell", "CMake", "Roff", "Smarty",
            "Mustache", "Handlebars", "EJS", "Less", "Starlark", "Nix", "HCL");

    /** Words of dependency files and the technology they mean. */
    private static final Map<Pattern, String> DEPENDENCIES = new LinkedHashMap<>();

    static {
        dep("spring-boot", "Spring Boot");
        dep("@angular/core", "Angular");
        dep("\"react-native\"", "React Native");
        dep("\"react\"", "React");
        dep("\"vue\"", "Vue.js");
        dep("\"next\"", "Next.js");
        dep("\"nuxt\"", "Nuxt");
        dep("@nestjs/core", "NestJS");
        dep("\"express\"", "Express");
        dep("\"redux\"|@reduxjs/toolkit", "Redux");
        dep("\"jquery\"", "jQuery");
        dep("tailwindcss", "Tailwind");
        dep("\"bootstrap\"", "Bootstrap");
        dep("graphql", "GraphQL");
        dep("(?m)^\\s*django\\b|\"django", "Django");
        dep("(?m)^\\s*flask\\b", "Flask");
        dep("fastapi", "FastAPI");
        dep("hibernate", "Hibernate");
        dep("junit", "JUnit");
        dep("\"jest\"", "Jest");
        dep("cypress", "Cypress");
        dep("playwright", "Playwright");
        dep("selenium", "Selenium");
        dep("postgresql|psycopg|\"pg\"", "PostgreSQL");
        dep("mysql", "MySQL");
        dep("mongodb|mongoose", "MongoDB");
        dep("redis", "Redis");
        dep("kafka", "Kafka");
        dep("rabbitmq|amqp", "RabbitMQ");
        dep("elasticsearch", "Elasticsearch");
        dep("laravel/framework", "Laravel");
        dep("symfony/", "Symfony");
        dep("(?m)^\\s*pandas\\b|\"pandas", "Pandas");
        dep("(?m)^\\s*numpy\\b|\"numpy", "NumPy");
        dep("tensorflow", "TensorFlow");
        dep("(?m)^\\s*torch\\b|\"torch", "PyTorch");
        dep("firebase", "Firebase");
        dep("(?m)^\\s*flutter:", "Flutter");
    }

    private static void dep(String regex, String tech) {
        DEPENDENCIES.put(Pattern.compile(regex, Pattern.CASE_INSENSITIVE), tech);
    }

    private GithubRead() {
    }

    /** The dependency files of the tree worth reading, the root first. */
    static List<String> dependencyFiles(List<String> files) {
        // The shallowest first, then one of each kind in turn: a pom.xml, a package.json, a requirements.txt… so that eight Java
        // services do not hide the front-ends
        Map<String, List<String>> byKind = new LinkedHashMap<>();
        for (int depth = 0; depth <= 2; depth++) {
            for (String f : files) {
                String[] parts = f.split("/");
                if (parts.length == depth + 1 && DEPENDENCY_FILES.contains(parts[depth]) && !GENERATED.matcher(f).find()) {
                    byKind.computeIfAbsent(parts[depth], k -> new ArrayList<>()).add(f);
                }
            }
        }
        List<String> out = new ArrayList<>();
        for (int n = 0; out.size() < MAX_DEPENDENCY_FILES; n++) {
            boolean any = false;
            for (List<String> kind : byKind.values()) {
                if (n < kind.size() && out.size() < MAX_DEPENDENCY_FILES) {
                    out.add(kind.get(n));
                    any = true;
                }
            }
            if (!any) {
                break;
            }
        }
        return out;
    }

    /** The technologies: languages above 5 % of the code, dependencies, and what the files show (Docker, CI). */
    static List<String> technologies(Map<String, Long> languages, List<String> dependencyTexts, List<String> files) {
        Set<String> out = new LinkedHashSet<>();
        long total = languages.values().stream().mapToLong(Long::longValue).sum();
        languages.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue())).forEach(e -> {
            if (total > 0 && e.getValue() * 20 >= total && !NOISE.contains(e.getKey())) {
                out.add(LANGUAGES.getOrDefault(e.getKey(), e.getKey()));
            }
        });
        String deps = String.join("\n", dependencyTexts);
        // A Python service in a project of another language: under 5 % of the code, still Python
        if (files.stream().anyMatch(f -> name(f).equals("requirements.txt") || name(f).equals("pyproject.toml"))
                && languages.containsKey("Python")) {
            out.add("Python");
        }
        DEPENDENCIES.forEach((p, tech) -> {
            if (p.matcher(deps).find()) {
                out.add(tech);
            }
        });
        if (files.stream().anyMatch(f -> name(f).equals("Dockerfile") || name(f).matches("(docker-)?compose\\.ya?ml"))) {
            out.add("Docker");
        }
        if (files.stream().anyMatch(f -> f.startsWith(".github/workflows/"))) {
            out.add("GitHub Actions");
        }
        if (files.stream().anyMatch(f -> name(f).equals("Jenkinsfile"))) {
            out.add("Jenkins");
        }
        if (files.stream().anyMatch(f -> name(f).equals(".gitlab-ci.yml"))) {
            out.add("GitLab");
        }
        if (files.stream().anyMatch(f -> name(f).equals("Chart.yaml") || f.matches("(.*/)?(k8s|kubernetes)/.*\\.ya?ml"))) {
            out.add("Kubernetes");
        }
        if (files.stream().anyMatch(f -> f.endsWith(".tf"))) {
            out.add("Terraform");
        }
        return out.stream().limit(14).toList();
    }

    private static String name(String path) {
        int i = path.lastIndexOf('/');
        return i < 0 ? path : path.substring(i + 1);
    }

    /** The entry offered to the profile: the repository's name, its words, the years of its commits, its technologies. */
    static Proposal proposal(Snapshot s) {
        String text = s.description() == null ? "" : s.description().strip();
        if (text.isBlank()) {
            text = firstParagraph(s.readme());
        }
        return new Proposal(s.name(), cut(text, 300), dates(s.firstCommit(), s.lastCommit()), s.technologies().stream().limit(12).toList(),
                s.url());
    }

    static String dates(String first, String last) {
        String a = year(first);
        String b = year(last);
        if (a.isEmpty()) {
            return b;
        }
        return b.isEmpty() || a.equals(b) ? a : a + " – " + b;
    }

    private static String year(String date) {
        return date != null && date.length() >= 4 && date.substring(0, 4).matches("\\d{4}") ? date.substring(0, 4) : "";
    }

    /** The first sentence-like paragraph of a README: no heading, badge, image, code or link-only line. */
    static String firstParagraph(String readme) {
        if (readme == null) {
            return "";
        }
        boolean code = false;
        for (String line : readme.split("\\R")) {
            String l = line.strip();
            if (l.startsWith("```")) {
                code = !code;
                continue;
            }
            if (code || l.isEmpty() || l.startsWith("#") || l.startsWith("!") || l.startsWith("<") || l.startsWith("[!")
                    || l.startsWith("|") || l.startsWith("---") || l.length() < 25) {
                continue;
            }
            String plain = l.replaceAll("!?\\[([^]]*)]\\([^)]*\\)", "$1").replaceAll("[*_`>]", "").strip();
            if (plain.length() >= 25) {
                return plain;
            }
        }
        return "";
    }

    private static final Pattern INSTALL = Pattern.compile("(?im)^#{1,4}.*(install|getting started|setup|set up|démarr|demarr|lancer"
            + "|usage|utilisation|run|exécut|execut|quick ?start)|npm (install|ci|run)|yarn |pnpm |mvn |\\./mvnw|gradlew|pip install"
            + "|docker compose up|docker-compose up|docker run|composer install|go run|cargo run|flutter run");
    private static final Pattern IMAGE = Pattern.compile("(?i)!\\[[^]]*]\\([^)]+\\.(png|jpe?g|gif|webp|svg)|<img\\s|"
            + "\\b(d[ée]mo|demo|live|preview|aperçu)\\b[^\\n]{0,60}https?://");
    private static final Pattern TEST_FILE = Pattern.compile("(^|/)(test|tests|__tests__|spec|specs)/|Tests?\\.(java|kt|cs)$"
            + "|\\.(spec|test)\\.(ts|tsx|js|jsx)$|(^|/)test_[^/]+\\.py$|_test\\.(py|go)$|Test\\.php$");

    /** What a recruiter checks first, read by the code. */
    static List<Check> checks(Snapshot s, LocalDate today) {
        List<Check> out = new ArrayList<>();
        String readme = s.readme() == null ? "" : s.readme();
        long headings = readme.lines().filter(l -> l.matches("#{1,4} .+")).count();
        boolean hasReadme = !readme.isBlank();
        out.add(new Check("readme", "README présent et complet", hasReadme && readme.length() >= 600 && headings >= 3,
                !hasReadme ? "Aucun README : c’est la première chose qu’on ouvre."
                        : readme.length() < 600 || headings < 3 ? "Le README est court : présentez le but, les fonctions, l’installation."
                        : "Le README présente le projet en plusieurs parties.", "high"));
        out.add(new Check("install", "Comment l’installer et le lancer", INSTALL.matcher(readme).find(),
                INSTALL.matcher(readme).find() ? "Le README explique comment le lancer."
                        : "Ajoutez les commandes pour installer et lancer le projet.", "high"));
        boolean demo = IMAGE.matcher(readme).find() || s.homepage() != null && !s.homepage().isBlank();
        out.add(new Check("demo", "Captures ou lien de démo", demo,
                demo ? "On peut voir le projet sans l’installer." : "Ajoutez une capture d’écran ou un lien de démo.", "medium"));
        boolean tests = s.files().stream().anyMatch(f -> TEST_FILE.matcher(f).find());
        out.add(new Check("tests", "Des tests", tests, tests ? "Le dépôt contient des tests." : "Aucun fichier de test trouvé.", "high"));
        boolean ci = s.files().stream().anyMatch(f -> f.startsWith(".github/workflows/") && f.matches(".*\\.ya?ml"));
        out.add(new Check("ci", "Intégration continue (.github/workflows)", ci,
                ci ? "Un workflow GitHub Actions tourne sur le dépôt." : "Ajoutez un workflow qui lance la compilation et les tests.",
                "medium"));
        boolean docker = s.files().stream().anyMatch(f -> name(f).equals("Dockerfile") || name(f).matches("(docker-)?compose\\.ya?ml"));
        out.add(new Check("docker", "Dockerfile", docker, docker ? "Le projet se lance dans un conteneur." : "Pas de Dockerfile.", "low"));
        boolean license = s.license() != null && !s.license().isBlank()
                || s.files().stream().anyMatch(f -> name(f).toUpperCase(Locale.ROOT).startsWith("LICEN"));
        out.add(new Check("license", "Licence", license, license ? "Le dépôt a une licence." : "Ajoutez une licence (MIT par exemple).",
                "low"));
        boolean described = s.description() != null && !s.description().isBlank() && !s.topics().isEmpty();
        out.add(new Check("about", "Description et topics", described,
                described ? "La description et les topics aident à trouver le projet."
                        : "Remplissez la description et ajoutez des topics dans « About » sur GitHub.", "medium"));
        LocalDate pushed = day(s.pushedAt());
        boolean recent = pushed != null && !pushed.isBefore(today.minusDays(180));
        out.add(new Check("activity", "Activité récente", recent,
                pushed == null ? "Date inconnue." : recent ? "Modifié ces 6 derniers mois." : "Pas de changement depuis plus de 6 mois.",
                "low"));
        return out;
    }

    static LocalDate day(String date) {
        try {
            return date == null || date.length() < 10 ? null : LocalDate.parse(date.substring(0, 10));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+");
    private static final Pattern SECRET = Pattern.compile("(?i)(gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|AKIA[0-9A-Z]{16}"
            + "|sk-[A-Za-z0-9]{20,}|xox[abp]-[A-Za-z0-9-]{10,}|-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----"
            + "|(password|passwd|pwd|secret|api[_-]?key|token|mot de passe)\\s*[:=]\\s*\\S+|\\b[A-Za-z0-9+/_-]{40,}={0,2})");

    /** E-mails and anything that looks like a secret out, before the AI reads a README. */
    static String scrub(String text) {
        if (text == null) {
            return "";
        }
        return SECRET.matcher(EMAIL.matcher(text).replaceAll("[e-mail retiré]")).replaceAll("[secret retiré]");
    }

    static final Pattern GENERATED = Pattern.compile("(^|/)(node_modules|vendor|dist|build|target|\\.git)/");

    /** Files the AI may see: no secrets file, no dependency folder. */
    static List<String> filesForAi(List<String> files) {
        return safeFiles(files).stream().limit(250).toList();
    }

    /** All the files the AI may see, however many: a big project's modules are not all in its first 250 paths. */
    static List<String> safeFiles(List<String> files) {
        return files.stream()
                .filter(f -> !f.matches("(?i)(.*/)?(\\.env(\\..*)?|.*\\.pem|.*\\.key|id_rsa.*|.*secret.*|.*credential.*)"))
                .filter(f -> !GENERATED.matcher(f).find())
                .toList();
    }

    /**
     * What a text of the AI states that the repository does not: numbers and the vocabulary's skills it
     * does not name. Used to drop an invented strength or line for the CV.
     */
    static List<String> invented(String text, String source) {
        List<String> out = new ArrayList<>();
        String src = Facts.norm(source);
        var numbers = Pattern.compile("\\d+(?:[.,]\\d+)?").matcher(text == null ? "" : text);
        while (numbers.find()) {
            String n = numbers.group();
            if (!src.matches("(?s).*(?<!\\d)" + Pattern.quote(n.replace(',', '.')) + "(?!\\d).*")
                    && !src.matches("(?s).*(?<!\\d)" + Pattern.quote(n.replace('.', ',')) + "(?!\\d).*")) {
                out.add(n);
            }
        }
        for (String term : Facts.termsIn(text, Facts.vocabulary(List.of()))) {
            if (!Facts.has(source, term)) {
                out.add(term);
            }
        }
        return out;
    }

    static String cut(String s, int max) {
        String v = s == null ? "" : s.replaceAll("\\s+", " ").strip();
        return v.length() <= max ? v : v.substring(0, max - 1).strip() + "…";
    }
}
