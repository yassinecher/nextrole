package tn.nextrole.career.profile;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** The candidate's profile (S26, S27, S50): one document, cleaned on every save. */
@Service
public class ProfileService {

    /** @param completion from 0 to 100, what S22 and S26 show */
    public record ProfileView(JsonNode doc, int completion, OffsetDateTime onboardingDoneAt, OffsetDateTime updatedAt) {
    }

    private final ProfileRepository repo;

    ProfileService(ProfileRepository repo) {
        this.repo = repo;
    }

    public ProfileView get(UUID userId) {
        return repo.find(userId)
                .map(r -> view(r.doc(), r.onboardingDoneAt(), r.updatedAt()))
                .orElseGet(() -> view(ProfileDoc.empty(), null, null));
    }

    public JsonNode doc(UUID userId) {
        return repo.find(userId).map(r -> (JsonNode) ProfileDoc.clean(r.doc())).orElseGet(ProfileDoc::empty);
    }

    @Transactional
    public ProfileView save(UUID userId, JsonNode doc) {
        repo.save(userId, ProfileDoc.saved(doc(userId), doc));
        return get(userId);
    }

    /** Adds what the candidate accepted from one answer of the interview. */
    @Transactional
    public ProfileView add(UUID userId, JsonNode proposal, String source) {
        ObjectNode merged = ProfileDoc.merge(doc(userId), proposal, source);
        repo.save(userId, merged);
        return get(userId);
    }

    @Transactional
    public void onboardingDone(UUID userId) {
        repo.onboardingDone(userId);
    }

    private static ProfileView view(JsonNode doc, OffsetDateTime onboardingDoneAt, OffsetDateTime updatedAt) {
        ObjectNode clean = ProfileDoc.clean(doc);
        return new ProfileView(clean, ProfileDoc.completion(clean), onboardingDoneAt, updatedAt);
    }
}
