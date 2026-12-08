package tn.nextrole.career.cv.review;

import java.util.List;
import tn.nextrole.career.cv.CvTree;
import tools.jackson.databind.JsonNode;

/** The code's checks of a CV, for the career assistant: the findings only, most important first, and the scores by area. */
public final class CvChecks {

    public record Finding(String area, String priority, String text) {
    }

    public record Result(List<Finding> findings, int content, int presentation, int ats, int relevance, int words) {
    }

    private CvChecks() {
    }

    public static Result run(JsonNode tree, String lang, String targetRole) {
        ReviewChecks.Result r = ReviewChecks.run(CvTree.clean(tree), "en".equals(lang) ? "en" : "fr", targetRole);
        List<Finding> findings = r.findings().stream().map(f -> new Finding(f.area(), f.priority(), f.text())).toList();
        return new Result(findings, r.score("content"), r.score("presentation"), r.score("ats"), r.score("relevance"), r.words());
    }
}
