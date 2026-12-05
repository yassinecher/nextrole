package tn.nextrole.career.growth;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tn.nextrole.career.apply.Facts;
import tn.nextrole.career.search.MarketOffers;

/**
 * What the market asks for a role, counted on the offers indexed by nextrole only (lot CV-3), and what
 * the candidate's CV and profile do not prove yet. No AI and no statistic from elsewhere: each figure
 * is « asked in N offers out of M ». Pure functions, tested alone.
 */
public final class Market {

    /** Offers read: the last 60 days. */
    public static final int DAYS = 60;
    /** Below this many matching offers, the figures say little: the page says so. */
    public static final int ENOUGH = 10;
    static final int MAX_SKILLS = 30;
    static final int EXAMPLES = 3;

    private Market() {
    }

    /** An offer as the pages link it. */
    public record OfferRef(String id, String title, String company, String source, String url) {
        static OfferRef of(MarketOffers.Offer o) {
            return new OfferRef(o.id().toString(), o.title(), o.company() == null ? "" : o.company(), o.source(), o.url());
        }
    }

    /** One skill: how many of the matching offers ask for it, and a few of them. */
    public record SkillCount(String skill, int offers, int percent, List<OfferRef> examples) {
    }

    /**
     * @param offers  how many offers fit the roles (the same offer on several sites counted once)
     * @param enough  false when there are too few offers for the figures to mean much
     */
    public record Needs(List<String> roles, int days, int offers, boolean enough, List<SkillCount> skills, String note) {
    }

    /** One gap: a skill the market asks for that the CV and the profile do not show. */
    public record Gap(String skill, int offers, int percent, List<OfferRef> examples, List<String> catalogue) {
    }

    public record Gaps(Needs needs, List<SkillCount> proven, List<Gap> gaps, boolean noBackground, String note) {
    }

    /** The skills the offers ask for, the most asked first. */
    public static Needs needs(List<String> roles, List<MarketOffers.Offer> offers) {
        Facts.Terms terms = Facts.terms(Facts.vocabulary(List.of()));
        Map<String, List<MarketOffers.Offer>> bySkill = new LinkedHashMap<>();
        for (MarketOffers.Offer o : offers) {
            // With no candidate text, every skill the offer names is « missing »: that list is what it asks for
            for (String skill : Facts.match(o.facts(), o.title(), "", List.of(), terms).missing()) {
                bySkill.computeIfAbsent(skill, k -> new ArrayList<>()).add(o);
            }
        }
        int total = offers.size();
        List<SkillCount> skills = bySkill.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<String, List<MarketOffers.Offer>> e) -> -e.getValue().size())
                        .thenComparing(Map.Entry::getKey))
                .limit(MAX_SKILLS)
                .map(e -> new SkillCount(e.getKey(), e.getValue().size(), percent(e.getValue().size(), total),
                        e.getValue().stream().sorted(Comparator.comparing(MarketOffers.Offer::day).reversed())
                                .limit(EXAMPLES).map(OfferRef::of).toList()))
                .toList();
        boolean enough = total >= ENOUGH;
        String note;
        if (roles.isEmpty()) {
            note = "Indiquez d’abord le poste visé dans votre profil ou dans un CV.";
        } else if (total == 0) {
            note = "Aucune offre de ce poste dans nextrole ces " + DAYS + " derniers jours : pas de chiffres à montrer.";
        } else if (!enough) {
            note = "Seulement " + total + " offre" + (total > 1 ? "s" : "") + " de ce poste ces " + DAYS
                    + " derniers jours : c’est trop peu pour tirer une tendance. Les chiffres sont donnés à titre indicatif.";
        } else {
            note = "Compté sur " + total + " offres ouvertes indexées par nextrole ces " + DAYS + " derniers jours.";
        }
        return new Needs(List.copyOf(roles), DAYS, total, enough, skills, note);
    }

    /**
     * The market's skills that {@code background} (the CV and the profile, as {@code CandidateContext}
     * writes them) does not name, the most asked first; and the ones it names.
     */
    public static Gaps gaps(Needs needs, String background, Catalog catalog) {
        String text = background == null ? "" : background;
        List<SkillCount> proven = new ArrayList<>();
        List<Gap> gaps = new ArrayList<>();
        for (SkillCount s : needs.skills()) {
            if (Facts.has(text, s.skill())) {
                proven.add(s);
            } else {
                gaps.add(new Gap(s.skill(), s.offers(), s.percent(), s.examples(),
                        catalog.forSkill(s.skill()).stream().map(Catalog.Entry::id).limit(4).toList()));
            }
        }
        boolean noBackground = text.isBlank();
        String note = noBackground
                ? "Votre CV et votre profil sont vides : tout semble manquer. Remplissez-les pour un vrai bilan."
                : needs.note();
        return new Gaps(needs, proven, gaps, noBackground, note);
    }

    static int percent(int part, int total) {
        return total == 0 ? 0 : (int) Math.round(part * 100.0 / total);
    }
}
