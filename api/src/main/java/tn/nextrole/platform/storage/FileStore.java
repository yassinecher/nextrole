package tn.nextrole.platform.storage;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.springframework.stereotype.Component;
import tn.nextrole.platform.PlatformProperties;

/** Files on local disk, under one root, never served directly. Paths are checked to stay inside it. */
@Component
public class FileStore {

    private final Path root;

    public FileStore(PlatformProperties properties) {
        this.root = Path.of(properties.storageDir()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(root);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot create the storage folder " + root, e);
        }
    }

    public Path resolve(String relative) {
        Path path = root.resolve(relative).normalize();
        if (!path.startsWith(root) || path.equals(root)) {
            throw new IllegalArgumentException("Path outside the storage folder");
        }
        return path;
    }

    /** Writes through a temporary file, so a half-written file never has the final name. */
    public long save(String relative, InputStream in) throws IOException {
        Path target = resolve(relative);
        Files.createDirectories(target.getParent());
        Path part = target.resolveSibling(target.getFileName() + ".part");
        long size = Files.copy(in, part, StandardCopyOption.REPLACE_EXISTING);
        Files.move(part, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return size;
    }

    public boolean delete(String relative) {
        try {
            return Files.deleteIfExists(resolve(relative));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
