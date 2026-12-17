package com.familywealth.storage;

import com.familywealth.config.AppProperties;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Stores uploaded files on the local filesystem under {@code app.storage.root}. Keys are generated
 * here (never derived from user-supplied file names), so a request cannot address paths outside the
 * storage root.
 */
@Component
public class FileStorage {
    private static final Pattern KEY = Pattern.compile("^[a-z0-9-]+/\\d{4}/[0-9a-f-]{36}$");
    private final Path root;

    public FileStorage(AppProperties props) {
        String configured = props.storage() == null || props.storage().root() == null ? "./data/files" : props.storage().root();
        this.root = Paths.get(configured).toAbsolutePath().normalize();
    }

    public String store(String area, byte[] content) {
        String key = reserve(area);
        write(key, content);
        return key;
    }

    /** A new, unused key in an area (nothing is written yet). */
    public String reserve(String area) {
        if (!area.matches("[a-z0-9-]+")) throw new IllegalArgumentException("Invalid storage area");
        return area + "/" + java.time.Year.now().getValue() + "/" + UUID.randomUUID();
    }

    /** Writes a new file; an existing file is never overwritten. */
    public void write(String key, byte[] content) {
        Path target = resolve(key);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, content, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (IOException e) {
            org.slf4j.LoggerFactory.getLogger(FileStorage.class).error("Could not write {} under {}", key, root, e);
            throw new com.familywealth.common.exception.ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "STORAGE_UNAVAILABLE",
                    "Files cannot be saved on the server right now (storage is not writable). Nothing was saved; ask the person who runs the app.");
        }
    }

    public byte[] read(String key) {
        try {
            return Files.readAllBytes(resolve(key));
        } catch (NoSuchFileException e) {
            org.slf4j.LoggerFactory.getLogger(FileStorage.class).error("Stored file {} is missing from {}", key, root);
            throw new com.familywealth.common.exception.ApiException(org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR, "FILE_MISSING",
                    "The stored file is missing from the server. The person who runs the app can restore it from a backup.");
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read stored file", e);
        }
    }

    /** Removes a stored file permanently (household deletion). A file that is already gone is fine. */
    public boolean delete(String key) {
        try {
            return Files.deleteIfExists(resolve(key));
        } catch (IOException e) {
            throw new UncheckedIOException("Could not delete stored file", e);
        }
    }

    private Path resolve(String key) {
        if (!KEY.matcher(key).matches()) throw new IllegalArgumentException("Invalid storage key");
        Path p = root.resolve(key).normalize();
        if (!p.startsWith(root)) throw new IllegalArgumentException("Invalid storage key");
        return p;
    }
}
