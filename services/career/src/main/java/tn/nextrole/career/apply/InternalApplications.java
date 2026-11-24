package tn.nextrole.career.apply;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.platform.db.Rls;
import tn.nextrole.platform.web.InternalKey;

/**
 * coach reads the applications a candidate shares with their coach, offer by offer (S42). coach checks
 * the share before calling and sends only the shared ids. Never the notes, the CV or the letter.
 */
@RestController
@RequestMapping("/internal/applications")
class InternalApplications {

    record SharedOffer(UUID id, String title, String company, String city, String stage, String stageLabel,
                       LocalDate sentAt, String nextLabel, OffsetDateTime nextAt, String text) {
    }

    private final ApplicationRepository repo;
    private final Rls rls;
    private final InternalKey key;

    InternalApplications(ApplicationRepository repo, Rls rls, InternalKey key) {
        this.repo = repo;
        this.rls = rls;
        this.key = key;
    }

    @GetMapping("/{userId}")
    List<SharedOffer> shared(@RequestHeader(name = InternalKey.HEADER, required = false) String presented,
                             @PathVariable UUID userId, @RequestParam(name = "ids", required = false) List<UUID> ids) {
        key.require(presented);
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        Set<UUID> wanted = Set.copyOf(ids.subList(0, Math.min(ids.size(), 20)));
        return rls.asSystem(() -> repo.list(userId)).stream()
                .filter(a -> wanted.contains(a.id()))
                .map(a -> new SharedOffer(a.id(), a.title(), a.company(), a.city(), a.stage(),
                        ApplicationService.STAGE_LABELS.get(a.stage()), a.sentAt(),
                        a.nextKind() == null ? null : ApplicationService.NEXT_LABELS.get(a.nextKind()), a.nextAt(),
                        a.text() == null ? null : a.text().length() > 3000 ? a.text().substring(0, 3000) + "…" : a.text()))
                .toList();
    }
}
