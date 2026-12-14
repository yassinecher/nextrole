package tn.nextrole.account.notify;

import java.util.Map;
import java.util.Set;

/**
 * The text of each kind of notification, in French, Arabic (fusha) and English. Short, simple words; a parameter is
 * a fact the service sent ({@code {subject}}), never a name or an address.
 */
final class Texts {

    record Text(String title, String body) {
    }

    /** Kinds a user may receive; the others are refused. */
    static final Set<String> KINDS = Set.of("coach_message", "practice_report", "coach_approved", "support_reply",
            "support_received", "support_new", "test", "auto_apply_review", "auto_apply_sent", "gmail_reconnect");
    /** Kinds that stay in the app: the request itself already goes to the team's mailbox (SupportMail). */
    static final Set<String> APP_ONLY = Set.of("support_new");
    /** Kinds that may also go by SMS (when the user turned SMS on): the urgent ones only. */
    static final Set<String> SMS_KINDS = Set.of("coach_message", "support_reply", "coach_approved");
    /** Kinds a user can turn off; support answers, tests and a broken Gmail always arrive in the app. */
    static final Set<String> MUTABLE = Set.of("coach_message", "practice_report", "coach_approved", "auto_apply_review",
            "auto_apply_sent");

    private static final Map<String, Map<String, Text>> TEXTS = Map.ofEntries(
            Map.entry("auto_apply_review", Map.of(
                    "fr", new Text("Candidatures à relire", "Candidatures prêtes : {count}. Relisez-les, puis envoyez-les."),
                    "ar", new Text("ترشحات للمراجعة", "الترشحات الجاهزة: {count}. راجعها ثم أرسلها."),
                    "en", new Text("Applications to review", "Applications ready: {count}. Read them, then send them."))),
            Map.entry("auto_apply_sent", Map.of(
                    "fr", new Text("Candidatures envoyées", "Candidatures envoyées depuis votre Gmail : {count}."),
                    "ar", new Text("تم إرسال الترشحات", "الترشحات المرسلة من Gmail: {count}."),
                    "en", new Text("Applications sent", "Applications sent from your Gmail: {count}."))),
            Map.entry("gmail_reconnect", Map.of(
                    "fr", new Text("Reconnectez Gmail", "Google a fermé l’accès à votre Gmail. Reconnectez-le pour continuer les candidatures automatiques."),
                    "ar", new Text("أعد ربط Gmail", "أغلق Google الوصول إلى Gmail. أعد ربطه لمواصلة الترشحات التلقائية."),
                    "en", new Text("Reconnect Gmail", "Google closed the access to your Gmail. Reconnect it to keep the automatic applications going."))),
            Map.entry("coach_message", Map.of(
                    "fr", new Text("Nouveau message", "Vous avez reçu un nouveau message dans nextrole."),
                    "ar", new Text("رسالة جديدة", "وصلتك رسالة جديدة في nextrole."),
                    "en", new Text("New message", "You have a new message on nextrole."))),
            Map.entry("practice_report", Map.of(
                    "fr", new Text("Votre rapport est prêt", "Le rapport de votre séance d’entraînement est prêt."),
                    "ar", new Text("تقريرك جاهز", "تقرير حصة التدريب جاهز."),
                    "en", new Text("Your report is ready", "The report of your practice session is ready."))),
            Map.entry("coach_approved", Map.of(
                    "fr", new Text("Profil coach validé", "Votre profil de coach est validé. Vous pouvez recevoir des clients."),
                    "ar", new Text("تم قبول ملفك كمدرب", "تم قبول ملفك كمدرب. يمكنك الآن استقبال العملاء."),
                    "en", new Text("Coach profile approved", "Your coach profile is approved. You can now receive clients."))),
            Map.entry("support_reply", Map.of(
                    "fr", new Text("Réponse du support", "Nous avons répondu à votre demande « {subject} »."),
                    "ar", new Text("رد فريق الدعم", "رددنا على طلبك « {subject} »."),
                    "en", new Text("Support answered", "We answered your request « {subject} »."))),
            Map.entry("support_received", Map.of(
                    "fr", new Text("Demande reçue", "Nous avons reçu votre demande « {subject} ». Nous répondons en général sous 2 jours ouvrés."),
                    "ar", new Text("وصلنا طلبك", "وصلنا طلبك « {subject} ». نرد عادة خلال يومي عمل."),
                    "en", new Text("Request received", "We received your request « {subject} ». We usually answer within 2 working days."))),
            Map.entry("support_new", Map.of(
                    "fr", new Text("Nouvelle demande", "Une personne a écrit : « {subject} »."),
                    "ar", new Text("طلب جديد", "كتب إلينا شخص: « {subject} »."),
                    "en", new Text("New request", "Somebody wrote: « {subject} »."))),
            Map.entry("test", Map.of(
                    "fr", new Text("Test de notification", "Ceci est un test. Vos notifications fonctionnent."),
                    "ar", new Text("تجربة إشعار", "هذه تجربة. إشعاراتك تعمل."),
                    "en", new Text("Test notification", "This is a test. Your notifications work."))));

    private Texts() {
    }

    static Text of(String kind, String language, Map<String, String> params) {
        Map<String, Text> byLanguage = TEXTS.get(kind);
        Text t = byLanguage.getOrDefault(language, byLanguage.get("fr"));
        String title = t.title();
        String body = t.body();
        for (Map.Entry<String, String> p : params.entrySet()) {
            String value = p.getValue() == null ? "" : p.getValue().strip();
            if (value.length() > 120) {
                value = value.substring(0, 119) + "…";
            }
            title = title.replace("{" + p.getKey() + "}", value);
            body = body.replace("{" + p.getKey() + "}", value);
        }
        return new Text(title.replaceAll("\\{[a-z]+}", ""), body.replaceAll("\\{[a-z]+}", ""));
    }
}
