package tn.nextrole.career.profile;

import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tn.nextrole.platform.security.ActorContext;
import tn.nextrole.platform.web.ApiException;
import tools.jackson.databind.JsonNode;

/** The signed-in candidate's profile. */
@RestController
@RequestMapping("/api/career/profile")
class ProfileController {

    private final ProfileService profiles;
    private final CvImport imports;

    ProfileController(ProfileService profiles, CvImport imports) {
        this.profiles = profiles;
        this.imports = imports;
    }

    private static UUID me() {
        return ActorContext.current().userId();
    }

    @GetMapping
    ProfileService.ProfileView get() {
        return profiles.get(me());
    }

    /** The whole document; unknown fields are dropped and every text is cut to size. */
    @PutMapping
    ProfileService.ProfileView save(@RequestBody JsonNode doc) {
        if (doc == null || !doc.isObject()) {
            throw ApiException.badRequest("bad_profile", "Profil illisible.");
        }
        return profiles.save(me(), doc);
    }

    /** A CV file (PDF or Word): what it would add to the profile. Nothing is saved yet. */
    @PostMapping(path = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    CvImport.Proposal read(@RequestParam("file") MultipartFile file) {
        return imports.read(me(), file);
    }

    /** The candidate accepts the proposal (possibly trimmed): merged into the profile. */
    @PostMapping("/import/accept")
    ProfileService.ProfileView accept(@RequestBody JsonNode proposal) {
        if (proposal == null || !proposal.isObject()) {
            throw ApiException.badRequest("bad_proposal", "Proposition illisible.");
        }
        return profiles.add(me(), proposal, "cv");
    }
}
