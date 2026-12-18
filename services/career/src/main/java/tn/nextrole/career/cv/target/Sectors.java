package tn.nextrole.career.cv.target;

import java.util.List;
import java.util.Optional;
import tn.nextrole.career.apply.Facts;

/**
 * The sectors a CV can aim at, the CV-2 template that fits each one, the words that only someone with
 * experience in the sector would write (refused when the facts do not say them), and the transferable
 * skills the AI may put forward when it cites a fact that shows them.
 */
final class Sectors {

    /** @param words what a CV of this sector names: a role, a place, a task, a tool of the trade */
    record Sector(String id, String label, String template, List<String> words) {
    }

    /** @param hints a stem of these must be in the fact the AI cites as proof */
    record Transferable(String id, String fr, String en, List<String> hints) {
    }

    static final List<Sector> ALL = List.of(
            new Sector("tech", "Informatique et numérique", "technical", List.of(
                    "développeur", "développeuse", "developer", "ingénieur logiciel", "software engineer", "programmation",
                    "informatique", "full stack", "backend", "frontend", "devops", "data", "web")),
            new Sector("hospitality", "Restauration et hôtellerie", "hospitality", List.of(
                    "serveur", "serveuse", "service en salle", "chef de rang", "restaurant", "restauration", "hôtel", "hôtellerie",
                    "barista", "barman", "cuisine", "cuisinier", "cuisinière", "commis", "plonge", "plongeur", "HACCP", "traiteur",
                    "banquet", "room service", "réceptionniste", "café", "salon de thé", "pâtisserie", "boulangerie", "waiter",
                    "waitress", "hospitality")),
            new Sector("sales", "Vente et commerce", "sales", List.of(
                    "vendeur", "vendeuse", "vente", "commercial", "commerciale", "prospection", "négociation", "fidélisation",
                    "chiffre d'affaires", "objectifs de vente", "CRM", "magasin", "boutique", "merchandising", "caisse",
                    "encaissement", "téléconseiller", "téléconseillère", "centre d'appels", "sales", "retail")),
            new Sector("office", "Gestion, finance et administration", "corporate", List.of(
                    "comptable", "comptabilité", "secrétaire", "secrétariat", "assistant administratif", "assistante administrative",
                    "facturation", "saisie", "paie", "audit", "fiscalité", "banque", "assurance", "ressources humaines")),
            new Sector("health", "Santé et social", "minimal", List.of(
                    "infirmier", "infirmière", "patient", "patients", "soins", "aide-soignant", "aide-soignante", "pharmacie",
                    "clinique", "hôpital", "médical")),
            new Sector("education", "Enseignement et formation", "academic", List.of(
                    "enseignant", "enseignante", "enseignement", "professeur", "formateur", "formatrice", "élèves", "cours particuliers",
                    "école primaire", "tutorat")),
            new Sector("industry", "Industrie, technique et BTP", "modern", List.of(
                    "technicien", "technicienne", "maintenance", "usine", "production", "soudure", "soudeur", "chantier",
                    "électricien", "mécanicien", "câblage", "BTP")),
            new Sector("creative", "Création et communication", "creative", List.of(
                    "graphiste", "graphisme", "montage vidéo", "photographe", "photographie", "community manager", "rédacteur",
                    "rédactrice", "designer")),
            new Sector("other", "Autre", "modern", List.of()));

    static final List<Transferable> TRANSFERABLE = List.of(
            new Transferable("customers", "Contact avec les clients", "Customer contact", List.of(
                    "client", "customer", "utilisateur", "user", "usager", "public", "accueil", "visiteur", "patient", "vente",
                    "support", "présent", "demo")),
            new Transferable("teamwork", "Travail en équipe", "Teamwork", List.of(
                    "équipe", "team", "collabor", "ensemble", "groupe", "binôme", "scrum", "agile", "coéquipi")),
            new Transferable("reliability", "Fiabilité et ponctualité", "Reliability and punctuality", List.of(
                    "délai", "deadline", "ponctu", "livr", "respons", "assidu", "régulièrement", "quotidien", "à temps", "on time",
                    "chaque semaine", "chaque jour")),
            new Transferable("communication", "Communication", "Communication", List.of(
                    "présent", "expliqu", "rédig", "communic", "document", "anim", "réunion", "meeting", "explain", "wrote",
                    "formé", "former", "enseign")),
            new Transferable("organisation", "Organisation", "Organisation", List.of(
                    "organis", "planifi", "coordon", "géré", "gestion", "priorit", "planning", "schedul", "managed")),
            new Transferable("pressure", "Calme sous pression", "Composure under pressure", List.of(
                    "urgence", "urgent", "pression", "incident", "affluence", "pic", "deadline", "délai", "rush")),
            new Transferable("problems", "Résolution de problèmes", "Problem solving", List.of(
                    "résolu", "résoudre", "corrig", "débog", "debug", "problème", "panne", "fix", "amélior", "optimis")),
            new Transferable("learning", "Apprend vite", "Quick learner", List.of(
                    "appris", "apprendre", "autodidacte", "auto-formé", "learn", "self-taught", "découvert", "nouveau langage",
                    "nouvel outil")),
            new Transferable("service", "Sens du service", "Service mindset", List.of(
                    "service", "aide", "aidé", "aider", "assist", "support", "accueil", "bénévol", "volunt", "associati")));

    /** Words of tools and programming, set aside when the CV leaves the tech sector. */
    static final List<String> TECH = List.of(
            "Java", "Spring", "Spring Boot", "Hibernate", "Kotlin", "Scala", "Python", "Django", "Flask", "FastAPI", "JavaScript",
            "TypeScript", "Node.js", "Express", "NestJS", "Next.js", "React", "React Native", "Angular", "Vue.js", "Svelte", "HTML",
            "CSS", "Sass", "Tailwind", "Bootstrap", "GraphQL", "REST", "API", "PHP", "Laravel", "Symfony", "Ruby", "Rails", "Go",
            "Rust", "C", "C++", "C#", ".NET", "ASP.NET", "Entity Framework", "Blazor", "Flutter", "Dart", "Swift", "Android", "iOS", "SQL", "PostgreSQL", "MySQL",
            "MongoDB", "Redis", "Elasticsearch", "Kafka", "RabbitMQ", "Docker", "Kubernetes", "Terraform", "Ansible", "Jenkins",
            "GitLab", "GitHub", "CI/CD", "Git", "Linux", "Bash", "AWS", "Azure", "GCP", "Firebase", "Microservices", "JUnit",
            "Jest", "Selenium", "Cypress", "Playwright", "Postman", "Machine Learning", "Deep Learning", "TensorFlow", "PyTorch",
            "Pandas", "NumPy", "Spark", "Hadoop", "LLM", "Matlab", "Figma");

    private Sectors() {
    }

    static Optional<Sector> find(String id) {
        return ALL.stream().filter(s -> s.id().equals(id)).findFirst();
    }

    static Sector of(String id) {
        return find(id).orElse(ALL.getLast());
    }

    static Optional<Transferable> transferable(String id) {
        return TRANSFERABLE.stream().filter(t -> t.id().equals(id)).findFirst();
    }

    /** The sector a role or a goal names (« serveur dans un restaurant » → hospitality), {@code other} when none. */
    static String guess(String text) {
        String n = Facts.norm(text);
        int best = 0;
        String id = "other";
        for (Sector s : ALL) {
            int hits = 0;
            for (String w : s.words()) {
                if (Facts.has(n, w) || stem(n, w)) {
                    hits++;
                }
            }
            if (hits > best) {
                best = hits;
                id = s.id();
            }
        }
        return id;
    }

    /** « restaurants » for « restaurant », « serveurs » for « serveur ». */
    private static boolean stem(String normalized, String word) {
        String w = Facts.norm(word);
        return w.length() >= 5 && (Facts.has(normalized, w + "s") || Facts.has(normalized, w + "x"));
    }

    /** How many tool and programming words {@code text} names. */
    static int techWords(String text) {
        String n = Facts.norm(text);
        int count = 0;
        for (String t : TECH) {
            if (Facts.has(n, t)) {
                count++;
            }
        }
        return count;
    }

    /** The words of a sector that {@code text} says and {@code source} does not: experience the facts do not show. */
    static List<String> unprovenTradeWords(String text, String source) {
        // « côté serveur » and « serveur web » are software, not a restaurant
        String n = SOFTWARE_SERVER.matcher(Facts.norm(text)).replaceAll(" ");
        String src = Facts.norm(source);
        return ALL.stream().flatMap(s -> s.words().stream())
                .filter(w -> Facts.has(n, w) || stem(n, w))
                .filter(w -> !Facts.has(src, w) && !stem(src, w))
                .distinct()
                .toList();
    }

    private static final java.util.regex.Pattern SOFTWARE_SERVER = java.util.regex.Pattern.compile(
            "\\b(?:cote|rendu) serveurs?\\b|\\bserveurs? (?:web|linux|windows|dedies?|applicatifs?|d'applications?|de (?:production|test|bases? de donnees))\\b");

    /** True when the fact cited as proof shows the transferable skill (one of its stems is in it). */
    static boolean shows(Transferable t, String fact) {
        String n = Facts.norm(fact);
        return t.hints().stream().map(Facts::norm).anyMatch(n::contains);
    }
}
