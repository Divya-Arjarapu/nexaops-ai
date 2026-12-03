package com.nexaops.backend.documents;

import java.nio.file.Path;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;

class LocalFileDocumentOriginalStoreTest {
    @TempDir Path root;

    @Test
    void contentSurvivesAStoreRecreationAndCanBeDeleted() {
        String key = UUID.randomUUID() + "/" + "a".repeat(64);
        byte[] content = "persistent original".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        LocalFileDocumentOriginalStore first = new LocalFileDocumentOriginalStore(root.toString());
        first.put(key, "text/plain", content);

        LocalFileDocumentOriginalStore afterRestart = new LocalFileDocumentOriginalStore(root.toString());
        assertArrayEquals(content, afterRestart.read(key));
        afterRestart.delete(key);
        assertFalse(java.nio.file.Files.exists(root.resolve(key)));
    }

    @Test
    void rejectsUnsafeStorageKeys() {
        LocalFileDocumentOriginalStore store = new LocalFileDocumentOriginalStore(root.toString());
        assertThrows(DocumentStorageException.class, () -> store.read("../../secrets"));
    }
}
