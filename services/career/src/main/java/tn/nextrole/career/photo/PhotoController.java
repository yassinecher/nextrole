package tn.nextrole.career.photo;

import java.io.IOException;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tn.nextrole.platform.security.ActorContext;
import tn.nextrole.platform.web.ApiException;

/**
 * The candidate's photo for the CV (lot CV-2), optional: JPEG or PNG, 300 KB at most. The type is
 * read from the file's first bytes, not from its name. The photo is never sent to the AI.
 */
@RestController
@RequestMapping("/api/career/photo")
class PhotoController {

    static final int MAX_BYTES = 300 * 1024;
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

    private final PhotoRepository photos;

    PhotoController(PhotoRepository photos) {
        this.photos = photos;
    }

    private static UUID me() {
        return ActorContext.current().userId();
    }

    /** {@code photo}: a data URL to show in the CV, or null when there is none. */
    @GetMapping
    Map<String, String> get() {
        Map<String, String> out = new HashMap<>();
        out.put("photo", photos.find(me()).map(PhotoController::dataUrl).orElse(null));
        return out;
    }

    @PostMapping
    Map<String, String> put(@RequestParam("file") MultipartFile file) throws IOException {
        byte[] bytes = file.getBytes();
        if (bytes.length == 0) {
            throw ApiException.badRequest("photo_empty", "Le fichier est vide.");
        }
        if (bytes.length > MAX_BYTES) {
            throw ApiException.badRequest("photo_too_big", "La photo dépasse 300 Ko : réduisez-la puis réessayez.");
        }
        String mime = startsWith(bytes, JPEG) ? "image/jpeg" : startsWith(bytes, PNG) ? "image/png" : null;
        if (mime == null) {
            throw ApiException.badRequest("photo_type", "La photo doit être une image JPEG ou PNG.");
        }
        PhotoRepository.Photo photo = new PhotoRepository.Photo(mime, bytes);
        photos.put(me(), photo);
        return Map.of("photo", dataUrl(photo));
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete() {
        photos.delete(me());
    }

    private static String dataUrl(PhotoRepository.Photo p) {
        return "data:" + p.mime() + ";base64," + Base64.getEncoder().encodeToString(p.bytes());
    }

    private static boolean startsWith(byte[] bytes, byte[] head) {
        return bytes.length >= head.length && Arrays.equals(bytes, 0, head.length, head, 0, head.length);
    }
}
