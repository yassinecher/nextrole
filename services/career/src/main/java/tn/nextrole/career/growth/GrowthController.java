package tn.nextrole.career.growth;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.platform.security.ActorContext;

/** « Progresser » (lot CV-3): the market's needs, my gaps, the catalogue and my roadmap. */
@RestController
@RequestMapping("/api/career/growth")
class GrowthController {

    record BuildRequest(UUID cvId) {
    }

    record StatusRequest(String status) {
    }

    record ProfileRequest(boolean accept, String title, String org, String text, List<String> skills) {
    }

    private final GrowthService growth;
    private final Catalog catalog;

    GrowthController(GrowthService growth, Catalog catalog) {
        this.growth = growth;
        this.catalog = catalog;
    }

    @GetMapping("/targets")
    List<GrowthService.Target> targets() {
        return growth.targets(me());
    }

    @GetMapping("/market")
    Market.Needs market(@RequestParam(required = false) UUID cv) {
        return growth.needs(me(), cv);
    }

    @GetMapping("/gaps")
    Market.Gaps gaps(@RequestParam(required = false) UUID cv) {
        return growth.gaps(me(), cv);
    }

    @GetMapping("/catalogue")
    Map<String, Object> catalogue() {
        return Map.of("entries", catalog.all(), "kinds", Map.of("certification", Catalog.Kind.certification.label,
                "training", Catalog.Kind.training.label, "path", Catalog.Kind.path.label, "completion", Catalog.Kind.completion.label));
    }

    @GetMapping("/plan")
    ResponseEntity<GrowthService.PlanView> plan() {
        GrowthService.PlanView plan = growth.plan(me());
        return plan == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(plan);
    }

    @PostMapping("/plan")
    GrowthService.PlanView build(@RequestBody(required = false) BuildRequest request) {
        return growth.build(me(), request == null ? null : request.cvId());
    }

    @PatchMapping("/plan/items/{id}")
    GrowthService.ItemView status(@PathVariable UUID id, @RequestBody StatusRequest request) {
        return growth.status(me(), id, request.status() == null ? "" : request.status());
    }

    @PostMapping("/plan/items/{id}/profile")
    GrowthService.ItemView profile(@PathVariable UUID id, @RequestBody ProfileRequest request) {
        return growth.answer(me(), id, request.accept(),
                new GrowthService.Proposal(null, request.title(), request.org(), request.text(), request.skills()));
    }

    private static UUID me() {
        return ActorContext.current().userId();
    }
}
