package tn.nextrole.career.search;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A robots.txt reader (RFC 9309): the group of an exact user agent (else « * »), Allow and Disallow
 * with * and $, the longest matching rule wins, Allow wins a tie.
 */
final class Robots {

    private record Rule(boolean allow, int length, Pattern re) {
    }

    private static final Pattern LINE = Pattern.compile("^([a-zA-Z-]+)\\s*:\\s*(.*)$");

    private final Map<String, List<Rule>> groups;

    private Robots(Map<String, List<Rule>> groups) {
        this.groups = groups;
    }

    static Robots parse(String text) {
        Map<String, List<Rule>> groups = new HashMap<>();
        List<String> agents = new ArrayList<>();
        boolean inRules = false;
        for (String raw : (text == null ? "" : text).split("\\r\\n|\\r|\\n")) {
            String line = raw.replaceAll("#.*$", "").strip();
            Matcher m = LINE.matcher(line);
            if (!m.matches()) {
                continue;
            }
            String key = m.group(1).toLowerCase(Locale.ROOT);
            String value = m.group(2).strip();
            if (key.equals("user-agent")) {
                if (inRules) {
                    agents = new ArrayList<>();
                }
                inRules = false;
                String agent = value.toLowerCase(Locale.ROOT).split("/")[0].strip();
                if (!agent.isEmpty() && !agents.contains(agent)) {
                    agents.add(agent);
                }
                groups.computeIfAbsent(agent, a -> new ArrayList<>());
            } else if (key.equals("allow") || key.equals("disallow")) {
                inRules = true;
                if (agents.isEmpty() || (key.equals("disallow") && value.isEmpty())) {
                    continue;
                }
                Rule rule = new Rule(key.equals("allow"), value.length(), pattern(value.isEmpty() ? "/" : value));
                for (String agent : agents) {
                    groups.get(agent).add(rule);
                }
            }
        }
        return new Robots(groups);
    }

    private static Pattern pattern(String path) {
        boolean anchored = path.endsWith("$");
        String body = decode(anchored ? path.substring(0, path.length() - 1) : path);
        StringBuilder re = new StringBuilder("^");
        String[] parts = body.split("\\*", -1);
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                re.append(".*");
            }
            re.append(Pattern.quote(parts[i]));
        }
        return Pattern.compile(anchored ? re + "$" : re.toString());
    }

    private static String decode(String s) {
        try {
            return URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return s;
        }
    }

    /** Whether {@code agent} (a product token such as « ClaudeBot ») may fetch {@code url}. */
    boolean allows(String url, String agent) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            return false;
        }
        String path = decode((uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath())
                + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery()));
        if (path.equals("/robots.txt")) {
            return true;
        }
        List<Rule> rules = groups.getOrDefault(agent.toLowerCase(Locale.ROOT), groups.getOrDefault("*", List.of()));
        Rule best = null;
        for (Rule rule : rules) {
            if (!rule.re().matcher(path).find()) {
                continue;
            }
            if (best == null || rule.length() > best.length() || (rule.length() == best.length() && rule.allow() && !best.allow())) {
                best = rule;
            }
        }
        return best == null || best.allow();
    }
}
