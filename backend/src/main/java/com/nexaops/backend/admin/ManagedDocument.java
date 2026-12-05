package com.nexaops.backend.admin;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Admin listing row. {@code uploadedBy} is null for historical documents whose uploader was never recorded. */
public record ManagedDocument(
        UUID documentId,
        String filename,
        OffsetDateTime uploadedAt,
        String status,
        int chunkCount,
        int embeddedChunkCount,
        String statusMessage,
        int processingAttempts,
        String uploadedBy
) {
    public ManagedDocument(UUID documentId, String filename, OffsetDateTime uploadedAt, String status,
                           int chunkCount, int embeddedChunkCount, String statusMessage, int processingAttempts) {
        this(documentId, filename, uploadedAt, status, chunkCount, embeddedChunkCount, statusMessage,
                processingAttempts, null);
    }

    public ManagedDocument(UUID documentId, String filename, OffsetDateTime uploadedAt,
                          String status, int chunkCount, int embeddedChunkCount) {
        this(documentId, filename, uploadedAt, status, chunkCount, embeddedChunkCount, null, 0, null);
    }
}
