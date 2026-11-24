package tn.nextrole.career.profile;

import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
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

    ProfileController(ProfileService profiles) {
        this.profiles = profiles;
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
}
