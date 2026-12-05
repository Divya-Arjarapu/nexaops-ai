package com.nexaops.backend.documents;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "nexaops.documents.storage-type", havingValue = "local", matchIfMissing = true)
public class LocalFileDocumentOriginalStore implements DocumentOriginalStore {

    private final Path root;

    public LocalFileDocumentOriginalStore(
            @Value("${nexaops.documents.local-storage-path:./data/originals}") String root
    ) {
        this.root = Path.of(root).toAbsolutePath().normalize();
    }

    @Override
    public void put(String key, String contentType, byte[] content) {
        Path path = resolve(key);
        try {
            Files.createDirectories(path.getParent());
            Files.write(path, content);
        } catch (IOException exception) {
            throw new DocumentStorageException("The original document could not be stored.", exception);
        }
    }

    @Override
    public byte[] read(String key) {
        try {
            return Files.readAllBytes(resolve(key));
        } catch (IOException exception) {
            throw new DocumentStorageException("The stored original document could not be read.", exception);
        }
    }

    @Override
    public void delete(String key) {
        try {
            Files.deleteIfExists(resolve(key));
        } catch (IOException exception) {
            throw new DocumentStorageException("The stored original document could not be removed.", exception);
        }
    }

    private Path resolve(String key) {
        if (key == null || !key.matches("[0-9a-fA-F-]{36}/[0-9a-f]{64}")) {
            throw new DocumentStorageException("The original document storage key is invalid.");
        }
        Path path = root.resolve(key).normalize();
        if (!path.startsWith(root)) throw new DocumentStorageException("The original document storage key is invalid.");
        return path;
    }
}
