package tn.nextrole.career.profile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import tn.nextrole.career.clients.AccountClient;
import tn.nextrole.career.clients.AiClient;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * CV import (S26, S23): the text of a PDF or Word CV, read here, then turned by the AI into a
 * proposal for the profile. Nothing is saved until the candidate accepts it. The AI never gets the
 * name, the e-mails, the phones or the links: the links are read here, the rest is removed.
 */
@Service
public class CvImport {

    public record Proposal(JsonNode proposal, int chars, int entries, int skills) {
    }

    private static final Logger log = LoggerFactory.getLogger(CvImport.class);
    private static final long MAX_BYTES = 5L * 1024 * 1024;
    private static final int MAX_CHARS = 15000;
    private static final Pattern LINK = Pattern.compile("(?i)\\b(?:https?://|www\\.)[^\\s<>\"()]{3,200}|\\b(?:linkedin\\.com|github\\.com|gitlab\\.com|behance\\.net)/[^\\s<>\"()]{2,120}");
    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+");
    private static final Pattern WORD_PART = Pattern.compile("<w:t(?:\\s[^>]*)?>([^<]*)</w:t>|</w:p>|<w:br\\b[^>]*/>|<w:tab\\b[^>]*/>");
    private static final Pattern NAME_LINE = Pattern.compile("^[\\p{Lu}][\\p{L}'’-]+(?:\\s+[\\p{Lu}][\\p{L}'’-]+){1,3}$");

    static final String SYSTEM = """
            Tu lis le texte d’un CV et tu le ranges pour un profil. Règles :
            - Seulement ce que le CV dit. N’invente rien : ni date, ni chiffre, ni outil, ni compétence.
            - Garde la langue du CV pour les textes.
            - Jamais de nom de personne, d’e-mail, de téléphone ni d’adresse.
            - "kind" vaut "education" (diplômes, formations), "job" (emplois, stages, alternance) ou "project" (projets).
            - "type" : pour un "job", "employment" (salarié dans une entreprise), "internship" (stage, alternance) ou "freelance" (indépendant,
              missions et contrats pour des clients) ; pour un "project", "client", "personal" ou "academic". "" si le CV ne le dit pas.
              Le freelance n’est jamais un emploi dans une entreprise.
            - "bullets" : les réalisations écrites dans le CV, une par ligne, courtes.
            - "skills" : les compétences citées ; "evidence" : où le CV les montre (ex. « Stage chez X »), ou vide.
            - "languages" : "level" parmi native, fluent, professional, intermediate, basic, ou vide.
            - "profile.target" : le poste visé si le CV le dit, sinon vide.
            Réponds seulement avec ce JSON :
            {"profile":{"target":"","city":""},
             "entries":[{"kind":"education|job|project","type":"","title":"","org":"","place":"","dates":"","text":"","bullets":[""],"tools":[""]}],
             "skills":[{"name":"","group":"","evidence":""}],
             "languages":[{"name":"","level":""}]}
            """;

    private final AiClient ai;
    private final AccountClient account;
    private final JsonMapper json;
    private final RateLimiter limits;

    CvImport(AiClient ai, AccountClient account, JsonMapper json, RateLimiter limits) {
        this.ai = ai;
        this.account = account;
        this.json = json;
        this.limits = limits;
    }

    public Proposal read(UUID userId, MultipartFile file) {
        limits.check("cv-import:" + userId, 10, java.time.Duration.ofHours(1));
        String text = textOf(file);
        ArrayNode links = links(text);
        List<String> redact = new ArrayList<>(account.nameParts(userId));
        redact.addAll(nameOnTop(text));
        AiClient.Result result = ai.chat("cv.import", List.of(new AiClient.Message("system", SYSTEM),
                new AiClient.Message("user", "CV :\n" + cut(scrub(text), MAX_CHARS))), 3500, 0.1, true, redact);
        JsonNode data = result.data();
        if (data == null || !data.isObject()) {
            throw ApiException.unavailable("ai_unreadable", "L’IA n’a pas pu lire ce CV. Réessayez dans un instant.");
        }
        ObjectNode proposal = ((ObjectNode) data).deepCopy();
        proposal.set("links", links);
        // Only what the merge knows; the profile stays the candidate's to accept
        ObjectNode check = ProfileDoc.merge(ProfileDoc.empty(), proposal, "cv");
        return new Proposal(proposal, text.length(), check.path("entries").size(), check.path("skills").size());
    }

    /** The plain text of a PDF or a Word (.docx) file. */
    public static String textOf(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("no_file", "Choisissez un fichier PDF ou Word.");
        }
        if (file.getSize() > MAX_BYTES) {
            throw ApiException.badRequest("file_too_big", "Le fichier dépasse 5 Mo.");
        }
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase(Locale.ROOT);
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw ApiException.badRequest("unreadable_file", "Le fichier n’a pas pu être lu.");
        }
        String text;
        try {
            if (name.endsWith(".pdf") || startsWith(bytes, "%PDF")) {
                try (PDDocument pdf = Loader.loadPDF(bytes)) {
                    PDFTextStripper stripper = new PDFTextStripper();
                    stripper.setSortByPosition(true);
                    text = stripper.getText(pdf);
                }
            } else if (name.endsWith(".docx") || startsWith(bytes, "PK")) {
                try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes));
                     XWPFWordExtractor extractor = new XWPFWordExtractor(doc)) {
                    text = extractor.getText();
                } catch (IOException | RuntimeException e) {
                    // A Word file with a broken link (to a picture, say) still has its text (the GamingGear report, 2026-12-16)
                    text = wordText(bytes);
                    if (text == null) {
                        throw e;
                    }
                }
            } else {
                throw ApiException.badRequest("unsupported_file", "Format non pris en charge : envoyez un PDF ou un Word (.docx).");
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof ApiException a) {
                throw a;
            }
            log.info("CV file not read: {}", e.getClass().getSimpleName());
            throw ApiException.badRequest("unreadable_file", "Ce fichier n’a pas pu être lu. Est-il protégé ou abîmé ?");
        }
        String clean = text.replace(' ', ' ').replaceAll("[ \\t]+", " ").replaceAll("\\n{3,}", "\n\n").strip();
        if (clean.length() < 80) {
            throw ApiException.badRequest("no_text", "Ce fichier ne contient presque pas de texte (un scan ?). Essayez un autre PDF ou le Word.");
        }
        return clean;
    }

    /** The text of a Word file read straight from its document part, one paragraph a line; null without one. */
    static String wordText(byte[] bytes) {
        try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (java.util.zip.ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                if (!e.getName().equals("word/document.xml")) {
                    continue;
                }
                String xml = new String(zip.readNBytes(20 * 1024 * 1024), java.nio.charset.StandardCharsets.UTF_8);
                StringBuilder b = new StringBuilder();
                Matcher m = WORD_PART.matcher(xml);
                while (m.find()) {
                    if (m.group(1) != null) {
                        b.append(m.group(1).replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&"));
                    } else {
                        b.append(m.group().startsWith("<w:tab") ? "\t" : "\n");
                    }
                }
                return b.toString();
            }
            return null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** The links written in the CV (LinkedIn, GitHub, a portfolio), kept here: the AI never sees them. */
    ArrayNode links(String text) {
        Set<String> seen = new LinkedHashSet<>();
        Matcher m = LINK.matcher(text);
        while (m.find() && seen.size() < 6) {
            String url = m.group().replaceAll("[.,;:]+$", "");
            if (url.contains("@")) {
                continue;
            }
            seen.add(url.startsWith("http") ? url : "https://" + url);
        }
        ArrayNode out = json.createArrayNode();
        for (String url : seen) {
            String host = url.replaceFirst("^https?://(www\\.)?", "").split("/")[0];
            String label = host.contains("linkedin") ? "LinkedIn" : host.contains("github") ? "GitHub" : host.contains("gitlab") ? "GitLab"
                    : host.contains("behance") ? "Behance" : "Site";
            out.addObject().put("label", label).put("url", url);
        }
        return out;
    }

    /** A CV usually starts with the person's name: its words are removed before the AI. */
    public static List<String> nameOnTop(String text) {
        for (String line : text.split("\\R", 6)) {
            String l = line.strip();
            if (l.isEmpty()) {
                continue;
            }
            if (NAME_LINE.matcher(l).matches() || (l.equals(l.toUpperCase(Locale.ROOT)) && l.matches("[\\p{L}'’ -]{4,60}") && l.contains(" "))) {
                return List.of(l.split("\\s+"));
            }
            return List.of();
        }
        return List.of();
    }

    /** E-mails, links and phone numbers out before the text leaves career (ai removes them too). */
    static String scrub(String text) {
        return LINK.matcher(EMAIL.matcher(text).replaceAll("[e-mail]")).replaceAll("[lien]")
                .replaceAll("(?:\\+|00)\\d{1,3}[ .-]?(?:\\(?\\d\\)?[ .-]?){7,11}\\d|\\b\\d{2}[ .]?\\d{3}[ .]?\\d{3}\\b", "[téléphone]");
    }

    private static boolean startsWith(byte[] bytes, String prefix) {
        if (bytes.length < prefix.length()) {
            return false;
        }
        for (int i = 0; i < prefix.length(); i++) {
            if (bytes[i] != prefix.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
