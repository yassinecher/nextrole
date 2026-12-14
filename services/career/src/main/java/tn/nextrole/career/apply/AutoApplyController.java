package tn.nextrole.career.apply;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tn.nextrole.platform.security.ActorContext;
import tn.nextrole.platform.web.ApiException;
import tn.nextrole.platform.web.RateLimiter;

/** « Candidatures automatiques »: the person's settings, their CV as a PDF, the daily run and what waits for them. */
@RestController
@RequestMapping("/api/career/auto-apply")
class AutoApplyController {

    record SettingsBody(@NotNull Boolean enabled, @NotNull @Pattern(regexp = "review|auto") String mode,
                        @NotNull @Min(1) @Max(10) Integer perDay, @NotNull @Min(0) @Max(23) Integer hour,
                        @NotNull @Pattern(regexp = "tunisia|all") String zone, @NotNull Boolean withoutEmail,
                        @NotNull @Size(max = 20) List<@NotNull @Size(max = 200) String> keywords,
                        @NotNull @Size(max = 20) List<@NotNull @Size(max = 200) String> cities,
                        @NotNull @Size(max = 10) List<@NotNull @Size(max = 20) String> contracts,
                        @NotNull @Pattern(regexp = "offer|fr|en") String lang) {
    }

    /** What is left out stays as it was prepared. */
    record MailBody(@Size(max = 254) String to, @Size(max = 200) String subject, @Size(max = 8000) String body) {
    }

    private static final int MAX_PDF = 2 * 1024 * 1024;
    private static final int MAX_PAGES = 10;

    private final AutoApplyService service;
    private final RateLimiter limits;

    AutoApplyController(AutoApplyService service, RateLimiter limits) {
        this.service = service;
        this.limits = limits;
    }

    private static UUID me() {
        return ActorContext.current().userId();
    }

    @GetMapping
    AutoApplyService.View view() {
        return service.view(me());
    }

    @PutMapping
    AutoApplyService.View save(@Valid @RequestBody SettingsBody b) {
        limits.check("auto-apply-save:" + me(), 60, Duration.ofHours(1));
        return service.save(me(), new AutoApplyRepository.Settings(b.enabled(), b.mode(), b.perDay(), b.hour(), b.zone(), b.withoutEmail(),
                b.keywords(), b.cities(), b.contracts(), b.lang()));
    }

    @PostMapping("/cv")
    AutoApplyService.View putCv(@RequestParam("file") MultipartFile file) throws IOException {
        limits.check("auto-apply-cv:" + me(), 20, Duration.ofHours(1));
        if (file.getSize() > MAX_PDF) {
            throw ApiException.badRequest("pdf_too_big", "Le fichier dépasse 2 Mo : enregistrez un PDF plus léger.");
        }
        byte[] bytes = file.getBytes();
        check(bytes);
        return service.savePdf(me(), fileName(file.getOriginalFilename()), bytes);
    }

    @GetMapping("/cv")
    ResponseEntity<byte[]> cv() {
        AutoApplyRepository.Pdf pdf = service.pdf(me());
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(pdf.name(), StandardCharsets.UTF_8).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(pdf.bytes());
    }

    @DeleteMapping("/cv")
    AutoApplyService.View deleteCv() {
        return service.deletePdf(me());
    }

    /** « Lancer maintenant »: answers at once, the page then follows {@code running}. */
    @PostMapping("/run")
    @ResponseStatus(HttpStatus.ACCEPTED)
    AutoApplyService.View run() {
        limits.check("auto-apply-run:" + me(), 6, Duration.ofHours(1));
        return service.runNow(me());
    }

    @GetMapping("/items")
    List<AutoApplyRepository.Item> items() {
        return service.items(me());
    }

    @PostMapping("/items/{id}/send")
    AutoApplyRepository.Item send(@PathVariable UUID id, @Valid @RequestBody(required = false) MailBody b) {
        limits.check("auto-apply-send:" + me(), 40, Duration.ofHours(1));
        return b == null ? service.send(me(), id, null, null, null) : service.send(me(), id, b.to(), b.subject(), b.body());
    }

    @PostMapping("/items/{id}/applied")
    AutoApplyRepository.Item applied(@PathVariable UUID id) {
        return service.applied(me(), id);
    }

    @PostMapping("/items/{id}/skip")
    AutoApplyRepository.Item skip(@PathVariable UUID id) {
        return service.skip(me(), id);
    }

    /** A recruiter must be able to open it: a real PDF, with no password, of a reasonable length. */
    private static void check(byte[] bytes) {
        if (bytes.length < 5 || !"%PDF-".equals(new String(bytes, 0, 5, StandardCharsets.US_ASCII))) {
            throw ApiException.badRequest("not_a_pdf", "Ce fichier n’est pas un PDF.");
        }
        try (PDDocument pdf = Loader.loadPDF(bytes)) {
            if (pdf.getNumberOfPages() < 1 || pdf.getNumberOfPages() > MAX_PAGES) {
                throw ApiException.badRequest("pdf_pages", "Un CV fait entre 1 et " + MAX_PAGES + " pages.");
            }
        } catch (IOException e) {
            throw ApiException.badRequest("pdf_unreadable", "Ce PDF ne s’ouvre pas. Est-il protégé par un mot de passe ou abîmé ?");
        }
    }

    /** The name the recruiter sees: the person's own, without a path or odd characters. */
    static String fileName(String given) {
        String name = (given == null ? "" : given).replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("(?i)\\.pdf$", "").replaceAll("[\\p{Cntrl}\"<>:|?*]+", " ")
                .replaceAll("\\s+", " ").strip();
        if (name.length() > 120) {
            name = name.substring(0, 120).strip();
        }
        return (name.isEmpty() ? "CV" : name) + ".pdf";
    }
}
