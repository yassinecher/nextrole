package tn.nextrole.career;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tn.nextrole.platform.test.ServiceIntegrationTest;

/** Lot CV-2: the optional photo of the CV, JPEG or PNG of 300 KB at most, one per candidate. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ServiceIntegrationTest.Support.class)
class PhotoFlowTest extends ServiceIntegrationTest {

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        database(registry, "career");
        registry.add("career.search.auto-when-empty", () -> "false");
        registry.add("career.apify.token", () -> "");
    }

    @Test
    void aCandidateAddsReplacesAndRemovesTheirPhoto() {
        String token = bearer(UUID.randomUUID(), "candidate", "career");
        assertThat(read(get("/api/career/photo", token)).get("photo").isNull()).isTrue();

        byte[] png = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R'};
        var saved = upload("/api/career/photo", "file", "moi.png", png, token);
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
        assertThat(read(saved).get("photo").asString()).startsWith("data:image/png;base64,");
        assertThat(read(get("/api/career/photo", token)).get("photo").asString()).startsWith("data:image/png;base64,");

        byte[] jpeg = new byte[1000];
        jpeg[0] = (byte) 0xFF;
        jpeg[1] = (byte) 0xD8;
        jpeg[2] = (byte) 0xFF;
        assertThat(read(upload("/api/career/photo", "file", "moi.jpg", jpeg, token)).get("photo").asString())
                .startsWith("data:image/jpeg;base64,");

        // Nobody else sees it
        assertThat(read(get("/api/career/photo", bearer(UUID.randomUUID(), "candidate", "career"))).get("photo").isNull()).isTrue();

        // Too big, or not a JPEG/PNG whatever its name: refused, and the photo stays
        var tooBig = upload("/api/career/photo", "file", "moi.jpg", Arrays.copyOf(jpeg, 300 * 1024 + 1), token);
        assertThat(tooBig.statusCode()).isEqualTo(400);
        assertThat(tooBig.body()).contains("photo_too_big");
        var gif = upload("/api/career/photo", "file", "moi.png", "GIF89a....".getBytes(StandardCharsets.US_ASCII), token);
        assertThat(gif.statusCode()).isEqualTo(400);
        assertThat(gif.body()).contains("photo_type");
        assertThat(read(get("/api/career/photo", token)).get("photo").asString()).startsWith("data:image/jpeg;base64,");

        assertThat(delete("/api/career/photo", token).statusCode()).isEqualTo(204);
        assertThat(read(get("/api/career/photo", token)).get("photo").isNull()).isTrue();
    }
}
