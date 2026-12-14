package tn.nextrole.career.context;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import tn.nextrole.career.context.CandidateContext.Application;
import tn.nextrole.career.context.CandidateContext.Context;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The shared context: what it keeps, what never reaches it (the identity), and what it knows. */
class CandidateContextTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String PROFILE = """
            {"target":"Développeuse Java","alsoOpen":"Développeuse Angular","city":"Sousse","contracts":["cdi","sivp"],
             "workModes":["hybrid"],"available":"","priorities":"",
             "entries":[
               {"id":"11111111-1111-1111-1111-111111111111","kind":"job","title":"Stagiaire développeuse","org":"Vermeg",
                "place":"Tunis","dates":"2025","bullets":["Développé une API de paiement"],"tools":["Java","Spring Boot"]},
               {"id":"22222222-2222-2222-2222-222222222222","kind":"project","title":"Boutique en ligne","org":"ESPRIT",
                "dates":"2024","bullets":[],"tools":["Angular"]}],
             "skills":[{"name":"Java"},{"name":"Docker"},{"name":"SQL"}],
             "languages":[{"name":"Français","level":"native"},{"name":"Anglais","level":"professional"}],
             "links":[{"url":"https://github.com/sarra-mansour","label":"GitHub"}]}""";

    /** The CV repeats the job (same id), adds the education, and its header carries the identity. */
    private static final String CV = """
            {"header":{"name":"Sarra Mansour","title":{"fr":"Développeuse Java","en":"Java Developer"},
                       "email":"sarra@example.com","phone":"+216 22 333 444","location":"12 rue de Marseille, Tunis"},
             "summary":{"fr":"Développeuse Java, contact : sarra@example.com, www.sarra.dev","en":"Java developer."},
             "sections":[
               {"id":"experience","type":"jobs","title":{"fr":"Expériences","en":"Experience"},"items":[
                 {"id":"11111111-1111-1111-1111-111111111111","title":{"fr":"Développeuse stagiaire","en":"Developer intern"},
                  "where":"Vermeg · Tunis","date":"2025",
                  "bullets":[{"id":"b1","text":{"fr":"Développé une **API de paiement** pour Sarra Mansour","en":"Built a **payment API**"}}],
                  "terms":["Java","Spring Boot"]}]},
               {"id":"education","type":"education","title":{"fr":"Formation","en":"Education"},"items":[
                 {"id":"e1","degree":{"fr":"Diplôme d’ingénieure","en":"Engineering degree"},"school":"ESPRIT","date":"2021 – 2026"}]},
               {"id":"skills","type":"skills","title":{"fr":"Compétences","en":"Skills"},"items":[
                 {"id":"s1","label":{"fr":"Langages"},"terms":["Java","TypeScript"]}]},
               {"id":"hidden-one","type":"jobs","title":{"fr":"Autres"},"items":[
                 {"id":"h1","title":{"fr":"Serveuse"},"where":"Café","date":"2019"}]}],
             "hidden":{"h1":true}}""";

    @Test
    void keepsTheFactsWithoutTheIdentity() throws Exception {
        Context ctx = CandidateContext.build(json(PROFILE), json(CV),
                List.of(new Application("Développeur Java", "Sofrecom", "sent")), "fr");
        String text = ctx.text();

        assertThat(text).contains("Poste visé : Développeuse Java", "Aussi ouvert à : Développeuse Angular",
                "Contrats voulus : CDI, SIVP", "Mode de travail : hybride", "Ville souhaitée : Sousse");
        assertThat(text).contains("Stages :", "Développeuse stagiaire · Vermeg · Tunis · 2025", "Développé une API de paiement",
                "Formation :", "Diplôme d’ingénieure · ESPRIT", "Projets d’études :", "Boutique en ligne",
                "Expérience datée : 3 mois de développement au total, dont 0 comme salarié en entreprise et 0 en freelance", "plus 6 mois de stage",
                "Compétences : Java, TypeScript, Docker, SQL", "Langues : Français (langue maternelle), Anglais (professionnel)");
        assertThat(ctx.words()).startsWith("Java", "Spring Boot").contains("Angular", "Docker", "Vermeg", "ESPRIT")
                .doesNotContain("Sarra", "Mansour", "");
        assertThat(text).contains("Candidatures récentes :", "Développeur Java · Sofrecom · envoyée");

        // The identity never reaches the block, wherever it is written
        assertThat(text).doesNotContain("Sarra", "Mansour", "sarra@example.com", "22 333 444", "rue de Marseille", "github.com",
                "sarra.dev", "**");
        // The job is on the CV and in the profile: once only; a hidden item stays out
        assertThat(text.split("Vermeg", -1)).hasSize(2);
        assertThat(text).doesNotContain("Serveuse");
    }

    @Test
    void partsAndLanguage() throws Exception {
        Context ctx = CandidateContext.build(json(PROFILE), json(CV), List.of(new Application("Dev", "X", "interview")), "en");
        assertThat(ctx.text(CandidateContext.PROFILE)).contains("Target role : Développeuse Java", "Developer intern", "Built a payment API")
                .doesNotContain("Recent applications");
        assertThat(ctx.text()).contains("Recent applications:", "Dev · X · interview");
    }

    @Test
    void knowsWhatTheProfileAndTheCvSay() throws Exception {
        var known = CandidateContext.build(json(PROFILE), json(CV), List.of(), "fr").known();
        assertThat(known.target()).isTrue();
        assertThat(known.city()).isTrue();
        assertThat(known.education()).as("from the CV only").isTrue();
        assertThat(known.jobs()).isTrue();
        assertThat(known.projects()).as("a project without what was done").isFalse();
        assertThat(known.skills()).isTrue();
        assertThat(known.languages()).isTrue();
        assertThat(known.contracts()).isTrue();
        assertThat(known.workModes()).isTrue();
        assertThat(known.available()).isFalse();

        var empty = CandidateContext.build(json("{}"), null, List.of(), "fr");
        assertThat(empty.text()).isEmpty();
        assertThat(empty.known()).isEqualTo(new CandidateContext.Known(false, false, false, false, false, false, false, false,
                false, false));
    }

    private static JsonNode json(String s) {
        return JSON.readTree(s);
    }
}
