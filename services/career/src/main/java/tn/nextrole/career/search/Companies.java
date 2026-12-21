package tn.nextrole.career.search;

import java.util.Set;
import java.util.regex.Pattern;
import tn.nextrole.career.apply.Facts;

/** One way to write a company's name, so that its offers are recognised whatever the site that publishes them. Pure. */
public final class Companies {

    private static final Pattern LEGAL_FORM = Pattern.compile("\\b(?:sarl|suarl|sa|sas|ste|societe|ltd|llc|inc|gmbh|group|groupe)\\b");
    /** Names that name nobody: their offers never belong together. */
    private static final Set<String> UNNAMED = Set.of("", "confidentiel", "confidentielle", "entreprise confidentielle", "confidential",
            "anonyme", "entreprise anonyme", "entreprise", "recruteur", "non precise", "client", "notre client", "company",
            // A job board that publishes for a client it does not name: its own addresses sell ads, they do not recruit
            "keejob", "tanitjobs", "tunisietravail", "tunisie travail", "emploi tn", "emploitunisie", "linkedin", "indeed", "bayt",
            "optioncarriere", "jobi tn", "farojob", "welcometothejungle", "welcome to the jungle");

    /** The domains of job boards and social networks: an address there is never an employer's. */
    private static final Pattern BOARD_DOMAIN = Pattern.compile(
            "(?:^|\\.)(?:keejob|tanitjobs|tunisietravail|emploi|emploitunisie|linkedin|indeed|bayt|optioncarriere|farojob|jobi|glassdoor|welcometothejungle|facebook|google)\\.");

    /** True for a page of a job board or a social network (« https://www.keejob.com/offres-emploi/1/ »). */
    public static boolean boardPage(String url) {
        try {
            String host = url == null ? null : java.net.URI.create(url.strip()).getHost();
            return host != null && BOARD_DOMAIN.matcher(host.toLowerCase(java.util.Locale.ROOT)).find();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** True for an address of a job board or a social network (« inforecruteur@keejob.com »). */
    public static boolean boardAddress(String email) {
        if (email == null || !email.contains("@")) {
            return false;
        }
        return BOARD_DOMAIN.matcher(email.substring(email.indexOf('@') + 1).toLowerCase(java.util.Locale.ROOT)).find();
    }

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
