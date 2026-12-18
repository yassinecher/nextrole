package tn.nextrole.career.cv.target;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import tn.nextrole.career.apply.Facts;
import tn.nextrole.career.apply.OfferCv;
import tn.nextrole.career.growth.GithubProject;
import tn.nextrole.career.profile.ProfileDoc;
import tn.nextrole.career.profile.Work;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * One answer, read as a technical recruiter would: is it a project for a client, a personal one, more detail about a job the
 * profile already has, or only a skill? What it is worth is written as CV lines, from the person's words only, and what would
 * strengthen it most is asked back. Nothing here saves anything. Pure.
 */
final class Answer {

    /** The follow-ups after one answer, at most. */
    static final int FOLLOW_UPS = 3;

    static final String SYSTEM = """
            Tu es recruteur technique et tu écris des CV. Tu lis la réponse d'un candidat à une question sur son parcours et tu en
            tires ce qui a de la valeur pour son CV.
            Réponds seulement avec ce JSON :
            {"text":"","ask":"",
             "entries":[{"into":"","kind":"job|project|education","type":"","title":"","org":"","place":"","dates":"","text":"","bullets":[""],"tools":[""]}],
             "skills":[{"name":"","evidence":""}],
             "languages":[{"name":"","level":"native|fluent|professional|intermediate|basic"}]}
            Règle d'or : SEULEMENT ce qu'il dit. Aucun outil, sigle, chiffre, client, date, rôle ou résultat en plus. Ne gonfle rien.
            Les mots de la question ne sont pas sa réponse : n'écris pas qu'il a fait une chose que seule la question nomme.
            S'il répond « non » ou ne dit rien d'utile : text = "" et des listes vides.
            - text : sa réponse réécrite en une à quatre phrases courtes et professionnelles, à la première personne.
            - entries : le travail ou le projet qu'il décrit, s'il en décrit un, même en une phrase. Une application ou un produit qui
              n'est pas dans SON PROFIL est un nouvel élément : into = "", même s'il l'a fait en freelance ou pour un client.
              S'il parle d'un élément de SON PROFIL (même projet, même entreprise), mets son numéro (E1, E2…) dans into et
              seulement ce qui est nouveau.
              kind : project pour une application ou un produit qu'il a fait ; job seulement s'il parle d'un poste ou d'un contrat
              de travail. Un projet n'est jamais un emploi.
              type, seulement s'il le dit, sinon "" : pour project, client (pour un client, en freelance), personal ou academic ;
              pour job, employment (salarié), internship (stage) ou freelance.
              title : court, ce que c'est, avec l'outil principal. text : une phrase, ce que c'est et pour qui.
              bullets : 1 à 5 lignes de CV. Chacune commence par un participe (« Développé », « Conçu », « Déployé », « Sécurisé ») et dit
              une seule chose qu'il a faite, avec quoi : une fonctionnalité, un choix d'architecture, un déploiement.
              tools : chaque outil qu'il nomme.
            - skills : chaque outil ou technologie qu'il dit avoir pratiqué, un nom court, avec où dans evidence.
            - ask : la seule précision qui apporterait le plus à un recruteur (son rôle, l'architecture, la taille, le résultat), en
              une question courte, ou "" si la réponse suffit. Ne redemande jamais ce qui est déjà dans l'échange.
            Français simple. Jamais de nom de personne, d'e-mail, de téléphone ni de lien.""";

    /** A button of a follow-up. */
    record Choice(String value, String label) {
    }

    /**
     * One follow-up.
     *
     * @param kind   type (freelance, emploi, perso…), company, repo (a GitHub address), part (their own work in a team) or detail
     * @param answer null while it waits
     */
    record Turn(String kind, String question, List<Choice> choices, String answer, boolean skipped) {

        boolean open() {
            return answer == null && !skipped;
        }

        Turn said(String text) {
            return new Turn(kind, question, choices, text, false);
        }

        Turn skip() {
            return new Turn(kind, question, choices, null, true);
        }
    }

    /** improved: the tidied text, null when it said more than the person; ask: the AI's follow-up, or empty. */
    record Read(String improved, ObjectNode adds, String ask) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** Who worked with one of these made something for the web, even without the word. */
    private static final List<String> WEB = List.of("Next.js", "Nuxt", "React", "Angular", "Vue.js", "Svelte", "HTML", "CSS", "JavaScript", "PHP", "Laravel",
            "Symfony", "WordPress", "Django", "Flask", "Express", "NestJS", "ASP.NET", "Rails", "Spring Boot", "site");
    private static final Pattern NO = Pattern.compile("(non|no|jamais|pas vraiment|aucun|aucune|rien|je n'en ai pas|pas de depot)( .{0,25})?");
    private static final Map<String, String> TYPE_LABELS = Map.of(Work.CLIENT, "Pour un client, en freelance", Work.PERSONAL, "Un projet personnel",
            Work.ACADEMIC, "Un projet d’études", Work.EMPLOYMENT, "Dans mon emploi", Work.INTERNSHIP, "Pendant un stage", Work.FREELANCE, "En freelance");

    private Answer() {
    }

    // ---------------------------------------------------------------- the AI reads

    /** Everything the person said in this exchange: the answer, then what they added. The buttons and the addresses are not words. */
    static String said(String answer, List<Turn> thread) {
        StringBuilder b = new StringBuilder(answer == null ? "" : answer);
        thread.stream().filter(t -> t.answer() != null && Set.of("detail", "part", "company").contains(t.kind())).forEach(t -> b.append('\n').append(t.answer()));
        return b.toString();
    }

    static String prompt(String question, String need, String answer, List<Turn> thread, List<JsonNode> entries) {
        StringBuilder b = new StringBuilder();
        if (need != null && !need.isBlank()) {
            b.append("L'OFFRE DEMANDE : ").append(need).append('\n');
        }
        if (!entries.isEmpty()) {
            b.append("SON PROFIL :\n");
            for (int i = 0; i < entries.size(); i++) {
                JsonNode e = entries.get(i);
                b.append('E').append(i + 1).append(" : ").append(String.join(" · ", java.util.stream.Stream.of(e.path("title").asString(""),
                        e.path("org").asString(""), e.path("dates").asString(""), Work.LABELS.getOrDefault(e.path("type").asString(""), ""))
                        .filter(x -> !x.isBlank()).toList())).append('\n');
            }
        }
        b.append("QUESTION : ").append(question).append("\nRÉPONSE : ").append(OfferCv.cut(answer, 2000));
        for (Turn t : thread) {
            if (t.answer() != null) {
                String a = t.choices().stream().filter(c -> c.value().equals(t.answer())).map(Choice::label).findFirst().orElse(t.answer());
                b.append("\nQUESTION : ").append(t.question()).append("\nRÉPONSE : ").append(OfferCv.cut(a, 1000));
            }
        }
        return b.toString();
    }

    /** The AI's reading kept to what the person said; without it, or when it says more, their own words. */
    static Read read(JsonNode data, String question, String answer, List<Turn> thread, List<JsonNode> entries, List<String> vocabulary) {
        String said = said(answer, thread);
        String asked = question + "\n" + String.join("\n", thread.stream().map(Turn::question).toList());
        String source = asked + "\n" + said + (WEB.stream().anyMatch(w -> Facts.has(said, w)) ? "\nweb" : "");
        String text = data == null ? "" : data.path("text").asString("").replaceAll("\\s+", " ").strip();
        Set<String> onlyAsked = onlyAsked(question, thread, said, vocabulary);
        text = String.join(" ", java.util.Arrays.stream(text.split("(?<=[.!?])\\s+")).filter(s -> !repeats(s, onlyAsked)).toList());
        String improved = text.length() < 10 || text.length() > 1200 || !TargetCv.invented(text, source, vocabulary).isEmpty() ? null : text;

        ObjectNode safe = JSON.createObjectNode();
        ArrayNode kept = safe.putArray("entries");
        if (data != null) {
            for (JsonNode e : data.path("entries")) {
                ObjectNode o = entry(e, said, source, entries, vocabulary, onlyAsked);
                if (o != null && kept.size() < 2) {
                    kept.add(o);
                }
            }
            if (data.path("skills").isArray()) {
                safe.set("skills", data.get("skills"));
            }
            if (data.path("languages").isArray()) {
                safe.set("languages", data.get("languages"));
            }
        }
        if (kept.isEmpty()) {
            safe.remove("entries");
        }
        ObjectNode adds = TargetCv.proposal(safe, asked, said, vocabulary);
        withTools(adds);
        if (adds != null && adds.path("entries").isEmpty() && improved != null) {
            withText(adds, improved);
        }
        String ask = data == null ? "" : TargetCv.clean(data.path("ask").asString(""));
        return new Read(improved, adds, ask.endsWith("?") && ask.length() >= 10 && ask.length() <= 160 ? ask : "");
    }

    /** The tools of the project are skills too, even when the AI names them only once. */
    private static void withTools(ObjectNode adds) {
        ObjectNode e = first(adds);
        if (e == null || e.path("tools").isEmpty()) {
            return;
        }
        ArrayNode skills = adds.withArray("skills");
        Set<String> named = new LinkedHashSet<>(skills.valueStream().map(s -> Facts.norm(s.path("name").asString(""))).toList());
        String where = e.path("text").asString("").isBlank() ? e.path("title").asString("") : e.path("text").asString("");
        for (JsonNode t : e.path("tools")) {
            if (skills.size() < 12 && named.add(Facts.norm(t.asString("")))) {
                skills.addObject().put("name", t.asString("")).put("group", "").put("evidence", OfferCv.cut(where, 160));
            }
        }
    }

    /** One entry with only what was said: a line that says more is dropped, not the whole project. */
    private static ObjectNode entry(JsonNode e, String said, String source, List<JsonNode> entries, List<String> vocabulary, Set<String> onlyAsked) {
        String kind = e.path("kind").asString("");
        JsonNode known = known(e.path("into").asString(""), entries);
        if (known != null) {
            kind = known.path("kind").asString("");
        }
        if (!Work.TYPES.containsKey(kind)) {
            return null;
        }
        ObjectNode o = JSON.createObjectNode().put("kind", kind);
        ArrayNode tools = o.putArray("tools");
        for (JsonNode t : e.path("tools")) {
            String tool = named(t.asString("").strip(), source);
            if (!tool.isEmpty() && tools.size() < 12 && tools.valueStream().noneMatch(x -> Facts.norm(x.asString("")).equals(Facts.norm(tool)))) {
                tools.add(tool);
            }
        }
        ArrayNode bullets = o.putArray("bullets");
        for (JsonNode x : e.path("bullets")) {
            String line = honest(x.asString("").replaceAll("\\s+", " ").strip().replaceAll("[.;]+$", ""), source, vocabulary);
            if (line.length() >= 8 && line.length() <= 240 && bullets.size() < 6 && !repeats(line, onlyAsked)) {
                bullets.add(line);
            }
        }
        for (String f : List.of("text", "dates", "place")) {
            o.put(f, honest(e.path(f).asString("").replaceAll("\\s+", " ").strip(), source, vocabulary));
        }
        String org = e.path("org").asString("").strip();
        o.put("org", !org.isEmpty() && Facts.has(said, org) ? org : "");
        String title = honest(e.path("title").asString("").replaceAll("\\s+", " ").strip(), source, vocabulary);
        if (known != null) {
            title = known.path("title").asString("");
            o.put("into", known.path("id").asString(""));
        } else if (title.length() < 3) {
            // Their own words for it; without them, what it was made with
            title = "project".equals(kind) ? called(said) : "";
            title = !title.isEmpty() || tools.isEmpty() ? title : ("job".equals(kind) ? "Travail avec " : "Projet avec ")
                    + String.join(", ", tools.valueStream().limit(3).map(t -> t.asString("")).toList());
        }
        if (title.isEmpty() || bullets.isEmpty() && tools.isEmpty() && o.path("text").asString("").isEmpty()) {
            return null;
        }
        o.put("title", title);
        if (known == null) {
            Work.Guess told = Work.told(kind, said);
            String type = told.type().isEmpty() ? e.path("type").asString("") : told.type();
            if (Work.known(kind, type)) {
                o.put("type", type).put("typeSure", told.sure());
            }
        }
        return o;
    }

    private static final Pattern THING = Pattern.compile("(?iU)\\b(application|appli|plateforme|site|logiciel|outil|système|portail|boutique|module|service)"
            + "((?: (?!(?:pour|avec|en|et|ou|qui|que|où|chez|dans|avec|sur|afin|web)\\b)[\\p{L}\\p{N}'’-]+){1,6})");

    /** « une application de gestion de commandes pour un client » → « Application de gestion de commandes ». */
    private static String called(String said) {
        java.util.regex.Matcher m = THING.matcher(said);
        if (!m.find()) {
            return "";
        }
        String name = m.group().strip().replaceAll("(?iU)\\s+(?:de|des|du|la|le|les|d'|un|une|à|au|aux)$", "");
        return name.contains(" ") && name.length() <= 90 ? name.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + name.substring(1) : "";
    }

    private static final Pattern IN_BRACKETS = Pattern.compile("\\(([^)]*)\\)");
    /** A yes to « Avez-vous… ? » says all of it; « Dans quel projet… ? » and « Comment… ? » only give examples. */
    private static final Pattern OPEN = Pattern.compile("(?iU)^\\s*(?:dans|sur|pour|avec|à|quel|quels|quelle|quelles|comment|combien|pourquoi|what|which|how)\\b.*");
    /** The beginnings of the words any question has. */
    private static final Set<String> PLAIN = Set.of("proje", "utili", "appli", "devel", "trava", "missi", "clien", "entre", "exper", "quell", "comme", "penda",
            "votre", "faire", "faite", "place", "prati", "mettr", "mises", "outil", "parti", "resul", "conte", "cadre", "techn", "propo", "besoi", "perso", "equip");

    /**
     * The words that only the questions say, cut to their first letters: « requêtes, performances » offered as examples and never
     * taken up by the person are not their work. A tool of the question is: they answered about it.
     */
    private static Set<String> onlyAsked(String question, List<Turn> thread, String said, List<String> vocabulary) {
        Set<String> theirs = stems(said);
        Set<String> out = new LinkedHashSet<>();
        for (String q : java.util.stream.Stream.concat(java.util.stream.Stream.of(question), thread.stream().map(Turn::question)).toList()) {
            String examples = OPEN.matcher(q).matches() ? q : String.join(" ", IN_BRACKETS.matcher(q).results().map(r -> r.group(1)).toList());
            out.addAll(stems(examples));
            Facts.termsIn(q, vocabulary).forEach(t -> out.removeAll(stems(t)));
        }
        out.removeAll(theirs);
        out.removeAll(PLAIN);
        return out;
    }

    private static Set<String> stems(String text) {
        Set<String> out = new LinkedHashSet<>();
        Facts.words(text).stream().filter(w -> w.length() >= 5).forEach(w -> out.add(w.substring(0, 5)));
        return out;
    }

    private static boolean repeats(String line, Set<String> onlyAsked) {
        return !onlyAsked.isEmpty() && stems(line).stream().anyMatch(onlyAsked::contains);
    }

    /** The line when it says only what was said, without the « web » the AI likes to add; empty when it says more. */
    private static String honest(String line, String source, List<String> vocabulary) {
        List<String> more = TargetCv.invented(line, source, vocabulary);
        if (more.isEmpty()) {
            return line;
        }
        String less = line.replaceAll("(?iU)\\s+web\\b", "");
        return more.stream().allMatch("web"::equalsIgnoreCase) && TargetCv.invented(less, source, vocabulary).isEmpty() ? less : "";
    }

    /** The tool as the person named it: « Entity Framework Core » for who said « Entity Framework » is the shorter one. */
    private static String named(String tool, String source) {
        for (String t = tool; !t.isEmpty(); t = t.contains(" ") ? t.substring(0, t.lastIndexOf(' ')).strip() : "") {
            if (Facts.has(source, t) && (t.equals(tool) || Facts.namesATool(Facts.norm(t)))) {
                return t;
            }
        }
        return "";
    }

    private static JsonNode known(String into, List<JsonNode> entries) {
        String n = into == null ? "" : into.strip().toUpperCase(java.util.Locale.ROOT);
        return n.matches("E\\d{1,2}") && Integer.parseInt(n.substring(1)) >= 1 && Integer.parseInt(n.substring(1)) <= entries.size()
                ? entries.get(Integer.parseInt(n.substring(1)) - 1) : null;
    }

    /** Puts the person's final text where it belongs: the entry, the skills' example, or their own words. */
    static ObjectNode withText(ObjectNode adds, String text) {
        if (!adds.path("entries").isEmpty()) {
            ((ObjectNode) adds.path("entries").get(0)).put("text", OfferCv.cut(text, 600));
        } else if (!adds.path("skills").isEmpty()) {
            adds.path("skills").forEach(s -> ((ObjectNode) s).put("evidence", OfferCv.cut(text, 160)));
        } else if (adds.path("languages").isEmpty()) {
            adds.put("quote", OfferCv.cut(text, 300));
        }
        return adds;
    }

    // ---------------------------------------------------------------- what the buttons and the repository change

    /** Applies again what the person chose and what their repository proves, on a fresh reading of their words. */
    static ObjectNode settle(ObjectNode adds, List<Turn> thread, GithubProject.Proof repo, List<JsonNode> entries) {
        ObjectNode out = adds;
        if (repo != null) {
            out = withRepo(out == null ? JSON.createObjectNode() : out, repo, thread.stream().anyMatch(t -> "part".equals(t.kind()) && t.answer() != null));
        }
        for (Turn t : thread) {
            if ("type".equals(t.kind()) && t.answer() != null && out != null) {
                type(out, t.answer(), entries);
            }
        }
        return out;
    }

    /** « Pour un client », « Dans mon emploi » or « Dans : Développeuse · Vermeg »: the person's word, for good. */
    static void type(ObjectNode adds, String choice, List<JsonNode> entries) {
        ObjectNode e = first(adds);
        if (e == null) {
            return;
        }
        if (choice.startsWith("into:")) {
            JsonNode known = entries.stream().filter(x -> choice.substring(5).equals(x.path("id").asString(""))).findFirst().orElse(null);
            if (known != null) {
                e.put("into", known.path("id").asString("")).put("kind", known.path("kind").asString("")).put("title", known.path("title").asString(""));
                e.remove("type");
                e.remove("typeSure");
            }
            return;
        }
        String kind = Work.TYPES.entrySet().stream().filter(k -> k.getValue().contains(choice)).map(Map.Entry::getKey).findFirst().orElse(null);
        if (kind != null) {
            e.put("kind", kind).put("type", choice).put("typeSure", true);
        }
    }

    /**
     * What a repository adds to the project: its address, the tools its files show and, when the person made it alone, the lines
     * proved by a file. In a team only what they said they did stays theirs.
     */
    static ObjectNode withRepo(ObjectNode adds, GithubProject.Proof repo, boolean partSaid) {
        ObjectNode e = first(adds);
        boolean alone = repo.mine() && repo.contributors() <= 1 && !repo.fork();
        boolean shows = alone || e == null && repo.mine() || partSaid && repo.contributors() <= 1 && !repo.fork();
        if (e == null) {
            e = adds.withArray("entries").addObject().put("kind", "project").put("title", repo.title()).put("text", repo.summary());
            adds.remove("quote");
        }
        e.put("repo", repo.url());
        if (e.path("text").asString("").isBlank()) {
            e.put("text", repo.summary());
        }
        if (!e.has("into") && repo.mine() && e.path("title").asString("").startsWith("Projet avec ") && !repo.title().isBlank()) {
            e.put("title", repo.title());
        }
        if (repo.contributors() > 1 && !e.path("text").asString("").contains("équipe")) {
            e.put("text", OfferCv.cut((e.path("text").asString("").strip().replaceAll("\\.$", "") + ". Projet en équipe, " + repo.contributors() + " contributeurs.")
                    .replaceAll("^\\. ", ""), 600));
        }
        // In a team, or in someone else's repository, only the tools they named themselves
        if (shows) {
            e.set("tools", union(e.path("tools"), repo.technologies(), 12));
        }
        if (alone) {
            e.set("bullets", union(e.path("bullets"), repo.bullets().stream().map(GithubProject.Proved::text).toList(), 7));
            ArrayNode skills = adds.withArray("skills");
            Set<String> named = new LinkedHashSet<>(skills.valueStream().map(s -> Facts.norm(s.path("name").asString(""))).toList());
            for (String t : repo.technologies()) {
                if (skills.size() < 15 && named.add(Facts.norm(t))) {
                    skills.addObject().put("name", t).put("group", "").put("evidence", OfferCv.cut("Dépôt GitHub : " + repo.name(), 160));
                }
            }
        }
        return adds;
    }

    /** The families of software work: a .NET project is not shown by a repository in Java. */
    private static final List<List<String>> FAMILIES = List.of(
            List.of(".NET", "C#", "F#", "ASP.NET", "Entity Framework", "Blazor", "Visual Basic"),
            List.of("Java", "Spring", "Spring Boot", "Hibernate", "Kotlin", "Scala", "Android"),
            List.of("JavaScript", "TypeScript", "Node.js", "Express", "NestJS", "Next.js", "Nuxt", "React", "React Native", "Angular", "Vue.js", "Svelte", "jQuery"),
            List.of("PHP", "Laravel", "Symfony", "WordPress", "Drupal", "Magento"), List.of("Python", "Django", "Flask", "FastAPI", "Jupyter Notebook"),
            List.of("Ruby", "Rails"), List.of("Go"), List.of("Rust"), List.of("C++"), List.of("Flutter", "Dart"), List.of("Swift", "iOS"));

    /** True when the repository is surely another project: they named a language or a framework, it shows only others. */
    static boolean another(String said, GithubProject.Proof repo) {
        Set<Integer> mine = families(said);
        Set<Integer> shown = families(String.join("\n", repo.technologies()));
        return !mine.isEmpty() && !shown.isEmpty() && mine.stream().noneMatch(shown::contains);
    }

    private static Set<Integer> families(String text) {
        Set<Integer> out = new LinkedHashSet<>();
        for (int i = 0; i < FAMILIES.size(); i++) {
            if (FAMILIES.get(i).stream().anyMatch(t -> Facts.has(text, t))) {
                out.add(i);
            }
        }
        return out;
    }

    private static ArrayNode union(JsonNode first, List<String> more, int max) {
        ArrayNode out = JSON.createArrayNode();
        Set<String> seen = new LinkedHashSet<>();
        first.forEach(x -> {
            if (out.size() < max && seen.add(Facts.norm(x.asString("")))) {
                out.add(x.asString(""));
            }
        });
        for (String x : more) {
            if (out.size() < max && seen.add(Facts.norm(x))) {
                out.add(x);
            }
        }
        return out;
    }

    static ObjectNode first(JsonNode adds) {
        return adds == null || adds.path("entries").isEmpty() ? null : (ObjectNode) adds.path("entries").get(0);
    }

    // ---------------------------------------------------------------- what to ask back

    /** The next follow-up, the one that changes the CV most; null when the answer is enough or three were asked. */
    static Turn next(ObjectNode adds, List<Turn> thread, String ask, GithubProject.Proof repo, List<JsonNode> entries) {
        if (adds == null || thread.size() >= FOLLOW_UPS) {
            return null;
        }
        Set<String> done = new LinkedHashSet<>(thread.stream().map(Turn::kind).toList());
        ObjectNode e = first(adds);
        if (e != null && !e.has("into") && !"education".equals(e.path("kind").asString("")) && !e.path("typeSure").asBoolean(false) && done.add("type")) {
            return new Turn("type", "Dans quel cadre avez-vous fait ce travail ?", choices(e, entries), null, false);
        }
        String type = e == null ? "" : e.path("type").asString("");
        boolean inside = Work.EMPLOYMENT.equals(type) || Work.INTERNSHIP.equals(type);
        if (e != null && !e.has("into") && inside && e.path("org").asString("").isBlank() && done.add("company")) {
            return new Turn("company", "Dans quelle entreprise, et à quelles dates ?", List.of(), null, false);
        }
        if (repo != null && (!repo.mine() || repo.contributors() > 1 || repo.fork()) && done.add("part")) {
            return new Turn("part", repo.fork() ? "Ce dépôt est la copie d’un autre projet. Qu’avez-vous ajouté vous-même ?" : repo.contributors() > 1
                    ? "Ce dépôt a " + repo.contributors() + " contributeurs. Qu’avez-vous fait vous-même ?"
                    : "Ce dépôt est au nom de « " + repo.owner() + " ». Qu’avez-vous fait vous-même dans ce projet ?", List.of(), null, false);
        }
        // An employer's code is not the person's to show: never asked for
        if (e != null && repo == null && !inside && e.path("repo").asString("").isEmpty() && software(e) && done.add("repo")) {
            return new Turn("repo", "Avez-vous un dépôt GitHub public pour ce projet ? Nous le lisons pour mieux décrire ce que vous avez fait.", List.of(), null, false);
        }
        if (!ask.isEmpty() && done.add("detail")) {
            return new Turn("detail", ask, List.of(), null, false);
        }
        return null;
    }

    private static boolean software(JsonNode entry) {
        return entry.path("tools").valueStream().anyMatch(t -> Facts.namesATool(Facts.norm(t.asString("")))) || Facts.namesATool(Facts.norm(
                entry.path("title").asString("") + " " + entry.path("text").asString("")));
    }

    private static List<Choice> choices(JsonNode entry, List<JsonNode> entries) {
        List<Choice> out = new ArrayList<>();
        boolean job = "job".equals(entry.path("kind").asString(""));
        for (String t : job ? List.of(Work.FREELANCE, Work.EMPLOYMENT, Work.INTERNSHIP) : List.of(Work.CLIENT, Work.PERSONAL, Work.ACADEMIC)) {
            out.add(new Choice(t, TYPE_LABELS.get(t)));
        }
        entries.stream().filter(e -> "job".equals(e.path("kind").asString(""))).limit(3).forEach(e -> out.add(new Choice("into:" + e.path("id").asString(""),
                OfferCv.cut("Dans : " + String.join(" · ", java.util.stream.Stream.of(e.path("title").asString(""), e.path("org").asString(""))
                        .filter(x -> !x.isBlank()).toList()), 90))));
        if (!job) {
            out.add(new Choice(Work.EMPLOYMENT, "Dans un autre emploi"));
            out.add(new Choice(Work.INTERNSHIP, TYPE_LABELS.get(Work.INTERNSHIP)));
        }
        return out;
    }

    static boolean no(String text) {
        String t = Facts.norm(text).replaceAll("[^a-z' ]", " ").replaceAll("\\s+", " ").strip();
        return t.isEmpty() || NO.matcher(t).matches();
    }

    // ---------------------------------------------------------------- the person's last word

    /** The proposal as the person left it on the page: their own words; a skill nobody proposed is not added. */
    static ObjectNode edited(ObjectNode proposal, String text, List<String> skills, JsonNode entry) {
        ObjectNode adds = proposal.deepCopy();
        if (skills != null && adds.path("skills").isArray()) {
            ArrayNode kept = JSON.createArrayNode();
            adds.path("skills").forEach(s -> {
                if (skills.stream().filter(Objects::nonNull).anyMatch(k -> s.path("name").asString("").equalsIgnoreCase(k.strip()))) {
                    kept.add(s);
                }
            });
            adds.set("skills", kept);
        }
        ObjectNode e = first(adds);
        if (e != null && entry != null && entry.isObject()) {
            for (String f : List.of("title", "org", "place", "dates", "text")) {
                if (entry.path(f).isString() && !("title".equals(f) && entry.path(f).asString("").isBlank())) {
                    e.put(f, entry.path(f).asString("").strip());
                }
            }
            for (String f : List.of("bullets", "tools")) {
                if (entry.path(f).isArray()) {
                    e.set(f, entry.get(f).deepCopy());
                }
            }
            String type = entry.path("type").asString("");
            String kind = Work.TYPES.entrySet().stream().filter(k -> k.getValue().contains(type)).map(Map.Entry::getKey).findFirst().orElse(null);
            if (kind != null && !e.has("into")) {
                e.put("kind", kind).put("type", type).put("typeSure", true);
            }
        } else if (text != null && !text.isBlank()) {
            withText(adds, text.strip());
        }
        return ProfileDoc.cleanProposal(adds);
    }
}
