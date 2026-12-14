package tn.nextrole.career.apply;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.platform.security.ActorContext;

/** The file of a company and « Candidature spontanée » ({@link CompanyFiles}). */
@RestController
@RequestMapping("/api/career/companies")
class CompanyController {

    record NameBody(@NotBlank @Size(max = 200) String name) {
    }

    /** title: one of the person's jobs; null: the one that fits best. email: an address they found themself, or null. */
    record WriteBody(@Size(max = 200) String title, @Size(max = 254) String email) {
    }

    private final CompanyFiles files;

    CompanyController(CompanyFiles files) {
        this.files = files;
    }

    private static UUID me() {
        return ActorContext.current().userId();
    }

    @GetMapping("/{slug}")
    CompanyFiles.CompanyFile file(@PathVariable String slug) {
        return files.file(me(), slug);
    }

    /** A company by its name, with or without an offer in nextrole. */
    @PostMapping("/look")
    CompanyFiles.CompanyFile look(@Valid @RequestBody NameBody b) {
        return files.look(me(), b.name());
    }

    @PostMapping("/{slug}/look")
    CompanyFiles.CompanyFile lookAgain(@PathVariable String slug) {
        return files.lookAgain(me(), slug);
    }

    /** The spontaneous application, which waits for the person like the others. */
    @PostMapping("/{slug}/write")
    AutoApplyRepository.Item write(@PathVariable String slug, @Valid @RequestBody(required = false) WriteBody b) {
        return files.write(me(), slug, b == null || b.title() == null || b.title().isBlank() ? null : b.title(), b == null ? null : b.email());
    }
}
