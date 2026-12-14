package tn.nextrole.career.growth;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tn.nextrole.career.apply.Facts;
import tn.nextrole.career.clients.AccountClient;
import tn.nextrole.career.clients.AiClient;
import tn.nextrole.career.context.CandidateContext;
import tn.nextrole.career.cv.CvTree;
import tn.nextrole.career.profile.ProfileDoc;
import tn.nextrole.career.profile.ProfileService;
import tn.nextrole.career.search.MarketOffers;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * « Progresser » (lot CV-3): what the market asks for the candidate's role (offers indexed by nextrole),
 * what their CV and profile do not show yet, the AI's advice (catalogue certifications and practical
 * projects) and the roadmap they follow. What is done enters the profile only once they accept it.
 */
@Service
public class GrowthService {

    public record Target(String cvId, String label, String role) {
    }

    /** The role read, the CV it comes from (null: the profile) and what the CV and profile say. */
    record Choice(String role, UUID cvId, String background) {
    }

    public record Proposal(String kind, String title, String org, String text, List<String> skills) {
    }

    public record ItemView(UUID id, String kind, String ref, String title, String priority, int weeks, String status,
                           String profileStatus, OffsetDateTime doneAt, JsonNode detail, List<Catalog.Entry> resources,
                           Proposal proposal) {
    }

    public record PhaseView(int n, String title, List<ItemView> items) {
    }

    public record Counts(int todo, int doing, int done) {
    }

    public record PlanView(String role, String cvId, OffsetDateTime createdAt, JsonNode market, List<PhaseView> phases,
                           Counts counts) {
    }

    /** Status codes and their French words. */
    static final Map<String, String> STATUSES = Map.of("todo", "à faire", "doing", "en cours", "done", "fait");

    /** The phase of the items kept from an earlier plan. */
    static final String KEPT = "Déjà commencé";

    static final String SYSTEM = """
            Tu aides un candidat en Tunisie à progresser vers un poste. Réponds seulement en JSON :
            {"certifications": [{"id": "...", "why": "...", "answers": ["..."], "practice": "...", "cvAfter": "...",
              "priority": "haute|moyenne|basse", "weeks": 4}],
             "projects": [{"title": "...", "why": "...", "answers": ["..."], "build": "...", "cvAfter": "...",
              "resources": ["..."], "priority": "haute|moyenne|basse", "weeks": 3}],
             "phases": [{"title": "...", "items": ["cert:<id>", "project:1"]}]}
            Règles :
            - certifications : 2 à 4, choisies SEULEMENT dans le CATALOGUE donné, par leur id exact. Les gratuites ou les moins
              chères d'abord quand elles répondent au même manque. Une « Attestation de suivi » n'est pas une certification.
            - projects : 2 ou 3 projets pratiques, réalistes pour une personne seule en quelques semaines.
            - answers : seulement des compétences de la liste MANQUES, écrites comme dans la liste.
            - why : 1 ou 2 phrases : pourquoi c'est utile pour ce poste, avec les chiffres du marché donnés.
            - practice (certification) : quoi pratiquer pour la préparer. build (projet) : quoi construire, concrètement.
            - cvAfter : ce que le candidat pourra écrire dans son CV UNE FOIS le travail fini, au futur ou au conditionnel.
            - Rien n'est fait aujourd'hui : n'écris jamais que le candidat a déjà obtenu, réussi ou construit quelque chose.
            - phases : 2 ou 3 étapes courtes (« Bases », « Projet », « Certification »…), chaque élément une seule fois ;
              project:1 est le premier projet de la liste.
            - Français simple et court. Jamais de nom de personne, d'e-mail, de téléphone ni de lien.""";

    private final MarketOffers offers;
    private final Catalog catalog;
    private final GrowthRepository repo;
    private final ProfileService profiles;
    private final AiClient ai;
    private final AccountClient account;
    private final RateLimiter limits;
    private final TransactionTemplate tx;
    private final JsonMapper json;

    GrowthService(MarketOffers offers, Catalog catalog, GrowthRepository repo, ProfileService profiles, AiClient ai,
                  AccountClient account, RateLimiter limits, TransactionTemplate tx, JsonMapper json) {
        this.offers = offers;
        this.catalog = catalog;
        this.repo = repo;
        this.profiles = profiles;
        this.ai = ai;
        this.account = account;
        this.limits = limits;
        this.tx = tx;
        this.json = json;
    }

    // ---------------------------------------------------------------- the role, the market, the gaps

    /** The roles the candidate can look at: the profile's, then each CV's. */
    List<Target> targets(UUID userId) {
        List<Target> out = new ArrayList<>();
        String target = profiles.doc(userId).path("target").asString("").strip();
        out.add(new Target(null, "Mon profil", target));
        for (GrowthRepository.CvChoice cv : repo.cvs(userId)) {
            String role = roleOf(cv);
            if (!role.isBlank()) {
                out.add(new Target(cv.id().toString(), cv.name(), role));
            }
        }
        return out;
    }

    private static String roleOf(GrowthRepository.CvChoice cv) {
        String role = cv.targetRole() == null ? "" : cv.targetRole().strip();
        return role.isBlank() ? CvTree.pick(cv.tree().path("header").get("title"), "fr").strip() : role;
    }

    /** The role and the background read: a chosen CV, else the profile (with the primary CV). */
    Choice choice(UUID userId, UUID cvId) {
        JsonNode profile = profiles.doc(userId);
        List<GrowthRepository.CvChoice> cvs = repo.cvs(userId);
        GrowthRepository.CvChoice cv;
        String role;
        if (cvId != null) {
            cv = cvs.stream().filter(c -> c.id().equals(cvId)).findFirst().orElseThrow(ApiException::notFound);
            role = roleOf(cv);
            if (role.isBlank()) {
                role = profile.path("target").asString("").strip();
            }
        } else {
            cv = cvs.stream().filter(GrowthRepository.CvChoice::primary).findFirst().orElse(null);
            role = profile.path("target").asString("").strip();
            if (role.isBlank() && cv != null) {
                role = roleOf(cv);
            }
        }
        String background = CandidateContext.build(profile, cv == null ? null : cv.tree(), List.of(), "fr")
                .background();
        return new Choice(role, cvId, background);
    }

    Market.Needs needs(UUID userId, UUID cvId) {
        Choice c = choice(userId, cvId);
        List<String> roles = c.role().isBlank() ? List.of() : List.of(c.role());
        return Market.needs(roles, offers.matching(roles, Market.DAYS));
    }

    Market.Gaps gaps(UUID userId, UUID cvId) {
        Choice c = choice(userId, cvId);
        return gaps(c);
    }

    private Market.Gaps gaps(Choice c) {
        List<String> roles = c.role().isBlank() ? List.of() : List.of(c.role());
        return Market.gaps(Market.needs(roles, offers.matching(roles, Market.DAYS)), c.background(), catalog);
    }

    // ---------------------------------------------------------------- the AI's advice and the roadmap

    /** Asks the AI for advice on the gaps, checks it and makes it the candidate's roadmap. */
    PlanView build(UUID userId, UUID cvId) {
        Choice c = choice(userId, cvId);
        if (c.role().isBlank()) {
            throw ApiException.badRequest("no_role", "Indiquez d’abord le poste visé dans votre profil ou dans un CV.");
        }
        Market.Gaps gaps = gaps(c);
        if (gaps.needs().offers() == 0) {
            throw ApiException.conflict("no_offers", "Aucune offre de ce poste dans nextrole ces " + Market.DAYS
                    + " derniers jours : impossible de comparer avec le marché.");
        }
        if (gaps.gaps().isEmpty()) {
            throw ApiException.conflict("no_gaps", "Votre CV montre déjà toutes les compétences demandées par ces offres.");
        }
        limits.check("growth-plan:" + userId, 8, Duration.ofHours(1));
        List<Market.Gap> top = gaps.gaps().stream().limit(10).toList();
        Map<String, Catalog.Entry> shown = shown(top);
        AiClient.Result result = ai.chat("career.growth", List.of(new AiClient.Message("system", SYSTEM),
                        new AiClient.Message("user", prompt(c.role(), gaps, top, shown.values()))), 1800, 0.3, true,
                account.nameParts(userId));
        Advice.Plan plan = Advice.check(result.data(), shown, top);
        if (plan.empty()) {
            throw ApiException.unavailable("ai_empty", "L’IA n’a pas fait de proposition utilisable. Réessayez plus tard.");
        }
        Map<String, Object> market = new LinkedHashMap<>();
        market.put("offers", gaps.needs().offers());
        market.put("days", gaps.needs().days());
        market.put("enough", gaps.needs().enough());
        market.put("note", gaps.needs().note());
        market.put("gaps", top.stream().map(g -> Map.of("skill", g.skill(), "offers", g.offers())).toList());
        tx.executeWithoutResult(s -> save(userId, c, market, plan));
        return plan(userId);
    }

    private void save(UUID userId, Choice c, Map<String, Object> market, Advice.Plan plan) {
        repo.savePlan(userId, c.role(), c.cvId(), market, plan);
        repo.deleteTodo(userId);
        List<GrowthRepository.ItemRow> kept = repo.items(userId);
        Set<String> keys = new LinkedHashSet<>();
        int position = 0;
        for (GrowthRepository.ItemRow k : kept) {
            keys.add(key(k.kind(), k.ref(), k.title()));
        }
        int phase = kept.isEmpty() ? 1 : 2;
        if (!kept.isEmpty()) {
            // What was started or done stays, in a phase of its own
            repo.moveKept(userId, KEPT);
        }
        for (Advice.Phase p : plan.phases()) {
            position = 0;
            boolean any = false;
            for (Advice.Rec r : p.items()) {
                if (keys.add(key(r.kind(), r.ref(), r.title()))) {
                    repo.insertItem(userId, phase, p.title(), position++, r);
                    any = true;
                }
            }
            if (any) {
                phase = Math.min(phase + 1, 4);
            }
        }
    }

    private static String key(String kind, String ref, String title) {
        return kind + "|" + (ref != null ? ref : Facts.norm(title));
    }

    /** The catalogue entries the AI may pick from: those that teach the top gaps, the cheaper first. */
    Map<String, Catalog.Entry> shown(List<Market.Gap> gaps) {
        Map<String, Catalog.Entry> out = new LinkedHashMap<>();
        for (Market.Gap g : gaps) {
            for (Catalog.Entry e : catalog.forSkill(g.skill())) {
                if (out.size() < 20) {
                    out.putIfAbsent(e.id(), e);
                }
            }
        }
        return out;
    }

    static String prompt(String role, Market.Gaps gaps, List<Market.Gap> top, java.util.Collection<Catalog.Entry> shown) {
        StringBuilder b = new StringBuilder();
        int total = gaps.needs().offers();
        b.append("POSTE VISÉ : ").append(role).append("\n");
        b.append("MARCHÉ : ").append(total).append(" offres de ce poste indexées par nextrole ces ").append(Market.DAYS)
                .append(" derniers jours").append(gaps.needs().enough() ? "" : " (peu d'offres : rester prudent)").append(".\n\n");
        b.append("MANQUES (compétence : offres qui la demandent) :\n");
        top.forEach(g -> b.append("- ").append(g.skill()).append(" : ").append(g.offers()).append(" offres sur ").append(total).append("\n"));
        if (!gaps.proven().isEmpty()) {
            b.append("\nDÉJÀ MONTRÉ DANS LE CV OU LE PROFIL : ")
                    .append(String.join(", ", gaps.proven().stream().map(Market.SkillCount::skill).limit(20).toList())).append("\n");
        }
        b.append("\nCATALOGUE (id | nom | type | compétences | niveau | prix) :\n");
        if (shown.isEmpty()) {
            b.append("(aucune entrée ne répond à ces manques : ne propose aucune certification)\n");
        }
        for (Catalog.Entry e : shown) {
            b.append("- ").append(e.id()).append(" | ").append(e.name()).append(" | ").append(e.kindLabel()).append(" | ")
                    .append(String.join(", ", e.skills())).append(" | ").append(e.level()).append(" | ").append(e.price()).append("\n");
        }
        return b.toString();
    }

    PlanView plan(UUID userId) {
        GrowthRepository.PlanRow plan = repo.plan(userId).orElse(null);
        if (plan == null) {
            return null;
        }
        Map<Integer, PhaseView> phases = new LinkedHashMap<>();
        int todo = 0;
        int doing = 0;
        int done = 0;
        for (GrowthRepository.ItemRow i : repo.items(userId)) {
            PhaseView p = phases.computeIfAbsent(i.phase(), n -> new PhaseView(n, i.phaseTitle(), new ArrayList<>()));
            p.items().add(view(i));
            switch (i.status()) {
                case "done" -> done++;
                case "doing" -> doing++;
                default -> todo++;
            }
        }
        return new PlanView(plan.role(), plan.cvId() == null ? null : plan.cvId().toString(), plan.createdAt(), plan.market(),
                List.copyOf(phases.values()), new Counts(todo, doing, done));
    }

    private ItemView view(GrowthRepository.ItemRow i) {
        List<Catalog.Entry> resources = new ArrayList<>();
        i.detail().path("resources").forEach(r -> catalog.find(r.asString("")).ifPresent(resources::add));
        Proposal proposal = "offered".equals(i.profileStatus()) ? proposal(i) : null;
        return new ItemView(i.id(), i.kind(), i.ref(), i.title(), i.priority(), i.weeks(), i.status(), i.profileStatus(),
                i.doneAt(), i.detail(), resources, proposal);
    }

    // ---------------------------------------------------------------- statuses and the profile

    /** A new status; « fait » offers to add the item to the profile, nothing is added yet. */
    ItemView status(UUID userId, UUID itemId, String status) {
        if (!STATUSES.containsKey(status)) {
            throw ApiException.badRequest("bad_status", "Statut inconnu : à faire, en cours ou fait.");
        }
        GrowthRepository.ItemRow item = repo.item(userId, itemId).orElseThrow(ApiException::notFound);
        String profileStatus = item.profileStatus();
        if ("done".equals(status) && profileStatus == null) {
            profileStatus = "offered";
        } else if (!"done".equals(status) && "offered".equals(profileStatus)) {
            profileStatus = null;
        }
        repo.status(userId, itemId, status, profileStatus, "done".equals(status));
        return view(repo.item(userId, itemId).orElseThrow());
    }

    /**
     * What « fait » would add to the profile: a certification or course as an education entry, a project
     * as a project entry, and the skills it answers with it as evidence. Shown first; added on accept only.
     */
    Proposal proposal(GrowthRepository.ItemRow i) {
        List<String> skills = new ArrayList<>();
        i.detail().path("answers").forEach(a -> skills.add(a.asString("")));
        if ("certification".equals(i.kind())) {
            Catalog.Entry e = catalog.find(i.ref()).orElse(null);
            String org = e == null ? "" : e.issuer();
            String text = e == null ? "" : e.kindLabel();
            return new Proposal("education", i.title(), org, text, skills);
        }
        return new Proposal("project", i.title(), "", Advice.text(i.detail(), "practice", 600), skills);
    }

    /** {@code accept}: the edited proposal enters the profile; else the offer is closed and nothing changes. */
    ItemView answer(UUID userId, UUID itemId, boolean accept, Proposal edited) {
        GrowthRepository.ItemRow item = repo.item(userId, itemId).orElseThrow(ApiException::notFound);
        if (!"done".equals(item.status()) || !"offered".equals(item.profileStatus())) {
            throw ApiException.conflict("not_offered", "Marquez d’abord cet élément comme fait.");
        }
        if (!accept) {
            repo.profileStatus(userId, itemId, "declined");
            return view(repo.item(userId, itemId).orElseThrow());
        }
        Proposal base = proposal(item);
        ObjectNode added = toProfile(base, edited, json);
        tx.executeWithoutResult(s -> {
            profiles.add(userId, ProfileDoc.cleanProposal(added), "growth");
            repo.profileStatus(userId, itemId, "added");
        });
        return view(repo.item(userId, itemId).orElseThrow());
    }

    /**
     * The proposal as the profile takes it: the candidate may change the title, the organisation and the
     * text, and keep fewer skills; a skill the proposal did not hold is not added. A proposal of kind « skill »
     * (something learnt, « Mes métiers ») adds its skills only, with the title as their example.
     */
    public static ObjectNode toProfile(Proposal base, Proposal edited, JsonMapper json) {
        String title = pick(edited == null ? null : edited.title(), base.title());
        String org = edited == null || edited.org() == null ? base.org() : edited.org().strip();
        String text = edited == null || edited.text() == null ? base.text() : edited.text().strip();
        List<String> skills = new ArrayList<>();
        List<String> wanted = edited == null || edited.skills() == null ? base.skills() : edited.skills();
        for (String s : wanted) {
            base.skills().stream().filter(b -> b.equalsIgnoreCase(s == null ? "" : s.strip())).findFirst()
                    .filter(b -> !skills.contains(b)).ifPresent(skills::add);
        }
        ObjectNode out = json.createObjectNode();
        if (!"skill".equals(base.kind())) {
            ObjectNode e = out.putArray("entries").addObject();
            e.put("kind", base.kind());
            e.put("title", title);
            e.put("org", org);
            e.put("text", text);
            if ("project".equals(base.kind())) {
                ArrayNode tools = e.putArray("tools");
                skills.forEach(tools::add);
            }
        }
        ArrayNode s = out.putArray("skills");
        skills.forEach(k -> s.addObject().put("name", k).put("evidence", ("project".equals(base.kind()) ? "Projet : " : "")
                + title));
        return out;
    }

    private static String pick(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.strip();
    }
}
