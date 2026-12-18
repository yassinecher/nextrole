package tn.nextrole.career.growth;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriUtils;
import tn.nextrole.career.CareerApplication.CareerProperties;
import tn.nextrole.career.apply.Facts;
import tn.nextrole.career.clients.AccountClient;
import tn.nextrole.career.clients.AiClient;
import tn.nextrole.career.clients.Together;
import tn.nextrole.career.cv.CvLibrary;
import tn.nextrole.career.profile.ProfileDoc;
import tn.nextrole.career.profile.ProfileService;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.InternalKey;
import tn.nextrole.platform.web.RateLimiter;
import tn.nextrole.platform.web.ServiceClients;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The candidate's GitHub projects (CV-3): only the public repositories of one GitHub account, the one linked
 * to their nextrole account (account tells which, by GitHub's durable id) or else the one of their profile. A
 * repository becomes a project entry of the profile, then of the CV, only once they accept; the review
 * joins the code's checks and the AI's opinion (task {@code github.review}).
 */
@Service
public class GithubService {

    /** {@code declared}: the account is the GitHub link of the profile, not one linked by « Se connecter avec GitHub ». */
    public record Account(boolean linked, String login, String url, String mode, boolean declared) {
    }

    public record RepoSummary(long id, String name, String description, String language, int stars, String pushedAt, String url,
                              boolean archived, String proposalStatus, boolean inCv, boolean reviewed) {
    }

    public record RepoView(GithubRead.Snapshot snapshot, GithubRead.Proposal proposal, String proposalStatus, boolean inCv,
                           JsonNode review, OffsetDateTime readAt, OffsetDateTime reviewedAt) {
    }

    /** The AI's part of a review, checked. */
    public record Opinion(String recruiter, List<String> strengths, List<Fix> fixes, String cvAfter) {
    }

    public record Fix(String priority, String text, String from) {
    }

    public record Link(String skill, int offers) {
    }

    public record Review(List<GithubRead.Check> checks, Opinion ai, String aiNote, List<Fix> fixes, List<Link> gaps,
                         List<String> roadmap) {
    }

    static final Pattern NAME = Pattern.compile("[A-Za-z0-9._-]{1,100}");
    static final Pattern LOGIN = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})");
    /** The link of an account, not of one of its repositories. */
    static final Pattern ACCOUNT_LINK = Pattern.compile("(?i)https?://(?:www\\.)?github\\.com/([a-z0-9][a-z0-9-]{0,38})/?");
    static final int MAX_README = 12000;
    static final int MAX_FILE_CHARS = 90000;

    static final String SYSTEM = """
            Tu relis un projet GitHub public d'un candidat en Tunisie, comme une recruteuse technique. Réponds seulement en JSON :
            {"recruiter": "...", "strengths": ["..."], "fixes": [{"priority": "haute|moyenne|basse", "text": "..."}], "cvAfter": "..."}
            - recruiter : 2 ou 3 phrases : ce qu'une recruteuse comprend en ouvrant le dépôt.
            - strengths : 2 à 4 points forts, seulement ce que montrent le README, les fichiers et les métadonnées.
            - fixes : 2 à 5 corrections concrètes, la plus utile d'abord. Les CONTRÔLES DU CODE sont déjà listés : ajoute autre chose.
            - cvAfter : une ligne pour le CV une fois les corrections faites, sans chiffre ni résultat qui n'est pas dans le dépôt.
            N'invente rien : ni utilisateurs, ni chiffres, ni technologie absente. Français simple et court.
            Jamais de nom de personne, d'e-mail, de téléphone ni de lien.""";

    private static final Logger log = LoggerFactory.getLogger(GithubService.class);
    private static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");

    private final GithubClient github;
    private final GithubRepository repo;
    private final GrowthService growth;
    private final GrowthRepository plans;
    private final ProfileService profiles;
    private final CvLibrary cvs;
    private final AiClient ai;
    private final AccountClient account;
    private final RateLimiter limits;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final RestClient accountHttp;
    private final InternalKey key;

    GithubService(GithubClient github, GithubRepository repo, GrowthService growth, GrowthRepository plans, ProfileService profiles,
                  CvLibrary cvs, AiClient ai, AccountClient account, RateLimiter limits, TransactionTemplate tx, JsonMapper json,
                  CareerProperties properties, InternalKey key) {
        this.github = github;
        this.repo = repo;
        this.growth = growth;
        this.plans = plans;
        this.profiles = profiles;
        this.cvs = cvs;
        this.ai = ai;
        this.account = account;
        this.limits = limits;
        this.tx = tx;
        this.json = json;
        this.accountHttp = ServiceClients.create(properties.accountUrl(), Duration.ofSeconds(5));
        this.key = key;
    }

    // ---------------------------------------------------------------- the linked account and its repositories

    /** GitHub's durable id of the account linked by « Se connecter avec GitHub », or empty. */
    Optional<String> linkedId(UUID userId) {
        try {
            JsonNode answer = accountHttp.post().uri("/internal/users/github")
                    .header(InternalKey.HEADER, key.value())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("userId", userId))
                    .retrieve()
                    .body(JsonNode.class);
            String id = answer == null ? "" : answer.path("id").asString("");
            return id.matches("\\d{1,15}") ? Optional.of(id) : Optional.empty();
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        } catch (RestClientException e) {
            log.warn("account did not say which GitHub account is linked: {}", e.getMessage());
            throw ApiException.unavailable("account_unavailable", "Impossible de vérifier votre compte GitHub pour le moment.");
        }
    }

    Account account(UUID userId) {
        Optional<String> id = linkedId(userId);
        JsonNode user = id.isEmpty() ? null : call(() -> github.json("/user/" + id.get()));
        boolean declared = user == null;
        if (declared) {
            for (JsonNode l : profiles.doc(userId).path("links")) {
                Matcher m = ACCOUNT_LINK.matcher(l.path("url").asString(""));
                if (user == null && m.matches()) {
                    user = person(m.group(1));
                }
            }
        }
        return user == null ? new Account(false, null, null, github.mode(), false)
                : new Account(true, user.path("login").asString(""), user.path("html_url").asString(""), github.mode(), declared);
    }

    /** A person's GitHub account, or null: an organisation's repositories are not one candidate's. */
    private JsonNode person(String login) {
        JsonNode user = call(() -> github.json("/users/" + login));
        return user == null || "Organization".equals(user.path("type").asString("")) ? null : user;
    }

    /** The candidate says which GitHub account is theirs: it becomes the GitHub link of their profile. */
    Account declare(UUID userId, String typed) {
        limits.check("github-account:" + userId, 20, Duration.ofHours(1));
        String login = typed.trim().replaceFirst("(?i)^(?:https?://)?(?:www\\.)?github\\.com/", "").replaceFirst("^@", "")
                .replaceFirst("/.*$", "");
        JsonNode user = LOGIN.matcher(login).matches() ? person(login) : null;
        if (user == null) {
            throw ApiException.badRequest("unknown_github", "Aucun compte GitHub à ce nom. Vérifiez l’orthographe.");
        }
        ObjectNode doc = (ObjectNode) profiles.doc(userId);
        ArrayNode links = json.createArrayNode();
        links.addObject().put("label", "GitHub").put("url", user.path("html_url").asString("")).put("onCv", true);
        for (JsonNode l : doc.path("links")) {
            if (!ACCOUNT_LINK.matcher(l.path("url").asString("")).matches()) {
                links.add(l);
            }
        }
        doc.set("links", links);
        profiles.save(userId, doc);
        return account(userId);
    }

    /** The login of that account: the only owner whose repositories are read. */
    private String login(UUID userId) {
        Account a = account(userId);
        if (!a.linked() || !LOGIN.matcher(a.login()).matches()) {
            throw ApiException.conflict("github_not_linked", "Donnez d’abord votre compte GitHub.");
        }
        return a.login();
    }

    /** The public repositories the linked account owns, the most recently changed first; no fork. */
    List<RepoSummary> repos(UUID userId) {
        String login = login(userId);
        Map<String, GithubRepository.Row> known = new LinkedHashMap<>();
        repo.all(userId).forEach(r -> known.put(r.name().toLowerCase(), r));
        List<RepoSummary> out = new ArrayList<>();
        for (JsonNode r : owned(login)) {
            GithubRepository.Row k = known.get(r.path("name").asString("").toLowerCase());
            out.add(new RepoSummary(r.path("id").asLong(), r.path("name").asString(""), r.path("description").asString(""),
                    r.path("language").asString(""), r.path("stargazers_count").asInt(), r.path("pushed_at").asString(""),
                    r.path("html_url").asString(""), r.path("archived").asBoolean(), k == null ? null : k.proposalStatus(),
                    k != null && k.inCv(), k != null && k.review() != null));
        }
        return out;
    }

    private List<JsonNode> owned(String login) {
        JsonNode list = call(() -> github.json("/users/" + login + "/repos?type=owner&sort=pushed&per_page=100"));
        List<JsonNode> out = new ArrayList<>();
        if (list != null && list.isArray()) {
            for (JsonNode r : list) {
                boolean mine = login.equalsIgnoreCase(r.path("owner").path("login").asString(""));
                boolean visible = !r.path("private").asBoolean(false) && "public".equals(r.path("visibility").asString("public"));
                if (mine && visible && !r.path("fork").asBoolean(false) && NAME.matcher(r.path("name").asString("")).matches()) {
                    out.add(r);
                }
            }
        }
        return out;
    }

    /** One of the candidate's own public repositories, or 404. */
    private JsonNode own(String login, String name) {
        if (!NAME.matcher(name == null ? "" : name).matches()) {
            throw ApiException.notFound();
        }
        return owned(login).stream().filter(r -> r.path("name").asString("").equalsIgnoreCase(name)).findFirst()
                .orElseThrow(ApiException::notFound);
    }

    // ---------------------------------------------------------------- reading one repository

    /** Reads the repository through the API and offers its project entry; nothing enters the profile yet. */
    RepoView read(UUID userId, String name) {
        limits.check("github-read:" + userId, 30, Duration.ofHours(1));
        String login = login(userId);
        JsonNode r = own(login, name);
        GithubRead.Snapshot s = call(() -> snapshot(login, r));
        repo.save(userId, s);
        return view(repo.find(userId, s.name()).orElseThrow());
    }

    GithubRead.Snapshot snapshot(String login, JsonNode r) {
        String name = r.path("name").asString("");
        String path = "/repos/" + login + "/" + name;
        Map<String, Long> languages = new LinkedHashMap<>();
        JsonNode langs = github.json(path + "/languages");
        if (langs != null) {
            langs.properties().forEach(e -> languages.put(e.getKey(), e.getValue().asLong()));
        }
        String branch = r.path("default_branch").asString("main");
        List<String> files = new ArrayList<>();
        boolean truncated = false;
        int chars = 0;
        JsonNode tree = NAME.matcher(branch).matches() ? github.json(path + "/git/trees/" + branch + "?recursive=1") : null;
        if (tree != null) {
            truncated = tree.path("truncated").asBoolean(false);
            for (JsonNode t : tree.path("tree")) {
                String file = t.path("path").asString("");
                boolean kept = "blob".equals(t.path("type").asString("")) && !GithubRead.GENERATED.matcher(file).find();
                if (kept && (chars += file.length() + 3) < MAX_FILE_CHARS) {
                    files.add(file);
                }
            }
        }
        List<String> deps = new ArrayList<>();
        for (String f : GithubRead.dependencyFiles(files)) {
            String text = github.code(login, name, branch, f);
            if (text != null) {
                deps.add(text.length() > 40000 ? text.substring(0, 40000) : text);
            }
        }
        String readme = github.raw(path + "/readme");
        readme = readme == null ? "" : readme.replace("\0", "");
        readme = readme.length() > MAX_README ? readme.substring(0, MAX_README) : readme;
        String last = null;
        String first = null;
        GithubClient.Answer newest = github.get(path + "/commits?per_page=1", GithubClient.JSON_TYPE);
        if (newest.found()) {
            JsonNode page = json.readTree(newest.body());
            last = page.path(0).path("commit").path("committer").path("date").asString(null);
            String lastPage = GithubClient.lastPage(newest.link());
            first = last;
            if (lastPage != null) {
                JsonNode oldest = github.json(lastPage);
                first = oldest == null ? null : oldest.path(0).path("commit").path("committer").path("date").asString(null);
            }
        }
        List<String> topics = new ArrayList<>();
        r.path("topics").forEach(t -> topics.add(t.asString("")));
        return new GithubRead.Snapshot(r.path("id").asLong(), login, name, r.path("html_url").asString(""),
                r.path("description").asString(""), topics, languages, GithubRead.technologies(languages, deps, files),
                r.path("license").path("spdx_id").asString(r.path("license").path("name").asString("")),
                r.path("homepage").asString(""), r.path("created_at").asString(""), r.path("pushed_at").asString(""),
                first, last, r.path("stargazers_count").asInt(), r.path("archived").asBoolean(), branch, truncated, files, readme);
    }

    RepoView get(UUID userId, String name) {
        return view(repo.find(userId, name).orElseThrow(ApiException::notFound));
    }

    List<RepoView> imported(UUID userId) {
        return repo.all(userId).stream().filter(GithubRepository.Row::own).map(this::view).toList();
    }

    /** A repository already read for this person, for the summary of their profile. */
    public record Known(String name, String owner, String url, List<String> technologies, boolean own, Integer contributors, OffsetDateTime readAt) {
    }

    public List<Known> known(UUID userId) {
        return repo.all(userId).stream().map(r -> new Known(r.name(), r.snapshot().owner(), r.snapshot().url(), r.snapshot().technologies().stream().limit(8).toList(),
                r.own(), r.analysis() == null ? null : r.analysis().path("contributors").asInt(1), r.readAt())).toList();
    }

    // ---------------------------------------------------------------- a repository as proof of a project

    /**
     * Reads the public repository at this address as proof of a project the person describes: what its files show is done, what is
     * only announced, how many people made it. Nothing enters the profile.
     */
    public GithubProject.Proof prove(UUID userId, String address) {
        limits.check("github-read:" + userId, 30, Duration.ofHours(1));
        String[] at = GithubProject.address(address);
        if (at == null) {
            throw ApiException.badRequest("bad_repository", "Collez l’adresse d’un dépôt GitHub, par exemple https://github.com/votre-nom/votre-projet.");
        }
        String path = "/repos/" + at[0] + "/" + at[1];
        JsonNode r = call(() -> github.json(path));
        if (r == null || r.path("private").asBoolean(false) || !"public".equals(r.path("visibility").asString("public"))) {
            throw ApiException.badRequest("repository_not_public", "Ce dépôt est privé ou n’existe pas. nextrole ne lit que les dépôts publics : "
                    + "rendez-le public le temps de la lecture, ou décrivez le projet avec vos mots.");
        }
        String owner = r.path("owner").path("login").asString(at[0]);
        String login = null;
        try {
            Account a = account(userId);
            login = a.linked() ? a.login() : null;
        } catch (ApiException e) {
            log.info("Whose GitHub account this is stays unknown: {}", e.code());
        }
        boolean mine = owner.equalsIgnoreCase(login);
        GithubRead.Snapshot s = call(() -> snapshot(owner, r));
        int people = 0;
        long total = 0;
        long own = -1;
        JsonNode contributors = call(() -> github.json("/repos/" + owner + "/" + s.name() + "/contributors?per_page=100"));
        if (contributors != null && contributors.isArray()) {
            for (JsonNode c : contributors) {
                String who = c.path("login").asString("");
                if ("Bot".equals(c.path("type").asString("")) || who.endsWith("[bot]")) {
                    continue;
                }
                people++;
                total += c.path("contributions").asLong(0);
                own = who.equalsIgnoreCase(login) ? c.path("contributions").asLong(0) : own;
            }
        }
        List<String> extras = new ArrayList<>();
        for (String f : GithubProject.extraFiles(s.files())) {
            String text = call(() -> github.raw("/repos/" + owner + "/" + s.name() + "/contents/" + UriUtils.encodePath(f, StandardCharsets.UTF_8)));
            if (text != null) {
                extras.add(f + "\n" + (text.length() > 3000 ? text.substring(0, 3000) : text).replace("\0", ""));
            }
        }
        JsonNode data = null;
        String note = null;
        List<String> redact = new ArrayList<>(account.nameParts(userId));
        redact.add(owner);
        // The deep read: every module, and the code of the files that tell most (its AI first)
        List<String> code = deepen(owner, s);
        String modules = GithubDeep.modules(s.files());
        String user = GithubProject.prompt(s, extras, modules);
        List<Supplier<JsonNode>> calls = new ArrayList<>(List.<Supplier<JsonNode>>of(
                () -> ai.chat("github.project", List.of(new AiClient.Message("system", GithubProject.ABOUT), new AiClient.Message("user", user)), 600, 0.2, true, redact).data(),
                () -> ai.chat("github.project", List.of(new AiClient.Message("system", GithubProject.DONE), new AiClient.Message("user", user)), 900, 0.2, true, redact).data()));
        if (!code.isEmpty()) {
            for (List<String> half : GithubDeep.halves(code)) {
                String read = GithubDeep.codePrompt(s.name(), modules, half);
                calls.add(() -> GithubDeep.marked(ai.chat("github.project", List.of(new AiClient.Message("system", GithubDeep.CODE_PROMPT),
                        new AiClient.Message("user", read)), 900, 0.2, true, redact).data()));
            }
        }
        Together.Answers<JsonNode> answers = Together.ask(calls);
        data = GithubDeep.merge(GithubProject.together(answers.done().stream().filter(d -> !GithubDeep.isCode(d)).toList()),
                answers.done().stream().filter(GithubDeep::isCode).toList());
        List<String> read = new ArrayList<>(extras);
        read.addAll(code);
        if (answers.silent() != null) {
            ApiException e = answers.silent();
            note = "quota_reached".equals(e.code()) ? e.getMessage() : data == null ? "L’IA ne répond pas pour le moment : voici ce que le code du dépôt montre."
                    : "L’IA n’a répondu qu’en partie : le reste vient du dépôt lui-même.";
            log.warn("Repository read without all of the AI's answer: {} {}", e.status(), e.code());
        }
        GithubProject.Proof proof = GithubProject.read(data, s, read, mine, Math.max(1, people), own < 0 || total == 0 ? null : (int) Math.round(own * 100.0 / total),
                r.path("fork").asBoolean(false), GithubRead.checks(s, LocalDate.now(TUNIS)), note);
        repo.proof(userId, s, mine && !proof.fork(), proof);
        return proof;
    }

    /** The code of the files that tell most about the project, each as « path, then its lines »; several at once, none required. */
    private List<String> deepen(String owner, GithubRead.Snapshot s) {
        List<String> files = GithubDeep.keyFiles(s.files(), GithubDeep.KEY_FILES);
        List<String> out = new ArrayList<>();
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<String>> running = files.stream().map(f -> threads.submit(() -> {
                String text = github.code(owner, s.name(), s.defaultBranch(), f);
                String lines = text == null ? "" : GithubDeep.excerpt(f, text);
                return lines.isBlank() ? null : f + "\n" + lines;
            })).toList();
            for (Future<String> f : running) {
                try {
                    String x = f.get();
                    if (x != null) {
                        out.add(x);
                    }
                } catch (java.util.concurrent.ExecutionException e) {
                    log.info("One file of code not read: {}", e.getCause().getMessage());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- the code of one's own repository, into one's experience

    /** What the code of one of the candidate's repositories shows, and the entries of their profile it may be the work of. */
    public record Deep(GithubProject.Proof proof, List<GithubDeep.Home> homes) {
    }

    /** What went into the profile, and into the main CV when it has that entry. */
    public record Attached(String entryId, String title, int added, boolean inCv) {
    }

    /** Reads the code of one of the candidate's own public repositories in depth; nothing enters the profile. */
    Deep deep(UUID userId, String name) {
        String login = login(userId);
        JsonNode r = own(login, name);
        GithubProject.Proof proof = prove(userId, "https://github.com/" + login + "/" + r.path("name").asString(name));
        return new Deep(proof, GithubDeep.homes(proof.name(), proof.title(), profiles.doc(userId).path("entries")));
    }

    /** Entries of the profile a repository read in depth may belong to, the likeliest marked (none read: none). */
    Deep lastRead(UUID userId, String name) {
        GithubRepository.Row row = repo.find(userId, name).orElseThrow(ApiException::notFound);
        if (row.analysis() == null) {
            throw ApiException.notFound();
        }
        GithubProject.Proof proof = json.treeToValue(row.analysis(), GithubProject.Proof.class);
        return new Deep(proof, GithubDeep.homes(proof.name(), proof.title(), profiles.doc(userId).path("entries")));
    }

    /**
     * The lines the person ticked go into one of their experiences or projects, with the address of the repository; the same lines
     * go into that item of the main CV. Only lines the code proved are taken; in a team, the tools are left to the person.
     */
    Attached attach(UUID userId, String name, String entryId, List<String> lines) {
        GithubRepository.Row row = repo.find(userId, name).orElseThrow(ApiException::notFound);
        JsonNode a = row.analysis();
        if (a == null || !row.own()) {
            throw ApiException.conflict("not_read", "Lisez d’abord le code de ce dépôt.");
        }
        List<String> offered = new ArrayList<>();
        a.path("bullets").forEach(b -> offered.add(b.path("text").asString("")));
        a.path("features").forEach(b -> offered.add(b.path("text").asString("")));
        List<String> chosen = (lines == null ? List.<String>of() : lines).stream().map(l -> l == null ? "" : l.strip())
                .filter(l -> !l.isEmpty() && offered.contains(l)).distinct().limit(8).toList();
        if (chosen.isEmpty()) {
            throw ApiException.badRequest("no_line", "Cochez au moins une ligne à ajouter.");
        }
        String url = a.path("url").asString(row.snapshot().url());
        boolean alone = a.path("contributors").asInt(1) <= 1 && !a.path("fork").asBoolean(false);
        List<String> tools = alone ? a.path("technologies").valueStream().map(t -> t.asString("")).filter(t -> !t.isBlank()).toList() : List.of();
        return addLines(userId, entryId, chosen, url, tools, "Code GitHub : " + GithubRead.cut(row.name(), 80));
    }

    /** The lines go into the entry (and its address, when there is one), then into the same item of the main CV. */
    private Attached addLines(UUID userId, String entryId, List<String> chosen, String url, List<String> tools, String note) {
        return tx.execute(st -> {
            ObjectNode doc = (ObjectNode) profiles.doc(userId).deepCopy();
            ObjectNode entry = null;
            for (JsonNode e : doc.path("entries")) {
                if (entryId != null && entryId.equals(e.path("id").asString("")) && Set.of("job", "project").contains(e.path("kind").asString(""))) {
                    entry = (ObjectNode) e;
                }
            }
            if (entry == null) {
                throw ApiException.notFound();
            }
            if (url != null) {
                entry.put("repo", url);
            }
            List<String> bullets = new ArrayList<>(entry.path("bullets").valueStream().map(b -> b.asString("")).filter(b -> !b.isBlank()).toList());
            int before = bullets.size();
            for (String c : chosen) {
                if (bullets.size() < 8 && bullets.stream().noneMatch(b -> Facts.norm(b).equals(Facts.norm(c)))) {
                    bullets.add(c);
                }
            }
            int added = bullets.size() - before;
            ArrayNode b = entry.putArray("bullets");
            bullets.forEach(b::add);
            Set<String> named = new LinkedHashSet<>(entry.path("tools").valueStream().map(t -> t.asString("")).filter(t -> !t.isBlank()).toList());
            for (String t : tools) {
                if (named.size() < 12 && named.stream().noneMatch(n -> Facts.norm(n).equals(Facts.norm(t)))) {
                    named.add(t);
                }
            }
            ArrayNode t = entry.putArray("tools");
            named.forEach(t::add);
            profiles.save(userId, doc);
            boolean inCv = cvs.primary(userId).map(cv -> {
                ObjectNode tree = (ObjectNode) cv.tree().deepCopy();
                boolean found = intoItem(tree, entryId, chosen, tools);
                return found && cvs.replace(userId, cv.id(), tree, note);
            }).orElse(false);
            return new Attached(entryId, entry.path("title").asString(""), added, inCv);
        });
    }

    // ---------------------------------------------------------------- the report of a project, into one's experience

    private record Stored(UUID userId, String entryId, ProjectDocument.Read read, java.time.Instant at) {
    }

    /** The reports read in the last hour, until the person keeps lines of them: nothing of the file itself is kept. */
    private final Map<String, Stored> documents = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Reads the report of a project (PDF or Word) for one experience of the profile: the lines it proves, each with its sentence.
     * Nothing enters the profile; the file is not kept.
     */
    public ProjectDocument.Read readDocument(UUID userId, String entryId, org.springframework.web.multipart.MultipartFile file) {
        limits.check("document-read:" + userId, 20, Duration.ofHours(1));
        boolean known = false;
        for (JsonNode e : profiles.doc(userId).path("entries")) {
            known |= entryId != null && entryId.equals(e.path("id").asString("")) && Set.of("job", "project").contains(e.path("kind").asString(""));
        }
        if (!known) {
            throw ApiException.notFound();
        }
        String text = tn.nextrole.career.profile.CvImport.textOf(file);
        String own = ProjectDocument.own(text);
        List<String> redact = new ArrayList<>(account.nameParts(userId));
        redact.addAll(tn.nextrole.career.profile.CvImport.nameOnTop(text));
        String user = ProjectDocument.prompt(own);
        Together.Answers<JsonNode> answers = Together.ask(List.<Supplier<JsonNode>>of(
                () -> ai.chat("profile.document", List.of(new AiClient.Message("system", ProjectDocument.LINES), new AiClient.Message("user", user)),
                        1200, 0.2, true, redact).data(),
                () -> GithubDeep.marked(ai.chat("profile.document", List.of(new AiClient.Message("system", ProjectDocument.FEATURES),
                        new AiClient.Message("user", user)), 1200, 0.2, true, redact).data())));
        if (answers.done().isEmpty()) {
            throw answers.silent() != null ? answers.silent() : ApiException.unavailable("ai_unavailable", "L’IA ne répond pas pour le moment. Réessayez.");
        }
        JsonNode lines = answers.done().stream().filter(d -> !GithubDeep.isCode(d)).findFirst().orElse(null);
        JsonNode more = answers.done().stream().filter(GithubDeep::isCode).findFirst().orElse(null);
        String title = lines == null ? "" : GithubRead.scrub(GithubProject.clause(lines.path("title").asString(""), 90));
        ProjectDocument.Read read = new ProjectDocument.Read(UUID.randomUUID().toString(), title,
                ProjectDocument.checked(lines == null ? null : lines.path("bullets"), own, 240, 8),
                ProjectDocument.checked(more == null ? null : more.path("features"), own, 200, 10),
                answers.silent() == null ? null : "L’IA n’a répondu qu’en partie : relisez le rapport pour avoir le reste.");
        java.time.Instant now = java.time.Instant.now();
        documents.values().removeIf(d -> d.at().isBefore(now.minus(Duration.ofHours(1))));
        if (documents.size() < 500) {
            documents.put(read.id(), new Stored(userId, entryId, read, now));
        }
        return read;
    }

    /** The lines of a report the person ticked go into the experience it was read for, and into its item of the main CV. */
    public Attached attachDocument(UUID userId, String entryId, String readId, List<String> lines) {
        Stored s = readId == null ? null : documents.get(readId);
        if (s == null || !s.userId().equals(userId) || !s.entryId().equals(entryId)) {
            throw ApiException.conflict("document_gone", "Relisez le rapport : sa lecture date de plus d’une heure.");
        }
        List<String> offered = new ArrayList<>();
        s.read().bullets().forEach(l -> offered.add(l.text()));
        s.read().features().forEach(l -> offered.add(l.text()));
        List<String> chosen = (lines == null ? List.<String>of() : lines).stream().map(l -> l == null ? "" : l.strip())
                .filter(l -> !l.isEmpty() && offered.contains(l)).distinct().limit(8).toList();
        if (chosen.isEmpty()) {
            throw ApiException.badRequest("no_line", "Cochez au moins une ligne à ajouter.");
        }
        // The tools the ticked lines name, as the market writes them
        List<String> tools = Facts.termsIn(String.join("\n", chosen), Facts.vocabulary(List.of()));
        return addLines(userId, entryId, chosen, null, tools, "Rapport de projet : " + GithubRead.cut(s.read().title(), 60));
    }

    /** The lines go into the item of the CV made from that entry: six lines at most, none twice. */
    static boolean intoItem(ObjectNode tree, String entryId, List<String> lines, List<String> tools) {
        for (JsonNode section : tree.path("sections")) {
            for (JsonNode i : section.path("items")) {
                if (!entryId.equals(i.path("id").asString("")) || !(i instanceof ObjectNode item)) {
                    continue;
                }
                ArrayNode bullets = item.withArray("bullets");
                for (String l : lines) {
                    boolean there = false;
                    for (JsonNode x : bullets) {
                        there |= Facts.norm(x.path("text").path("fr").asString(x.path("text").asString(""))).equals(Facts.norm(l));
                    }
                    if (!there && bullets.size() < 6) {
                        bullets.addObject().put("id", java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 10)).putObject("text").put("fr", l);
                    }
                }
                if (item.has("terms")) {
                    ArrayNode terms = item.withArray("terms");
                    for (String t : tools) {
                        boolean there = false;
                        for (JsonNode x : terms) {
                            there |= Facts.norm(x.asString("")).equals(Facts.norm(t));
                        }
                        if (!there && terms.size() < 12) {
                            terms.add(t);
                        }
                    }
                }
                return true;
            }
        }
        return false;
    }

    private RepoView view(GithubRepository.Row row) {
        GithubRead.Snapshot s = row.snapshot();
        GithubRead.Snapshot light = new GithubRead.Snapshot(s.id(), s.owner(), s.name(), s.url(), s.description(), s.topics(),
                s.languages(), s.technologies(), s.license(), s.homepage(), s.createdAt(), s.pushedAt(), s.firstCommit(),
                s.lastCommit(), s.stars(), s.archived(), s.defaultBranch(), s.treeTruncated(), List.of(), "");
        return new RepoView(light, GithubRead.proposal(s), row.proposalStatus(), row.inCv(), row.review(), row.readAt(),
                row.reviewedAt());
    }

    // ---------------------------------------------------------------- into the profile, then the CV

    /** {@code accept}: the (edited) project entry enters the profile; else nothing changes. */
    RepoView answer(UUID userId, String name, boolean accept, GithubRead.Proposal edited) {
        GithubRepository.Row row = repo.find(userId, name).orElseThrow(ApiException::notFound);
        if (!"offered".equals(row.proposalStatus())) {
            throw ApiException.conflict("already_answered", "Vous avez déjà répondu pour ce projet.");
        }
        if (!accept) {
            repo.proposal(userId, row.repoId(), "declined", null);
            return get(userId, name);
        }
        ObjectNode entry = entry(GithubRead.proposal(row.snapshot()), edited, json);
        ObjectNode proposal = ProfileDoc.cleanProposal(entry);
        if (proposal == null) {
            throw ApiException.badRequest("empty_project", "Donnez au moins un nom au projet.");
        }
        proposal.set("links", entry.get("links"));
        String url = row.snapshot().url();
        tx.executeWithoutResult(s -> {
            boolean knownLink = false;
            for (JsonNode l : profiles.doc(userId).path("links")) {
                knownLink |= l.path("url").asString("").equalsIgnoreCase(url);
            }
            profiles.add(userId, proposal, "github");
            if (!knownLink) {
                // The link stays in the profile, beside the project; it goes in the project's line of the CV, not its header.
                ObjectNode doc = (ObjectNode) profiles.doc(userId);
                for (JsonNode l : doc.path("links")) {
                    if (l.path("url").asString("").equalsIgnoreCase(url)) {
                        ((ObjectNode) l).put("onCv", false);
                    }
                }
                profiles.save(userId, doc);
            }
            repo.proposal(userId, row.repoId(), "added", proposal.path("entries").path(0).path("title").asString(""));
        });
        return get(userId, name);
    }

    /**
     * The proposal as the profile takes it: the candidate may change the title, text and dates and keep
     * fewer technologies; a technology the repository does not show is not added. The link to the
     * repository goes with it.
     */
    static ObjectNode entry(GithubRead.Proposal base, GithubRead.Proposal edited, JsonMapper json) {
        String title = edited != null && edited.title() != null && !edited.title().isBlank() ? edited.title().strip() : base.title();
        String text = edited != null && edited.text() != null ? edited.text().strip() : base.text();
        String dates = edited != null && edited.dates() != null ? edited.dates().strip() : base.dates();
        List<String> tools = new ArrayList<>();
        for (String t : edited != null && edited.tools() != null ? edited.tools() : base.tools()) {
            base.tools().stream().filter(b -> b.equalsIgnoreCase(t == null ? "" : t.strip())).findFirst()
                    .filter(b -> !tools.contains(b)).ifPresent(tools::add);
        }
        ObjectNode out = json.createObjectNode();
        ObjectNode e = out.putArray("entries").addObject();
        e.put("kind", "project");
        e.put("title", title);
        e.put("org", "GitHub");
        e.put("dates", dates);
        e.put("text", text);
        ArrayNode t = e.putArray("tools");
        tools.forEach(t::add);
        ArrayNode skills = out.putArray("skills");
        tools.forEach(k -> skills.addObject().put("name", k).put("evidence", "Projet GitHub : " + title));
        out.putArray("links").addObject().put("label", title).put("url", base.url());
        return out;
    }

    /** Once in the profile, the project is added to the primary CV (a new version: nothing is overwritten). */
    RepoView addToCv(UUID userId, String name) {
        GithubRepository.Row row = repo.find(userId, name).orElseThrow(ApiException::notFound);
        if (!"added".equals(row.proposalStatus())) {
            throw ApiException.conflict("not_in_profile", "Ajoutez d’abord ce projet à votre profil.");
        }
        if (row.inCv()) {
            return get(userId, name);
        }
        CvLibrary.Cv cv = cvs.primary(userId).orElseThrow(() ->
                ApiException.conflict("no_cv", "Créez d’abord votre CV : le projet y sera ajouté ensuite."));
        JsonNode profile = profiles.doc(userId);
        JsonNode added = null;
        for (JsonNode e : profile.path("entries")) {
            if ("project".equals(e.path("kind").asString("")) && "github".equals(e.path("source").asString(""))
                    && e.path("title").asString("").equalsIgnoreCase(row.entryTitle())) {
                added = e;
            }
        }
        if (added == null) {
            throw ApiException.conflict("not_in_profile", "Ce projet n’est plus dans votre profil.");
        }
        ObjectNode only = json.createObjectNode();
        only.putArray("entries").add(((ObjectNode) added.deepCopy()).put("repo", row.snapshot().url()));
        ObjectNode tree = (ObjectNode) cv.tree().deepCopy();
        CvLibrary.add(tree, only, "fr");
        if (!cvs.replace(userId, cv.id(), tree, "Projet GitHub : " + GithubRead.cut(row.name(), 80))) {
            throw ApiException.notFound();
        }
        repo.inCv(userId, row.repoId());
        return get(userId, name);
    }

    // ---------------------------------------------------------------- the review

    /** The code's checks, the AI's opinion (checked), the links with the gaps and the roadmap. */
    Review review(UUID userId, String name) {
        limits.check("github-review:" + userId, 12, Duration.ofHours(1));
        GithubRepository.Row row = repo.find(userId, name).orElse(null);
        if (row == null || row.readAt().isBefore(OffsetDateTime.now().minusHours(12))) {
            read(userId, name);
            row = repo.find(userId, name).orElseThrow();
        }
        GithubRead.Snapshot s = row.snapshot();
        List<GithubRead.Check> checks = GithubRead.checks(s, LocalDate.now(TUNIS));
        List<Link> gaps = gapLinks(userId, s);
        List<String> roadmap = roadmapLinks(userId, s);
        Opinion opinion = null;
        String note = null;
        try {
            List<String> redact = new ArrayList<>(account.nameParts(userId));
            redact.add(s.owner());
            AiClient.Result result = ai.chat("github.review", List.of(new AiClient.Message("system", SYSTEM),
                    new AiClient.Message("user", prompt(s, checks, gaps))), 1200, 0.2, true, redact);
            opinion = opinion(result.data(), source(s, checks));
            if (opinion.recruiter().isBlank() && opinion.strengths().isEmpty() && opinion.fixes().isEmpty()) {
                opinion = null;
                note = "L’IA n’a pas donné d’avis utilisable : voici les contrôles du code.";
            }
        } catch (ApiException e) {
            if (e.status().is4xxClientError() && e.status().value() != 429) {
                throw e;
            }
            note = "L’IA ne répond pas pour le moment : voici les contrôles du code.";
        }
        List<Fix> fixes = new ArrayList<>();
        for (String p : List.of("high", "medium", "low")) {
            checks.stream().filter(c -> !c.ok() && c.priority().equals(p)).forEach(c -> fixes.add(new Fix(p, c.detail(), "code")));
            if (opinion != null) {
                opinion.fixes().stream().filter(f -> f.priority().equals(p)).forEach(fixes::add);
            }
        }
        Review review = new Review(checks, opinion, note, fixes, gaps, roadmap);
        repo.review(userId, row.repoId(), review);
        return review;
    }

    private List<Link> gapLinks(UUID userId, GithubRead.Snapshot s) {
        try {
            Market.Gaps gaps = growth.gaps(userId, null);
            List<Link> out = new ArrayList<>();
            for (Market.Gap g : gaps.gaps()) {
                if (s.technologies().stream().anyMatch(t -> Facts.norm(t).equals(Facts.norm(g.skill())))) {
                    out.add(new Link(g.skill(), g.offers()));
                }
            }
            return out;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private List<String> roadmapLinks(UUID userId, GithubRead.Snapshot s) {
        Set<String> tech = new LinkedHashSet<>();
        s.technologies().forEach(t -> tech.add(Facts.norm(t)));
        List<String> out = new ArrayList<>();
        for (GrowthRepository.ItemRow i : plans.items(userId)) {
            boolean overlaps = false;
            for (JsonNode a : i.detail().path("answers")) {
                overlaps |= tech.contains(Facts.norm(a.asString("")));
            }
            if (overlaps && !"done".equals(i.status())) {
                out.add(i.title());
            }
        }
        return out;
    }

    static String prompt(GithubRead.Snapshot s, List<GithubRead.Check> checks, List<Link> gaps) {
        StringBuilder b = new StringBuilder();
        b.append("PROJET : ").append(s.name()).append("\n");
        if (!s.description().isBlank()) {
            b.append("Description : ").append(GithubRead.scrub(s.description())).append("\n");
        }
        if (!s.topics().isEmpty()) {
            b.append("Topics : ").append(String.join(", ", s.topics())).append("\n");
        }
        b.append("Technologies : ").append(String.join(", ", s.technologies())).append("\n");
        b.append("Premier commit : ").append(nz(s.firstCommit())).append(" · Dernier commit : ").append(nz(s.lastCommit())).append("\n");
        b.append("Étoiles : ").append(s.stars()).append(s.archived() ? " · archivé" : "").append("\n\n");
        b.append("CONTRÔLES DU CODE :\n");
        checks.forEach(c -> b.append("- ").append(c.ok() ? "[ok] " : "[à corriger] ").append(c.label()).append("\n"));
        if (!gaps.isEmpty()) {
            b.append("\nCompétences demandées par le marché que ce projet montre : ")
                    .append(String.join(", ", gaps.stream().map(Link::skill).toList())).append("\n");
        }
        b.append("\nFICHIERS :\n").append(String.join("\n", GithubDeep.sample(GithubRead.safeFiles(s.files()), 250))).append("\n");
        String readme = GithubRead.scrub(s.readme());
        b.append("\nREADME :\n").append(readme.isBlank() ? "(aucun)" : readme.length() > 6000 ? readme.substring(0, 6000) : readme);
        return b.toString();
    }

    /** What the AI may repeat: the repository's own words and the checks. */
    static String source(GithubRead.Snapshot s, List<GithubRead.Check> checks) {
        return String.join("\n", s.name(), nz(s.description()), String.join(" ", s.topics()), String.join(" ", s.technologies()),
                String.join(" ", s.languages().keySet()), String.join(" ", s.files()), nz(s.readme()),
                String.join(" ", checks.stream().map(GithubRead.Check::label).toList()), "README GitHub CI Docker Dockerfile",
                String.valueOf(s.stars()));
    }

    /** The AI's JSON, kept to its fields; a sentence with a number or a technology the repository does not show is left out. */
    static Opinion opinion(JsonNode data, String source) {
        String recruiter = clean(data == null ? "" : data.path("recruiter").asString(""), 600, source);
        List<String> strengths = new ArrayList<>();
        if (data != null) {
            for (JsonNode s : data.path("strengths")) {
                String v = clean(s.asString(""), 220, source);
                if (!v.isEmpty() && strengths.size() < 4) {
                    strengths.add(v);
                }
            }
        }
        List<Fix> fixes = new ArrayList<>();
        if (data != null) {
            for (JsonNode f : data.path("fixes")) {
                String text = clean(f.path("text").asString(""), 240, source);
                String p = Advice.PRIORITIES.getOrDefault(f.path("priority").asString("").strip().toLowerCase(), "medium");
                if (!text.isEmpty() && fixes.size() < 5) {
                    fixes.add(new Fix(p, text, "ai"));
                }
            }
        }
        String cvAfter = clean(data == null ? "" : data.path("cvAfter").asString(""), 300, source);
        return new Opinion(recruiter, strengths, fixes, cvAfter);
    }

    private static String clean(String text, int max, String source) {
        String v = GithubRead.cut(GithubRead.scrub(text), max);
        return v.isEmpty() || !GithubRead.invented(v, source).isEmpty() ? "" : v;
    }

    private interface Call<T> {
        T run();
    }

    /** GitHub asking to wait becomes a clear message, with the time it gave. */
    private static <T> T call(Call<T> c) {
        try {
            return c.run();
        } catch (GithubClient.Busy e) {
            throw ApiException.unavailable("github_busy", "GitHub limite le nombre de lectures. Réessayez après "
                    + e.until.atZone(TUNIS).format(DateTimeFormatter.ofPattern("HH:mm")) + ".");
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
