package tn.nextrole.account.notify;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.web.util.HtmlUtils;

/**
 * The one layout of nextrole's e-mails: the logo, a title, a few lines, sometimes a code or a button. Tables and inline
 * styles, because mail programs read nothing else; right to left in Arabic. Every text is escaped here, and the same
 * content comes out as plain text for the programs that show no HTML.
 */
public final class MailPage {

    private record Block(String kind, String text, String link, String label) {

        Block(String kind, String text, String link) {
            this(kind, text, link, null);
        }
    }

    private static final Map<String, String> TAGLINE = Map.of("fr", "Votre prochain poste", "ar", "وظيفتك القادمة", "en", "Your next job");
    private static final Map<String, String> PRIVACY = Map.of("fr", "Confidentialité", "ar", "الخصوصية", "en", "Privacy");
    private static final Map<String, String> CHOICES = Map.of("fr", "Choisir mes e-mails", "ar", "اختيار الرسائل", "en", "Choose my e-mails");

    private final String language;
    private final String baseUrl;
    private final String title;
    private final List<Block> blocks = new ArrayList<>();
    private boolean choices;

    private MailPage(String language, String baseUrl, String title) {
        this.language = language != null && TAGLINE.containsKey(language) ? language : "fr";
        this.baseUrl = baseUrl;
        this.title = title;
    }

    /** @param baseUrl the public address of nextrole, for the logo and the links */
    public static MailPage of(String language, String baseUrl, String title) {
        return new MailPage(language, baseUrl, title);
    }

    public MailPage line(String text) {
        blocks.add(new Block("line", text, null));
        return this;
    }

    /** Small grey text, for what matters less. */
    public MailPage note(String text) {
        blocks.add(new Block("note", text, null));
        return this;
    }

    /** What a person wrote, set apart from our own words. */
    public MailPage quote(String text) {
        blocks.add(new Block("quote", text, null));
        return this;
    }

    /** A short title above a group of cards. */
    public MailPage heading(String text) {
        blocks.add(new Block("heading", text, null));
        return this;
    }

    /** One thing of a list: its title, a few lines, and a link to a page outside nextrole ({@code url} null: none). */
    public MailPage card(String title, List<String> lines, String label, String url) {
        blocks.add(new Block("card", title + "\n" + String.join("\n", lines), url, label));
        return this;
    }

    public MailPage code(String code) {
        blocks.add(new Block("code", code, null));
        return this;
    }

    /** @param path a path of nextrole, starting with « / » */
    public MailPage button(String label, String path) {
        blocks.add(new Block("button", label, baseUrl + path));
        return this;
    }

    /** Notifications: the link to choose which ones arrive by e-mail. */
    public MailPage withChoices() {
        choices = true;
        return this;
    }

    public String html() {
        boolean rtl = "ar".equals(language);
        String dir = rtl ? "rtl" : "ltr";
        String start = rtl ? "right" : "left";
        String font = rtl ? "font-family:Tahoma,Arial,sans-serif;" : "font-family:Inter,'Segoe UI',Helvetica,Arial,sans-serif;";
        StringBuilder body = new StringBuilder();
        for (Block b : blocks) {
            body.append(switch (b.kind()) {
                case "code" -> """
                        <p dir="ltr" style="margin:6px 0 20px;padding:18px 12px;background:#e6f0ea;border-radius:12px;text-align:center;%sfont-size:34px;line-height:40px;font-weight:700;letter-spacing:8px;color:#173a2c">%s</p>
                        """.formatted(font, esc(b.text()));
                case "button" -> """
                        <p style="margin:22px 0 6px"><a href="%s" style="display:inline-block;padding:13px 22px;background:#173a2c;border-radius:9px;%sfont-size:14px;line-height:20px;font-weight:600;color:#ffffff;text-decoration:none">%s</a></p>
                        """.formatted(esc(b.link()), font, esc(b.text()));
                case "quote" -> """
                        <p dir="auto" style="margin:0 0 16px;padding:12px 16px;background:#f3f5f3;border-%s:3px solid #a9cdb7;border-radius:8px;%sfont-size:14px;line-height:22px;color:#182c25">%s</p>
                        """.formatted(start, font, lines(b.text()));
                case "heading" -> """
                        <h2 dir="auto" style="margin:20px 0 10px;%sfont-size:15px;line-height:22px;font-weight:600;color:#173a2c">%s</h2>
                        """.formatted(font, esc(b.text()));
                case "card" -> card(b, font);
                case "note" -> """
                        <p dir="auto" style="margin:0 0 10px;%sfont-size:13px;line-height:20px;color:#5f6b65">%s</p>
                        """.formatted(font, lines(b.text()));
                default -> """
                        <p dir="auto" style="margin:0 0 16px;%sfont-size:15px;line-height:24px;color:#182c25">%s</p>
                        """.formatted(font, lines(b.text()));
            });
        }
        String small = font + "font-size:12px;line-height:18px;color:#5f6b65";
        String footer = esc("nextrole · " + TAGLINE.get(language)) + "<br>" + link(baseUrl + "/confidentialite", PRIVACY.get(language), small)
                + (choices ? " · " + link(baseUrl + "/notifications", CHOICES.get(language), small) : "");
        return """
                <!doctype html>
                <html lang="%1$s" dir="%2$s">
                <head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="color-scheme" content="light"><title>%3$s</title></head>
                <body style="margin:0;padding:0;background:#f3f5f3">
                <table role="presentation" width="100%%" cellpadding="0" cellspacing="0" border="0" style="background:#f3f5f3"><tr><td align="center" style="padding:28px 12px">
                <table role="presentation" width="100%%" cellpadding="0" cellspacing="0" border="0" dir="%2$s" style="max-width:560px;text-align:%4$s">
                <tr><td style="padding:0 4px 16px"><table role="presentation" cellpadding="0" cellspacing="0" border="0"><tr>
                <td><img src="%5$s/mail/logo.png" width="32" height="32" alt="" style="display:block;border:0;border-radius:8px"></td>
                <td dir="ltr" style="padding:0 10px;font-family:Inter,'Segoe UI',Helvetica,Arial,sans-serif;font-size:19px;line-height:24px;font-weight:700;color:#173a2c">nextrole</td>
                </tr></table></td></tr>
                <tr><td style="background:#ffffff;border:1px solid #e2e8e3;border-radius:14px;padding:30px 28px 24px">
                <h1 dir="auto" style="margin:0 0 14px;%6$sfont-size:21px;line-height:28px;font-weight:600;color:#182c25">%3$s</h1>
                %7$s</td></tr>
                <tr><td style="padding:16px 4px 0;%8$s">%9$s</td></tr>
                </table></td></tr></table></body></html>
                """.formatted(language, dir, esc(title), start, esc(baseUrl), font, body, small, footer);
    }

    private static String card(Block b, String font) {
        String[] lines = b.text().split("\n");
        StringBuilder in = new StringBuilder("<strong style=\"font-weight:600;color:#182c25\">" + esc(lines[0]) + "</strong>");
        for (int i = 1; i < lines.length; i++) {
            in.append("<br><span style=\"font-size:13px;color:#5f6b65\">").append(esc(lines[i])).append("</span>");
        }
        if (b.link() != null) {
            in.append("<br>").append(link(b.link(), b.label(), "font-size:13px;color:#1f6b4a"));
        }
        return """
                <table role="presentation" width="100%%" cellpadding="0" cellspacing="0" border="0" style="margin:0 0 8px"><tr><td dir="auto" style="padding:11px 14px;background:#f7f9f7;border:1px solid #e2e8e3;border-radius:10px;%sfont-size:14px;line-height:21px;color:#182c25">%s</td></tr></table>
                """.formatted(font, in);
    }

    public String text() {
        StringBuilder out = new StringBuilder(title).append("\n\n");
        for (Block b : blocks) {
            out.append(switch (b.kind()) {
                case "button" -> b.text() + " : " + b.link();
                case "quote" -> "> " + b.text().replace("\r\n", "\n").replace("\n", "\n> ");
                case "card" -> "- " + b.text().replace("\n", "\n  ") + (b.link() == null ? "" : "\n  " + b.link());
                default -> b.text();
            }).append("\n\n");
        }
        return out.append("nextrole · ").append(baseUrl).toString();
    }

    private static String link(String href, String label, String style) {
        return "<a href=\"" + esc(href) + "\" style=\"" + style + "\">" + esc(label) + "</a>";
    }

    /** The five HTML characters only: the page is in UTF-8. */
    private static String esc(String s) {
        return HtmlUtils.htmlEscape(s, "UTF-8");
    }

    private static String lines(String s) {
        return esc(s.replace("\r\n", "\n")).replace("\n", "<br>");
    }
}
