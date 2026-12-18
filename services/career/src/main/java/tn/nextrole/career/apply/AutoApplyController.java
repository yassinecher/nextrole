package tn.nextrole.career.apply;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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

/**
 * « Candidatures automatiques »: the person's choices, the daily search, the applications it prepared with their CV and letter,
 * what they approve, what is planned and what left, the offers left aside and the overview.
 */
@RestController
@RequestMapping("/api/career/auto-apply")
class AutoApplyController {

    record SettingsBody(@NotNull Boolean enabled, @NotNull @Pattern(regexp = "review|auto") String mode,
                        @NotNull @Min(1) @Max(10) Integer perDay, @NotNull @Min(0) @Max(23) Integer hour,
                        @NotNull @Pattern(regexp = "tunisia|all") String zone, @NotNull Boolean withoutEmail,
                        @NotNull @Size(max = 20) List<@NotNull @Size(max = 200) String> keywords,
                        @NotNull @Size(max = 20) List<@NotNull @Size(max = 200) String> cities,
                        @NotNull @Size(max = 10) List<@NotNull @Size(max = 20) String> contracts,
                        @NotNull @Pattern(regexp = "offer|fr|en") String lang,
                        @NotNull @Size(max = 20) List<@NotNull @Size(max = 200) String> excluded,
                        @NotNull @Size(max = 5) List<@NotNull @Size(max = 20) String> modes,
                        @NotNull @Pattern(regexp = "any|full|part") String hours,
                        @NotNull @Min(7) @Max(18) Integer fromHour, @NotNull @Min(8) @Max(20) Integer toHour,
                        @NotNull @Size(min = 1, max = 7) List<@NotNull @Min(1) @Max(7) Integer> days,
                        @NotNull @Size(min = 3, max = 60) String timezone, @NotNull @Min(1) @Max(3) Integer perCompany,
                        @NotNull @Pattern(regexp = "tailored|file") String cvMode, @NotNull Boolean report,
                        Boolean spontaneous) {
    }

    /** What is left out stays as it was prepared; an empty letter: none goes with the mail. */
    record MailBody(@Size(max = 254) String to, @Size(max = 200) String subject, @Size(max = 8000) String body, @Size(max = 6000) String letter) {

        static AutoApplyService.Edit edit(MailBody b) {
            return b == null ? AutoApplyService.Edit.NONE : new AutoApplyService.Edit(b.to(), b.subject(), b.body(), b.letter());
        }
    }

    /** email: a recruitment address the person found themself. */
    record TalkBody(@NotBlank @Size(max = Talk.MAX_TEXT) String text, @Pattern(regexp = "cv|letter|both") String parts) {
    }

    record AddressBody(@Size(max = 254) String email) {
    }

    record IdsBody(@NotNull @Size(min = 1, max = 30) List<@NotNull UUID> ids) {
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
                b.keywords(), b.cities(), b.contracts(), b.lang(), b.excluded(), b.modes(), b.hours(), b.fromHour(), b.toHour(), b.days(),
                b.timezone(), b.perCompany(), b.cvMode(), b.report(), Boolean.TRUE.equals(b.spontaneous())));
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
        return file(service.pdf(me()), ContentDisposition.attachment());
    }

    private static ResponseEntity<byte[]> file(AutoApplyRepository.Pdf pdf, ContentDisposition.Builder how) {
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, how.filename(pdf.name(), StandardCharsets.UTF_8).build().toString())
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

    /** The searches made, the last first. */
    @GetMapping("/runs")
    List<AutoApplyRepository.Run> runs() {
        return service.runs(me());
    }

    /** « Écartées »: the offers looked at and left aside, with the reason. */
    @GetMapping("/left")
    List<AutoApplyRepository.Left> left() {
        return service.left(me());
    }

    @GetMapping("/overview")
    AutoApplyService.Overview overview() {
        return service.overview(me());
    }

    /** « Préparer une candidature » for one offer: its CV, its letter and its mail, which wait for the person. */
    @PostMapping("/offers/{jobId}")
    AutoApplyRepository.Item prepare(@PathVariable UUID jobId, @Valid @RequestBody(required = false) AddressBody b) {
        limits.check("auto-apply-one:" + me(), 15, Duration.ofHours(1));
        return service.prepare(me(), jobId, b == null ? null : b.email());
    }

    /** « Envoyer avec mon Gmail » for an application of « Candidatures »: it joins the queue and waits for the person's yes. */
    @PostMapping("/applications/{applicationId}")
    AutoApplyRepository.Item queue(@PathVariable UUID applicationId, @Valid @RequestBody(required = false) AddressBody b) {
        limits.check("auto-apply-one:" + me(), 15, Duration.ofHours(1));
        return service.queue(me(), applicationId, b == null ? null : b.email());
    }

    /** The CV and the letter exactly as they leave (or as they left). */
    @GetMapping("/items/{id}/cv.pdf")
    ResponseEntity<byte[]> itemCv(@PathVariable UUID id) {
        return file(service.cvOf(id), ContentDisposition.inline());
    }

    @GetMapping("/items/{id}/letter.pdf")
    ResponseEntity<byte[]> itemLetter(@PathVariable UUID id) {
        return file(service.letterOf(id), ContentDisposition.inline());
    }

    @PutMapping("/items/{id}")
    AutoApplyRepository.Item edit(@PathVariable UUID id, @Valid @RequestBody MailBody b) {
        limits.check("auto-apply-edit:" + me(), 120, Duration.ofHours(1));
        return service.edit(me(), id, MailBody.edit(b));
    }

    /** The person's yes: the mail leaves in their hours. */
    @PostMapping("/items/{id}/approve")
    AutoApplyRepository.Item approve(@PathVariable UUID id, @Valid @RequestBody(required = false) MailBody b) {
        limits.check("auto-apply-send:" + me(), 60, Duration.ofHours(1));
        return service.approve(me(), id, MailBody.edit(b));
    }

    @PostMapping("/items/approve")
    List<AutoApplyRepository.Item> approve(@Valid @RequestBody IdsBody b) {
        limits.check("auto-apply-send:" + me(), 60, Duration.ofHours(1));
        return service.approve(me(), b.ids());
    }

    @PostMapping("/items/{id}/remake")
    AutoApplyRepository.Item remake(@PathVariable UUID id) {
        limits.check("auto-apply-one:" + me(), 15, Duration.ofHours(1));
        return service.remake(me(), id);
    }

    /** « Retravailler avec l’IA »: what the person wants changed; the CV, the letter and the e-mail are made again with it. */
    @PostMapping("/items/{id}/talk")
    AutoApplyRepository.Item talk(@PathVariable UUID id, @Valid @RequestBody TalkBody b) {
        limits.check("auto-apply-talk:" + me(), 30, Duration.ofHours(1));
        return service.talk(me(), id, b.text(), b.parts());
    }

    record ConfirmBody(@NotBlank @Size(max = 200) String word) {
    }

    /** « C’est vrai pour moi »: the word joins the person's skills, and is no longer marked. */
    @PostMapping("/items/{id}/confirm")
    AutoApplyRepository.Item confirm(@PathVariable UUID id, @Valid @RequestBody ConfirmBody b) {
        limits.check("auto-apply-talk:" + me(), 30, Duration.ofHours(1));
        return service.confirm(me(), id, b.word());
    }

    /** « Améliorer jusqu’à 90 % »: a few AI answers, the best version stays. */
    @PostMapping("/items/{id}/polish")
    AutoApplyRepository.Item polish(@PathVariable UUID id) {
        limits.check("auto-apply-talk:" + me(), 30, Duration.ofHours(1));
        return service.polish(me(), id);
    }

    /** « J’ai trouvé une adresse » for an offer prepared without one. */
    @PostMapping("/items/{id}/address")
    AutoApplyRepository.Item address(@PathVariable UUID id, @Valid @RequestBody AddressBody b) {
        limits.check("auto-apply-one:" + me(), 15, Duration.ofHours(1));
        return service.addressed(me(), id, b.email());
    }

    @PostMapping("/items/{id}/hold")
    AutoApplyRepository.Item hold(@PathVariable UUID id) {
        return service.hold(id);
    }

    @PostMapping("/items/{id}/send")
    AutoApplyRepository.Item send(@PathVariable UUID id, @Valid @RequestBody(required = false) MailBody b) {
        limits.check("auto-apply-send:" + me(), 60, Duration.ofHours(1));
        return service.send(me(), id, MailBody.edit(b));
    }

    /** « Le mail est revenu »: the address does not work. */
    @PostMapping("/items/{id}/bounced")
    AutoApplyRepository.Item bounced(@PathVariable UUID id) {
        return service.bounced(me(), id);
    }

    @PostMapping("/items/{id}/applied")
    AutoApplyRepository.Item applied(@PathVariable UUID id) {
        return service.applied(me(), id);
    }

    @PostMapping("/items/{id}/restore")
    AutoApplyRepository.Item restore(@PathVariable UUID id) {
        return service.restore(me(), id);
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
