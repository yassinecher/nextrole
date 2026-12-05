package tn.nextrole.career.context;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.platform.security.ActorContext;

/**
 * The shared context of the signed-in candidate, as the AIs read it: what they look for and what they
 * did, without any name, e-mail, phone or link. coach reads it with the candidate's own token to write
 * practice questions from the real experiences, skills and target role; the voice call reads the words,
 * so that « Spring Boot » is not heard « Sprint Boot ».
 */
@RestController
@RequestMapping("/api/career/context")
class ContextController {

    private final CandidateContext context;

    ContextController(CandidateContext context) {
        this.context = context;
    }

    @GetMapping
    Map<String, Object> mine(@RequestParam(name = "lang", required = false) String lang) {
        CandidateContext.Context c = context.of(ActorContext.current().userId(), "en".equals(lang) ? "en" : "fr");
        return Map.of("profile", c.text(CandidateContext.PROFILE), "goals", c.goals(), "words", c.words());
    }
}
