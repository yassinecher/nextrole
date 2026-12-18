package tn.nextrole.career.growth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The deep read of a big repository (the MEDIANET case, 2026-12-15): every module seen, its AI's code opened first. */
class GithubDeepTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** A monorepo like MEDIANET's: an agent with tools, a Python service for pitch videos, two front-ends, many other files first. */
    private static List<String> monorepo() {
        List<String> files = new ArrayList<>();
        for (int i = 0; i < 17; i++) {
            files.add(".github/agents/bmad-agent-" + i + ".agent.md");
        }
        String ai = "backend/admin-ai-service/src/main/java/com/medianet/adminai/";
        files.addAll(List.of(ai + "AdminAiServiceApplication.java", ai + "client/OpenRouterClient.java", ai + "config/SecurityConfig.java",
                ai + "dto/ActionPlan.java", ai + "entity/AiMemory.java", ai + "repository/AiMemoryRepository.java",
                ai + "service/AdminAiService.java", ai + "service/ToolExecutor.java", ai + "tools/ToolCatalog.java"));
        for (int i = 0; i < 300; i++) {
            files.add("backend/auth-service/src/main/java/com/medianet/auth/dto/Thing" + i + "Dto.java");
        }
        files.addAll(List.of("backend/pitch-media-service/app.py", "backend/pitch-media-service/requirements.txt",
                "backend/programme-service/src/main/java/com/medianet/programme/service/PitchService.java",
                "backend/programme-service/src/main/java/com/medianet/programme/service/ProgrammeService.java",
                "frontend/nextjs-frontoffice/src/components/pitch/CoachingPanel.tsx", "frontend/nextjs-frontoffice/src/lib/pitch-analytics.ts",
                "frontend/nextjs-backoffice/src/app/ai-assistant/page.tsx", "frontend/nextjs-backoffice/src/app/programmes/[id]/presentation/page.tsx",
                "frontend/nextjs-backoffice/node_modules/react/index.js", "backend/auth-service/.env", "README.md"));
        return files;
    }

    @Test
    void everyModuleIsSeenEvenFarInABigRepository() {
        String modules = GithubDeep.modules(monorepo());
        assertThat(modules).contains("backend/admin-ai-service (9 fichiers) : ", "ToolCatalog", "AdminAiService", "backend/pitch-media-service (2 fichiers)",
                "frontend/nextjs-backoffice", "frontend/nextjs-frontoffice").doesNotContain("node_modules", ".env");
        assertThat(GithubDeep.module("README.md")).isEqualTo("(racine)");
        assertThat(GithubDeep.module("backend/pitch-media-service/app.py")).isEqualTo("backend/pitch-media-service");
        assertThat(GithubDeep.module("src/main/java/App.java")).isEqualTo("src/main");

        List<String> sample = GithubDeep.sample(GithubRead.safeFiles(monorepo()), 60);
        assertThat(sample).hasSize(60).contains("backend/pitch-media-service/app.py", "frontend/nextjs-frontoffice/src/lib/pitch-analytics.ts");
    }

    @Test
    void theCodeOfTheAiIsOpenedFirstAndNoModuleTakesAll() {
        List<String> key = GithubDeep.keyFiles(monorepo(), GithubDeep.KEY_FILES);
        assertThat(key).hasSizeLessThanOrEqualTo(GithubDeep.KEY_FILES)
                .contains("backend/pitch-media-service/app.py", "backend/programme-service/src/main/java/com/medianet/programme/service/PitchService.java")
                .anyMatch(f -> f.endsWith("ToolCatalog.java")).anyMatch(f -> f.endsWith("ToolExecutor.java"))
                .noneMatch(f -> f.endsWith("SecurityConfig.java"))
                .noneMatch(f -> f.contains("Dto") || f.contains("node_modules") || f.endsWith(".env") || f.endsWith(".md"));
        assertThat(key.stream().filter(f -> f.startsWith("backend/admin-ai-service")).count()).isLessThanOrEqualTo(4);
    }

    @Test
    void anExcerptKeepsWhatTheCodeDoes() {
        String java = "package a.b;\nimport java.util.List;\n\n/** The agent. */\nclass Agent {\n    String key = \"sk-abcdefghijklmnopqrstuvwxyz123456\";\n"
                + "    // OpenRouter picks a tool\n}\n";
        String x = GithubDeep.excerpt(java);
        assertThat(x).contains("class Agent", "OpenRouter").doesNotContain("import", "package", "sk-abcdef");
        assertThat(GithubDeep.excerpt("x = 1\n".repeat(2000))).hasSizeLessThanOrEqualTo(GithubDeep.CODE_CHARS);
        assertThat(GithubDeep.halves(List.of("a", "b", "c"))).containsExactly(List.of("a", "c"), List.of("b"));
        assertThat(GithubDeep.codePrompt("Medianet", "backend/x (2 fichiers)", List.of("app.py\nprint(1)")))
                .contains("DÉPÔT : Medianet", "MODULES", "=== app.py");
    }

    @Test
    void theCodesFindingsComeFirst() {
        JsonNode base = JSON.readTree("{\"title\":\"Incubateur\",\"features\":[{\"text\":\"Comptes\",\"file\":\"a.java\"}],\"bullets\":[]}");
        JsonNode code = GithubDeep.marked(JSON.readTree("{\"features\":[{\"text\":\"Agent IA avec outils\",\"file\":\"ToolCatalog.java\"}],"
                + "\"bullets\":[{\"text\":\"Développé un agent\",\"file\":\"ToolCatalog.java\"}]}"));
        assertThat(GithubDeep.isCode(code)).isTrue();
        assertThat(GithubDeep.isCode(base)).isFalse();
        JsonNode all = GithubDeep.merge(base, List.of(code));
        assertThat(all.get("title").asString()).isEqualTo("Incubateur");
        assertThat(all.get("features").get(0).get("text").asString()).isEqualTo("Agent IA avec outils");
        assertThat(all.get("features")).hasSize(2);
        assertThat(all.get("bullets")).hasSize(1);
        assertThat(all.has("_code")).isFalse();
        assertThat(GithubDeep.merge(null, List.of())).isNull();
        assertThat(GithubDeep.merge(null, List.of(code)).get("features")).hasSize(1);
    }

    /** A long line ends with a whole part, never « gracieu… » (MEDIANET, 2026-12-16). */
    @Test
    void aLongLineEndsWithAWholePart() {
        String line = "Conçu un service d'analyse média de pitch auto-hébergé (FastAPI, faster-whisper, Ollama vision) transformant une vidéo en "
                + "transcription horodatée, détection de disfluences et observations visuelles, avec dégradé gracieux si un outil manque";
        String cut = GithubProject.clause(line, 200);
        assertThat(cut).hasSizeLessThanOrEqualTo(200).doesNotContain("…", "gracieu").endsWith("observations visuelles");
        assertThat(GithubProject.clause("Court et clair", 200)).isEqualTo("Court et clair");
        assertThat(GithubProject.clause("Développé un agent (lecture, écriture, mémoire persistante, délais, appels longs non transactionnels, "
                + "confirmation humaine avant chaque action critique, journal de chaque outil appelé)", 120)).doesNotContain("(").endsWith("Développé un agent");
    }

    @Test
    void theRepositoryFindsItsExperience() {
        JsonNode entries = JSON.readTree("""
                [{"id":"1","kind":"job","title":"Développeur Full-Stack – PFE","org":"MEDIANET Incubator"},
                 {"id":"2","kind":"project","title":"Batigo – Gestion de chantiers","org":""},
                 {"id":"3","kind":"project","title":"GamingGear.tn – E-commerce PC","org":""},
                 {"id":"4","kind":"education","title":"Ingénieur","org":"ESPRIT"}]""");
        assertThat(GithubDeep.homes("Medianet", "Plateforme d’incubation", entries)).hasSize(3)
                .filteredOn(GithubDeep.Home::best).extracting(GithubDeep.Home::id).containsExactly("1");
        assertThat(GithubDeep.homes("batigo-backend", "", entries)).filteredOn(GithubDeep.Home::best).extracting(GithubDeep.Home::id).containsExactly("2");
        assertThat(GithubDeep.homes("gamingear", "", entries)).filteredOn(GithubDeep.Home::best).extracting(GithubDeep.Home::id).containsExactly("3");
        assertThat(GithubDeep.homes("clippilot", "", entries)).noneMatch(GithubDeep.Home::best);
    }

    @Test
    void aNotebookGivesItsCellsAndItsModelFilesComeFirst() {
        String nb = """
                {"cells":[{"cell_type":"markdown","source":["# Recommandation de PC\\n","Un mod\\u00e8le KNN"]},
                 {"cell_type":"code","outputs":[{"data":{"image/png":"iVBORw0KGgo"}}],"source":["import pandas as pd\\n","df = pd.read_csv(\\"builds.csv\\")\\n",
                 "model = KNeighborsClassifier(n_neighbors=5).fit(X, y)"]}]}""";
        String cells = GithubDeep.notebook(nb);
        assertThat(cells).contains("# Recommandation de PC", "Un modèle KNN", "read_csv(\"builds.csv\")", "KNeighborsClassifier").doesNotContain("iVBORw0KGgo");
        assertThat(GithubDeep.excerpt("TrainingNoteBook.ipynb", nb)).contains("KNeighborsClassifier").doesNotContain("import pandas");
        var files = java.util.List.of("README.md", "chromedriver.exe", "main.py", "componentsCleaner.py", "model.py", "TrainingNoteBook.ipynb", "data_verify.py",
                "cpu_components.csv");
        assertThat(GithubDeep.keyFiles(files, 4)).contains("model.py", "TrainingNoteBook.ipynb", "componentsCleaner.py");
    }
}
