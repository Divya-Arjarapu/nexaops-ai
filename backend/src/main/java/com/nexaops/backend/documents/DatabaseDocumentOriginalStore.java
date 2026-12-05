package com.nexaops.backend.documents;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Stores original uploads in PostgreSQL (table nexaops.document_originals). Used on free hosts whose container
 * filesystem is ephemeral. Suitable for a demo-sized corpus; object storage remains the recommended production
 * option (see the storage abstraction and the Azure Blob implementation).
 */
@Component
@ConditionalOnProperty(name = "nexaops.documents.storage-type", havingValue = "database")
public class DatabaseDocumentOriginalStore implements DocumentOriginalStore {

    private final JdbcTemplate jdbc;
    private final long maxBytes;

    public DatabaseDocumentOriginalStore(
            JdbcTemplate jdbc,
            @Value("${nexaops.documents.max-upload-bytes:10485760}") long maxBytes
    ) {
        this.jdbc = jdbc;
        this.maxBytes = maxBytes;
    }

    @Override
    public void put(String key, String contentType, byte[] content) {
        validateKey(key);
        if (content == null || content.length == 0 || content.length > maxBytes) {
            throw new DocumentStorageException("The original document size is outside the allowed range.");
        }
        try {
            jdbc.update("""
                    INSERT INTO nexaops.document_originals (storage_key, content_type, size_bytes, content)
                    VALUES (?, ?, ?, ?)
                    ON CONFLICT (storage_key) DO UPDATE
                    SET content_type = EXCLUDED.content_type, size_bytes = EXCLUDED.size_bytes,
                        content = EXCLUDED.content
                    """, key, contentType == null ? "application/octet-stream" : contentType,
                    (long) content.length, content);
        } catch (DataAccessException exception) {
            throw new DocumentStorageException("The original document could not be stored.", exception);
        }
    }

    @Override
    public byte[] read(String key) {
        validateKey(key);
        try {
            List<byte[]> rows = jdbc.query("SELECT content FROM nexaops.document_originals WHERE storage_key = ?",
                    (result, row) -> result.getBytes("content"), key);
            if (rows.isEmpty()) throw new DocumentStorageException("The stored original document was not found.");
            return rows.getFirst();
        } catch (DataAccessException exception) {
            throw new DocumentStorageException("The stored original document could not be read.", exception);
        }
    }

    @Override
    public void delete(String key) {
        validateKey(key);
        try {
            jdbc.update("DELETE FROM nexaops.document_originals WHERE storage_key = ?", key);
        } catch (DataAccessException exception) {
            throw new DocumentStorageException("The stored original document could not be removed.", exception);
        }
    }

    private static void validateKey(String key) {
        if (key == null || !key.matches("[0-9a-fA-F-]{36}/[0-9a-f]{64}")) {
            throw new DocumentStorageException("The original document storage key is invalid.");
        }
    }
}
