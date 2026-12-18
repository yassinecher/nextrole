package tn.nextrole.career.path;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tn.nextrole.career.apply.Abbreviations;
import tn.nextrole.career.apply.Facts;

/**
 * What a person's CV, profile and finished steps really show, skill by skill. A need is shown by its own name, by another
 * name of the same thing (« k8s »), or by a tool nobody uses without it (« PostgreSQL » shows « SQL »); the pages say which
 * word shows it. No AI here: the same text always gives the same answer.
 */
public final class Evidence {

    /** by: the word of the background that shows the skill; null when nothing does. */
    public record Shown(String skill, String by) {
        public boolean ok() {
            return by != null;
        }
    }

    /** Names of the same thing. */
    private static final List<List<String>> SAME = List.of(
            List.of("JavaScript", "JS", "ECMAScript"), List.of("TypeScript", "TS"), List.of("Kubernetes", "K8s"),
            List.of("PostgreSQL", "Postgres"), List.of("Scikit-learn", "sklearn", "scikit learn"), List.of("Node.js", "NodeJS", "Node js"),
            List.of("Vue.js", "VueJS", "Vue"), List.of("Next.js", "NextJS"), List.of("NestJS", "Nest.js"), List.of("React", "React.js", "ReactJS"),
            List.of("Angular", "AngularJS"), List.of(".NET", "dotnet", ".NET Core", "ASP.NET", "ASP.NET Core"), List.of("C#", "CSharp"),
            List.of("REST", "API REST", "REST API", "RESTful", "APIs REST", "REST APIs", "API RESTful", "Web services", "Services web"),
            List.of("CI/CD", "Intégration continue", "Continuous integration", "Déploiement continu", "Pipelines CI/CD", "Pipeline CI/CD"),
            List.of("Machine Learning", "Apprentissage automatique"), List.of("Deep Learning", "Apprentissage profond"),
            List.of("GCP", "Google Cloud", "Google Cloud Platform"), List.of("AWS", "Amazon Web Services"), List.of("Azure", "Microsoft Azure"),
            List.of("Spring", "Spring Framework"), List.of("Agile", "Méthodes agiles", "Méthode agile", "Agilité", "Scrum", "Kanban"),
            List.of("UX", "UX design", "Expérience utilisateur"), List.of("UI", "UI design", "Interface utilisateur"),
            List.of("HTML", "HTML5"), List.of("CSS", "CSS3"), List.of("SQL Server", "MSSQL"), List.of("Elasticsearch", "Elastic", "ELK"),
            List.of("Tests unitaires", "Unit testing", "Unit tests", "Test unitaire"),
            List.of("Tests automatisés", "Automatisation des tests", "Test automation", "Tests end-to-end", "Tests E2E"),
            List.of("Tests d’API", "API testing", "Tests API"), List.of("IA générative", "Generative AI", "GenAI"),
            List.of("LLM", "Modèles de langage", "Large language models"), List.of("Conteneurs", "Conteneurisation", "Containers"),
            List.of("Infrastructure as Code", "IaC"), List.of("Supervision", "Monitoring", "Observabilité", "Observability"),
            List.of("Anglais", "English", "Anglais technique"), List.of("Français", "French"), List.of("Allemand", "German"),
            List.of("Programmation orientée objet", "POO", "OOP", "Object-oriented programming"),
            List.of("Bases de données", "Base de données", "Bases de données relationnelles", "Databases", "Database"),
            List.of("Visualisation de données", "Data visualization", "Dataviz"), List.of("Réseaux", "Réseau", "Networking"),
            List.of("Cybersécurité", "Cybersecurity"), List.of("Sécurité applicative", "Application security", "Sécurité des applications"),
            List.of("Design patterns", "Patrons de conception"), List.of("Microservices", "Architecture microservices"));

    /** A general skill, and the tools that cannot be used without it. */
    private static final Map<String, List<String>> SHOWN_BY = Map.ofEntries(
            Map.entry("SQL", List.of("PostgreSQL", "MySQL", "MariaDB", "SQL Server", "Oracle", "SQLite")),
            Map.entry("Bases de données", List.of("SQL", "PostgreSQL", "MySQL", "MariaDB", "SQL Server", "Oracle", "MongoDB")),
            Map.entry("NoSQL", List.of("MongoDB", "Redis", "Elasticsearch", "Cassandra", "Firebase", "DynamoDB")),
            Map.entry("Git", List.of("GitHub", "GitLab", "Bitbucket")),
            Map.entry("CI/CD", List.of("Jenkins", "GitHub Actions", "GitLab CI", "Azure DevOps", "CircleCI", "Argo CD")),
            Map.entry("Cloud", List.of("AWS", "Azure", "GCP")),
            Map.entry("Conteneurs", List.of("Docker", "Podman", "Kubernetes")),
            Map.entry("Orchestration", List.of("Kubernetes", "OpenShift")),
            Map.entry("Infrastructure as Code", List.of("Terraform", "Ansible", "Pulumi")),
            Map.entry("Tests unitaires", List.of("JUnit", "Jest", "Jasmine", "Mockito", "Pytest", "Vitest", "NUnit", "xUnit")),
            Map.entry("Tests automatisés", List.of("Selenium", "Cypress", "Playwright", "Robot Framework", "Appium")),
            Map.entry("Tests d’API", List.of("Postman", "REST Assured", "SoapUI")),
            Map.entry("CSS", List.of("Sass", "Tailwind", "Bootstrap")),
            Map.entry("Responsive design", List.of("Tailwind", "Bootstrap")),
            Map.entry("JavaScript", List.of("TypeScript", "Angular", "React", "Vue.js", "Node.js", "Express", "NestJS", "Next.js", "jQuery")),
            Map.entry("TypeScript", List.of("Angular", "NestJS")),
            Map.entry("Python", List.of("Django", "Flask", "FastAPI", "Pandas", "NumPy", "PyTorch", "TensorFlow", "Scikit-learn")),
            Map.entry("PHP", List.of("Laravel", "Symfony")),
            Map.entry("Java", List.of("Spring Boot", "Hibernate", "Jakarta EE", "Java EE")),
            Map.entry("Spring", List.of("Spring Boot", "Spring Security", "Spring Cloud")),
            Map.entry("C#", List.of("ASP.NET", "Entity Framework")),
            Map.entry("ORM", List.of("Hibernate", "JPA", "Entity Framework", "Doctrine", "Prisma")),
            Map.entry("API", List.of("REST", "GraphQL", "SOAP")),
            Map.entry("Framework front-end", List.of("Angular", "React", "Vue.js", "Svelte")),
            Map.entry("Framework back-end", List.of("Spring Boot", "Django", "Laravel", "Symfony", "Express", "NestJS", "ASP.NET", "Flask", "FastAPI")),
            Map.entry("Programmation orientée objet", List.of("Java", "C#", "C++", "Kotlin")),
            Map.entry("Files de messages", List.of("Kafka", "RabbitMQ")),
            Map.entry("Supervision", List.of("Grafana", "Prometheus", "Datadog", "Kibana")),
            Map.entry("Linux", List.of("Ubuntu", "Debian", "CentOS", "Red Hat")),
            Map.entry("Machine Learning", List.of("Scikit-learn", "TensorFlow", "PyTorch", "XGBoost")),
            Map.entry("Deep Learning", List.of("TensorFlow", "PyTorch", "Keras")),
            Map.entry("Visualisation de données", List.of("Power BI", "Tableau", "Matplotlib", "D3.js")),
            Map.entry("Sécurité applicative", List.of("OWASP", "Spring Security", "OAuth", "JWT")),
            Map.entry("IA générative", List.of("LLM", "LangChain", "RAG")),
            Map.entry("Agile", List.of("Jira", "Scrum")));

    private final String text;

    private Evidence(String text) {
        this.text = text;
    }

    /** What these texts show together: the CV and the profile, then the skills of finished steps. */
    public static Evidence of(String background, List<String> done) {
        return new Evidence(Facts.norm((background == null ? "" : background) + "\n" + String.join("\n", done)));
    }

    public Shown find(String skill) {
        Set<String> tried = new LinkedHashSet<>();
        for (String name : names(skill)) {
            if (tried.add(name) && Facts.has(text, name)) {
                return new Shown(skill, name);
            }
        }
        for (String general : names(skill)) {
            for (Map.Entry<String, List<String>> e : SHOWN_BY.entrySet()) {
                if (!Facts.norm(e.getKey()).equals(Facts.norm(general))) {
                    continue;
                }
                for (String tool : e.getValue()) {
                    for (String name : names(tool)) {
                        if (tried.add(name) && Facts.has(text, name)) {
                            return new Shown(skill, name);
                        }
                    }
                }
            }
        }
        return new Shown(skill, null);
    }

    public boolean shows(String skill) {
        return find(skill).ok();
    }

    /** Names with a bar that are one thing, not a choice between two. */
    private static final Set<String> ONE_THING = Set.of("ci/cd", "ui/ux", "ux/ui", "tcp/ip", "pl/sql", "a/b testing", "h/f");

    /** The skill as written, then its other names; « AWS/Azure » is met by either. */
    static List<String> names(String skill) {
        String n = Facts.norm(skill);
        List<String> out = new ArrayList<>();
        out.add(skill);
        if (n.contains("/") && ONE_THING.stream().noneMatch(n::contains)) {
            for (String part : skill.split("\\s*/\\s*")) {
                if (!part.isBlank()) {
                    out.addAll(names(part));
                }
            }
            return out;
        }
        for (List<String> group : SAME) {
            if (group.stream().anyMatch(x -> Facts.norm(x).equals(n))) {
                out.addAll(group);
            }
        }
        // « SSE » and « Server-Sent Events »: the abbreviations of the trade
        Abbreviations.names(skill).stream().filter(x -> !out.contains(x)).forEach(out::add);
        return out;
    }

    /** True when both words name the same skill (« K8s », « Kubernetes »). */
    public static boolean same(String a, String b) {
        String n = Facts.norm(b);
        return names(a).stream().anyMatch(x -> Facts.norm(x).equals(n));
    }

    /** True when {@code tool} shows {@code skill}: the same thing, or a tool that needs it. */
    public static boolean covers(String tool, String skill) {
        return same(tool, skill) || Evidence.of(tool, List.of()).shows(skill);
    }
}
