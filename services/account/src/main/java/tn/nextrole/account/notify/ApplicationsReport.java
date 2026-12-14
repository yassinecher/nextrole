package tn.nextrole.account.notify;

import java.time.DateTimeException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * The report of « Candidatures automatiques » inside an e-mail: each application with its company, the address and the hour
 * it left, the CV and the letter that went with it, the link to the offer; then what must be checked and what still waits.
 * career sends facts only; the words are here, in the person's language.
 */
final class ApplicationsReport {

    /** What an event may carry: anything longer is cut. */
    static final int MAX = 30;

    private static final Pattern URL = Pattern.compile("^https?://[^\\s\"'<>]{4,780}$");
    private static final Map<String, Map<String, String>> WORDS = Map.of(
            "fr", Map.ofEntries(Map.entry("done", "Envoyées"), Map.entry("check", "À vérifier"), Map.entry("wait", "En attente"),
                    Map.entry("sent", "Envoyée le {at} à {to}"), Map.entry("site", "Vous avez postulé sur le site de l’offre le {at}"),
                    Map.entry("failed", "Gmail n’a pas confirmé cet envoi à {to} : regardez vos messages envoyés"), Map.entry("planned", "Part le {at} à {to}"),
                    Map.entry("review", "Attend votre accord"), Map.entry("tailored", "CV adapté à l’offre"), Map.entry("main", "Votre CV principal"),
                    Map.entry("file", "Votre CV en PDF"), Map.entry("version", " (depuis la version {n})"), Map.entry("letter", " et lettre de motivation"),
                    Map.entry("offer", "Voir l’offre"), Map.entry("day", "dd/MM 'à' HH:mm")),
            "ar", Map.ofEntries(Map.entry("done", "تم إرسالها"), Map.entry("check", "للتحقق"), Map.entry("wait", "في الانتظار"),
                    Map.entry("sent", "أُرسل يوم {at} إلى {to}"), Map.entry("site", "قدّمت على موقع العرض يوم {at}"),
                    Map.entry("failed", "لم يؤكد Gmail هذا الإرسال إلى {to}: راجع رسائلك المرسلة"), Map.entry("planned", "يُرسل يوم {at} إلى {to}"),
                    Map.entry("review", "ينتظر موافقتك"), Map.entry("tailored", "سيرة ذاتية معدّلة حسب العرض"), Map.entry("main", "سيرتك الذاتية الرئيسية"),
                    Map.entry("file", "سيرتك الذاتية PDF"), Map.entry("version", " (من النسخة {n})"), Map.entry("letter", " مع رسالة تحفيز"),
                    Map.entry("offer", "عرض الوظيفة"), Map.entry("day", "dd/MM HH:mm")),
            "en", Map.ofEntries(Map.entry("done", "Sent"), Map.entry("check", "To check"), Map.entry("wait", "Waiting"),
                    Map.entry("sent", "Sent on {at} to {to}"), Map.entry("site", "You applied on the offer’s site on {at}"),
                    Map.entry("failed", "Gmail did not confirm this mail to {to}: look at your sent messages"), Map.entry("planned", "Leaves on {at} to {to}"),
                    Map.entry("review", "Waits for your yes"), Map.entry("tailored", "CV fitted to the offer"), Map.entry("main", "Your main CV"),
                    Map.entry("file", "Your CV as a PDF"), Map.entry("version", " (from version {n})"), Map.entry("letter", " and cover letter"),
                    Map.entry("offer", "See the offer"), Map.entry("day", "dd/MM 'at' HH:mm")));
    private static final List<Map.Entry<String, Set<String>>> GROUPS = List.of(Map.entry("done", Set.of("sent", "site")), Map.entry("check", Set.of("failed")),
            Map.entry("wait", Set.of("planned", "review")));

    private ApplicationsReport() {
    }

    /** Adds the applications to a page; does nothing when there is none to show. */
    static void fill(MailPage page, String language, JsonNode applications) {
        if (applications == null || !applications.isArray()) {
            return;
        }
        Map<String, String> w = WORDS.getOrDefault(language == null ? "fr" : language, WORDS.get("fr"));
        List<JsonNode> rows = applications.valueStream().filter(JsonNode::isObject).limit(MAX).toList();
        for (Map.Entry<String, Set<String>> group : GROUPS) {
            List<JsonNode> some = rows.stream().filter(r -> group.getValue().contains(r.path("status").asString(""))).toList();
            if (some.isEmpty()) {
                continue;
            }
            page.heading(w.get(group.getKey()) + " (" + some.size() + ")");
            for (JsonNode r : some) {
                String url = r.path("url").asString("");
                page.card(heading(r), lines(r, w), w.get("offer"), URL.matcher(url).matches() ? url : null);
            }
        }
    }

    private static String heading(JsonNode r) {
        String title = cut(r.path("title").asString(""), 160);
        String company = cut(r.path("company").asString(""), 120);
        return company.isBlank() ? title : title + " · " + company;
    }

    private static List<String> lines(JsonNode r, Map<String, String> w) {
        List<String> out = new ArrayList<>();
        String status = r.path("status").asString("");
        out.add(w.get(status).replace("{at}", at(r.path("at").asString(""), w.get("day"))).replace("{to}", cut(r.path("to").asString(""), 200)));
        String cv = r.path("cv").asString("");
        if (Set.of("tailored", "main", "file").contains(cv)) {
            int version = r.path("version").asInt(0);
            out.add(w.get(cv) + (version > 0 && !"file".equals(cv) ? w.get("version").replace("{n}", String.valueOf(version)) : "")
                    + (r.path("letter").asBoolean(false) ? w.get("letter") : ""));
        }
        return out;
    }

    /** In the offset career gives: the person's own hours. */
    private static String at(String iso, String pattern) {
        try {
            return DateTimeFormatter.ofPattern(pattern).format(OffsetDateTime.parse(iso));
        } catch (DateTimeException e) {
            return "";
        }
    }

    private static String cut(String s, int max) {
        String one = s.replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
        return one.length() <= max ? one : one.substring(0, max - 1) + "…";
    }
}
