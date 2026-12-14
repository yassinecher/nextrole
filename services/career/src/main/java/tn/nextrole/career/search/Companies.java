package tn.nextrole.career.search;

import java.util.Set;
import java.util.regex.Pattern;
import tn.nextrole.career.apply.Facts;

/** One way to write a company's name, so that its offers are recognised whatever the site that publishes them. Pure. */
public final class Companies {

    private static final Pattern LEGAL_FORM = Pattern.compile("\\b(?:sarl|suarl|sa|sas|ste|societe|ltd|llc|inc|gmbh|group|groupe)\\b");
    /** Names that name nobody: their offers never belong together. */
    private static final Set<String> UNNAMED = Set.of("", "confidentiel", "confidentielle", "entreprise confidentielle", "confidential",
            "anonyme", "entreprise anonyme", "entreprise", "recruteur", "non precise", "client", "notre client", "company");

    private Companies() {
    }

    /** « Vermeg SA », « VERMEG Tunisie » → « vermeg »; « Tunisie Telecom » keeps its name. */
    public static String key(String name) {
        String n = LEGAL_FORM.matcher(Facts.norm(name).replaceAll("\\b([a-z])\\.", "$1").replaceAll("[^a-z0-9]+", " ")).replaceAll(" ")
                .replaceAll("\\s+", " ").strip();
        String short_ = n.replaceAll(" (?:tunisie|tunisia|tn)$", "").strip();
        String key = short_.isEmpty() ? n : short_;
        return key.length() > 160 ? key.substring(0, 160).strip() : key;
    }

    /** False for « Entreprise anonyme » and the like. */
    public static boolean named(String key) {
        return key != null && key.length() >= 2 && !UNNAMED.contains(key);
    }
}
