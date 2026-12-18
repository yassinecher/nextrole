package tn.nextrole.career.apply;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The abbreviations of the trade and their full names, in English and in French (the user, 2026-12-16: « SSE is Server-Sent
 * Events: the platform should know these abbreviations »). A CV that says « Server-Sent Events » shows « SSE »: a letter that
 * writes « SSE » claims nothing new, and an offer that asks for « SSE » finds it. Only abbreviations with one meaning in IT are
 * here (« BDD » is a database in French and a test method in English: left out).
 */
public final class Abbreviations {

    private static final List<List<String>> GROUPS = List.of(
            // The web and APIs
            List.of("SSE", "Server-Sent Events", "Server Sent Event"),
            List.of("API", "Application Programming Interface", "Interface de programmation"),
            List.of("REST", "Representational State Transfer"),
            List.of("SOAP", "Simple Object Access Protocol"),
            List.of("RPC", "Remote Procedure Call"),
            List.of("JSON", "JavaScript Object Notation"),
            List.of("XML", "Extensible Markup Language"),
            List.of("HTTP", "Hypertext Transfer Protocol"),
            List.of("HTTPS", "HTTP Secure"),
            List.of("SMTP", "Simple Mail Transfer Protocol"),
            List.of("DNS", "Domain Name System"),
            List.of("CDN", "Content Delivery Network"),
            List.of("CORS", "Cross-Origin Resource Sharing"),
            List.of("SPA", "Single-Page Application", "Single Page Applications", "Application monopage"),
            List.of("SSR", "Server-Side Rendering", "Rendu côté serveur"),
            List.of("PWA", "Progressive Web App", "Progressive Web Application"),
            List.of("SEO", "Search Engine Optimization", "Référencement naturel"),
            List.of("CMS", "Content Management System", "Système de gestion de contenu"),
            List.of("CRUD", "Create, Read, Update, Delete"),
            // Architecture and methods
            List.of("MVC", "Model-View-Controller", "Modèle-Vue-Contrôleur"),
            List.of("MVVM", "Model-View-ViewModel"),
            List.of("ORM", "Object-Relational Mapping", "Mapping objet-relationnel"),
            List.of("DDD", "Domain-Driven Design", "Conception pilotée par le domaine"),
            List.of("CQRS", "Command Query Responsibility Segregation"),
            List.of("TDD", "Test-Driven Development", "Développement piloté par les tests"),
            List.of("IoC", "Inversion of Control", "Inversion de contrôle"),
            List.of("UML", "Unified Modeling Language", "Langage de modélisation unifié"),
            List.of("BPMN", "Business Process Model and Notation"),
            List.of("POO", "OOP", "Programmation orientée objet", "Object-Oriented Programming"),
            List.of("SDK", "Software Development Kit", "Kit de développement"),
            List.of("IDE", "Integrated Development Environment", "Environnement de développement intégré"),
            List.of("CLI", "Command-Line Interface", "Interface en ligne de commande"),
            List.of("GUI", "Graphical User Interface", "Interface graphique"),
            List.of("VCS", "Version Control System", "Gestion de versions"),
            List.of("POC", "Proof of Concept", "Preuve de concept"),
            List.of("MVP", "Minimum Viable Product", "Produit minimum viable"),
            List.of("QA", "Quality Assurance", "Assurance qualité"),
            List.of("UAT", "User Acceptance Testing", "Tests d'acceptation utilisateur"),
            List.of("SLA", "Service Level Agreement", "Accord de niveau de service"),
            List.of("SRE", "Site Reliability Engineering"),
            List.of("CI/CD", "Intégration continue", "Déploiement continu", "Livraison continue", "Continuous Integration", "Continuous Deployment",
                    "Continuous Delivery"),
            List.of("KPI", "Key Performance Indicator", "Indicateur clé de performance"),
            // Java
            List.of("JPA", "Java Persistence API", "Jakarta Persistence"),
            List.of("JDBC", "Java Database Connectivity"),
            List.of("JVM", "Java Virtual Machine"),
            List.of("JDK", "Java Development Kit"),
            List.of("JWT", "JSON Web Token", "JSON Web Tokens"),
            // Data and AI
            List.of("SQL", "Structured Query Language"),
            List.of("SGBD", "DBMS", "Système de gestion de base de données", "Database Management System"),
            List.of("SGBDR", "RDBMS", "Relational Database Management System"),
            List.of("ETL", "Extract, Transform, Load", "Extract-Transform-Load"),
            List.of("BI", "Business Intelligence", "Informatique décisionnelle"),
            List.of("EDA", "Exploratory Data Analysis", "Analyse exploratoire des données"),
            List.of("IA", "AI", "Intelligence artificielle", "Artificial Intelligence"),
            List.of("ML", "Machine Learning", "Apprentissage automatique"),
            List.of("DL", "Deep Learning", "Apprentissage profond"),
            List.of("NLP", "TALN", "TAL", "Natural Language Processing", "Traitement automatique du langage naturel", "Traitement du langage naturel"),
            List.of("LLM", "Large Language Model", "Large Language Models", "Grand modèle de langage", "Grands modèles de langage"),
            List.of("RAG", "Retrieval-Augmented Generation", "Génération augmentée par récupération"),
            List.of("OCR", "Optical Character Recognition", "Reconnaissance optique de caractères"),
            List.of("NER", "Named Entity Recognition", "Reconnaissance d'entités nommées"),
            List.of("TTS", "Text-to-Speech", "Synthèse vocale"),
            List.of("STT", "ASR", "Speech-to-Text", "Automatic Speech Recognition", "Reconnaissance vocale"),
            List.of("CNN", "Convolutional Neural Network", "Réseau de neurones convolutif"),
            List.of("RNN", "Recurrent Neural Network", "Réseau de neurones récurrent"),
            List.of("LSTM", "Long Short-Term Memory"),
            List.of("GAN", "Generative Adversarial Network"),
            List.of("SVM", "Support Vector Machine"),
            List.of("ACP", "PCA", "Analyse en composantes principales", "Principal Component Analysis"),
            List.of("GPU", "Graphics Processing Unit"),
            List.of("RPA", "Robotic Process Automation"),
            List.of("IoT", "Internet of Things", "Internet des objets"),
            List.of("SIG", "GIS", "Système d'information géographique", "Geographic Information System"),
            // Cloud, systems and security
            List.of("SaaS", "Software as a Service"),
            List.of("PaaS", "Platform as a Service"),
            List.of("IaaS", "Infrastructure as a Service"),
            List.of("IaC", "Infrastructure as Code"),
            List.of("VM", "Virtual Machine", "Machine virtuelle"),
            List.of("VPS", "Virtual Private Server", "Serveur privé virtuel"),
            List.of("VPN", "Virtual Private Network", "Réseau privé virtuel"),
            List.of("AKS", "Azure Kubernetes Service"),
            List.of("EKS", "Amazon Elastic Kubernetes Service", "Elastic Kubernetes Service"),
            List.of("GKE", "Google Kubernetes Engine"),
            List.of("EC2", "Amazon Elastic Compute Cloud", "Elastic Compute Cloud"),
            List.of("S3", "Amazon Simple Storage Service", "Simple Storage Service"),
            List.of("IAM", "Identity and Access Management", "Gestion des identités et des accès"),
            List.of("SSO", "Single Sign-On", "Authentification unique"),
            List.of("MFA", "Multi-Factor Authentication", "Authentification multifacteur"),
            List.of("2FA", "Two-Factor Authentication", "Double authentification"),
            List.of("RBAC", "Role-Based Access Control", "Contrôle d'accès basé sur les rôles"),
            List.of("LDAP", "Lightweight Directory Access Protocol"),
            List.of("SSL", "Secure Sockets Layer"),
            List.of("TLS", "Transport Layer Security"),
            List.of("XSS", "Cross-Site Scripting"),
            List.of("CSRF", "Cross-Site Request Forgery"),
            List.of("OWASP", "Open Worldwide Application Security Project", "Open Web Application Security Project"),
            List.of("SIEM", "Security Information and Event Management"),
            List.of("SOC", "Security Operations Center"),
            List.of("AMQP", "Advanced Message Queuing Protocol"),
            List.of("MQTT", "Message Queuing Telemetry Transport"),
            // Business and Tunisia
            List.of("ERP", "PGI", "Enterprise Resource Planning", "Progiciel de gestion intégré"),
            List.of("CRM", "Customer Relationship Management", "Gestion de la relation client"),
            List.of("RGPD", "GDPR", "Règlement général sur la protection des données", "General Data Protection Regulation"),
            List.of("RH", "HR", "Ressources humaines", "Human Resources"),
            List.of("PFE", "Projet de fin d'études", "Projet de fin d’études", "Final year project"),
            List.of("SIVP", "Stage d'initiation à la vie professionnelle"),
            List.of("ESN", "SSII", "Entreprise de services du numérique", "Société de services en ingénierie informatique"));

    /** Each normalized name, and the other normalized names of the same thing (« server sent events » for « sse »). */
    private static final Map<String, List<String>> OTHERS = new HashMap<>();
    /** The same, as written: the abbreviation first. */
    private static final Map<String, List<String>> WRITTEN = new HashMap<>();

    static {
        for (List<String> group : GROUPS) {
            Set<String> names = new LinkedHashSet<>();
            for (String name : group) {
                names.add(name);
                // « Server-Sent Events » is also written « Server Sent Events »
                if (name.contains("-")) {
                    names.add(name.replace('-', ' '));
                }
            }
            for (String name : names) {
                String n = Facts.norm(name);
                List<String> others = new ArrayList<>();
                names.stream().map(Facts::norm).filter(o -> !o.equals(n)).distinct().forEach(others::add);
                OTHERS.merge(n, others, (a, b) -> {
                    List<String> all = new ArrayList<>(a);
                    b.stream().filter(x -> !all.contains(x)).forEach(all::add);
                    return all;
                });
                WRITTEN.putIfAbsent(n, group);
            }
        }
    }

    private Abbreviations() {
    }

    /** The other normalized names of a normalized term: its abbreviation or its full names; empty when none is known. */
    static List<String> others(String normalizedTerm) {
        return OTHERS.getOrDefault(normalizedTerm, List.of());
    }

    /** The names of the same thing as written, the abbreviation first; just the term when none is known. */
    public static List<String> names(String term) {
        return WRITTEN.getOrDefault(Facts.norm(term), List.of(term));
    }

    /** True when the text names the term, by itself or by another of its names. */
    public static boolean has(String text, String term) {
        String n = Facts.norm(text);
        String t = Facts.norm(term);
        return Facts.hasIn(n, term) || others(t).stream().anyMatch(o -> Facts.hasIn(n, o));
    }

    /** « Server-Sent Events (SSE) »: the full name with its abbreviation, for a recruiter who looks for either. */
    public static String both(String term) {
        List<String> names = names(term);
        return names.size() < 2 ? term : names.get(1) + " (" + names.getFirst() + ")";
    }
}
