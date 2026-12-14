package tn.nextrole.account.mail;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

/**
 * One RFC 5322 message, ASCII only, for Gmail's {@code messages.send}: a plain text body in UTF-8 (base64) and its
 * attachments (the CV, the letter). Non-ASCII words in headers become RFC 2047 encoded words; no header can carry a line break, so
 * nothing written by a person or an offer can add a header.
 */
final class Mime {

    record Attachment(String name, String contentType, byte[] bytes) {
    }

    private static final Pattern ADDRESS = Pattern.compile(
            "[A-Za-z0-9._%+'-]{1,64}@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*\\.[A-Za-z]{2,24}");
    private static final Pattern CONTENT_TYPE = Pattern.compile("[a-z]+/[a-z0-9.+-]{1,60}");
    private static final Base64.Encoder BODY = Base64.getMimeEncoder(76, new byte[]{'\r', '\n'});
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String CRLF = "\r\n";

    private Mime() {
    }

    static boolean validAddress(String address) {
        return address != null && address.length() <= 254 && ADDRESS.matcher(address).matches();
    }

    static byte[] build(String fromName, String from, String to, String replyTo, String subject, String text,
                        List<Attachment> attachments, ZonedDateTime date) {
        if (!validAddress(from) || !validAddress(to) || (replyTo != null && !validAddress(replyTo))) {
            throw new IllegalArgumentException("Bad address");
        }
        StringBuilder m = new StringBuilder(4096);
        m.append("MIME-Version: 1.0").append(CRLF);
        m.append("Date: ").append(DateTimeFormatter.RFC_1123_DATE_TIME.format(date)).append(CRLF);
        m.append("From: ").append(nameAddress(fromName, from)).append(CRLF);
        m.append("To: ").append(to).append(CRLF);
        if (replyTo != null) {
            m.append("Reply-To: ").append(replyTo).append(CRLF);
        }
        m.append("Subject: ").append(word(oneLine(subject))).append(CRLF);
        String body = BODY.encodeToString(oneBreak(text).getBytes(StandardCharsets.UTF_8));
        if (attachments.isEmpty()) {
            m.append("Content-Type: text/plain; charset=UTF-8").append(CRLF);
            m.append("Content-Transfer-Encoding: base64").append(CRLF).append(CRLF);
            m.append(body).append(CRLF);
            return m.toString().getBytes(StandardCharsets.US_ASCII);
        }
        if (attachments.stream().anyMatch(a -> !CONTENT_TYPE.matcher(a.contentType()).matches())) {
            throw new IllegalArgumentException("Bad content type");
        }
        String boundary = "nr_" + HexFormat.of().formatHex(random(12));
        m.append("Content-Type: multipart/mixed; boundary=\"").append(boundary).append('"').append(CRLF).append(CRLF);
        m.append("--").append(boundary).append(CRLF);
        m.append("Content-Type: text/plain; charset=UTF-8").append(CRLF);
        m.append("Content-Transfer-Encoding: base64").append(CRLF).append(CRLF);
        m.append(body).append(CRLF);
        for (Attachment a : attachments) {
            m.append("--").append(boundary).append(CRLF);
            String ascii = asciiName(a.name());
            m.append("Content-Type: ").append(a.contentType()).append("; name=\"").append(ascii).append('"').append(CRLF);
            m.append("Content-Disposition: attachment; filename=\"").append(ascii).append('"');
            if (!ascii.equals(oneLine(a.name()))) {
                m.append(";").append(CRLF).append(" filename*=UTF-8''").append(percent(oneLine(a.name())));
            }
            m.append(CRLF);
            m.append("Content-Transfer-Encoding: base64").append(CRLF).append(CRLF);
            m.append(BODY.encodeToString(a.bytes())).append(CRLF);
        }
        m.append("--").append(boundary).append("--").append(CRLF);
        return m.toString().getBytes(StandardCharsets.US_ASCII);
    }

    /** {@code "Name" <address>}, or encoded words for a name with accents or Arabic letters. */
    static String nameAddress(String name, String address) {
        String n = oneLine(name).strip();
        if (n.isEmpty()) {
            return address;
        }
        if (printable(n)) {
            return '"' + n.replace("\\", "\\\\").replace("\"", "\\\"") + "\" <" + address + '>';
        }
        return word(n) + " <" + address + '>';
    }

    /** The text as is when it is printable ASCII; otherwise RFC 2047 « B » words of at most 75 characters, folded. */
    static String word(String text) {
        if (printable(text)) {
            return text;
        }
        StringBuilder out = new StringBuilder();
        StringBuilder chunk = new StringBuilder();
        int bytes = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            int size = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8).length;
            if (bytes + size > 45) {
                append(out, chunk);
                chunk.setLength(0);
                bytes = 0;
            }
            chunk.appendCodePoint(cp);
            bytes += size;
            i += Character.charCount(cp);
        }
        append(out, chunk);
        return out.toString();
    }

    private static void append(StringBuilder out, StringBuilder chunk) {
        if (chunk.isEmpty()) {
            return;
        }
        if (!out.isEmpty()) {
            out.append(CRLF).append(' ');
        }
        out.append("=?UTF-8?B?")
                .append(Base64.getEncoder().encodeToString(chunk.toString().getBytes(StandardCharsets.UTF_8)))
                .append("?=");
    }

    private static boolean printable(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x20 || c > 0x7e) {
                return false;
            }
        }
        return true;
    }

    /** No line break can reach a header. */
    static String oneLine(String text) {
        return text == null ? "" : text.replaceAll("[\\r\\n\\t\\u0000-\\u001f\\u007f\\u2028\\u2029]+", " ").strip();
    }

    /** Line breaks as CRLF, as the canonical form of a text part wants. */
    private static String oneBreak(String text) {
        return (text == null ? "" : text).replace("\r\n", "\n").replace('\r', '\n').replace("\n", CRLF);
    }

    /** « CV - Amira Ben Salah.pdf » stays; « CV - Amira Bensaâd.pdf » becomes « CV - Amira Bensaad.pdf ». */
    static String asciiName(String name) {
        String n = Normalizer.normalize(oneLine(name), Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        n = n.replaceAll("[^A-Za-z0-9 ._()-]+", "_").replaceAll("_+", "_").strip();
        if (n.isEmpty() || n.equals(".pdf") || n.startsWith(".")) {
            n = "document" + (n.startsWith(".") ? n : "");
        }
        return n.length() > 100 ? n.substring(n.length() - 100) : n;
    }

    private static String percent(String text) {
        StringBuilder out = new StringBuilder();
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xff;
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '.' || c == '-' || c == '_') {
                out.append((char) c);
            } else {
                out.append('%').append(String.format("%02X", c));
            }
        }
        return out.toString();
    }

    private static byte[] random(int size) {
        byte[] raw = new byte[size];
        RANDOM.nextBytes(raw);
        return raw;
    }
}
